package com.example.data.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import com.example.domain.voice.AudioPlaybackEngine
import com.example.domain.voice.TtsAudioResult
import com.example.domain.voice.VoiceAudioUtils
import com.example.domain.voice.VoicePipelineError
import com.example.domain.voice.VoiceStage
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

enum class PlaybackState {
    IDLE,
    BUFFERING,
    PLAYING,
    PAUSED,
    STOPPED,
    COMPLETED,
    FAILED,
}

sealed interface PlaybackOutcome {
    data object Completed : PlaybackOutcome
    data object Stopped : PlaybackOutcome
    data class Failed(val error: VoicePipelineError) : PlaybackOutcome
}

interface VoiceApiAudioPlayer {
    val state: StateFlow<PlaybackState>

    suspend fun playAndAwait(audio: TtsAudioResult): PlaybackOutcome
    fun pause()
    fun resume()
    fun stopAndRelease()
    fun cleanupStaleTempFiles()
}

/**
 * Decodes and plays ONLY audio returned by the configured API TTS provider.
 * - Raw linear PCM (e.g., Gemini `audio/L16;rate=24000`, OpenAI/ElevenLabs PCM) → Android `AudioTrack`.
 * - Encoded containers (`MP3`, `WAV`, `OPUS`, `OGG`, `M4A`) → Android `MediaPlayer` reading a temp file
 *   inside app cache that is deleted automatically on completion, stop, error, or cancellation.
 *
 * Contains zero Android TextToSpeech calls and never synthesizes fake silence.
 */
class AndroidApiAudioPlayer(
    context: Context,
) : VoiceApiAudioPlayer {

    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, AndroidAudioRecorderManager.VOICE_CACHE_DIR_NAME)

    private val _state = MutableStateFlow(PlaybackState.IDLE)
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val stopFlag = AtomicBoolean(false)
    private val pauseFlag = AtomicBoolean(false)

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    @Volatile
    private var activeTempFile: File? = null

    override suspend fun playAndAwait(audio: TtsAudioResult): PlaybackOutcome {
        if (audio.bytes.isEmpty()) {
            _state.value = PlaybackState.FAILED
            return PlaybackOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.DECODE,
                    code = "EMPTY_TTS_AUDIO",
                    title = "Empty audio returned",
                    message = "The TTS provider returned 0 bytes of audio.",
                    isRetryable = true,
                    canEditVoiceSettings = true,
                ),
            )
        }

        stopAndRelease()
        stopFlag.set(false)
        pauseFlag.set(false)
        _state.value = PlaybackState.BUFFERING

        return when (VoiceAudioUtils.choosePlaybackEngine(audio)) {
            AudioPlaybackEngine.AUDIO_TRACK_PCM -> playRawPcm(audio)
            AudioPlaybackEngine.MEDIA_PLAYER_ENCODED -> playEncodedContainer(audio)
        }
    }

    private suspend fun playRawPcm(audio: TtsAudioResult): PlaybackOutcome = withContext(Dispatchers.IO) {
        val sampleRate = (audio.sampleRateHz ?: VoiceAudioUtils.DEFAULT_GEMINI_TTS_SAMPLE_RATE_HZ)
            .coerceIn(8_000, 96_000)
        val channelMask = if (audio.channels >= 2) {
            AudioFormat.CHANNEL_OUT_STEREO
        } else {
            AudioFormat.CHANNEL_OUT_MONO
        }
        val encoding = AudioFormat.ENCODING_PCM_16BIT

        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding)
        if (minBuffer <= 0) {
            _state.value = PlaybackState.FAILED
            return@withContext PlaybackOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.PLAYBACK,
                    code = "AUDIO_TRACK_UNSUPPORTED",
                    title = "PCM playback unsupported",
                    message = "This device could not initialize PCM audio output at ${sampleRate} Hz.",
                    isRetryable = false,
                    canEditVoiceSettings = true,
                ),
            )
        }

        val track = try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setChannelMask(channelMask)
                .setEncoding(encoding)
                .build()
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuffer * 2, 16_384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            _state.value = PlaybackState.FAILED
            return@withContext PlaybackOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.PLAYBACK,
                    code = "AUDIO_TRACK_INIT_FAILED",
                    title = "Audio output failed",
                    message = "Failed to initialize PCM audio playback on this device.",
                    isRetryable = true,
                ),
            )
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            _state.value = PlaybackState.FAILED
            return@withContext PlaybackOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.PLAYBACK,
                    code = "AUDIO_TRACK_NOT_READY",
                    title = "Audio output unavailable",
                    message = "PCM audio player failed to reach ready state.",
                    isRetryable = true,
                ),
            )
        }

        activeAudioTrack = track
        try {
            track.play()
            _state.value = PlaybackState.PLAYING

            val data = audio.bytes
            val chunkSize = 4096
            var offset = 0
            while (offset < data.size && !stopFlag.get()) {
                if (pauseFlag.get()) {
                    _state.value = PlaybackState.PAUSED
                    runCatching { track.pause() }
                    while (pauseFlag.get() && !stopFlag.get()) {
                        delay(60L)
                    }
                    if (stopFlag.get()) break
                    runCatching { track.play() }
                    _state.value = PlaybackState.PLAYING
                }

                val toWrite = minOf(chunkSize, data.size - offset)
                val written = track.write(data, offset, toWrite, AudioTrack.WRITE_BLOCKING)
                if (written < 0) {
                    _state.value = PlaybackState.FAILED
                    return@withContext PlaybackOutcome.Failed(
                        VoicePipelineError(
                            stage = VoiceStage.PLAYBACK,
                            code = "AUDIO_TRACK_WRITE_ERROR",
                            title = "Playback interrupted",
                            message = "Audio output encountered a playback error (code $written).",
                            isRetryable = true,
                        ),
                    )
                }
                offset += written
            }

            if (stopFlag.get()) {
                _state.value = PlaybackState.STOPPED
                return@withContext PlaybackOutcome.Stopped
            }

            // Wait briefly for trailing audio buffer to finish draining
            val bytesPerFrame = audio.channels.coerceAtLeast(1) * 2
            val totalFrames = data.size / bytesPerFrame
            val waitDeadline = System.currentTimeMillis() + 5_000L
            while (!stopFlag.get() &&
                track.playbackHeadPosition < totalFrames &&
                System.currentTimeMillis() < waitDeadline
            ) {
                delay(40L)
            }

            return@withContext if (stopFlag.get()) {
                _state.value = PlaybackState.STOPPED
                PlaybackOutcome.Stopped
            } else {
                _state.value = PlaybackState.COMPLETED
                PlaybackOutcome.Completed
            }
        } catch (ce: CancellationException) {
            stopFlag.set(true)
            _state.value = PlaybackState.STOPPED
            throw ce
        } catch (_: Throwable) {
            _state.value = PlaybackState.FAILED
            return@withContext PlaybackOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.PLAYBACK,
                    code = "AUDIO_TRACK_PLAY_ERROR",
                    title = "Playback failed",
                    message = "Unable to play returned PCM speech audio.",
                    isRetryable = true,
                ),
            )
        } finally {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING || track.playState == AudioTrack.PLAYSTATE_PAUSED) {
                    track.pause()
                    track.flush()
                }
            }
            runCatching { track.stop() }
            runCatching { track.release() }
            if (activeAudioTrack === track) {
                activeAudioTrack = null
            }
        }
    }

    private suspend fun playEncodedContainer(audio: TtsAudioResult): PlaybackOutcome = withContext(Dispatchers.IO) {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val tempFile = File(cacheDir, "tts_${UUID.randomUUID()}.${audio.format.extension}")
        val wroteOk = runCatching { tempFile.writeBytes(audio.bytes) }.isSuccess
        if (!wroteOk) {
            _state.value = PlaybackState.FAILED
            return@withContext PlaybackOutcome.Failed(
                VoicePipelineError(
                    stage = VoiceStage.DECODE,
                    code = "TEMP_AUDIO_WRITE_FAILED",
                    title = "Unable to buffer audio",
                    message = "Could not write returned TTS audio to temporary app cache.",
                    isRetryable = true,
                ),
            )
        }
        activeTempFile = tempFile

        try {
            suspendCancellableCoroutine { cont ->
                val player = MediaPlayer()
                activeMediaPlayer = player

                val finishOnce = AtomicBoolean(false)
                fun finish(outcome: PlaybackOutcome) {
                    if (finishOnce.compareAndSet(false, true)) {
                        releaseMediaPlayerSafely(player)
                        deleteFileSafely(tempFile)
                        if (activeMediaPlayer === player) activeMediaPlayer = null
                        if (activeTempFile === tempFile) activeTempFile = null
                        if (cont.isActive) cont.resume(outcome)
                    }
                }

                cont.invokeOnCancellation {
                    stopFlag.set(true)
                    _state.value = PlaybackState.STOPPED
                    finish(PlaybackOutcome.Stopped)
                }

                try {
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    player.setOnPreparedListener { mp ->
                        if (stopFlag.get()) {
                            finish(PlaybackOutcome.Stopped)
                            return@setOnPreparedListener
                        }
                        try {
                            mp.start()
                            if (pauseFlag.get()) {
                                mp.pause()
                                _state.value = PlaybackState.PAUSED
                            } else {
                                _state.value = PlaybackState.PLAYING
                            }
                        } catch (_: Throwable) {
                            _state.value = PlaybackState.FAILED
                            finish(
                                PlaybackOutcome.Failed(
                                    VoicePipelineError(
                                        stage = VoiceStage.PLAYBACK,
                                        code = "MEDIA_PLAYER_START_FAILED",
                                        title = "Playback failed",
                                        message = "Could not start playback of the returned ${audio.format.displayName} audio.",
                                        isRetryable = true,
                                    ),
                                ),
                            )
                        }
                    }
                    player.setOnCompletionListener {
                        if (stopFlag.get()) {
                            _state.value = PlaybackState.STOPPED
                            finish(PlaybackOutcome.Stopped)
                        } else {
                            _state.value = PlaybackState.COMPLETED
                            finish(PlaybackOutcome.Completed)
                        }
                    }
                    player.setOnErrorListener { _, what, extra ->
                        if (stopFlag.get()) {
                            _state.value = PlaybackState.STOPPED
                            finish(PlaybackOutcome.Stopped)
                        } else {
                            _state.value = PlaybackState.FAILED
                            finish(
                                PlaybackOutcome.Failed(
                                    VoicePipelineError(
                                        stage = VoiceStage.DECODE,
                                        code = "MEDIA_DECODE_ERROR",
                                        title = "Could not decode ${audio.format.displayName} audio",
                                        message = "Android MediaPlayer failed to decode the returned audio stream (code $what/$extra). Try switching TTS output format to WAV or MP3.",
                                        isRetryable = true,
                                        canEditVoiceSettings = true,
                                    ),
                                ),
                            )
                        }
                        true
                    }
                    player.setDataSource(tempFile.absolutePath)
                    player.prepareAsync()
                } catch (_: Throwable) {
                    _state.value = PlaybackState.FAILED
                    finish(
                        PlaybackOutcome.Failed(
                            VoicePipelineError(
                                stage = VoiceStage.DECODE,
                                code = "MEDIA_PREPARE_FAILED",
                                title = "Unsupported audio stream",
                                message = "Failed to prepare returned ${audio.format.displayName} audio for playback. Try another output format in Voice Settings.",
                                isRetryable = true,
                                canEditVoiceSettings = true,
                            ),
                        ),
                    )
                }
            }
        } catch (ce: CancellationException) {
            stopFlag.set(true)
            deleteFileSafely(tempFile)
            throw ce
        }
    }

    override fun pause() {
        if (_state.value != PlaybackState.PLAYING) return
        pauseFlag.set(true)
        activeMediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) {
                    mp.pause()
                    _state.value = PlaybackState.PAUSED
                }
            }
        }
        // PCM loop checks pauseFlag and transitions state to PAUSED
    }

    override fun resume() {
        if (_state.value != PlaybackState.PAUSED) return
        pauseFlag.set(false)
        activeMediaPlayer?.let { mp ->
            runCatching {
                mp.start()
                _state.value = PlaybackState.PLAYING
            }
        }
        // PCM loop sees pauseFlag cleared and resumes writing
    }

    override fun stopAndRelease() {
        stopFlag.set(true)
        pauseFlag.set(false)
        val mp = activeMediaPlayer
        val track = activeAudioTrack
        val file = activeTempFile

        activeMediaPlayer = null
        activeAudioTrack = null
        activeTempFile = null

        mp?.let(::releaseMediaPlayerSafely)
        track?.let {
            runCatching {
                it.pause()
                it.flush()
            }
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        file?.let(::deleteFileSafely)

        if (_state.value == PlaybackState.PLAYING ||
            _state.value == PlaybackState.PAUSED ||
            _state.value == PlaybackState.BUFFERING
        ) {
            _state.value = PlaybackState.STOPPED
        }
    }

    override fun cleanupStaleTempFiles() {
        runCatching {
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.forEach { file ->
                    if (file.name.startsWith("tts_")) {
                        runCatching { file.delete() }
                    }
                }
            }
        }
    }

    private fun releaseMediaPlayerSafely(player: MediaPlayer) {
        runCatching {
            player.setOnPreparedListener(null)
            player.setOnCompletionListener(null)
            player.setOnErrorListener(null)
        }
        runCatching {
            if (player.isPlaying) player.stop()
        }
        runCatching { player.reset() }
        runCatching { player.release() }
    }

    private fun deleteFileSafely(file: File) {
        runCatching {
            if (file.exists()) file.delete()
        }
    }
}
