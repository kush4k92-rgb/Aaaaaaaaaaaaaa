package com.example.data.files

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.files.AttachmentLimits
import com.example.domain.files.AttachmentPreviewInfo
import com.example.domain.files.DraftAttachment
import com.example.domain.files.ExtractionMethod
import com.example.domain.files.FileInspectionResult
import com.example.domain.files.FileProcessor
import com.example.domain.files.FileSignatureValidator
import com.example.domain.files.FileValidationResult
import com.example.domain.files.OcrEngine
import com.example.domain.files.PageRangeSelection
import com.example.domain.files.PdfTextExtractor
import com.example.domain.files.PreparedVisionImage
import com.example.domain.files.StructuredDocumentParser
import com.example.domain.files.SupportedFileType
import com.example.domain.files.TextExtractionResult
import com.example.domain.model.formatFileSize
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Safe Android implementation of [FileProcessor].
 * - Reads strictly from user-selected content URIs via ContentResolver (no storage scanning).
 * - Confines all working copies and previews inside appContext.cacheDir/viva_attachments.
 * - Validates file signatures before accepting any attachment.
 * - Cleans up temporary files explicitly on cancel or completion.
 */
class AndroidFileProcessor(
    private val context: Context,
    private val ocrEngine: OcrEngine,
    private val pdfTextExtractor: PdfTextExtractor,
) : FileProcessor {

    private val appContext = context.applicationContext
    private val attachmentsCacheDir: File by lazy {
        File(appContext.cacheDir, ATTACHMENTS_DIR_NAME).apply { mkdirs() }
    }

    override suspend fun inspect(
        uriString: String,
        displayNameHint: String?,
        mimeHint: String?,
    ): FileInspectionResult = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull()
            ?: return@withContext FileInspectionResult(
                sourceUriString = uriString,
                sanitizedName = "unknown",
                extension = "",
                reportedMime = mimeHint,
                detectedType = null,
                sizeBytes = 0L,
                signatureVerified = false,
                rejectionReason = "Invalid file URI.",
            )

        val resolver = appContext.contentResolver
        var resolvedName = displayNameHint
        var resolvedSize = -1L

        if (uri.scheme == "content") {
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nameIdx >= 0 && resolvedName.isNullOrBlank()) {
                                resolvedName = cursor.getString(nameIdx)
                            }
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                resolvedSize = cursor.getLong(sizeIdx)
                            }
                        }
                    }
            }
        } else if (uri.scheme == "file") {
            val f = uri.path?.let { File(it) }
            if (f != null && f.exists()) {
                if (resolvedName.isNullOrBlank()) resolvedName = f.name
                resolvedSize = f.length()
            }
        }

        val reportedMime = mimeHint ?: runCatching { resolver.getType(uri) }.getOrNull()
        val sanitizedName = FileSignatureValidator.sanitizeFilename(resolvedName ?: uri.lastPathSegment)
        val extension = FileSignatureValidator.extractExtension(sanitizedName)

        // Stream into confined working copy inside app cache so signature, EXIF, and PDF tools work safely
        val workFile = createConfinedFile("work_${UUID.randomUUID()}_${sanitizedName}")
        val copyResult = runCatching {
            val stream = if (uri.scheme == "file" && uri.path != null) {
                File(uri.path!!).inputStream()
            } else {
                resolver.openInputStream(uri)
            } ?: error("Cannot open selected file stream.")

            var bytesCopied = 0L
            stream.use { input ->
                FileOutputStream(workFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buf)
                        if (read < 0) break
                        bytesCopied += read
                        output.write(buf, 0, read)
                    }
                }
            }
            bytesCopied
        }

        if (copyResult.isFailure) {
            workFile.delete()
            return@withContext FileInspectionResult(
                sourceUriString = uriString,
                sanitizedName = sanitizedName,
                extension = extension,
                reportedMime = reportedMime,
                detectedType = null,
                sizeBytes = maxOf(0L, resolvedSize),
                signatureVerified = false,
                rejectionReason = "Unable to read the selected file. Permission to the URI may have expired.",
            )
        }

        val actualSize = copyResult.getOrDefault(0L)
        if (actualSize <= 0L) {
            workFile.delete()
            return@withContext FileInspectionResult(
                sourceUriString = uriString,
                sanitizedName = sanitizedName,
                extension = extension,
                reportedMime = reportedMime,
                detectedType = null,
                sizeBytes = 0L,
                signatureVerified = false,
                rejectionReason = "The selected file is empty (0 bytes).",
            )
        }

        val headerBytes = readHeaderBytes(workFile, 2048)
        val signature = FileSignatureValidator.validateBytesAndMetadata(
            headerBytes = headerBytes,
            filename = sanitizedName,
            reportedMime = reportedMime,
        )

        if (signature.detectedType == null || !signature.signatureVerified) {
            workFile.delete()
            return@withContext FileInspectionResult(
                sourceUriString = uriString,
                sanitizedName = sanitizedName,
                extension = extension,
                reportedMime = reportedMime,
                detectedType = null,
                sizeBytes = actualSize,
                signatureVerified = false,
                rejectionReason = signature.rejectionReason ?: "Unsupported file format.",
            )
        }

        var imgW: Int? = null
        var imgH: Int? = null
        var pdfPages: Int? = null

        if (signature.detectedType.isImage) {
            val bounds = ImageProcessorHelper.readImageBounds(workFile)
            if (bounds == null) {
                workFile.delete()
                return@withContext FileInspectionResult(
                    sourceUriString = uriString,
                    sanitizedName = sanitizedName,
                    extension = extension,
                    reportedMime = reportedMime,
                    detectedType = signature.detectedType,
                    sizeBytes = actualSize,
                    signatureVerified = false,
                    rejectionReason = "Could not read image dimensions (corrupted image file).",
                )
            }
            imgW = bounds.width
            imgH = bounds.height
        } else if (signature.detectedType == SupportedFileType.PDF) {
            pdfPages = pdfTextExtractor.inspectPageCount(workFile.absolutePath)
        }

        FileInspectionResult(
            sourceUriString = uriString,
            sanitizedName = sanitizedName,
            extension = extension,
            reportedMime = reportedMime,
            detectedType = signature.detectedType,
            sizeBytes = actualSize,
            signatureVerified = true,
            imageWidth = imgW,
            imageHeight = imgH,
            pdfTotalPages = pdfPages,
            workingCopyPath = workFile.absolutePath,
        )
    }

    override suspend fun validate(
        inspection: FileInspectionResult,
        limits: AttachmentLimits,
        currentDraftTotalBytes: Long,
        currentDraftCount: Int,
    ): FileValidationResult {
        if (inspection.detectedType == null || !inspection.signatureVerified) {
            return FileValidationResult(
                isValid = false,
                errorMessage = inspection.rejectionReason ?: "Unsupported or invalid file.",
            )
        }

        if (currentDraftCount >= limits.maxAttachmentsPerDraft) {
            return FileValidationResult(
                isValid = false,
                errorMessage = "Draft attachment limit reached (max ${limits.maxAttachmentsPerDraft} files per message).",
            )
        }

        if (inspection.sizeBytes > limits.maxPerFileBytes) {
            return FileValidationResult(
                isValid = false,
                errorMessage = "${inspection.sanitizedName} (${formatFileSize(inspection.sizeBytes)}) exceeds per-file limit of ${formatFileSize(limits.maxPerFileBytes)}.",
            )
        }

        if (currentDraftTotalBytes + inspection.sizeBytes > limits.maxTotalDraftBytes) {
            return FileValidationResult(
                isValid = false,
                errorMessage = "Adding ${inspection.sanitizedName} exceeds total draft limit of ${formatFileSize(limits.maxTotalDraftBytes)}.",
            )
        }

        val warnings = mutableListOf<String>()
        if (inspection.detectedType.isImage && inspection.imageWidth != null && inspection.imageHeight != null) {
            val totalPixels = inspection.imageWidth.toLong() * inspection.imageHeight.toLong()
            if (totalPixels > limits.maxImageRawDecodePixels) {
                warnings.add("Very large image (${inspection.imageWidth}x${inspection.imageHeight}px) will be safely downsampled to avoid memory overflow.")
            } else if (inspection.imageWidth > limits.maxImageDimensionPx || inspection.imageHeight > limits.maxImageDimensionPx) {
                warnings.add("Image (${inspection.imageWidth}x${inspection.imageHeight}px) will be scaled within ${limits.maxImageDimensionPx}px.")
            }
        }

        if (inspection.detectedType == SupportedFileType.PDF && (inspection.pdfTotalPages ?: 0) > limits.maxPdfPagesToProcess) {
            warnings.add("PDF has ${inspection.pdfTotalPages} pages; processing is capped at ${limits.maxPdfPagesToProcess} pages per turn (select a page range if needed).")
        }

        return FileValidationResult(
            isValid = true,
            warnings = warnings,
        )
    }

    override suspend fun extractText(
        attachment: DraftAttachment,
        limits: AttachmentLimits,
        pageRange: PageRangeSelection?,
    ): TextExtractionResult = withContext(Dispatchers.IO) {
        val workPath = attachment.workingCopyPath
            ?: return@withContext TextExtractionResult(
                success = false,
                extractionMethod = ExtractionMethod.NONE,
                extractedText = "",
                errorMessage = "Working copy unavailable. Remove and re-select the file.",
            )
        val file = resolveConfinedFile(workPath)
            ?: return@withContext TextExtractionResult(
                success = false,
                extractionMethod = ExtractionMethod.NONE,
                extractedText = "",
                errorMessage = "Working file missing or outside app sandbox.",
            )

        when (attachment.detectedType) {
            SupportedFileType.TXT, SupportedFileType.MARKDOWN -> {
                val raw = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrElse {
                    return@withContext TextExtractionResult(
                        success = false,
                        extractionMethod = ExtractionMethod.PLAIN_TEXT_READ,
                        extractedText = "",
                        errorMessage = "Unable to decode text file as UTF-8.",
                    )
                }
                StructuredDocumentParser.parseTextOrMarkdown(
                    rawText = raw,
                    totalBytes = attachment.sizeBytes,
                    isMarkdown = attachment.detectedType == SupportedFileType.MARKDOWN,
                    maxChars = limits.maxExtractedCharsPerFile,
                )
            }

            SupportedFileType.CSV -> {
                val raw = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrElse {
                    return@withContext TextExtractionResult(
                        success = false,
                        extractionMethod = ExtractionMethod.STRUCTURED_CSV_PARSE,
                        extractedText = "",
                        errorMessage = "Unable to read CSV text.",
                    )
                }
                StructuredDocumentParser.parseCsv(
                    rawText = raw,
                    totalBytes = attachment.sizeBytes,
                    maxSampleRows = limits.maxCsvSampleRows,
                    maxChars = limits.maxExtractedCharsPerFile,
                )
            }

            SupportedFileType.JSON -> {
                val raw = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrElse {
                    return@withContext TextExtractionResult(
                        success = false,
                        extractionMethod = ExtractionMethod.STRUCTURED_JSON_PARSE,
                        extractedText = "",
                        errorMessage = "Unable to read JSON text.",
                    )
                }
                StructuredDocumentParser.parseJson(
                    rawText = raw,
                    totalBytes = attachment.sizeBytes,
                    maxChars = limits.maxExtractedCharsPerFile,
                )
            }

            SupportedFileType.PDF -> extractPdfWithFallback(file, attachment, limits, pageRange)

            SupportedFileType.JPEG, SupportedFileType.PNG, SupportedFileType.WEBP -> {
                if (!limits.enableOcrFallback) {
                    return@withContext TextExtractionResult(
                        success = true,
                        extractionMethod = ExtractionMethod.NONE,
                        extractedText = "",
                        warnings = listOf("On-device OCR is disabled in File Settings."),
                    )
                }
                val (bitmap, _) = ImageProcessorHelper.decodeDownsampledAndOrientedBitmap(
                    imageFile = file,
                    maxDimension = limits.maxImageDimensionPx,
                    maxRawPixels = limits.maxImageRawDecodePixels,
                )
                if (bitmap == null) {
                    return@withContext TextExtractionResult(
                        success = false,
                        extractionMethod = ExtractionMethod.ON_DEVICE_OCR,
                        extractedText = "",
                        errorMessage = "Could not decode image for OCR.",
                    )
                }
                val ocr = try {
                    ocrEngine.recognizeBitmap(bitmap)
                } finally {
                    bitmap.recycle()
                }
                val truncated = ocr.text.length > limits.maxExtractedCharsPerFile
                val bounded = if (truncated) ocr.text.take(limits.maxExtractedCharsPerFile) else ocr.text
                TextExtractionResult(
                    success = true,
                    extractionMethod = ExtractionMethod.ON_DEVICE_OCR,
                    extractedText = bounded,
                    isOcrDerived = true,
                    ocrWarnings = ocr.warnings,
                    pagesProcessed = 1,
                    totalPages = 1,
                    bytesProcessed = bounded.toByteArray(Charsets.UTF_8).size.toLong(),
                    totalBytes = attachment.sizeBytes,
                    isTruncated = truncated,
                    truncationNote = if (truncated) "OCR text truncated to ${limits.maxExtractedCharsPerFile} chars." else null,
                    warnings = ocr.warnings,
                )
            }
        }
    }

    private suspend fun extractPdfWithFallback(
        pdfFile: File,
        attachment: DraftAttachment,
        limits: AttachmentLimits,
        requestedRange: PageRangeSelection?,
    ): TextExtractionResult {
        val knownTotal = attachment.totalPages.takeIf { it > 0 }
            ?: pdfTextExtractor.inspectPageCount(pdfFile.absolutePath)
            ?: 0

        val startPage = requestedRange?.startPage?.coerceAtLeast(1) ?: 1
        val desiredEnd = requestedRange?.endPage ?: (startPage + limits.maxPdfPagesToProcess - 1)
        val cappedEnd = minOf(
            if (knownTotal > 0) knownTotal else desiredEnd,
            startPage + limits.maxPdfPagesToProcess - 1,
            desiredEnd,
        ).coerceAtLeast(startPage)

        val pdfResult = pdfTextExtractor.extractTextByPage(
            pdfPath = pdfFile.absolutePath,
            startPage = startPage,
            endPage = cappedEnd,
        )

        if (pdfResult.errorMessage != null && pdfResult.pages.isEmpty()) {
            return TextExtractionResult(
                success = false,
                extractionMethod = ExtractionMethod.PDF_TEXT_EXTRACTION,
                extractedText = "",
                totalPages = pdfResult.totalPages,
                errorMessage = pdfResult.errorMessage,
            )
        }

        val totalPages = maxOf(pdfResult.totalPages, knownTotal, pdfResult.pages.size)
        val lowTextPages = mutableListOf<Int>()
        val pageBlocks = mutableListOf<String>()
        var totalEmbeddedChars = 0

        for (page in pdfResult.pages) {
            val nonWs = page.text.count { !it.isWhitespace() }
            totalEmbeddedChars += nonWs
            if (nonWs < LOW_TEXT_THRESHOLD_CHARS) {
                lowTextPages.add(page.pageNumber)
                pageBlocks.add("[Page ${page.pageNumber} of $totalPages — NO EMBEDDED TEXT / LIKELY SCANNED]\n${page.text}")
            } else {
                pageBlocks.add("[Page ${page.pageNumber} of $totalPages]\n${page.text}")
            }
        }

        val warnings = mutableListOf<String>()
        val pagesCappedByLimit = totalPages > pdfResult.pages.size
        if (pagesCappedByLimit) {
            warnings.add("Processed pages $startPage–${startPage + pdfResult.pages.size - 1} of $totalPages total pages.")
        }

        val isMostlyScanned = pdfResult.pages.isNotEmpty() &&
            (lowTextPages.size == pdfResult.pages.size || totalEmbeddedChars < LOW_TEXT_THRESHOLD_CHARS)

        if (isMostlyScanned) {
            // Try OCR on up to MAX_SCANNED_PDF_OCR_PAGES rendered pages if OCR fallback is enabled
            if (limits.enableOcrFallback) {
                val pagesToOcr = lowTextPages.take(MAX_SCANNED_PDF_OCR_PAGES)
                val rendered = PdfBoxTextExtractor.renderPdfPagesToBitmaps(pdfFile, pagesToOcr)
                if (rendered.isNotEmpty()) {
                    val ocrBlocks = mutableListOf<String>()
                    val ocrWarnings = mutableListOf<String>()
                    for ((pageNum, bmp) in rendered) {
                        val ocrRes = try {
                            ocrEngine.recognizeBitmap(bmp)
                        } finally {
                            bmp.recycle()
                        }
                        ocrWarnings.addAll(ocrRes.warnings)
                        if (ocrRes.text.isNotBlank()) {
                            ocrBlocks.add("[Page $pageNum of $totalPages — OCR-derived text]\n${ocrRes.text}")
                        }
                    }
                    if (ocrBlocks.isNotEmpty()) {
                        val joined = ocrBlocks.joinToString("\n\n")
                        val truncated = joined.length > limits.maxExtractedCharsPerFile ||
                            totalPages > pagesToOcr.size
                        val bounded = joined.take(limits.maxExtractedCharsPerFile)
                        val note = "Scanned PDF: OCR applied to pages ${pagesToOcr.joinToString(", ")} of $totalPages."
                        return TextExtractionResult(
                            success = true,
                            extractionMethod = ExtractionMethod.ON_DEVICE_OCR,
                            extractedText = bounded,
                            isOcrDerived = true,
                            ocrWarnings = (ocrWarnings + note).distinct(),
                            pagesProcessed = pagesToOcr.size,
                            totalPages = totalPages,
                            lowTextPages = lowTextPages,
                            scannedPdfDetected = true,
                            bytesProcessed = bounded.toByteArray(Charsets.UTF_8).size.toLong(),
                            totalBytes = attachment.sizeBytes,
                            isTruncated = truncated,
                            truncationNote = note,
                            warnings = (warnings + ocrWarnings + note).distinct(),
                        )
                    }
                }
            }

            warnings.add("Scanned PDF detected (${lowTextPages.size} page(s) have little or no embedded text). Requires OCR or a vision-capable model.")
            return TextExtractionResult(
                success = true,
                extractionMethod = ExtractionMethod.PDF_TEXT_EXTRACTION,
                extractedText = "",
                isOcrDerived = false,
                pagesProcessed = pdfResult.pages.size,
                totalPages = totalPages,
                lowTextPages = lowTextPages,
                scannedPdfDetected = true,
                bytesProcessed = 0L,
                totalBytes = attachment.sizeBytes,
                isTruncated = pagesCappedByLimit,
                truncationNote = if (pagesCappedByLimit) "Inspected pages $startPage–$cappedEnd of $totalPages." else null,
                warnings = warnings.distinct(),
            )
        }

        if (lowTextPages.isNotEmpty()) {
            warnings.add("Pages with little/no embedded text (possibly scanned diagrams): ${lowTextPages.joinToString(", ")}.")
        }

        val combined = pageBlocks.joinToString("\n\n")
        val truncatedByChars = combined.length > limits.maxExtractedCharsPerFile
        val bounded = if (truncatedByChars) {
            combined.take(limits.maxExtractedCharsPerFile) +
                "\n\n[TRUNCATED: Extracted text capped at ${limits.maxExtractedCharsPerFile} chars]"
        } else {
            combined
        }

        val truncationNote = when {
            truncatedByChars && pagesCappedByLimit ->
                "Pages $startPage–$cappedEnd of $totalPages extracted; text truncated at ${limits.maxExtractedCharsPerFile} chars."
            truncatedByChars ->
                "Extracted text truncated at ${limits.maxExtractedCharsPerFile} of ${combined.length} chars."
            pagesCappedByLimit ->
                "Partial PDF coverage: pages $startPage–$cappedEnd of $totalPages total pages."
            else -> null
        }
        if (truncationNote != null) warnings.add(truncationNote)

        return TextExtractionResult(
            success = true,
            extractionMethod = ExtractionMethod.PDF_TEXT_EXTRACTION,
            extractedText = bounded,
            isOcrDerived = false,
            pagesProcessed = pdfResult.pages.size,
            totalPages = totalPages,
            lowTextPages = lowTextPages,
            scannedPdfDetected = false,
            bytesProcessed = minOf(attachment.sizeBytes, bounded.toByteArray(Charsets.UTF_8).size.toLong()),
            totalBytes = attachment.sizeBytes,
            isTruncated = truncatedByChars || pagesCappedByLimit,
            truncationNote = truncationNote,
            warnings = warnings.distinct(),
        )
    }

    override suspend fun prepareImageForVision(
        attachment: DraftAttachment,
        limits: AttachmentLimits,
    ): PreparedVisionImage = withContext(Dispatchers.IO) {
        val workPath = attachment.workingCopyPath
            ?: return@withContext PreparedVisionImage(
                success = false,
                errorMessage = "Working file unavailable.",
            )
        val file = resolveConfinedFile(workPath)
            ?: return@withContext PreparedVisionImage(
                success = false,
                errorMessage = "Working file missing or outside app sandbox.",
            )

        if (attachment.detectedType.isImage) {
            return@withContext ImageProcessorHelper.prepareCleanVisionPayload(
                imageFile = file,
                limits = limits,
                cacheOutputDir = attachmentsCacheDir,
                attachmentId = attachment.id,
            )
        }

        if (attachment.detectedType == SupportedFileType.PDF) {
            val range = attachment.selectedPageRange
            val start = range?.startPage ?: 1
            val end = minOf(range?.endPage ?: (start + 3), start + 3)
            val pageNums = (start..end).toList()
            val bitmaps = PdfBoxTextExtractor.renderPdfPagesToBitmaps(file, pageNums, maxWidthPx = 1280)
            if (bitmaps.isEmpty()) {
                return@withContext PreparedVisionImage(
                    success = false,
                    errorMessage = "Could not render PDF pages for vision analysis.",
                )
            }
            val savedPaths = mutableListOf<String>()
            var totalBytes = 0
            for ((pageNum, bmp) in bitmaps) {
                val outFile = createConfinedFile("vision_${attachment.id}_p$pageNum.jpg")
                outFile.outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }
                bmp.recycle()
                totalBytes += outFile.length().toInt()
                savedPaths.add(outFile.absolutePath)
            }
            return@withContext PreparedVisionImage(
                success = true,
                mimeType = "image/jpeg",
                encodedByteSize = totalBytes,
                exifOrientationApplied = false,
                exifGpsStripped = true,
                renderedPdfPagePaths = savedPaths,
            )
        }

        PreparedVisionImage(
            success = false,
            errorMessage = "File type ${attachment.detectedType.displayName} is not a visual image payload.",
        )
    }

    override suspend fun createPreview(attachment: DraftAttachment): AttachmentPreviewInfo? =
        withContext(Dispatchers.IO) {
            val workPath = attachment.workingCopyPath ?: return@withContext null
            val file = resolveConfinedFile(workPath) ?: return@withContext null

            when {
                attachment.detectedType.isImage -> {
                    val thumb = ImageProcessorHelper.createThumbnailFile(
                        imageFile = file,
                        cacheOutputDir = attachmentsCacheDir,
                        attachmentId = attachment.id,
                    )
                    AttachmentPreviewInfo(
                        thumbnailPath = thumb?.absolutePath,
                        summaryLine = "${attachment.imageWidth ?: "?"}×${attachment.imageHeight ?: "?"} px",
                        width = attachment.imageWidth,
                        height = attachment.imageHeight,
                    )
                }
                attachment.detectedType == SupportedFileType.PDF -> {
                    val thumb = PdfBoxTextExtractor.createPdfCoverThumbnail(
                        pdfFile = file,
                        outputDir = attachmentsCacheDir,
                        attachmentId = attachment.id,
                    )
                    AttachmentPreviewInfo(
                        thumbnailPath = thumb?.absolutePath,
                        summaryLine = "${attachment.totalPages.takeIf { it > 0 } ?: "?"} pages",
                    )
                }
                else -> AttachmentPreviewInfo(
                    thumbnailPath = null,
                    summaryLine = attachment.detectedType.displayName,
                )
            }
        }

    override suspend fun cleanup(paths: List<String>) {
        withContext(Dispatchers.IO) {
            for (path in paths) {
                if (path.isBlank()) continue
                val confined = resolveConfinedFile(path)
                if (confined != null && confined.exists()) {
                    runCatching { confined.delete() }
                }
            }
        }
    }

    fun clearAllCachedWorkingFiles() {
        runCatching {
            attachmentsCacheDir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun createConfinedFile(rawName: String): File {
        val safeName = FileSignatureValidator.sanitizeFilename(rawName)
        val candidate = File(attachmentsCacheDir, safeName)
        val baseCanonical = attachmentsCacheDir.canonicalPath + File.separator
        require(candidate.canonicalPath.startsWith(baseCanonical)) {
            "Path traversal attempt blocked."
        }
        return candidate
    }

    private fun resolveConfinedFile(path: String): File? {
        return runCatching {
            val f = File(path)
            val baseCanonical = attachmentsCacheDir.canonicalPath + File.separator
            if (f.canonicalPath.startsWith(baseCanonical)) f else null
        }.getOrNull()
    }

    private fun readHeaderBytes(file: File, maxBytes: Int): ByteArray {
        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(maxBytes)
                val read = input.read(buf)
                if (read <= 0) ByteArray(0) else buf.copyOf(read)
            }
        }.getOrDefault(ByteArray(0))
    }

    companion object {
        const val ATTACHMENTS_DIR_NAME = "viva_attachments"
        private const val LOW_TEXT_THRESHOLD_CHARS = 25
        private const val MAX_SCANNED_PDF_OCR_PAGES = 5
    }
}
