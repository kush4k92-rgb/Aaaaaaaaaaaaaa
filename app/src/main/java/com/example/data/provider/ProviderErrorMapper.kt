package com.example.data.provider

import com.example.core.logging.LogRedactor
import com.example.domain.provider.ProviderConnectionState
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

/**
 * Maps HTTP codes and transport exceptions to actionable, secret-free connection states.
 */
object ProviderErrorMapper {

    fun mapHttpStatus(statusCode: Int, safeHint: String? = null): ProviderConnectionState {
        val cleanedHint = safeHint
            ?.let { LogRedactor.redact(it).replace(Regex("\\s+"), " ").trim().take(120) }
            ?.takeIf { it.isNotEmpty() }
        val suffix = if (cleanedHint != null) " ($cleanedHint)" else ""

        return when (statusCode) {
            400 -> ProviderConnectionState.InvalidUrlOrModel(
                message = "Bad request (HTTP 400): Check model ID or request parameters$suffix.",
                httpCode = 400,
            )
            401 -> ProviderConnectionState.InvalidCredentials(
                message = "Authentication failed (HTTP 401): API key is invalid or expired$suffix.",
                httpCode = 401,
            )
            403 -> ProviderConnectionState.InvalidCredentials(
                message = "Access denied (HTTP 403): Key lacks permission for this endpoint or model$suffix.",
                httpCode = 403,
            )
            404 -> ProviderConnectionState.InvalidUrlOrModel(
                message = "Not found (HTTP 404): Verify the Base URL path and Model ID$suffix.",
                httpCode = 404,
            )
            408 -> ProviderConnectionState.Timeout(
                message = "Request timed out on provider server (HTTP 408). Retry or increase timeout.",
            )
            413 -> ProviderConnectionState.InvalidUrlOrModel(
                message = "Request too large (HTTP 413): Payload exceeded provider limit.",
                httpCode = 413,
            )
            422 -> ProviderConnectionState.InvalidUrlOrModel(
                message = "Validation error (HTTP 422): Provider rejected the request format or model$suffix.",
                httpCode = 422,
            )
            429 -> ProviderConnectionState.RateLimited(
                message = "Rate limit or quota exceeded (HTTP 429): Wait and retry, or check billing quota$suffix.",
                httpCode = 429,
            )
            in 500..599 -> ProviderConnectionState.ServerError(
                message = "Provider server error (HTTP $statusCode): Service is temporarily unavailable$suffix.",
                httpCode = statusCode,
            )
            else -> ProviderConnectionState.ServerError(
                message = "Unexpected HTTP $statusCode from provider$suffix.",
                httpCode = statusCode,
            )
        }
    }

    fun mapException(error: Throwable, timeoutSeconds: Int): ProviderConnectionState {
        return when (error) {
            is SocketTimeoutException -> ProviderConnectionState.Timeout(
                message = "Timed out after ${timeoutSeconds}s waiting for the provider to respond.",
            )
            is UnknownHostException -> ProviderConnectionState.Offline(
                message = "Unable to resolve host (DNS failure). Check the Base URL and internet connection.",
            )
            is SSLHandshakeException, is SSLException -> ProviderConnectionState.InvalidUrlOrModel(
                message = "TLS/SSL verification failed. Confirm the server has a valid HTTPS certificate.",
            )
            is ConnectException -> ProviderConnectionState.Offline(
                message = "Connection refused by host. Confirm the server is reachable and the port is correct.",
            )
            is IOException -> ProviderConnectionState.ServerError(
                message = "Network I/O error: ${LogRedactor.redact(error.message ?: "connection interrupted").take(100)}",
            )
            else -> ProviderConnectionState.ServerError(
                message = "Connection error: ${LogRedactor.redact(error.message ?: error::class.simpleName.orEmpty()).take(100)}",
            )
        }
    }
}
