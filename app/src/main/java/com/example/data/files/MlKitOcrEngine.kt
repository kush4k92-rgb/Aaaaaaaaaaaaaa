package com.example.data.files

import android.graphics.Bitmap
import com.example.domain.files.OcrEngine
import com.example.domain.files.OcrExtractionResult
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Real on-device OCR engine backed by ML Kit Text Recognition (Devanagari/Hindi + Latin).
 * Evaluates image sharpness/resolution and output coherence, and never silently rewrites
 * uncertain text into plausible prose.
 */
class MlKitOcrEngine(
    private val context: android.content.Context,
) : OcrEngine {

    private var initialized = false

    override suspend fun recognizeBitmap(bitmap: Bitmap): OcrExtractionResult {
        val quality = ImageProcessorHelper.assessQualityForOcr(bitmap)
        val warnings = quality.warnings.toMutableList()

        ensureMlKitInitialized()

        val image = InputImage.fromBitmap(bitmap, 0)

        // Try Devanagari (supports Hindi + English) first, fall back to Latin recognizer if unavailable
        var usedDevanagari = true
        var mlTextResult = runCatching {
            val devClient = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
            try {
                devClient.process(image).awaitResult()
            } finally {
                runCatching { devClient.close() }
            }
        }

        if (mlTextResult.isFailure) {
            usedDevanagari = false
            mlTextResult = runCatching {
                val latinClient = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    latinClient.process(image).awaitResult()
                } finally {
                    runCatching { latinClient.close() }
                }
            }
        }

        if (mlTextResult.isFailure) {
            val err = mlTextResult.exceptionOrNull()?.message?.take(120)
                ?: "On-device OCR recognizer is unavailable on this device."
            warnings.add("OCR recognizer unavailable: $err")
            return OcrExtractionResult(
                text = "",
                usedDevanagariModel = false,
                warnings = warnings.distinct(),
                isUncertain = true,
                isBlurryOrLowContrast = quality.isBlurryOrLowContrast,
                isLowResolution = quality.isLowResolution,
                engineUnavailableReason = err,
            )
        }

        val recognized = mlTextResult.getOrThrow()
        val rawText = recognized.text.trim()
        val lines = recognized.textBlocks.flatMap { it.lines }
        val avgLineLen = if (lines.isNotEmpty()) lines.map { it.text.trim().length }.average() else 0.0
        val symbolRatio = if (rawText.isNotEmpty()) {
            rawText.count { !it.isLetterOrDigit() && !it.isWhitespace() }.toDouble() / rawText.length
        } else {
            0.0
        }

        val isUncertain = quality.isBlurryOrLowContrast ||
            quality.isLowResolution ||
            (rawText.isNotEmpty() && (avgLineLen < 3.0 || symbolRatio > 0.35))

        if (rawText.isEmpty()) {
            warnings.add("No readable text detected by OCR.")
        } else if (isUncertain) {
            warnings.add("OCR extraction may contain recognition errors — verify numbers and words carefully.")
        }

        return OcrExtractionResult(
            text = rawText,
            usedDevanagariModel = usedDevanagari,
            warnings = warnings.distinct(),
            isUncertain = isUncertain,
            isBlurryOrLowContrast = quality.isBlurryOrLowContrast,
            isLowResolution = quality.isLowResolution,
        )
    }

    private fun ensureMlKitInitialized() {
        if (!initialized) {
            runCatching { MlKit.initialize(context.applicationContext) }
            initialized = true
        }
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWith(Result.failure(exc))
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }
}
