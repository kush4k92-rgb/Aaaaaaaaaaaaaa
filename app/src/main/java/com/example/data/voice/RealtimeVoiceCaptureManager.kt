package com.example.data.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

interface RealtimeAudioCapture {
    val isStreaming: StateFlow<Boolean>
    val audioChunks: SharedFlow<ByteArray>
    val rmsAmplitude: StateFlow<Float>

    fun startStreaming(onChunk: (ByteArray) -> Unit)
    fun stopStreaming()
}

class AndroidRealtimeAudioCapture(
    context: Context,
) : RealtimeAudioCapture {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isStreaming = MutableStateFlow(false)
    override val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _audioChunks = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val audioChunks: SharedFlow<ByteArray> = _audioChunks.asSharedFlow()

    private val _rmsAmplitude = MutableStateFlow(0f)
    override val rmsAmplitude: StateFlow<Float> = _rmsAmplitude.asStateFlow()

    private val stopRequested = AtomicBoolean(false)
    private var activeRecord: AudioRecord? = null
    private var streamJob: Job? = null

    @SuppressLint("MissingPermission")
    override fun startStreaming(onChunk: (ByteArray) -> Unit) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (_isStreaming.value) {
            stopStreaming()
        }

        val sampleRate = 24000 // 24kHz recommended for real-time AI voice
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBufSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        if (minBufSize <= 0) return

        val bufferSize = maxOf(minBufSize * 2, sampleRate / 10) // ~100ms chunks
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize,
            )
        } catch (_: Throwable) {
            try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    channelConfig,
                    audioFormat,
                    bufferSize,
                )
            } catch (_: Throwable) {
                return
            }
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return
        }

        activeRecord = recorder
        stopRequested.set(false)

        try {
            recorder.startRecording()
        } catch (_: Throwable) {
            runCatching { recorder.release() }
            activeRecord = null
            return
        }

        _isStreaming.value = true

        streamJob = scope.launch {
            val buffer = ByteArray(2048)
            while (!stopRequested.get()) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val chunk = buffer.copyOf(read)
                    _audioChunks.emit(chunk)
                    onChunk(chunk)
                    _rmsAmplitude.value = computeRms(chunk)
                } else if (read < 0) {
                    break
                }
            }
        }
    }

    override fun stopStreaming() {
        stopRequested.set(true)
        _isStreaming.value = false
        _rmsAmplitude.value = 0f

        val rec = activeRecord
        val job = streamJob
        activeRecord = null
        streamJob = null

        job?.cancel()
        rec?.let {
            runCatching {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    it.stop()
                }
            }
            runCatching { it.release() }
        }
    }

    private fun computeRms(buffer: ByteArray): Float {
        if (buffer.size < 2) return 0f
        var sumSq = 0.0
        val sampleCount = buffer.size / 2
        for (i in 0 until buffer.size - 1 step 2) {
            val low = buffer[i].toInt() and 0xFF
            val high = buffer[i + 1].toInt()
            val sample = (high shl 8) or low
            val normalized = sample / 32768.0
            sumSq += normalized * normalized
        }
        return (kotlin.math.sqrt(sumSq / sampleCount).toFloat() * 5f).coerceIn(0f, 1f)
    }
}
