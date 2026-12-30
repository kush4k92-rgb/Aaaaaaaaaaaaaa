package com.example.data.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.example.domain.voice.SttAudioInput
import com.example.domain.voice.VoiceAudioUtils
import com.example.domain.voice.VoicePipelineError
import com.example.domain.voice.VoiceStage
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RecordedAudioResult(
    val tempFile: File?,
    val input: SttAudioInput,
) {
    fun deleteTempFile() {
        runCatching {
            if (tempFile != null && tempFile.exists()) {
                tempFile.delete()
            }
        }
    }
}

sealed interface RecordingStartOutcome {
    data object Started : RecordingStartOutcome
    data class Failed(val error: VoicePipelineError) : RecordingStartOutcome
}

interface VoiceAudioRecorder {
    val isRecording: StateFlow<Boolean>
    val elapsedSeconds: StateFlow<Int>
    val rmsAmplitude: StateFlow<Float>

    fun startRecording(
        maxDurationSeconds: Int,
        onMaxDurationReached: () -> Unit,
    ): RecordingStartOutcome

    suspend fun stopRecording(): RecordedAudioResult?
    fun cancelAndDelete()
    fun cleanupStaleTempFiles()
}

/**
 * Records raw microphone audio via Android AudioRecord (16 kHz mono 16-bit PCM) and
 * wraps it into a valid RIFF/WAVE (.wav) file inside app cache for API STT upload.
 *
 * Uses zero Android SpeechRecognizer APIs and never logs raw audio or transcripts.
 */
class AndroidAudioRecorderManager(
    context: Context,
) : VoiceAudioRecorder {

    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, VOICE_CACHE_DIR_NAME)
    private val recorderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isRecording = MutableStateFlow(false)
    override val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0)
    override val elapsedSeconds: StateFlow<Int> = _elapsedSeconds.asStateFlow()

    private val _rmsAmplitude = MutableStateFlow(0f)
    override val rmsAmplitude: StateFlow<Float> = _rmsAmplitude.asStateFlow()

    private val stopRequested = AtomicBoolean(false)
    private var activeRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    private var currentPcmFile: File? = null
    private var startTimestampMs: Long = 0L

    @SuppressLint("MissingPermission")
    override fun startRecording(
        maxDurationSeconds: Int,
        onMaxDurationReached: () -> Unit,
    ): RecordingStartOutcome {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return RecordingStartOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.PERMISSION,
                    code = "MIC_PERMISSION_DENIED",
                    title = "Microphone permission required",
                    message = "Allow microphone access to record audio for Speech-to-Text API upload.",
                    isRetryable = true,
                ),
            )
        }

        if (_isRecording.value) {
            cancelAndDelete()
        }

        val sampleRate = VoiceAudioUtils.DEFAULT_STT_SAMPLE_RATE_HZ
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBufSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        if (minBufSize <= 0) {
            return RecordingStartOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.RECORDING,
                    code = "MIC_UNSUPPORTED",
                    title = "Microphone format unavailable",
                    message = "This device could not initialize 16 kHz mono PCM recording.",
                    isRetryable = false,
                ),
            )
        }

        val bufferSize = maxOf(minBufSize * 2, sampleRate) // >= 0.5s buffer
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize,
            )
        } catch (_: SecurityException) {
            return RecordingStartOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.PERMISSION,
                    code = "MIC_SECURITY_ERROR",
                    title = "Microphone access blocked",
                    message = "Microphone permission was denied or revoked by Android.",
                    isRetryable = false,
                ),
            )
        } catch (_: Throwable) {
            return RecordingStartOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.RECORDING,
                    code = "MIC_INIT_FAILED",
                    title = "Could not open microphone",
                    message = "AudioRecord failed to initialize. Another app or call may be using the microphone.",
                    isRetryable = true,
                ),
            )
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return RecordingStartOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.RECORDING,
                    code = "MIC_BUSY_OR_UNAVAILABLE",
                    title = "Microphone unavailable",
                    message = "The microphone could not be initialized. Check if another app or phone call is active.",
                    isRetryable = true,
                ),
            )
        }

        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val pcmFile = File(cacheDir, "rec_${UUID.randomUUID()}.pcm")
        currentPcmFile = pcmFile
        activeRecord = recorder
        stopRequested.set(false)
        _elapsedSeconds.value = 0
        _rmsAmplitude.value = 0f

        try {
            recorder.startRecording()
        } catch (_: Throwable) {
            releaseRecorderSafely(recorder)
            pcmFile.delete()
            currentPcmFile = null
            activeRecord = null
            return RecordingStartOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.RECORDING,
                    code = "MIC_START_FAILED",
                    title = "Recording failed to start",
                    message = "Android prevented microphone recording from starting. Please try again.",
                    isRetryable = true,
                ),
            )
        }

        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            releaseRecorderSafely(recorder)
            pcmFile.delete()
            currentPcmFile = null
            activeRecord = null
            return RecordingStartOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.RECORDING,
                    code = "MIC_NOT_RECORDING",
                    title = "Microphone did not start",
                    message = "The microphone may be busy or muted by the system.",
                    isRetryable = true,
                ),
            )
        }

        startTimestampMs = System.currentTimeMillis()
        _isRecording.value = true
        val safeMaxSeconds = maxDurationSeconds.coerceIn(5, 180)
        val maxPcmBytes = (VoiceAudioUtils.MAX_STT_UPLOAD_BYTES - 44L).coerceAtLeast(16_000L)

        recordingJob = recorderScope.launch {
            val readBuffer = ByteArray(4096)
            var totalBytes = 0L
            var maxReached = false

            runCatching {
                FileOutputStream(pcmFile).use { fos ->
                    while (!stopRequested.get()) {
                        val read = recorder.read(readBuffer, 0, readBuffer.size)
                        if (read > 0) {
                            val remaining = maxPcmBytes - totalBytes
                            if (remaining <= 0L) {
                                maxReached = true
                                break
                            }
                            val toWrite = minOf(read.toLong(), remaining).toInt()
                            fos.write(readBuffer, 0, toWrite)
                            totalBytes += toWrite
                            _rmsAmplitude.value = computeNormalizedRms(readBuffer, toWrite)
                        } else if (read == AudioRecord.ERROR_INVALID_OPERATION ||
                            read == AudioRecord.ERROR_BAD_VALUE ||
                            read == AudioRecord.ERROR_DEAD_OBJECT
                        ) {
                            break
                        }

                        val elapsedMs = System.currentTimeMillis() - startTimestampMs
                        val elapsedSec = (elapsedMs / 1000L).toInt()
                        if (elapsedSec != _elapsedSeconds.value) {
                            _elapsedSeconds.value = elapsedSec
                        }
                        if (elapsedSec >= safeMaxSeconds || totalBytes >= maxPcmBytes) {
                            maxReached = true
                            break
                        }
                    }
                    fos.flush()
                }
            }

            if (maxReached && !stopRequested.get()) {
                withContext(Dispatchers.Main.immediate) {
                    onMaxDurationReached()
                }
            }
        }

        return RecordingStartOutcome.Started
    }

    override suspend fun stopRecording(): RecordedAudioResult? = withContext(Dispatchers.IO) {
        val recorder = activeRecord
        val job = recordingJob
        val pcmFile = currentPcmFile
        val startedAt = startTimestampMs

        stopRequested.set(true)
        _isRecording.value = false
        _rmsAmplitude.value = 0f

        recorder?.let {
            runCatching {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    it.stop()
                }
            }
        }
        job?.join()
        recorder?.let(::releaseRecorderSafely)

        activeRecord = null
        recordingJob = null
        currentPcmFile = null

        if (pcmFile == null || !pcmFile.exists() || pcmFile.length() == 0L) {
            pcmFile?.delete()
            return@withContext null
        }

        val durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        val pcmBytes = runCatching { pcmFile.readBytes() }.getOrNull()
        runCatching { pcmFile.delete() }

        if (pcmBytes == null || pcmBytes.isEmpty()) {
            return@withContext null
        }

        val wavBytes = VoiceAudioUtils.wrapPcmInWav(
            pcmBytes = pcmBytes,
            sampleRateHz = VoiceAudioUtils.DEFAULT_STT_SAMPLE_RATE_HZ,
            channels = 1,
            bitsPerSample = 16,
        )

        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val wavFile = File(cacheDir, "stt_${UUID.randomUUID()}.wav")
        val wroteOk = runCatching {
            wavFile.writeBytes(wavBytes)
        }.isSuccess

        RecordedAudioResult(
            tempFile = if (wroteOk) wavFile else null,
            input = SttAudioInput(
                bytes = wavBytes,
                mimeType = "audio/wav",
                fileName = wavFile.name,
                durationMs = durationMs,
            ),
        )
    }

    override fun cancelAndDelete() {
        stopRequested.set(true)
        _isRecording.value = false
        _rmsAmplitude.value = 0f
        _elapsedSeconds.value = 0

        val recorder = activeRecord
        val job = recordingJob
        val pcmFile = currentPcmFile

        activeRecord = null
        recordingJob = null
        currentPcmFile = null

        job?.cancel()
        recorder?.let(::releaseRecorderSafely)
        runCatching { pcmFile?.delete() }
    }

    override fun cleanupStaleTempFiles() {
        recorderScope.launch {
            runCatching {
                if (cacheDir.exists()) {
                    cacheDir.listFiles()?.forEach { file ->
                        if (file.name.startsWith("rec_") || file.name.startsWith("stt_")) {
                            runCatching { file.delete() }
                        }
                    }
                }
            }
        }
    }

    private fun releaseRecorderSafely(recorder: AudioRecord) {
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        }
        runCatching { recorder.release() }
    }

    private fun computeNormalizedRms(buffer: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        val sampleCount = length / 2
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val low = buffer[i].toInt() and 0xFF
            val high = buffer[i + 1].toInt()
            val sample = (high shl 8) or low
            val normalized = sample / 32768.0
            sumSq += normalized * normalized
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()
        // Boost typical speech RMS (~0.02..0.25) into a responsive 0..1 UI envelope
        return (rms * 4.5f).coerceIn(0f, 1f)
    }

    companion object {
        const val VOICE_CACHE_DIR_NAME = "viva_voice"
    }
}
