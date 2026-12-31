package com.example.domain.files

import com.example.domain.model.formatFileSize
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Safely parses TXT, Markdown, CSV, and JSON files with explicit truncation,
 * row/byte coverage stats, and graceful malformed-input reporting.
 */
object StructuredDocumentParser {

    fun parseTextOrMarkdown(
        rawText: String,
        totalBytes: Long,
        isMarkdown: Boolean,
        maxChars: Int,
    ): TextExtractionResult {
        val normalized = rawText.replace("\r\n", "\n").replace("\r", "\n")
        if (normalized.isBlank()) {
            return TextExtractionResult(
                success = true,
                extractionMethod = ExtractionMethod.PLAIN_TEXT_READ,
                extractedText = "",
                totalBytes = totalBytes,
                bytesProcessed = totalBytes,
                warnings = listOf("The file is empty (0 readable characters)."),
            )
        }

        val truncated = normalized.length > maxChars
        val bounded = if (truncated) normalized.take(maxChars) else normalized
        val truncationNote = if (truncated) {
            "Truncated to ${bounded.length} of ${normalized.length} characters."
        } else {
            null
        }
        val warnings = if (truncated) listOf(truncationNote!!) else emptyList()

        return TextExtractionResult(
            success = true,
            extractionMethod = ExtractionMethod.PLAIN_TEXT_READ,
            extractedText = bounded,
            isOcrDerived = false,
            pagesProcessed = 1,
            totalPages = 1,
            bytesProcessed = minOf(totalBytes, bounded.toByteArray(Charsets.UTF_8).size.toLong()),
            totalBytes = totalBytes,
            isTruncated = truncated,
            truncationNote = truncationNote,
            warnings = warnings,
        )
    }

    fun parseCsv(
        rawText: String,
        totalBytes: Long,
        maxSampleRows: Int,
        maxChars: Int,
    ): TextExtractionResult {
        val normalized = rawText.replace("\r\n", "\n").replace("\r", "\n")
        if (normalized.isBlank()) {
            return TextExtractionResult(
                success = true,
                extractionMethod = ExtractionMethod.STRUCTURED_CSV_PARSE,
                extractedText = "",
                totalBytes = totalBytes,
                warnings = listOf("CSV file contains no rows."),
            )
        }

        val parsedRows = mutableListOf<List<String>>()
        val malformedRowNums = mutableListOf<Int>()
        var currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var rowIndex = 1
        var i = 0

        while (i < normalized.length) {
            val ch = normalized[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < normalized.length && normalized[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    currentRow.add(cell.toString().trim())
                    cell.clear()
                }
                ch == '\n' && !inQuotes -> {
                    currentRow.add(cell.toString().trim())
                    cell.clear()
                    if (currentRow.any { it.isNotEmpty() }) {
                        parsedRows.add(currentRow)
                    }
                    currentRow = mutableListOf()
                    rowIndex++
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (inQuotes) {
            malformedRowNums.add(rowIndex)
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString().trim())
            if (currentRow.any { it.isNotEmpty() }) {
                parsedRows.add(currentRow)
            }
        }

        if (parsedRows.isEmpty()) {
            return TextExtractionResult(
                success = true,
                extractionMethod = ExtractionMethod.STRUCTURED_CSV_PARSE,
                extractedText = "",
                totalBytes = totalBytes,
                warnings = listOf("CSV file contains no readable rows."),
            )
        }

        val header = parsedRows.first()
        val expectedCols = header.size
        parsedRows.forEachIndexed { idx, row ->
            if (idx > 0 && row.size != expectedCols && malformedRowNums.size < 10) {
                malformedRowNums.add(idx + 1)
            }
        }

        val totalRows = parsedRows.size
        val sampleLimit = maxSampleRows.coerceAtLeast(1)
        val out = StringBuilder()
        out.append("CSV Headers ($expectedCols columns): ").append(header.joinToString(" | ")).append("\n")

        var rowsIncluded = 0
        var truncatedByChars = false
        for ((idx, row) in parsedRows.withIndex()) {
            if (idx >= sampleLimit) break
            val line = "Row ${idx + 1}: ${row.joinToString(" | ")}"
            if (out.length + line.length + 1 > maxChars) {
                truncatedByChars = true
                break
            }
            out.append(line).append("\n")
            rowsIncluded++
        }

        val rowsTruncated = rowsIncluded < totalRows || truncatedByChars
        val coveragePct = ((rowsIncluded.toDouble() / totalRows.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        val coverageSummary = "Sampled $rowsIncluded of $totalRows rows ($coveragePct% row coverage, file size ${formatFileSize(totalBytes)})."

        val warnings = mutableListOf<String>()
        if (rowsTruncated) {
            warnings.add(coverageSummary)
        }
        if (malformedRowNums.isNotEmpty()) {
            val suffix = if (malformedRowNums.size >= 10) "+" else ""
            warnings.add("Irregular column count or unclosed quote near rows: ${malformedRowNums.joinToString(", ")}$suffix")
        }

        val finalBody = buildString {
            append(coverageSummary).append("\n\n")
            append(out.toString().trimEnd())
            if (rowsTruncated) {
                append("\n\n[SAMPLED/TRUNCATED: Only $rowsIncluded of $totalRows rows included]")
            }
        }

        return TextExtractionResult(
            success = true,
            extractionMethod = ExtractionMethod.STRUCTURED_CSV_PARSE,
            extractedText = finalBody,
            isOcrDerived = false,
            pagesProcessed = 1,
            totalPages = 1,
            bytesProcessed = minOf(totalBytes, finalBody.toByteArray(Charsets.UTF_8).size.toLong()),
            totalBytes = totalBytes,
            isTruncated = rowsTruncated,
            truncationNote = if (rowsTruncated) coverageSummary else null,
            warnings = warnings,
        )
    }

    fun parseJson(
        rawText: String,
        totalBytes: Long,
        maxChars: Int,
    ): TextExtractionResult {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return TextExtractionResult(
                success = true,
                extractionMethod = ExtractionMethod.STRUCTURED_JSON_PARSE,
                extractedText = "",
                totalBytes = totalBytes,
                warnings = listOf("JSON file is empty."),
            )
        }

        val parsed = runCatching { JSONTokener(trimmed).nextValue() }
        if (parsed.isFailure) {
            val errMsg = parsed.exceptionOrNull()?.message?.take(140) ?: "Malformed JSON syntax"
            val boundedRaw = trimmed.take(minOf(maxChars, 4_000))
            val truncated = trimmed.length > boundedRaw.length
            val body = buildString {
                append("[JSON PARSE WARNING: ").append(errMsg).append("]\n")
                append("Raw excerpt (").append(boundedRaw.length).append(" of ").append(trimmed.length).append(" chars):\n")
                append(boundedRaw)
            }
            return TextExtractionResult(
                success = true,
                extractionMethod = ExtractionMethod.STRUCTURED_JSON_PARSE,
                extractedText = body,
                isOcrDerived = false,
                pagesProcessed = 1,
                totalPages = 1,
                bytesProcessed = minOf(totalBytes, boundedRaw.toByteArray(Charsets.UTF_8).size.toLong()),
                totalBytes = totalBytes,
                isTruncated = truncated,
                truncationNote = if (truncated) "Malformed JSON excerpt truncated to ${boundedRaw.length} chars." else null,
                warnings = listOf("Malformed JSON: $errMsg"),
            )
        }

        val value = parsed.getOrNull()
        val (schemaLine, pretty) = when (value) {
            is JSONObject -> {
                val keys = value.keys().asSequence().toList().take(25)
                val info = "JSON Object (${value.length()} top-level keys: ${keys.joinToString(", ")})"
                info to value.toString(2)
            }
            is JSONArray -> {
                val info = "JSON Array (${value.length()} elements)"
                info to value.toString(2)
            }
            else -> "JSON Value" to value.toString()
        }

        val bodyBudget = (maxChars - schemaLine.length - 80).coerceAtLeast(512)
        val truncated = pretty.length > bodyBudget
        val boundedPretty = if (truncated) pretty.take(bodyBudget) else pretty
        val truncationNote = if (truncated) {
            "Truncated formatted JSON to ${boundedPretty.length} of ${pretty.length} chars."
        } else {
            null
        }

        val finalBody = buildString {
            append(schemaLine).append("\n\n")
            append(boundedPretty)
            if (truncated) {
                append("\n\n[TRUNCATED: ${boundedPretty.length} of ${pretty.length} formatted chars]")
            }
        }

        return TextExtractionResult(
            success = true,
            extractionMethod = ExtractionMethod.STRUCTURED_JSON_PARSE,
            extractedText = finalBody,
            isOcrDerived = false,
            pagesProcessed = 1,
            totalPages = 1,
            bytesProcessed = minOf(totalBytes, finalBody.toByteArray(Charsets.UTF_8).size.toLong()),
            totalBytes = totalBytes,
            isTruncated = truncated,
            truncationNote = truncationNote,
            warnings = listOfNotNull(truncationNote),
        )
    }
}
