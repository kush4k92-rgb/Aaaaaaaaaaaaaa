package com.example.domain.voice

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

enum class RealtimeSessionState {
    IDLE,
    CONNECTING,
    CONNECTED,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR,
    DISCONNECTED,
}

data class RealtimeTranscriptEvent(
    val text: String,
    val isFinal: Boolean,
    val isUser: Boolean,
)

data class RealtimeVoiceMetrics(
    val latencyMs: Long = 0L,
    val audioBytesSent: Long = 0L,
    val audioBytesReceived: Long = 0L,
    val activeCodec: String = "PCM 24kHz",
)

interface RealtimeVoiceSession {
    val sessionState: StateFlow<RealtimeSessionState>
    val incomingAudioFlow: SharedFlow<ByteArray>
    val transcriptEvents: SharedFlow<RealtimeTranscriptEvent>
    val metrics: StateFlow<RealtimeVoiceMetrics>

    suspend fun connect(
        providerType: VoiceProviderType,
        modelId: String,
        baseUrl: String,
        apiKey: String?,
        voiceId: String,
    ): Boolean

    suspend fun sendAudioChunk(pcmBytes: ByteArray)

    suspend fun sendTextMessage(text: String)

    suspend fun interrupt()

    suspend fun disconnect()
}
