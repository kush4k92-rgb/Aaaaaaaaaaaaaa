package com.example.data.voice

import com.example.domain.voice.ResolvedVoiceCredentials
import com.example.domain.voice.SttAdapterOutcome
import com.example.domain.voice.SttAudioInput
import com.example.domain.voice.SttProviderConfig
import com.example.domain.voice.TtsAdapterOutcome
import com.example.domain.voice.TtsProviderConfig
import com.example.domain.voice.TtsVoicesOutcome
import com.example.domain.voice.VoicePipelineError
import com.example.domain.voice.VoiceProviderType
import com.example.domain.voice.VoiceStage
import okhttp3.OkHttpClient

/**
 * Explicit OpenRouter capability adapter.
 * OpenRouter does NOT guarantee standard OpenAI `/audio/transcriptions` or `/audio/speech` endpoints;
 * unsupported routes fail loudly with actionable guidance instead of falling back to phone voice.
 */
class OpenRouterSttAdapter(
    private val baseClient: OkHttpClient,
) : SpeechToTextAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.OPENROUTER
    private val delegate = OpenAiSttAdapter(baseClient)

    override fun validateConfiguration(
        config: SttProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): VoicePipelineError? {
        return VoicePipelineError(
            stage = VoiceStage.STT,
            code = "OPENROUTER_STT_UNSUPPORTED",
            title = "OpenRouter audio route not universally supported",
            message = "OpenRouter does not expose a standard /audio/transcriptions endpoint across models. Select Gemini API, OpenAI-Compatible, or ElevenLabs for Speech Recognition.",
            isRetryable = false,
            canEditVoiceSettings = true,
            isUnsupportedCapability = true,
        )
    }

    override suspend fun transcribe(
        audio: SttAudioInput,
        config: SttProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): SttAdapterOutcome {
        // Never silently route or fake success; fail clearly when endpoint isn't guaranteed
        val baseErr = validateConfiguration(config, credentials)
        if (config.baseUrl.contains("openrouter.ai", ignoreCase = true) || credentials.baseUrl.contains("openrouter.ai", ignoreCase = true)) {
            return SttAdapterOutcome.Failure(baseErr!!)
        }
        return delegate.transcribe(audio, config, credentials)
    }
}

class OpenRouterTtsAdapter(
    private val baseClient: OkHttpClient,
) : TextToSpeechAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.OPENROUTER
    private val delegate = OpenAiTtsAdapter(baseClient)

    override fun validateConfiguration(
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): VoicePipelineError? {
        return VoicePipelineError(
            stage = VoiceStage.TTS,
            code = "OPENROUTER_TTS_UNSUPPORTED",
            title = "OpenRouter speech endpoint unavailable",
            message = "OpenRouter does not guarantee a standard /audio/speech endpoint. Keep OpenRouter for Chat and configure Gemini API, OpenAI, or ElevenLabs for Assistant Voice (TTS).",
            isRetryable = false,
            canEditVoiceSettings = true,
            isUnsupportedCapability = true,
        )
    }

    override suspend fun listVoices(
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsVoicesOutcome = TtsVoicesOutcome.Unsupported(
        "OpenRouter does not expose a standard TTS voice listing API. Configure Gemini, OpenAI, or ElevenLabs for TTS.",
    )

    override suspend fun synthesize(
        text: String,
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsAdapterOutcome {
        val baseErr = validateConfiguration(config, credentials)
        if (config.baseUrl.contains("openrouter.ai", ignoreCase = true) || credentials.baseUrl.contains("openrouter.ai", ignoreCase = true)) {
            return TtsAdapterOutcome.Failure(baseErr!!)
        }
        return delegate.synthesize(text, config, credentials)
    }
}

class VoiceAdapterRegistry(
    sttAdapters: List<SpeechToTextAdapter>,
    ttsAdapters: List<TextToSpeechAdapter>,
) {
    private val sttMap = sttAdapters.associateBy { it.providerType }
    private val ttsMap = ttsAdapters.associateBy { it.providerType }

    fun sttFor(type: VoiceProviderType): SpeechToTextAdapter =
        sttMap[type] ?: error("No STT adapter registered for $type")

    fun ttsFor(type: VoiceProviderType): TextToSpeechAdapter =
        ttsMap[type] ?: error("No TTS adapter registered for $type")
}
