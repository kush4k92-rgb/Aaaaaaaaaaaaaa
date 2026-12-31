package com.example.domain.files

import com.example.domain.model.formatFileSize
import com.example.domain.provider.ProviderPreset

enum class AttachmentState(val label: String) {
    SELECTED("Selected"),
    READING("Reading…"),
    PROCESSING("Processing…"),
    READY("Ready"),
    ATTACHED_TO_DRAFT("Attached (not sent)"),
    UPLOADING("Uploading…"),
    ANALYZING("Analyzing…"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
}

enum class FileCategory {
    IMAGE,
    DOCUMENT,
    TEXT,
    STRUCTURED_DATA,
}

enum class SupportedFileType(
    val id: String,
    val displayName: String,
    val primaryMime: String,
    val allowedMimes: Set<String>,
    val extensions: Set<String>,
    val category: FileCategory,
) {
    JPEG(
        id = "jpeg",
        displayName = "JPEG Image",
        primaryMime = "image/jpeg",
        allowedMimes = setOf("image/jpeg", "image/jpg", "image/pjpeg"),
        extensions = setOf("jpg", "jpeg"),
        category = FileCategory.IMAGE,
    ),
    PNG(
        id = "png",
        displayName = "PNG Image",
        primaryMime = "image/png",
        allowedMimes = setOf("image/png"),
        extensions = setOf("png"),
        category = FileCategory.IMAGE,
    ),
    WEBP(
        id = "webp",
        displayName = "WebP Image",
        primaryMime = "image/webp",
        allowedMimes = setOf("image/webp"),
        extensions = setOf("webp"),
        category = FileCategory.IMAGE,
    ),
    PDF(
        id = "pdf",
        displayName = "PDF Document",
        primaryMime = "application/pdf",
        allowedMimes = setOf("application/pdf"),
        extensions = setOf("pdf"),
        category = FileCategory.DOCUMENT,
    ),
    TXT(
        id = "txt",
        displayName = "Plain Text",
        primaryMime = "text/plain",
        allowedMimes = setOf("text/plain", "text/x-log"),
        extensions = setOf("txt", "log"),
        category = FileCategory.TEXT,
    ),
    MARKDOWN(
        id = "markdown",
        displayName = "Markdown",
        primaryMime = "text/markdown",
        allowedMimes = setOf("text/markdown", "text/x-markdown", "text/plain"),
        extensions = setOf("md", "markdown"),
        category = FileCategory.TEXT,
    ),
    CSV(
        id = "csv",
        displayName = "CSV Table",
        primaryMime = "text/csv",
        allowedMimes = setOf("text/csv", "text/comma-separated-values", "application/csv", "text/plain"),
        extensions = setOf("csv"),
        category = FileCategory.STRUCTURED_DATA,
    ),
    JSON(
        id = "json",
        displayName = "JSON Data",
        primaryMime = "application/json",
        allowedMimes = setOf("application/json", "text/json", "text/plain"),
        extensions = setOf("json"),
        category = FileCategory.STRUCTURED_DATA,
    );

    val isImage: Boolean get() = category == FileCategory.IMAGE

    companion object {
        fun fromId(raw: String?): SupportedFileType? =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) }
    }
}

enum class ExtractionMethod(val label: String) {
    NONE("None"),
    NATIVE_VISION("Native Vision Image"),
    NATIVE_MULTIMODAL_PDF("Rendered PDF Pages (Vision)"),
    PDF_TEXT_EXTRACTION("PDF Embedded Text"),
    PLAIN_TEXT_READ("Exact Text Read"),
    STRUCTURED_CSV_PARSE("Structured CSV Sample"),
    STRUCTURED_JSON_PARSE("Structured JSON Parse"),
    ON_DEVICE_OCR("On-Device OCR"),
    UNSUPPORTED("Unsupported"),
}

enum class AnalysisRoute(val label: String) {
    NATIVE_MULTIMODAL_VISION("Native Multimodal Provider"),
    LOCAL_EXTRACTION_TO_TEXT("Local Extraction → Text AI"),
    SEPARATE_VISION_PROVIDER("Separate Vision Provider"),
    UNSUPPORTED("Unsupported Route"),
}

data class PageRangeSelection(
    val startPage: Int,
    val endPage: Int,
) {
    fun normalized(totalPages: Int): PageRangeSelection {
        val safeTotal = totalPages.coerceAtLeast(1)
        val s = startPage.coerceIn(1, safeTotal)
        val e = endPage.coerceIn(s, safeTotal)
        return PageRangeSelection(s, e)
    }

    val pageCount: Int get() = (endPage - startPage + 1).coerceAtLeast(0)

    override fun toString(): String = "Pages $startPage–$endPage"
}

data class AttachmentLimits(
    val maxPerFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
    val maxTotalDraftBytes: Long = DEFAULT_MAX_TOTAL_DRAFT_BYTES,
    val maxAttachmentsPerDraft: Int = DEFAULT_MAX_ATTACHMENTS,
    val maxPdfPagesToProcess: Int = DEFAULT_MAX_PDF_PAGES,
    val maxExtractedCharsPerFile: Int = DEFAULT_MAX_EXTRACTED_CHARS,
    val maxImageDimensionPx: Int = DEFAULT_MAX_IMAGE_DIMENSION_PX,
    val maxImageRawDecodePixels: Long = DEFAULT_MAX_RAW_PIXELS,
    val maxCsvSampleRows: Int = DEFAULT_MAX_CSV_ROWS,
    val deleteTempFilesAfterResponse: Boolean = true,
    val enableOcrFallback: Boolean = true,
    val filePrivacyDisclosureAccepted: Boolean = false,
    val visionProviderPrivacyAccepted: Boolean = false,
) {
    companion object {
        const val DEFAULT_MAX_FILE_BYTES = 15L * 1024L * 1024L
        const val MIN_PER_FILE_MB = 1
        const val MAX_PER_FILE_MB = 50
        const val DEFAULT_MAX_TOTAL_DRAFT_BYTES = 30L * 1024L * 1024L
        const val MIN_TOTAL_DRAFT_MB = 2
        const val MAX_TOTAL_DRAFT_MB = 100
        const val DEFAULT_MAX_ATTACHMENTS = 5
        const val DEFAULT_MAX_PDF_PAGES = 25
        const val MIN_PDF_PAGES = 1
        const val MAX_PDF_PAGES = 100
        const val DEFAULT_MAX_EXTRACTED_CHARS = 24_000
        const val MIN_EXTRACTED_CHARS = 4_000
        const val MAX_EXTRACTED_CHARS = 60_000
        const val DEFAULT_MAX_IMAGE_DIMENSION_PX = 2048
        const val DEFAULT_MAX_RAW_PIXELS = 48_000_000L
        const val DEFAULT_MAX_CSV_ROWS = 150
    }
}

data class VisionFileProviderConfig(
    val enabled: Boolean = false,
    val displayName: String = "Vision Provider",
    val baseUrl: String = ProviderPreset.ALL.first().baseUrl,
    val modelId: String = "gemini-2.5-flash",
    val allowLocalHttp: Boolean = false,
    val timeoutSeconds: Int = 45,
    val hasDedicatedApiKey: Boolean = false,
) {
    companion object {
        const val VAULT_SLOT_KEY = "file_vision_api_key"
    }
}

data class FileSettingsBundle(
    val limits: AttachmentLimits = AttachmentLimits(),
    val visionProvider: VisionFileProviderConfig = VisionFileProviderConfig(),
)

data class FileInspectionResult(
    val sourceUriString: String,
    val sanitizedName: String,
    val extension: String,
    val reportedMime: String?,
    val detectedType: SupportedFileType?,
    val sizeBytes: Long,
    val signatureVerified: Boolean,
    val rejectionReason: String? = null,
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
    val pdfTotalPages: Int? = null,
    val workingCopyPath: String? = null,
)

data class FileValidationResult(
    val isValid: Boolean,
    val errorMessage: String? = null,
    val warnings: List<String> = emptyList(),
)

data class OcrExtractionResult(
    val text: String,
    val usedDevanagariModel: Boolean = false,
    val warnings: List<String> = emptyList(),
    val isUncertain: Boolean = false,
    val isBlurryOrLowContrast: Boolean = false,
    val isLowResolution: Boolean = false,
    val engineUnavailableReason: String? = null,
)

data class TextExtractionResult(
    val success: Boolean,
    val extractionMethod: ExtractionMethod,
    val extractedText: String,
    val isOcrDerived: Boolean = false,
    val ocrWarnings: List<String> = emptyList(),
    val pagesProcessed: Int = 0,
    val totalPages: Int = 0,
    val lowTextPages: List<Int> = emptyList(),
    val scannedPdfDetected: Boolean = false,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long = 0L,
    val isTruncated: Boolean = false,
    val truncationNote: String? = null,
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null,
)

data class PreparedVisionImage(
    val success: Boolean,
    val mimeType: String = "image/jpeg",
    val width: Int = 0,
    val height: Int = 0,
    val encodedByteSize: Int = 0,
    val exifOrientationApplied: Boolean = false,
    val exifGpsStripped: Boolean = true,
    val base64CachePath: String? = null,
    val base64DataUri: String? = null,
    val renderedPdfPagePaths: List<String> = emptyList(),
    val errorMessage: String? = null,
)

data class AttachmentPreviewInfo(
    val thumbnailPath: String? = null,
    val summaryLine: String = "",
    val width: Int? = null,
    val height: Int? = null,
)

data class DraftAttachment(
    val id: String,
    val sourceUriString: String,
    val displayName: String,
    val extension: String,
    val mimeType: String,
    val detectedType: SupportedFileType,
    val sizeBytes: Long,
    val state: AttachmentState = AttachmentState.SELECTED,
    val extractionMethod: ExtractionMethod = ExtractionMethod.NONE,
    val analysisRoute: AnalysisRoute = AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT,
    val ocrUsed: Boolean = false,
    val ocrWarnings: List<String> = emptyList(),
    val pagesProcessed: Int = 0,
    val totalPages: Int = 0,
    val selectedPageRange: PageRangeSelection? = null,
    val bytesProcessed: Long = 0L,
    val extractedChars: Int = 0,
    val estimatedTokens: Int = 0,
    val isTruncated: Boolean = false,
    val truncationNote: String? = null,
    val scannedPdfDetected: Boolean = false,
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
    val exifStripped: Boolean = false,
    val workingCopyPath: String? = null,
    val previewPath: String? = null,
    val visionCachePath: String? = null,
    val extractedText: String? = null,
    val warnings: List<String> = emptyList(),
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val formattedSize: String get() = formatFileSize(sizeBytes)
    val isReadyToSend: Boolean
        get() = state == AttachmentState.READY || state == AttachmentState.ATTACHED_TO_DRAFT
}

data class DocumentChunk(
    val index: Int,
    val headingOrPage: String,
    val content: String,
    val isOcrDerived: Boolean,
)

data class AttachmentRoutePlan(
    val attachmentId: String,
    val route: AnalysisRoute,
    val targetProviderLabel: String,
    val targetModelId: String,
    val usesSeparateVisionProvider: Boolean,
    val reason: String,
    val canProceed: Boolean,
)
