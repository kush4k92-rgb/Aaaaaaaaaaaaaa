package com.example.data.provider

import com.example.domain.provider.NormalizedEndpoints
import java.net.URI
import java.util.Locale

sealed interface UrlNormalizationResult {
    data class Success(val endpoints: NormalizedEndpoints) : UrlNormalizationResult
    data class Failure(val reason: String) : UrlNormalizationResult
}

/**
 * Pure Kotlin URL normalizer supporting:
 * - Host-only base URLs (e.g. https://api.openai.com)
 * - Versioned base URLs (e.g. https://openrouter.ai/api/v1)
 * - Full chat endpoint URLs (e.g. https://host/v1/chat/completions)
 *
 * Enforces HTTPS by default and allows plain HTTP only for explicitly approved
 * local development addresses.
 */
object ProviderUrlNormalizer {

    fun normalize(rawUrl: String, allowLocalHttp: Boolean): UrlNormalizationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlNormalizationResult.Failure("Base URL is required.")
        }
        if (trimmed.any { it.isWhitespace() }) {
            return UrlNormalizationResult.Failure("Base URL cannot contain spaces.")
        }

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return UrlNormalizationResult.Failure("Base URL is malformed. Example: https://api.openai.com/v1")
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") {
            return UrlNormalizationResult.Failure("Use https:// (or http:// only for approved local dev addresses).")
        }

        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return UrlNormalizationResult.Failure("Do not embed credentials inside the Base URL.")
        }

        val host = uri.host?.lowercase(Locale.ROOT)
        if (host.isNullOrBlank()) {
            return UrlNormalizationResult.Failure("Base URL must include a valid host name.")
        }

        if (uri.port != -1 && (uri.port < 1 || uri.port > 65535)) {
            return UrlNormalizationResult.Failure("Base URL port must be between 1 and 65535.")
        }

        val isLocalHost = isLocalDevelopmentHost(host)
        if (scheme == "http") {
            if (!isLocalHost) {
                return UrlNormalizationResult.Failure("HTTPS is required for remote AI providers.")
            }
            if (!allowLocalHttp) {
                return UrlNormalizationResult.Failure("Enable 'Allow local HTTP' to use a local http:// development address.")
            }
        }

        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        val origin = "$scheme://$host$portPart"

        // Normalize path: collapse repeated slashes and trim trailing slashes
        var path = (uri.rawPath ?: "")
            .replace(Regex("/+"), "/")
            .trimEnd('/')

        // Collapse accidental duplicate /v1/v1 or /chat/completions/chat/completions
        path = path
            .replace(Regex("(?:/v1){2,}"), "/v1")
            .replace(Regex("(?:/chat/completions){2,}$"), "/chat/completions")

        val chatCompletionsPath: String
        val basePathForModels: String

        when {
            path.endsWith("/chat/completions", ignoreCase = true) -> {
                chatCompletionsPath = path
                basePathForModels = path.dropLast("/chat/completions".length).trimEnd('/')
            }
            path.endsWith("/models", ignoreCase = true) -> {
                basePathForModels = path.dropLast("/models".length).trimEnd('/')
                chatCompletionsPath = "$basePathForModels/chat/completions"
            }
            path.isEmpty() -> {
                basePathForModels = "/v1"
                chatCompletionsPath = "/v1/chat/completions"
            }
            else -> {
                basePathForModels = path
                chatCompletionsPath = "$path/chat/completions"
            }
        }

        val modelsPath = if (basePathForModels.isEmpty()) "/v1/models" else "$basePathForModels/models"
        val normalizedBase = if (basePathForModels.isEmpty()) origin else "$origin$basePathForModels"

        return UrlNormalizationResult.Success(
            NormalizedEndpoints(
                normalizedBaseUrl = normalizedBase,
                modelsUrl = "$origin$modelsPath",
                chatCompletionsUrl = "$origin$chatCompletionsPath",
                isLocalHttp = scheme == "http" && isLocalHost,
                scheme = scheme,
            ),
        )
    }

    fun isLocalDevelopmentHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase(Locale.ROOT).trim('[', ']')
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "10.0.2.2" || host == "10.0.3.2") {
            return true
        }
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it < 0 || it > 255 }) return false
        val a = octets[0]
        val b = octets[1]
        return when {
            a == 10 -> true
            a == 192 && b == 168 -> true
            a == 172 && b in 16..31 -> true
            else -> false
        }
    }

    fun isLocalHttpCandidate(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = uri.host ?: return false
        return scheme == "http" && isLocalDevelopmentHost(host)
    }
}
