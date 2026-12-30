package com.example.domain.voice

import java.util.Locale

enum class VoiceLanguageOption(
    val id: String,
    val displayName: String,
    val localeTag: String,
    val shortBadge: String,
    val isBestEffort: Boolean = false,
) {
    EN_IN(
        id = "en-IN",
        displayName = "English (India)",
        localeTag = "en-IN",
        shortBadge = "EN-IN",
    ),
    EN_US(
        id = "en-US",
        displayName = "English (US)",
        localeTag = "en-US",
        shortBadge = "EN-US",
    ),
    HI_IN(
        id = "hi-IN",
        displayName = "Hindi (भारत)",
        localeTag = "hi-IN",
        shortBadge = "HI-IN",
    ),
    HINGLISH(
        id = "hinglish",
        displayName = "Hinglish (Best Effort)",
        localeTag = "en-IN",
        shortBadge = "Hinglish",
        isBestEffort = true,
    );

    fun toLocale(): Locale = Locale.forLanguageTag(localeTag)

    companion object {
        fun fromId(raw: String?): VoiceLanguageOption =
            entries.firstOrNull { it.id == raw } ?: EN_IN
    }
}

enum class VoiceSessionState {
    IDLE,
    REQUESTING_PERMISSION,
    LISTENING,
    RECOGNIZING,
    REVIEWING_TRANSCRIPT,
    AI_PROCESSING,
    SPEAKING,
    PAUSED,
    PERMISSION_DENIED,
    UNAVAILABLE,
    ERROR,
}

data class VoiceSettings(
    val speakResponses: Boolean = true,
    val autoSendAfterRecognition: Boolean = true,
    val language: VoiceLanguageOption = VoiceLanguageOption.EN_IN,
    val selectedTtsVoiceName: String? = null,
    val speechRate: Float = DEFAULT_SPEECH_RATE,
    val pitch: Float = DEFAULT_PITCH,
    val continuousModeEnabled: Boolean = false,
) {
    companion object {
        const val DEFAULT_SPEECH_RATE = 1.0f
        const val MIN_SPEECH_RATE = 0.5f
        const val MAX_SPEECH_RATE = 2.0f
        const val DEFAULT_PITCH = 1.0f
        const val MIN_PITCH = 0.6f
        const val MAX_PITCH = 1.6f
    }
}

data class TtsVoiceDescriptor(
    val name: String,
    val localeTag: String,
    val displayLabel: String,
    val requiresNetwork: Boolean,
)

enum class VoiceRecognitionErrorCode {
    AUDIO_RECORDING,
    CLIENT_CANCELLED,
    INSUFFICIENT_PERMISSION,
    NO_SPEECH_TIMEOUT,
    NO_MATCH,
    NETWORK_UNAVAILABLE,
    NETWORK_TIMEOUT,
    RECOGNIZER_BUSY,
    SERVER_ERROR,
    LANGUAGE_UNAVAILABLE,
    TOO_MANY_REQUESTS,
    SERVICE_UNAVAILABLE,
    UNKNOWN,
}

data class VoiceRecognitionFailure(
    val code: VoiceRecognitionErrorCode,
    val rawAndroidErrorCode: Int,
    val title: String,
    val message: String,
    val shouldBackoffInContinuous: Boolean,
    val isLanguageIssue: Boolean = false,
    val isPermissionIssue: Boolean = false,
    val isTransientNoSpeech: Boolean = false,
)

enum class TtsSupportStatus {
    READY,
    CHECKING,
    MISSING_VOICE_DATA,
    LANGUAGE_UNSUPPORTED,
    UNAVAILABLE,
}

data class TtsStatusSnapshot(
    val supportStatus: TtsSupportStatus = TtsSupportStatus.CHECKING,
    val isSpeaking: Boolean = false,
    val availableVoices: List<TtsVoiceDescriptor> = emptyList(),
    val activeVoiceName: String? = null,
    val fallbackNotice: String? = null,
    val missingDataLocaleTag: String? = null,
    val activeUtteranceIndex: Int = 0,
    val totalUtterances: Int = 0,
)

sealed interface VoiceAiTurnOutcome {
    data class Completed(val conversationId: String, val responseText: String) : VoiceAiTurnOutcome
    data class Failed(val errorMessage: String, val canRetry: Boolean = true) : VoiceAiTurnOutcome
    data object Cancelled : VoiceAiTurnOutcome
    data object MissingProvider : VoiceAiTurnOutcome
}

data class VoiceUiState(
    val sessionState: VoiceSessionState = VoiceSessionState.IDLE,
    val partialTranscript: String = "",
    val editableTranscript: String = "",
    val rmsDb: Float = 0f,
    val statusHeadline: String = "",
    val statusDetail: String? = null,
    val lastAssistantPreview: String = "",
    val lastFailedMessageId: String? = null,
    val hasSpokenCodeBlock: Boolean = false,
    val continuousSessionActive: Boolean = false,
    val continuousTurnCount: Int = 0,
    val continuousPauseReason: String? = null,
    val audioFocusHeld: Boolean = false,
    val activeAudioRouteLabel: String? = null,
    val showConfigureProviderAction: Boolean = false,
    val canRetrySpeech: Boolean = false,
    val canRetryAi: Boolean = false,
    val canTypeInstead: Boolean = true,
)
