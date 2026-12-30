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

/**
 * Typed Speech-to-Text API adapter separate from ChatProviderAdapter.
 * Never falls back to Android SpeechRecognizer.
 */
interface SpeechToTextAdapter {
    val providerType: VoiceProviderType

    fun validateConfiguration(
        config: SttProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): VoicePipelineError?

    suspend fun transcribe(
        audio: SttAudioInput,
        config: SttProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): SttAdapterOutcome
}

/**
 * Typed Text-to-Speech API adapter separate from ChatProviderAdapter.
 * Never returns synthetic silence or falls back to Android TextToSpeech.
 */
interface TextToSpeechAdapter {
    val providerType: VoiceProviderType

    fun validateConfiguration(
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): VoicePipelineError?

    suspend fun listVoices(
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsVoicesOutcome

    suspend fun synthesize(
        text: String,
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsAdapterOutcome
}
