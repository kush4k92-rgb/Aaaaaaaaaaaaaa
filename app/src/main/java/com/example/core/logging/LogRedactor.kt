package com.example.core.logging

/**
 * Redacts API keys, authorization tokens, passwords, and OTP-like values
 * before any log entry is persisted or exported.
 */
object LogRedactor {
    private val patterns = listOf(
        // Bearer / Basic tokens
        Regex("""(?i)(authorization\s*[:=]\s*bearer\s+)[A-Za-z0-9._\-+/=]+""") to "$1[REDACTED]",
        Regex("""(?i)(bearer\s+)[A-Za-z0-9._\-+/=]{8,}""") to "$1[REDACTED]",
        // Common API key prefixes (OpenAI, Anthropic, Google, generic sk-/pk-)
        Regex("""\b(sk|pk|rk)-[A-Za-z0-9_\-]{12,}\b""") to "$1-[REDACTED]",
        Regex("""\bAIza[0-9A-Za-z_\-]{20,}\b""") to "[REDACTED_API_KEY]",
        // Key-value secrets in headers/query/json
        Regex("""(?i)((?:api[_-]?key|password|passwd|secret|access[_-]?token|refresh[_-]?token|otp|pin)\s*["']?\s*[:=]\s*["']?)[^\s"',;}]+""") to "$1[REDACTED]",
        // Base64 image payloads and file data URLs (never persist or export image blobs in logs)
        Regex("""data:image/[a-zA-Z0-9.+-]+;base64,[A-Za-z0-9+/=]{16,}""") to "[REDACTED_IMAGE_BASE64]",
        Regex("""(?i)("url"\s*:\s*"data:[^"]+")""") to "\"url\":\"[REDACTED_DATA_URI]\"",
    )

    fun redact(raw: String): String {
        var result = raw
        for ((regex, replacement) in patterns) {
            result = regex.replace(result, replacement)
        }
        return result
    }
}
