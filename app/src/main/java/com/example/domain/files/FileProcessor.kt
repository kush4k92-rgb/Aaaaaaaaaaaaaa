package com.example.domain.files

import android.graphics.Bitmap

/**
 * Abstraction for inspecting, validating, extracting text, preparing vision payloads,
 * creating previews, and cleaning up temporary working files for user-selected attachments.
 */
interface FileProcessor {
    suspend fun inspect(
        uriString: String,
        displayNameHint: String? = null,
        mimeHint: String? = null,
    ): FileInspectionResult

    suspend fun validate(
        inspection: FileInspectionResult,
        limits: AttachmentLimits,
        currentDraftTotalBytes: Long,
        currentDraftCount: Int,
    ): FileValidationResult

    suspend fun extractText(
        attachment: DraftAttachment,
        limits: AttachmentLimits,
        pageRange: PageRangeSelection? = null,
    ): TextExtractionResult

    suspend fun prepareImageForVision(
        attachment: DraftAttachment,
        limits: AttachmentLimits,
    ): PreparedVisionImage

    suspend fun createPreview(attachment: DraftAttachment): AttachmentPreviewInfo?

    suspend fun cleanup(paths: List<String>)
}

interface OcrEngine {
    suspend fun recognizeBitmap(bitmap: Bitmap): OcrExtractionResult
}

interface PdfTextExtractor {
    suspend fun inspectPageCount(pdfPath: String): Int?

    suspend fun extractTextByPage(
        pdfPath: String,
        startPage: Int,
        endPage: Int,
    ): PdfPageTextResult
}

data class PdfPageTextResult(
    val totalPages: Int,
    val pages: List<PdfExtractedPage>,
    val errorMessage: String? = null,
)

data class PdfExtractedPage(
    val pageNumber: Int,
    val text: String,
)
