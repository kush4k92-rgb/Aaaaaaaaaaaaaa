package com.example.data.provider

import com.example.domain.provider.ChatCompletionRequest
import com.example.domain.provider.ChatStreamEvent
import com.example.domain.provider.ModelDiscoveryResult
import com.example.domain.provider.ProviderConfig
import com.example.domain.provider.ProviderConnectionState
import com.example.domain.provider.ProviderDraft
import com.example.domain.provider.ProviderProtocol
import com.example.domain.provider.ProviderValidationResult
import kotlinx.coroutines.flow.Flow

/**
 * Reusable provider adapter contract decoupled from any single AI vendor.
 */
interface ProviderAdapter {
    val protocol: ProviderProtocol

    fun validateConfiguration(draft: ProviderDraft): ProviderValidationResult

    suspend fun testConnection(
        providerName: String,
        baseUrl: String,
        modelId: String,
        apiKey: String?,
        allowLocalHttp: Boolean,
        timeoutSeconds: Int,
    ): ProviderConnectionState

    suspend fun listModels(
        baseUrl: String,
        apiKey: String?,
        allowLocalHttp: Boolean,
        timeoutSeconds: Int,
    ): ModelDiscoveryResult

    fun streamChatCompletion(request: ChatCompletionRequest): Flow<ChatStreamEvent>
}

class ProviderAdapterRegistry(
    adapters: List<ProviderAdapter>,
) {
    private val map = adapters.associateBy { it.protocol }

    fun adapterFor(protocol: ProviderProtocol): ProviderAdapter =
        map[protocol] ?: error("No ProviderAdapter registered for protocol: $protocol")

    fun validate(draft: ProviderDraft): ProviderValidationResult =
        adapterFor(draft.protocol).validateConfiguration(draft)
}

/**
 * Shared form validation helper so rules stay testable without Android Context.
 */
object ProviderValidator {
    fun validateDraft(draft: ProviderDraft, requireApiKey: Boolean = false): ProviderValidationResult {
        val nameError = when {
            draft.displayName.trim().isEmpty() -> "Provider display name is required."
            draft.displayName.trim().length > 60 -> "Display name must be 60 characters or fewer."
            else -> null
        }

        val urlResult = ProviderUrlNormalizer.normalize(draft.baseUrl, draft.allowLocalHttp)
        val baseUrlError = (urlResult as? UrlNormalizationResult.Failure)?.reason
        val endpoints = (urlResult as? UrlNormalizationResult.Success)?.endpoints

        val apiKeyError = if (requireApiKey && !draft.hasAnyKeyForValidation) {
            "API key is required for this provider."
        } else {
            null
        }

        val modelError = when {
            draft.modelId.trim().isEmpty() -> "Model ID is required."
            draft.modelId.trim().any { it.isWhitespace() } -> "Model ID cannot contain spaces."
            else -> null
        }

        val timeoutText = draft.timeoutInput.trim()
        val timeoutValue = timeoutText.toIntOrNull()
        val timeoutError = when {
            timeoutText.isEmpty() -> null
            timeoutValue == null -> "Enter a whole number of seconds."
            timeoutValue < ProviderConfig.MIN_TIMEOUT_SECONDS ||
                timeoutValue > ProviderConfig.MAX_TIMEOUT_SECONDS ->
                "Timeout must be between ${ProviderConfig.MIN_TIMEOUT_SECONDS} and ${ProviderConfig.MAX_TIMEOUT_SECONDS} seconds."
            else -> null
        }

        val tempText = draft.temperatureInput.trim()
        val tempValue = tempText.toDoubleOrNull()
        val temperatureError = when {
            tempText.isEmpty() -> null
            tempValue == null -> "Enter a valid number (e.g. 0.7)."
            tempValue < 0.0 || tempValue > 2.0 -> "Temperature must be between 0.0 and 2.0."
            else -> null
        }

        val maxTokText = draft.maxTokensInput.trim()
        val maxTokValue = maxTokText.toIntOrNull()
        val maxTokensError = when {
            maxTokText.isEmpty() -> null
            maxTokValue == null -> "Enter a whole number of tokens."
            maxTokValue < 1 || maxTokValue > 1_000_000 -> "Max output tokens must be between 1 and 1,000,000."
            else -> null
        }

        val warning = if (endpoints?.isLocalHttp == true) {
            "Plain HTTP is enabled for this local development address. Traffic is unencrypted."
        } else {
            null
        }

        val valid = listOf(
            nameError, baseUrlError, apiKeyError, modelError,
            timeoutError, temperatureError, maxTokensError,
        ).all { it == null }

        return ProviderValidationResult(
            isValid = valid,
            nameError = nameError,
            baseUrlError = baseUrlError,
            apiKeyError = apiKeyError,
            modelError = modelError,
            timeoutError = timeoutError,
            temperatureError = temperatureError,
            maxTokensError = maxTokensError,
            endpoints = endpoints,
            warningMessage = warning,
        )
    }
}
