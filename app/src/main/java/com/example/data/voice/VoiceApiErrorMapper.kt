package com.example.data.voice

import com.example.core.logging.LogRedactor
import com.example.domain.voice.VoicePipelineError
import com.example.domain.voice.VoiceStage
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import org.json.JSONObject

/**
 * Secret-free HTTP and transport error mapper tailored for STT/TTS API stages.
 * Never logs or exposes API keys, Base64 audio, raw recordings, or full error bodies.
 */
object VoiceApiErrorMapper {

    fun extractSafeProviderHint(rawBody: String?): String? {
        if (rawBody.isNullOrBlank()) return null
        val fromJson = runCatching {
            val root = JSONObject(rawBody)
            when {
                root.has("error") -> {
                    val err = root.opt("error")
                    when (err) {
                        is JSONObject -> err.optString("message").ifBlank { err.optString("status") }
                        is String -> err
                        else -> ""
                    }
                }
                root.has("detail") -> {
                    val detail = root.opt("detail")
                    when (detail) {
                        is JSONObject -> detail.optString("message").ifBlank { detail.optString("status") }
                        is String -> detail
                        else -> ""
                    }
                }
                root.has("message") -> root.optString("message")
                else -> ""
            }
        }.getOrNull()

        val candidate = fromJson?.takeIf { it.isNotBlank() } ?: rawBody.take(180)
        return LogRedactor.redact(candidate)
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(140)
            .takeIf { it.isNotEmpty() }
    }

    fun mapHttpStatus(
        stage: VoiceStage,
        statusCode: Int,
        safeHint: String? = null,
        isUnsupportedRouteHint: Boolean = false,
    ): VoicePipelineError {
        val hintText = safeHint
            ?.let { LogRedactor.redact(it).replace(Regex("\\s+"), " ").trim().take(120) }
            ?.takeIf { it.isNotEmpty() }
        val suffix = if (hintText != null) " ($hintText)" else ""
        val stageLabel = stage.label

        return when (statusCode) {
            400 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_400",
                title = "$stageLabel rejected request",
                message = "Bad request (HTTP 400). Check the model ID, voice ID, audio format, or parameters$suffix.",
                httpCode = 400,
                isRetryable = false,
                canEditVoiceSettings = true,
                isUnsupportedCapability = isUnsupportedRouteHint,
            )
            401 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_401",
                title = "$stageLabel authentication failed",
                message = "HTTP 401: The API key for $stageLabel is invalid, missing, or expired$suffix.",
                httpCode = 401,
                isRetryable = false,
                canEditVoiceSettings = true,
            )
            403 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_403",
                title = "$stageLabel access denied",
                message = "HTTP 403: Your API key does not have permission for this model or voice endpoint$suffix.",
                httpCode = 403,
                isRetryable = false,
                canEditVoiceSettings = true,
            )
            404 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_404",
                title = "$stageLabel endpoint or model not found",
                message = "HTTP 404: Verify the Base URL, model ID, or voice ID for $stageLabel$suffix.",
                httpCode = 404,
                isRetryable = false,
                canEditVoiceSettings = true,
                isUnsupportedCapability = true,
            )
            405 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_405",
                title = "$stageLabel method unsupported",
                message = "HTTP 405: This provider endpoint does not support this audio request method$suffix.",
                httpCode = 405,
                isRetryable = false,
                canEditVoiceSettings = true,
                isUnsupportedCapability = true,
            )
            408 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_408",
                title = "$stageLabel timed out",
                message = "HTTP 408: The provider timed out while processing audio$suffix.",
                httpCode = 408,
                isRetryable = true,
                canEditVoiceSettings = true,
            )
            413 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_413",
                title = "Audio payload too large",
                message = "HTTP 413: Recording or text exceeded the provider size limit$suffix.",
                httpCode = 413,
                isRetryable = false,
                canEditVoiceSettings = true,
            )
            422 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_422",
                title = "$stageLabel validation failed",
                message = "HTTP 422: Provider rejected audio format, model ID, or voice settings$suffix.",
                httpCode = 422,
                isRetryable = false,
                canEditVoiceSettings = true,
                isUnsupportedCapability = isUnsupportedRouteHint,
            )
            429 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_429",
                title = "$stageLabel rate limited",
                message = "HTTP 429: Quota or rate limit exceeded. Wait briefly or check provider billing$suffix.",
                httpCode = 429,
                isRetryable = true,
                canEditVoiceSettings = true,
            )
            in 500..599 -> VoicePipelineError(
                stage = stage,
                code = "HTTP_$statusCode",
                title = "$stageLabel server error",
                message = "HTTP $statusCode: The audio provider is temporarily unavailable$suffix.",
                httpCode = statusCode,
                isRetryable = true,
            )
            else -> VoicePipelineError(
                stage = stage,
                code = "HTTP_$statusCode",
                title = "$stageLabel failed (HTTP $statusCode)",
                message = "Unexpected HTTP $statusCode from $stageLabel$suffix.",
                httpCode = statusCode,
                isRetryable = statusCode >= 500,
                canEditVoiceSettings = true,
            )
        }
    }

    fun mapException(stage: VoiceStage, error: Throwable, timeoutSeconds: Int): VoicePipelineError {
        return when (error) {
            is SocketTimeoutException -> VoicePipelineError(
                stage = stage,
                code = "TIMEOUT",
                title = "${stage.label} timed out",
                message = "Timed out after ${timeoutSeconds}s waiting for the audio provider.",
                isRetryable = true,
                canEditVoiceSettings = true,
            )
            is UnknownHostException -> VoicePipelineError(
                stage = stage,
                code = "OFFLINE_DNS",
                title = "No internet or invalid host",
                message = "Could not reach the ${stage.label} host. Check your connection and Base URL.",
                isRetryable = true,
                canEditVoiceSettings = true,
            )
            is SSLHandshakeException, is SSLException -> VoicePipelineError(
                stage = stage,
                code = "TLS_ERROR",
                title = "Secure TLS connection failed",
                message = "Could not verify HTTPS certificate for ${stage.label}.",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
            is ConnectException -> VoicePipelineError(
                stage = stage,
                code = "CONNECTION_REFUSED",
                title = "Connection refused",
                message = "Could not connect to ${stage.label}. Check that the server is reachable.",
                isRetryable = true,
                canEditVoiceSettings = true,
            )
            is IOException -> VoicePipelineError(
                stage = stage,
                code = "IO_ERROR",
                title = "Network connection interrupted",
                message = "Audio request interrupted: ${LogRedactor.redact(error.message ?: "I/O failure").take(90)}",
                isRetryable = true,
            )
            else -> VoicePipelineError(
                stage = stage,
                code = "UNEXPECTED",
                title = "${stage.label} error",
                message = LogRedactor.redact(error.message ?: error::class.simpleName.orEmpty()).take(120),
                isRetryable = true,
                canEditVoiceSettings = true,
            )
        }
    }

    fun normalizeVoiceBaseUrl(
        rawUrl: String,
        allowLocalHttp: Boolean,
        stage: VoiceStage,
    ): Pair<String?, VoicePipelineError?> {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return null to VoicePipelineError(
                stage = stage,
                code = "MISSING_URL",
                title = "${stage.label} Base URL missing",
                message = "Enter a valid HTTPS Base URL in Settings → Voice & Audio.",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        val isHttps = trimmed.startsWith("https://", ignoreCase = true)
        val isHttp = trimmed.startsWith("http://", ignoreCase = true)
        if (!isHttps && !isHttp) {
            return null to VoicePipelineError(
                stage = stage,
                code = "INVALID_SCHEME",
                title = "Invalid Base URL",
                message = "Use https:// (or http:// only for approved local development hosts).",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        if (isHttp && !allowLocalHttp) {
            return null to VoicePipelineError(
                stage = stage,
                code = "INSECURE_HTTP",
                title = "HTTPS required",
                message = "Remote audio providers require HTTPS to protect recordings and API keys.",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        return trimmed.replace(Regex("/+$"), "") to null
    }

    fun missingApiKeyError(stage: VoiceStage, usingChatCreds: Boolean): VoicePipelineError =
        VoicePipelineError(
            stage = stage,
            code = "MISSING_API_KEY",
            title = "${stage.label} API key missing",
            message = if (usingChatCreds) {
                "\"Use Chat Provider Credentials\" is enabled, but no active chat API key is configured. Add a key in AI Providers or set a dedicated key in Voice & Audio."
            } else {
                "Add an encrypted API key for ${stage.label} in Settings → Voice & Audio."
            },
            isRetryable = false,
            canEditVoiceSettings = true,
            canEditChatProviders = usingChatCreds,
        )
}
