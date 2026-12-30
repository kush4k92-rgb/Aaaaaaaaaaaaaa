package com.example.domain.voice

import java.util.Locale

enum class VoiceProviderType(
    val id: String,
    val displayName: String,
    val defaultSttBaseUrl: String,
    val defaultTtsBaseUrl: String,
    val suggestedSttModel: String,
    val suggestedTtsModel: String,
    val suggestedVoiceId: String,
    val supportsListVoices: Boolean,
    val supportsSpeed: Boolean,
    val supportsPitch: Boolean,
    val supportsAudioCapabilityByDefault: Boolean,
    val capabilitySummary: String,
) {
    GEMINI(
        id = "gemini",
        displayName = "Gemini API",
        defaultSttBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultTtsBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        suggestedSttModel = "gemini-2.5-flash",
        suggestedTtsModel = "gemini-2.5-flash-preview-tts",
        suggestedVoiceId = "Kore",
        supportsListVoices = false,
        supportsSpeed = false,
        supportsPitch = false,
        supportsAudioCapabilityByDefault = true,
        capabilitySummary = "Uses x-goog-api-key with native generateContent audio input (STT) and AUDIO responseModalities inline PCM output (TTS).",
    ),
    OPENAI_COMPATIBLE(
        id = "openai_compatible",
        displayName = "OpenAI-Compatible",
        defaultSttBaseUrl = "https://api.openai.com/v1",
        defaultTtsBaseUrl = "https://api.openai.com/v1",
        suggestedSttModel = "gpt-4o-mini-transcribe",
        suggestedTtsModel = "gpt-4o-mini-tts",
        suggestedVoiceId = "alloy",
        supportsListVoices = false,
        supportsSpeed = true,
        supportsPitch = false,
        supportsAudioCapabilityByDefault = true,
        capabilitySummary = "Uses Authorization Bearer with /audio/transcriptions (multipart) and /audio/speech (binary audio).",
    ),
    ELEVENLABS(
        id = "elevenlabs",
        displayName = "ElevenLabs",
        defaultSttBaseUrl = "https://api.elevenlabs.io",
        defaultTtsBaseUrl = "https://api.elevenlabs.io",
        suggestedSttModel = "scribe_v1",
        suggestedTtsModel = "eleven_multilingual_v2",
        suggestedVoiceId = "",
        supportsListVoices = true,
        supportsSpeed = true,
        supportsPitch = false,
        supportsAudioCapabilityByDefault = true,
        capabilitySummary = "Uses xi-api-key header with /v1/speech-to-text, /v1/voices, and /v1/text-to-speech/{voiceId}.",
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultSttBaseUrl = "https://openrouter.ai/api/v1",
        defaultTtsBaseUrl = "https://openrouter.ai/api/v1",
        suggestedSttModel = "openai/gpt-4o-audio-preview",
        suggestedTtsModel = "",
        suggestedVoiceId = "",
        supportsListVoices = false,
        supportsSpeed = false,
        supportsPitch = false,
        supportsAudioCapabilityByDefault = false,
        capabilitySummary = "OpenRouter does not universally expose OpenAI audio transcription or speech endpoints. Use Gemini, OpenAI, or ElevenLabs for reliable audio unless your route explicitly supports it.",
    );

    companion object {
        fun fromId(raw: String?): VoiceProviderType =
            entries.firstOrNull { it.id == raw } ?: GEMINI
    }
}

enum class VoiceLanguageOption(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val isoCode: String?,
    val sttPromptHint: String,
    val isBestEffort: Boolean = false,
) {
    AUTO(
        id = "auto",
        displayName = "Auto / Detect",
        shortBadge = "AUTO",
        isoCode = null,
        sttPromptHint = "Detect the spoken language automatically (may include English, Hindi, or mixed Hinglish).",
    ),
    ENGLISH(
        id = "en",
        displayName = "English",
        shortBadge = "EN",
        isoCode = "en",
        sttPromptHint = "The audio is primarily in English.",
    ),
    HINDI(
        id = "hi",
        displayName = "Hindi (हिन्दी)",
        shortBadge = "HI",
        isoCode = "hi",
        sttPromptHint = "The audio is primarily in Hindi. Transcribe faithfully in Devanagari script.",
    ),
    HINGLISH(
        id = "hinglish",
        displayName = "Hinglish (Mixed)",
        shortBadge = "Hinglish",
        isoCode = null,
        sttPromptHint = "The audio contains code-switched Hindi and English (Hinglish). Transcribe naturally preserving English words.",
        isBestEffort = true,
    );

    companion object {
        fun fromId(raw: String?): VoiceLanguageOption = when (raw) {
            "en-IN", "en-US", "en" -> ENGLISH
            "hi-IN", "hi" -> HINDI
            "hinglish" -> HINGLISH
            "auto" -> AUTO
            else -> AUTO
        }
    }
}

enum class VoiceAudioFormat(
    val id: String,
    val displayName: String,
    val extension: String,
    val mimeType: String,
    val isRawPcm: Boolean = false,
) {
    MP3("mp3", "MP3", "mp3", "audio/mpeg"),
    WAV("wav", "WAV", "wav", "audio/wav"),
    PCM("pcm", "PCM (24 kHz)", "pcm", "audio/pcm;rate=24000", isRawPcm = true),
    OPUS("opus", "Opus", "opus", "audio/opus"),
    OGG("ogg", "OGG", "ogg", "audio/ogg"),
    M4A("m4a", "M4A / AAC", "m4a", "audio/mp4"),
    WEBM("webm", "WebM", "webm", "audio/webm");

    companion object {
        fun fromId(raw: String?): VoiceAudioFormat =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: MP3

        fun supportedForTts(provider: VoiceProviderType): List<VoiceAudioFormat> = when (provider) {
            VoiceProviderType.GEMINI -> listOf(PCM, WAV)
            VoiceProviderType.OPENAI_COMPATIBLE -> listOf(MP3, WAV, OPUS, PCM)
            VoiceProviderType.ELEVENLABS -> listOf(MP3, PCM, OPUS)
            VoiceProviderType.OPENROUTER -> listOf(MP3, WAV, PCM)
        }
    }
}

/**
 * Explicit end-to-end API voice pipeline state machine (Section F).
 */
enum class VoicePipelineState {
    IDLE,
    REQUESTING_MIC_PERMISSION,
    RECORDING,
    UPLOADING_AUDIO,
    TRANSCRIBING,
    TRANSCRIPT_READY,
    AI_PROCESSING,
    SYNTHESIZING_SPEECH,
    BUFFERING_AUDIO,
    PLAYING_API_AUDIO,
    PAUSED,
    STOPPED,
    FAILED,
}

enum class VoiceStage(val label: String) {
    PERMISSION("Microphone Permission"),
    RECORDING("Microphone Recording"),
    STT("Speech-to-Text API"),
    CHAT("Chat AI Provider"),
    TTS("Text-to-Speech API"),
    DECODE("Audio Decoding"),
    PLAYBACK("Audio Playback"),
    AUDIO_FOCUS("Audio Interruption"),
}

data class VoicePipelineError(
    val stage: VoiceStage,
    val code: String,
    val title: String,
    val message: String,
    val httpCode: Int? = null,
    val isRetryable: Boolean = true,
    val canEditVoiceSettings: Boolean = false,
    val canEditChatProviders: Boolean = false,
    val isUnsupportedCapability: Boolean = false,
    val isInterrupted: Boolean = false,
)

data class SttProviderConfig(
    val providerType: VoiceProviderType = VoiceProviderType.GEMINI,
    val useChatProviderCredentials: Boolean = true,
    val baseUrl: String = VoiceProviderType.GEMINI.defaultSttBaseUrl,
    val modelId: String = VoiceProviderType.GEMINI.suggestedSttModel,
    val language: VoiceLanguageOption = VoiceLanguageOption.AUTO,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    val allowLocalHttp: Boolean = false,
    val hasDedicatedApiKey: Boolean = false,
) {
    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 45
        const val MIN_TIMEOUT_SECONDS = 5
        const val MAX_TIMEOUT_SECONDS = 120
        const val VAULT_SLOT_KEY = "voice_stt_api_key"
    }
}

data class TtsProviderConfig(
    val providerType: VoiceProviderType = VoiceProviderType.GEMINI,
    val useChatProviderCredentials: Boolean = true,
    val baseUrl: String = VoiceProviderType.GEMINI.defaultTtsBaseUrl,
    val modelId: String = VoiceProviderType.GEMINI.suggestedTtsModel,
    val voiceId: String = VoiceProviderType.GEMINI.suggestedVoiceId,
    val outputFormat: VoiceAudioFormat = VoiceAudioFormat.PCM,
    val speed: Float = DEFAULT_SPEED,
    val pitch: Float = DEFAULT_PITCH,
    val timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    val allowLocalHttp: Boolean = false,
    val hasDedicatedApiKey: Boolean = false,
) {
    companion object {
        const val DEFAULT_SPEED = 1.0f
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2.0f
        const val DEFAULT_PITCH = 1.0f
        const val MIN_PITCH = 0.6f
        const val MAX_PITCH = 1.6f
        const val DEFAULT_TIMEOUT_SECONDS = 45
        const val MIN_TIMEOUT_SECONDS = 5
        const val MAX_TIMEOUT_SECONDS = 120
        const val VAULT_SLOT_KEY = "voice_tts_api_key"
    }
}

data class VoiceBehaviorSettings(
    val autoSendTranscript: Boolean = true,
    val autoPlayAssistantAudio: Boolean = true,
    val maxRecordingDurationSeconds: Int = DEFAULT_MAX_RECORDING_SECONDS,
    val spokenProgressUpdates: Boolean = false,
    val stopAudioOnLeaveScreen: Boolean = true,
    val sttPrivacyDisclosureAccepted: Boolean = false,
    val ttsPrivacyDisclosureAccepted: Boolean = false,
) {
    companion object {
        const val DEFAULT_MAX_RECORDING_SECONDS = 60
        const val MIN_MAX_RECORDING_SECONDS = 10
        const val MAX_MAX_RECORDING_SECONDS = 180
    }
}

data class ApiVoiceSettingsBundle(
    val stt: SttProviderConfig = SttProviderConfig(),
    val tts: TtsProviderConfig = TtsProviderConfig(),
    val behavior: VoiceBehaviorSettings = VoiceBehaviorSettings(),
)

data class SttAudioInput(
    val bytes: ByteArray,
    val mimeType: String,
    val fileName: String,
    val durationMs: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SttAudioInput) return false
        return bytes.contentEquals(other.bytes) &&
            mimeType == other.mimeType &&
            fileName == other.fileName &&
            durationMs == other.durationMs
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + durationMs.hashCode()
        return result
    }
}

data class SttResult(
    val transcript: String,
    val detectedLanguage: String? = null,
    val durationMs: Long? = null,
    val confidence: Double? = null,
    val providerType: VoiceProviderType,
    val modelId: String,
)

sealed interface SttAdapterOutcome {
    data class Success(val result: SttResult) : SttAdapterOutcome
    data class Failure(val error: VoicePipelineError) : SttAdapterOutcome
}

data class TtsVoiceInfo(
    val voiceId: String,
    val name: String,
    val category: String? = null,
    val previewLanguage: String? = null,
)

data class TtsAudioResult(
    val bytes: ByteArray,
    val mimeType: String,
    val format: VoiceAudioFormat,
    val encoding: String,
    val sampleRateHz: Int? = null,
    val channels: Int = 1,
    val bitsPerSample: Int = 16,
    val providerType: VoiceProviderType,
    val modelId: String,
    val voiceId: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TtsAudioResult) return false
        return bytes.contentEquals(other.bytes) &&
            mimeType == other.mimeType &&
            format == other.format &&
            encoding == other.encoding &&
            sampleRateHz == other.sampleRateHz &&
            channels == other.channels &&
            bitsPerSample == other.bitsPerSample &&
            providerType == other.providerType &&
            modelId == other.modelId &&
            voiceId == other.voiceId
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + format.hashCode()
        result = 31 * result + encoding.hashCode()
        result = 31 * result + (sampleRateHz ?: 0)
        result = 31 * result + channels
        result = 31 * result + bitsPerSample
        result = 31 * result + providerType.hashCode()
        result = 31 * result + modelId.hashCode()
        result = 31 * result + voiceId.hashCode()
        return result
    }
}

sealed interface TtsAdapterOutcome {
    data class Success(val audio: TtsAudioResult) : TtsAdapterOutcome
    data class Failure(val error: VoicePipelineError) : TtsAdapterOutcome
}

sealed interface TtsVoicesOutcome {
    data class Supported(val voices: List<TtsVoiceInfo>) : TtsVoicesOutcome
    data class Unsupported(val message: String) : TtsVoicesOutcome
    data class Failure(val error: VoicePipelineError) : TtsVoicesOutcome
}

sealed interface VoiceAiTurnOutcome {
    data class Completed(val conversationId: String, val responseText: String) : VoiceAiTurnOutcome
    data class Failed(val errorMessage: String, val canRetry: Boolean = true) : VoiceAiTurnOutcome
    data object Cancelled : VoiceAiTurnOutcome
    data object MissingProvider : VoiceAiTurnOutcome
}

data class ResolvedVoiceCredentials(
    val baseUrl: String,
    val apiKey: String?,
    val allowLocalHttp: Boolean,
    val sourceLabel: String,
)

data class VoiceTestStatus(
    val isRunning: Boolean = false,
    val isRecordingSample: Boolean = false,
    val recordingElapsedSec: Int = 0,
    val succeeded: Boolean? = null,
    val headline: String? = null,
    val detail: String? = null,
    val transcriptPreview: String? = null,
    val apiVoiceLabel: String? = null,
)

data class ApiVoiceUiState(
    val state: VoicePipelineState = VoicePipelineState.IDLE,
    val statusHeadline: String = "",
    val statusDetail: String? = null,
    val recordingElapsedSec: Int = 0,
    val maxRecordingSec: Int = VoiceBehaviorSettings.DEFAULT_MAX_RECORDING_SECONDS,
    val rmsAmplitude: Float = 0f,
    val transcriptText: String = "",
    val detectedLanguage: String? = null,
    val hasPreservedRecordingForRetry: Boolean = false,
    val lastAssistantText: String = "",
    val hasCodeBlockToRead: Boolean = false,
    val activePlaybackSegment: Int = 0,
    val totalPlaybackSegments: Int = 0,
    val activeApiVoiceBadge: String? = null,
    val activeAudioRouteLabel: String? = null,
    val pausedFromState: VoicePipelineState? = null,
    val error: VoicePipelineError? = null,
    val showSttPrivacyDialog: Boolean = false,
    val showTtsPrivacyDialog: Boolean = false,
)

object VoiceValidationResult {
    data class Check(val isValid: Boolean, val errorMessage: String? = null)
}
