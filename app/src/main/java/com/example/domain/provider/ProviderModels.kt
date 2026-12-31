package com.example.domain.provider

enum class ProviderProtocol(val label: String) {
    OPENAI_COMPATIBLE("OpenAI Compatible"),
}

enum class ProviderSetupMode {
    DIRECT,
    CUSTOM,
}

enum class SavedTestStatus {
    UNTESTED,
    CONNECTED,
    FAILED,
}

data class ProviderPreset(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val defaultModel: String,
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPATIBLE,
    val apiKeyRequired: Boolean = true,
) {
    companion object {
        val ALL: List<ProviderPreset> = listOf(
            ProviderPreset(
                id = "gemini",
                displayName = "Gemini",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                defaultModel = "gemini-2.5-flash",
            ),
            ProviderPreset(
                id = "openai",
                displayName = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "gpt-4o-mini",
            ),
            ProviderPreset(
                id = "openrouter",
                displayName = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                defaultModel = "openai/gpt-4o-mini",
            ),
            ProviderPreset(
                id = "groq",
                displayName = "Groq",
                baseUrl = "https://api.groq.com/openai/v1",
                defaultModel = "llama-3.3-70b-versatile",
            ),
            ProviderPreset(
                id = "deepseek",
                displayName = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                defaultModel = "deepseek-chat",
            ),
            ProviderPreset(
                id = "together",
                displayName = "Together AI",
                baseUrl = "https://api.together.xyz/v1",
                defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
            ),
        )

        fun byId(id: String): ProviderPreset = ALL.firstOrNull { it.id == id } ?: ALL.first()
    }
}

/**
 * Non-secret provider configuration persisted in DataStore.
 * API keys are NEVER stored in this model or serialized with it.
 */
data class ProviderConfig(
    val id: String,
    val displayName: String,
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPATIBLE,
    val setupMode: ProviderSetupMode = ProviderSetupMode.DIRECT,
    val presetId: String? = null,
    val baseUrl: String,
    val modelId: String,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
    val allowLocalHttp: Boolean = false,
    val supportsVisionInput: Boolean? = null,
    val hasApiKey: Boolean = false,
    val lastTestStatus: SavedTestStatus = SavedTestStatus.UNTESTED,
    val lastTestMessage: String? = null,
    val lastTestedAt: Long? = null,
    val lastTestedModel: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 30
        const val MIN_TIMEOUT_SECONDS = 5
        const val MAX_TIMEOUT_SECONDS = 120
    }
}

/**
 * Clean Phase 3 handoff boundary: provides non-secret config plus a lazy
 * credential loader so API keys are never cached inside Compose/UI state.
 */
data class ActiveProviderHandle(
    val config: ProviderConfig,
    val loadApiKey: suspend () -> String?,
)

sealed interface ProviderConnectionState {
    data object Idle : ProviderConnectionState
    data class Testing(val stage: String = "Connecting…") : ProviderConnectionState
    data class Connected(
        val providerName: String,
        val modelId: String,
        val testedAtMillis: Long,
        val detail: String,
    ) : ProviderConnectionState
    data class InvalidCredentials(val message: String, val httpCode: Int? = null) : ProviderConnectionState
    data class InvalidUrlOrModel(val message: String, val httpCode: Int? = null) : ProviderConnectionState
    data class Offline(val message: String) : ProviderConnectionState
    data class Timeout(val message: String) : ProviderConnectionState
    data class RateLimited(val message: String, val httpCode: Int? = 429) : ProviderConnectionState
    data class ServerError(val message: String, val httpCode: Int? = null) : ProviderConnectionState
}

data class NormalizedEndpoints(
    val normalizedBaseUrl: String,
    val modelsUrl: String,
    val chatCompletionsUrl: String,
    val isLocalHttp: Boolean,
    val scheme: String,
)

data class ProviderValidationResult(
    val isValid: Boolean,
    val nameError: String? = null,
    val baseUrlError: String? = null,
    val apiKeyError: String? = null,
    val modelError: String? = null,
    val timeoutError: String? = null,
    val temperatureError: String? = null,
    val maxTokensError: String? = null,
    val endpoints: NormalizedEndpoints? = null,
    val warningMessage: String? = null,
)

data class ModelDiscoveryResult(
    val supported: Boolean,
    val models: List<String> = emptyList(),
    val message: String = "",
    val errorState: ProviderConnectionState? = null,
)

data class ProviderDraft(
    val editingId: String? = null,
    val setupMode: ProviderSetupMode = ProviderSetupMode.DIRECT,
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPATIBLE,
    val presetId: String = ProviderPreset.ALL.first().id,
    val displayName: String = ProviderPreset.ALL.first().displayName,
    val baseUrl: String = ProviderPreset.ALL.first().baseUrl,
    val modelId: String = ProviderPreset.ALL.first().defaultModel,
    val apiKeyInput: String = "",
    val hasExistingKey: Boolean = false,
    val keyModified: Boolean = false,
    val clearStoredKey: Boolean = false,
    val showApiKey: Boolean = false,
    val allowLocalHttp: Boolean = false,
    val supportsVisionInput: Boolean? = null,
    val timeoutInput: String = ProviderConfig.DEFAULT_TIMEOUT_SECONDS.toString(),
    val temperatureInput: String = "",
    val maxTokensInput: String = "",
    val advancedExpanded: Boolean = false,
) {
    val isEditing: Boolean get() = editingId != null

    val hasAnyKeyForValidation: Boolean
        get() = if (keyModified) apiKeyInput.isNotBlank() else (hasExistingKey && !clearStoredKey)
}

enum class ChatPromptRole(val wireValue: String) {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant"),
}

data class PromptImagePart(
    val dataUri: String,
    val detail: String = "auto",
)

data class ChatPromptMessage(
    val role: ChatPromptRole,
    val content: String,
    val images: List<PromptImagePart> = emptyList(),
)

data class ChatCompletionRequest(
    val baseUrl: String,
    val modelId: String,
    val apiKey: String?,
    val allowLocalHttp: Boolean,
    val timeoutSeconds: Int,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
    val messages: List<ChatPromptMessage>,
    val preferStreaming: Boolean = true,
)

sealed interface ChatStreamEvent {
    data object Started : ChatStreamEvent
    data class Delta(val text: String) : ChatStreamEvent
    data class Completed(
        val fullText: String,
        val finishReason: String? = null,
        val usedStreaming: Boolean = true,
    ) : ChatStreamEvent
    data class Failed(
        val connectionState: ProviderConnectionState,
        val isContextLengthExceeded: Boolean = false,
    ) : ChatStreamEvent
}

