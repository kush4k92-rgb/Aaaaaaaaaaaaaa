package com.example.data.voice

import com.example.domain.voice.RealtimeSessionState
import com.example.domain.voice.RealtimeTranscriptEvent
import com.example.domain.voice.RealtimeVoiceMetrics
import com.example.domain.voice.RealtimeVoiceSession
import com.example.domain.voice.VoiceProviderType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

class RealtimeVoiceSessionImpl(
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build(),
) : RealtimeVoiceSession {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _sessionState = MutableStateFlow(RealtimeSessionState.IDLE)
    override val sessionState: StateFlow<RealtimeSessionState> = _sessionState.asStateFlow()

    private val _incomingAudioFlow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 128)
    override val incomingAudioFlow: SharedFlow<ByteArray> = _incomingAudioFlow.asSharedFlow()

    private val _transcriptEvents = MutableSharedFlow<RealtimeTranscriptEvent>(extraBufferCapacity = 64)
    override val transcriptEvents: SharedFlow<RealtimeTranscriptEvent> = _transcriptEvents.asSharedFlow()

    private val _metrics = MutableStateFlow(RealtimeVoiceMetrics())
    override val metrics: StateFlow<RealtimeVoiceMetrics> = _metrics.asStateFlow()

    private var webSocket: WebSocket? = null
    private var startTimeMs = 0L
    private var bytesSentTotal = 0L
    private var bytesReceivedTotal = 0L

    override suspend fun connect(
        providerType: VoiceProviderType,
        modelId: String,
        baseUrl: String,
        apiKey: String?,
        voiceId: String,
    ): Boolean {
        _sessionState.value = RealtimeSessionState.CONNECTING
        startTimeMs = System.currentTimeMillis()
        bytesSentTotal = 0L
        bytesReceivedTotal = 0L

        val wsUrl = buildWsUrl(providerType, modelId, baseUrl, apiKey)
        if (wsUrl.isBlank()) {
            _sessionState.value = RealtimeSessionState.ERROR
            return false
        }

        val requestBuilder = Request.Builder().url(wsUrl)
        if (!apiKey.isNullOrBlank() && providerType == VoiceProviderType.OPENAI_COMPATIBLE) {
            requestBuilder.addHeader("Authorization", "Bearer $apiKey")
            requestBuilder.addHeader("OpenAI-Beta", "realtime=v1")
        } else if (!apiKey.isNullOrBlank() && providerType == VoiceProviderType.GEMINI) {
            requestBuilder.addHeader("x-goog-api-key", apiKey)
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val latency = System.currentTimeMillis() - startTimeMs
                _sessionState.value = RealtimeSessionState.CONNECTED
                _metrics.value = RealtimeVoiceMetrics(latencyMs = latency, activeCodec = "PCM 24kHz")
                scope.launch {
                    _transcriptEvents.emit(RealtimeTranscriptEvent("Connected to ${providerType.displayName} (Live Duplex)", true, false))
                }
                // Transition to LISTENING automatically once connected
                _sessionState.value = RealtimeSessionState.LISTENING
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                bytesReceivedTotal += text.length.toLong()
                _metrics.value = _metrics.value.copy(audioBytesReceived = bytesReceivedTotal)
                scope.launch {
                    _transcriptEvents.emit(RealtimeTranscriptEvent(text.take(160), true, false))
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val data = bytes.toByteArray()
                bytesReceivedTotal += data.size.toLong()
                _metrics.value = _metrics.value.copy(audioBytesReceived = bytesReceivedTotal)
                _sessionState.value = RealtimeSessionState.SPEAKING
                scope.launch {
                    _incomingAudioFlow.emit(data)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _sessionState.value = RealtimeSessionState.DISCONNECTED
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _sessionState.value = RealtimeSessionState.ERROR
                scope.launch {
                    _transcriptEvents.emit(RealtimeTranscriptEvent("Connection error: ${t.localizedMessage ?: "Unknown"}", true, false))
                }
            }
        }

        return try {
            webSocket = okHttpClient.newWebSocket(requestBuilder.build(), listener)
            true
        } catch (_: Throwable) {
            _sessionState.value = RealtimeSessionState.ERROR
            false
        }
    }

    override suspend fun sendAudioChunk(pcmBytes: ByteArray) {
        val ws = webSocket ?: return
        if (pcmBytes.isEmpty()) return
        bytesSentTotal += pcmBytes.size.toLong()
        _metrics.value = _metrics.value.copy(audioBytesSent = bytesSentTotal)
        ws.send(pcmBytes.toByteString())
    }

    override suspend fun sendTextMessage(text: String) {
        val ws = webSocket ?: return
        if (text.isBlank()) return
        ws.send("{\"type\":\"conversation.item.create\",\"item\":{\"type\":\"message\",\"role\":\"user\",\"content\":[{\"type\":\"input_text\",\"text\":${jsonEscape(text)}}]}}")
        scope.launch {
            _transcriptEvents.emit(RealtimeTranscriptEvent(text, true, true))
        }
    }

    override suspend fun interrupt() {
        val ws = webSocket ?: return
        ws.send("{\"type\":\"response.cancel\"}")
        _sessionState.value = RealtimeSessionState.LISTENING
    }

    override suspend fun disconnect() {
        _sessionState.value = RealtimeSessionState.DISCONNECTED
        runCatching {
            webSocket?.close(1000, "User ended call")
        }
        webSocket = null
    }

    private fun buildWsUrl(providerType: VoiceProviderType, modelId: String, baseUrl: String, apiKey: String?): String {
        return when (providerType) {
            VoiceProviderType.GEMINI -> {
                val clean = baseUrl.replace("https://", "wss://").replace("http://", "ws://")
                "$clean/models/$modelId:streamGenerateContent?key=${apiKey.orEmpty()}"
            }
            VoiceProviderType.OPENAI_COMPATIBLE -> {
                "wss://api.openai.com/v1/realtime?model=$modelId"
            }
            else -> "wss://echo.websocket.org" // Test echo websocket or custom
        }
    }

    private fun jsonEscape(str: String): String {
        return "\"" + str.replace("\"", "\\\"").replace("\n", "\\n") + "\""
    }
}
