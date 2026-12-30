package com.example.data.provider

import com.example.core.logging.LogRedactor
import okio.BufferedSource
import org.json.JSONObject

sealed interface SseParseEvent {
    data class Delta(val text: String, val finishReason: String? = null) : SseParseEvent
    data class Done(val finishReason: String? = null) : SseParseEvent
    data class Error(val message: String, val httpCode: Int? = null) : SseParseEvent
}

/**
 * Streaming SSE & OpenAI-compatible JSON completion parser.
 * Reads UTF-8 lines directly from an Okio [BufferedSource] so partial TCP/chunk
 * boundaries are reassembled cleanly without splitting multibyte characters.
 */
object SseStreamParser {

    fun parseStream(
        source: BufferedSource,
        isCancelled: () -> Boolean = { false },
        onEvent: (SseParseEvent) -> Unit,
    ) {
        val eventDataLines = mutableListOf<String>()
        var lastFinishReason: String? = null

        fun flushEvent(): Boolean {
            if (eventDataLines.isEmpty()) return false
            val payload = eventDataLines.joinToString("\n").trim()
            eventDataLines.clear()
            if (payload.isEmpty()) return false
            if (payload == "[DONE]") {
                onEvent(SseParseEvent.Done(lastFinishReason))
                return true
            }
            val parsed = parseSseJsonPayload(payload)
            if (parsed != null) {
                when (parsed) {
                    is SseParseEvent.Delta -> {
                        if (parsed.finishReason != null) lastFinishReason = parsed.finishReason
                        onEvent(parsed)
                    }
                    is SseParseEvent.Done -> {
                        onEvent(parsed)
                        return true
                    }
                    is SseParseEvent.Error -> {
                        onEvent(parsed)
                        return true
                    }
                }
            }
            return false
        }

        while (!isCancelled()) {
            val line = source.readUtf8Line() ?: break
            val trimmedStart = line.trimStart()
            when {
                // Blank line terminates an SSE event block
                line.isEmpty() -> {
                    if (flushEvent()) return
                }
                // Keep-alive / SSE comment line
                trimmedStart.startsWith(":") -> {
                    // Ignore keep-alive comments cleanly
                }
                trimmedStart.startsWith("data:") -> {
                    val afterPrefix = trimmedStart.removePrefix("data:").let {
                        if (it.startsWith(" ")) it.drop(1) else it
                    }
                    if (afterPrefix.trim() == "[DONE]") {
                        // Flush any buffered lines first, then finish
                        eventDataLines.clear()
                        onEvent(SseParseEvent.Done(lastFinishReason))
                        return
                    }
                    eventDataLines.add(afterPrefix)
                    // Many OpenAI-compatible servers emit single-line JSON per data: line;
                    // if it's already valid complete JSON, emit immediately for low-latency streaming.
                    val candidate = eventDataLines.joinToString("\n").trim()
                    if (looksLikeCompleteJsonObject(candidate)) {
                        if (flushEvent()) return
                    }
                }
                // Ignore event:, id:, retry: fields cleanly
            }
        }

        // Flush trailing data if stream ended cleanly without final blank line
        if (!isCancelled() && eventDataLines.isNotEmpty()) {
            val done = flushEvent()
            if (done) return
        }
        if (!isCancelled()) {
            onEvent(SseParseEvent.Done(lastFinishReason))
        }
    }

    fun parseSseJsonPayload(jsonText: String): SseParseEvent? {
        return runCatching {
            val root = JSONObject(jsonText)
            val errNode = root.opt("error")
            if (errNode != null && errNode != JSONObject.NULL) {
                val msg = when (errNode) {
                    is JSONObject -> errNode.optString("message").ifBlank { "Provider stream error" }
                    is String -> errNode.ifBlank { "Provider stream error" }
                    else -> "Provider stream error"
                }
                return@runCatching SseParseEvent.Error(LogRedactor.redact(msg).take(160))
            }

            val choices = root.optJSONArray("choices") ?: return@runCatching null
            if (choices.length() == 0) return@runCatching null
            val first = choices.optJSONObject(0) ?: return@runCatching null
            val finishReason = first.optString("finish_reason").takeIf {
                it.isNotBlank() && it != "null"
            }

            val delta = first.optJSONObject("delta")
            val message = first.optJSONObject("message")
            val content = when {
                delta != null && !delta.isNull("content") -> delta.optString("content", "")
                message != null && !message.isNull("content") -> message.optString("content", "")
                !first.isNull("text") -> first.optString("text", "")
                else -> ""
            }

            if (content.isNotEmpty() || finishReason != null) {
                SseParseEvent.Delta(text = content, finishReason = finishReason)
            } else {
                null
            }
        }.getOrNull()
    }

    fun parseNonStreamingCompletion(jsonText: String): Pair<String, String?>? {
        if (jsonText.isBlank()) return null
        return runCatching {
            val root = JSONObject(jsonText)
            val choices = root.optJSONArray("choices") ?: return@runCatching null
            if (choices.length() == 0) return@runCatching null
            val first = choices.optJSONObject(0) ?: return@runCatching null
            val finishReason = first.optString("finish_reason").takeIf {
                it.isNotBlank() && it != "null"
            }
            val message = first.optJSONObject("message")
            val content = when {
                message != null && !message.isNull("content") -> message.optString("content", "")
                !first.isNull("text") -> first.optString("text", "")
                else -> ""
            }
            content to finishReason
        }.getOrNull()
    }

    private fun looksLikeCompleteJsonObject(s: String): Boolean {
        return s.startsWith("{") && s.endsWith("}")
    }
}
