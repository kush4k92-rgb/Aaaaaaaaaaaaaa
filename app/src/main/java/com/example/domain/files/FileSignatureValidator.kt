package com.example.domain.files

import java.nio.charset.StandardCharsets

data class SignatureCheckResult(
    val detectedType: SupportedFileType?,
    val signatureVerified: Boolean,
    val rejectionReason: String? = null,
)

/**
 * Validates file types using MIME type, extension, and actual magic-byte / structure signatures.
 * Never trusts filename extension alone and rejects unsupported archives, HTML, and executables.
 */
object FileSignatureValidator {

    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val ZIP_EMPTY_MAGIC = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
    private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val ELF_MAGIC = byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
    private val MZ_MAGIC = byteArrayOf(0x4D, 0x5A)

    fun sanitizeFilename(rawName: String?): String {
        val strippedPath = rawName.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("\u0000", "")
        val cleaned = strippedPath
            .replace(Regex("""[<>:"/\\|?*\x00-\x1F]"""), "_")
            .replace(Regex("""\.{2,}"""), ".")
            .trim(' ', '.')
            .take(120)
        return cleaned.ifEmpty { "attachment" }
    }

    fun extractExtension(filename: String): String {
        val dot = filename.lastIndexOf('.')
        if (dot <= 0 || dot >= filename.lastIndex) return ""
        return filename.substring(dot + 1).lowercase().trim()
    }

    fun validateBytesAndMetadata(
        headerBytes: ByteArray,
        filename: String,
        reportedMime: String?,
    ): SignatureCheckResult {
        val ext = extractExtension(filename)
        val mime = reportedMime?.lowercase()?.substringBefore(';')?.trim()

        // Explicit rejection of known dangerous / unsupported binary signatures
        if (startsWith(headerBytes, ELF_MAGIC) || startsWith(headerBytes, MZ_MAGIC)) {
            return SignatureCheckResult(
                detectedType = null,
                signatureVerified = false,
                rejectionReason = "Executable binary files are not supported.",
            )
        }
        if (startsWith(headerBytes, ZIP_MAGIC) || startsWith(headerBytes, ZIP_EMPTY_MAGIC)) {
            val detail = when (ext) {
                "docx", "xlsx", "pptx" ->
                    "${ext.uppercase()} files are not supported in Phase 5. Export the document as PDF, CSV, or TXT first."
                else ->
                    "ZIP and Office archive formats are not supported. Supported formats: JPEG, PNG, WebP, PDF, TXT, Markdown, CSV, JSON."
            }
            return SignatureCheckResult(
                detectedType = null,
                signatureVerified = false,
                rejectionReason = detail,
            )
        }

        // Check actual binary magic headers first (never fooled by spoofed extension)
        if (startsWith(headerBytes, JPEG_MAGIC)) {
            return SignatureCheckResult(SupportedFileType.JPEG, signatureVerified = true)
        }
        if (startsWith(headerBytes, PNG_MAGIC)) {
            return SignatureCheckResult(SupportedFileType.PNG, signatureVerified = true)
        }
        if (isWebpHeader(headerBytes)) {
            return SignatureCheckResult(SupportedFileType.WEBP, signatureVerified = true)
        }
        if (isPdfHeader(headerBytes)) {
            return SignatureCheckResult(SupportedFileType.PDF, signatureVerified = true)
        }

        // Reject if caller claims JPEG/PNG/WebP/PDF via extension or MIME, yet magic bytes do NOT match!
        if (ext in SupportedFileType.JPEG.extensions || mime in SupportedFileType.JPEG.allowedMimes) {
            return SignatureCheckResult(
                null,
                false,
                "File does not have a valid JPEG signature (corrupted or mismatched extension).",
            )
        }
        if (ext in SupportedFileType.PNG.extensions || mime in SupportedFileType.PNG.allowedMimes) {
            return SignatureCheckResult(
                null,
                false,
                "File does not have a valid PNG signature (corrupted or mismatched extension).",
            )
        }
        if (ext in SupportedFileType.WEBP.extensions || mime in SupportedFileType.WEBP.allowedMimes) {
            return SignatureCheckResult(
                null,
                false,
                "File does not have a valid WebP RIFF/WEBP signature.",
            )
        }
        if (ext in SupportedFileType.PDF.extensions || mime in SupportedFileType.PDF.allowedMimes) {
            return SignatureCheckResult(
                null,
                false,
                "File does not contain a valid %PDF- header (corrupted or renamed non-PDF file).",
            )
        }

        // Reject HTML/script files explicitly so HTML never sneaks in as text
        val textPreview = runCatching {
            String(headerBytes, 0, minOf(headerBytes.size, 512), StandardCharsets.UTF_8)
        }.getOrDefault("").trimStart()
        val lowerPreview = textPreview.lowercase()
        if (ext == "html" || ext == "htm" || mime == "text/html" ||
            lowerPreview.startsWith("<!doctype html") || lowerPreview.startsWith("<html")
        ) {
            return SignatureCheckResult(
                null,
                false,
                "HTML files are not supported for safety reasons. Save or export content as TXT, Markdown, or PDF.",
            )
        }

        // Reject obvious binary data disguised as text/csv/json/md
        if (headerBytes.isNotEmpty() && looksBinary(headerBytes)) {
            return SignatureCheckResult(
                null,
                false,
                "Unsupported binary file format. Supported formats: JPEG, PNG, WebP, PDF, TXT, Markdown, CSV, JSON.",
            )
        }

        // Text & structured formats matched by extension + MIME + printable UTF-8 signature
        val matched = when {
            ext in SupportedFileType.JSON.extensions || mime == "application/json" || mime == "text/json" ->
                SupportedFileType.JSON
            ext in SupportedFileType.CSV.extensions || mime == "text/csv" ||
                mime == "text/comma-separated-values" || mime == "application/csv" ->
                SupportedFileType.CSV
            ext in SupportedFileType.MARKDOWN.extensions || mime == "text/markdown" || mime == "text/x-markdown" ->
                SupportedFileType.MARKDOWN
            ext in SupportedFileType.TXT.extensions || mime == "text/plain" || mime == "text/x-log" ->
                SupportedFileType.TXT
            // Last resort: check if unknown extension has clean JSON structure
            (textPreview.startsWith("{") || textPreview.startsWith("[")) && mime.isNullOrBlank() && ext.isEmpty() ->
                SupportedFileType.JSON
            else -> null
        }

        return if (matched != null) {
            SignatureCheckResult(
                detectedType = matched,
                signatureVerified = true,
            )
        } else {
            SignatureCheckResult(
                detectedType = null,
                signatureVerified = false,
                rejectionReason = "Unsupported file type (${ext.ifBlank { mime ?: "unknown" }}). Supported: JPEG, PNG, WebP, PDF, TXT, Markdown, CSV, JSON.",
            )
        }
    }

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) {
            if (data[i] != prefix[i]) return false
        }
        return true
    }

    private fun isWebpHeader(data: ByteArray): Boolean {
        if (data.size < 12) return false
        val riff = data[0] == 'R'.code.toByte() &&
            data[1] == 'I'.code.toByte() &&
            data[2] == 'F'.code.toByte() &&
            data[3] == 'F'.code.toByte()
        val webp = data[8] == 'W'.code.toByte() &&
            data[9] == 'E'.code.toByte() &&
            data[10] == 'B'.code.toByte() &&
            data[11] == 'P'.code.toByte()
        return riff && webp
    }

    private fun isPdfHeader(data: ByteArray): Boolean {
        if (data.size < 5) return false
        val limit = minOf(data.size - 5, 1024)
        for (i in 0..limit) {
            if (data[i] == '%'.code.toByte() &&
                data[i + 1] == 'P'.code.toByte() &&
                data[i + 2] == 'D'.code.toByte() &&
                data[i + 3] == 'F'.code.toByte() &&
                data[i + 4] == '-'.code.toByte()
            ) {
                return true
            }
        }
        return false
    }

    internal fun looksBinary(bytes: ByteArray): Boolean {
        val sampleLen = minOf(bytes.size, 2048)
        if (sampleLen == 0) return false
        var controlCount = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true // NUL byte is binary
            if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) {
                controlCount++
            }
        }
        return controlCount.toDouble() / sampleLen > 0.05
    }
}
