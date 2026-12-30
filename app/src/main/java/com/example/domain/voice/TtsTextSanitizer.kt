package com.example.domain.voice

import android.net.Uri

data class SanitizedSpeechOutput(
    val spokenText: String,
    val chunks: List<String>,
    val hadCodeBlocks: Boolean,
    val extractedCodeText: String?,
)

/**
 * Prepares assistant Markdown replies for natural, safe Android TextToSpeech playback:
 * - Never reads raw Markdown syntax, JSON payloads, or full URLs character by character.
 * - Replaces fenced code blocks with a brief summary and exposes extracted code for explicit "Read code".
 * - Splits long responses into bounded, strictly ordered chunks along sentence boundaries.
 */
object TtsTextSanitizer {

    const val DEFAULT_MAX_CHUNK_CHARS = 280

    private val fencedCodeRegex = Regex("""```([a-zA-Z0-9_+-]*)\n?([\s\S]*?)```""")
    private val markdownLinkRegex = Regex("""\[([^\]]+)]\((https?://[^)\s]+)\)""")
    private val bareUrlRegex = Regex("""https?://[^\s<>()]+""")
    private val inlineCodeRegex = Regex("""`([^`\n]+)`""")
    private val headingPrefixRegex = Regex("""(?m)^#{1,6}\s+""")
    private val bulletPrefixRegex = Regex("""(?m)^\s*[-*•]\s+""")
    private val numberedPrefixRegex = Regex("""(?m)^\s*(\d+)\.\s+""")
    private val blockquotePrefixRegex = Regex("""(?m)^>\s*""")
    private val boldItalicRegex = Regex("""(\*\*|__|\*|_|~~)""")
    private val jsonBlockRegex = Regex("""(?s)(\{[^{}]{40,}\}|\[[^\[\]]{40,}\])""")

    fun prepareForSpeech(
        rawMarkdown: String,
        maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS,
    ): SanitizedSpeechOutput {
        if (rawMarkdown.isBlank()) {
            return SanitizedSpeechOutput("", emptyList(), hadCodeBlocks = false, extractedCodeText = null)
        }

        val extractedCodes = mutableListOf<String>()
        var text = fencedCodeRegex.replace(rawMarkdown) { match ->
            val lang = match.groupValues[1].trim()
            val code = match.groupValues[2].trim()
            if (code.isNotEmpty()) {
                extractedCodes.add(code)
            }
            if (lang.isNotEmpty()) {
                "\nCode snippet in $lang shown on screen.\n"
            } else {
                "\nCode snippet shown on screen.\n"
            }
        }

        // Summarize long raw JSON payloads rather than reading braces/quotes aloud
        text = jsonBlockRegex.replace(text) {
            " JSON data block shown on screen. "
        }

        // Simplify Markdown links [label](https://example.com/a/b) -> label
        text = markdownLinkRegex.replace(text) { match ->
            val label = match.groupValues[1].trim()
            if (label.isNotEmpty() && !label.startsWith("http")) label else simplifyUrlForSpeech(match.groupValues[2])
        }

        // Replace bare URLs with short host reference
        text = bareUrlRegex.replace(text) { match ->
            simplifyUrlForSpeech(match.value)
        }

        // Strip formatting syntax
        text = headingPrefixRegex.replace(text, "")
        text = blockquotePrefixRegex.replace(text, "")
        text = bulletPrefixRegex.replace(text, "")
        text = numberedPrefixRegex.replace(text) { "${it.groupValues[1]}. " }
        text = inlineCodeRegex.replace(text) { match -> match.groupValues[1] }
        text = boldItalicRegex.replace(text, "")

        val normalized = text
            .replace(Regex("""[ \t]+"""), " ")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()

        val chunks = splitIntoBoundedChunks(normalized, maxChunkChars.coerceAtLeast(60))
        val joinedCode = extractedCodes.takeIf { it.isNotEmpty() }?.joinToString("\n\n")

        return SanitizedSpeechOutput(
            spokenText = normalized,
            chunks = chunks,
            hadCodeBlocks = extractedCodes.isNotEmpty(),
            extractedCodeText = joinedCode,
        )
    }

    fun splitIntoBoundedChunks(text: String, maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= maxChunkChars) return listOf(cleaned)

        val paragraphs = cleaned.split(Regex("""\n+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val sentences = mutableListOf<String>()
        val sentenceSplit = Regex("""(?<=[.!?।])\s+""")
        for (para in paragraphs) {
            val parts = para.split(sentenceSplit).map { it.trim() }.filter { it.isNotEmpty() }
            sentences.addAll(parts)
        }

        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        fun flushCurrent() {
            val s = current.toString().trim()
            if (s.isNotEmpty()) chunks.add(s)
            current.clear()
        }

        for (sentence in sentences) {
            if (sentence.length > maxChunkChars) {
                flushCurrent()
                var remaining = sentence
                while (remaining.length > maxChunkChars) {
                    val slice = remaining.substring(0, maxChunkChars)
                    val breakAt = slice.lastIndexOf(' ').takeIf { it >= maxChunkChars / 2 } ?: maxChunkChars
                    chunks.add(remaining.substring(0, breakAt).trim())
                    remaining = remaining.substring(breakAt).trimStart()
                }
                if (remaining.isNotEmpty()) {
                    current.append(remaining)
                }
            } else {
                val candidateLen = if (current.isEmpty()) sentence.length else current.length + 1 + sentence.length
                if (candidateLen > maxChunkChars) {
                    flushCurrent()
                    current.append(sentence)
                } else {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(sentence)
                }
            }
        }
        flushCurrent()
        return chunks
    }

    private fun simplifyUrlForSpeech(rawUrl: String): String {
        val host = runCatching { Uri.parse(rawUrl).host }.getOrNull()
            ?.removePrefix("www.")
            ?.takeIf { it.isNotBlank() }
        return if (host != null) "link to $host" else "web link"
    }
}
