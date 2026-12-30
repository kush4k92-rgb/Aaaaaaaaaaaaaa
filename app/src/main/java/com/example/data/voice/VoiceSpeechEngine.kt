package com.example.data.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.example.domain.voice.VoiceErrorMapper
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoiceRecognitionErrorCode
import com.example.domain.voice.VoiceRecognitionFailure
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface SpeechEngineEvent {
    data class Ready(val sessionId: Long) : SpeechEngineEvent
    data class RmsChanged(val sessionId: Long, val rmsDb: Float) : SpeechEngineEvent
    data class PartialResult(val sessionId: Long, val text: String) : SpeechEngineEvent
    data class EndOfSpeech(val sessionId: Long) : SpeechEngineEvent
    data class FinalResult(val sessionId: Long, val text: String) : SpeechEngineEvent
    data class Error(val sessionId: Long, val failure: VoiceRecognitionFailure) : SpeechEngineEvent
}

interface VoiceSpeechEngine {
    val events: SharedFlow<SpeechEngineEvent>

    fun isRecognitionAvailable(): Boolean
    fun hasMicrophonePermission(): Boolean
    fun startListening(language: VoiceLanguageOption): Long?
    fun finishListening(sessionId: Long)
    fun cancelAndRelease()
}

/**
 * Lifecycle-aware wrapper around Android [SpeechRecognizer].
 * - Single active session at a time; cleans up prior recognizer before starting a new one.
 * - Guards against duplicate final results or stale callbacks using per-session IDs & atomics.
 * - Never writes raw audio or keeps background sessions alive after [cancelAndRelease].
 */
class AndroidVoiceSpeechEngine(
    context: Context,
) : VoiceSpeechEngine {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _events = MutableSharedFlow<SpeechEngineEvent>(extraBufferCapacity = 32)
    override val events: SharedFlow<SpeechEngineEvent> = _events.asSharedFlow()

    private val sessionSeq = AtomicLong(0L)
    private var activeRecognizer: SpeechRecognizer? = null
    private var activeSessionId: Long = 0L

    override fun isRecognitionAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    override fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    override fun startListening(language: VoiceLanguageOption): Long? {
        if (!hasMicrophonePermission()) {
            val id = sessionSeq.incrementAndGet()
            _events.tryEmit(
                SpeechEngineEvent.Error(
                    sessionId = id,
                    failure = VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS),
                ),
            )
            return null
        }

        if (!isRecognitionAvailable()) {
            val id = sessionSeq.incrementAndGet()
            _events.tryEmit(
                SpeechEngineEvent.Error(
                    sessionId = id,
                    failure = VoiceRecognitionFailure(
                        code = VoiceRecognitionErrorCode.SERVICE_UNAVAILABLE,
                        rawAndroidErrorCode = -1,
                        title = "Speech recognition unavailable",
                        message = "No Android speech recognition service is installed or enabled on this device.",
                        shouldBackoffInContinuous = true,
                    ),
                ),
            )
            return null
        }

        val sessionId = sessionSeq.incrementAndGet()
        mainHandler.post {
            destroyRecognizerLocked()
            activeSessionId = sessionId

            val recognizer = runCatching {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }.getOrNull()

            if (recognizer == null) {
                _events.tryEmit(
                    SpeechEngineEvent.Error(
                        sessionId = sessionId,
                        failure = VoiceRecognitionFailure(
                            code = VoiceRecognitionErrorCode.SERVICE_UNAVAILABLE,
                            rawAndroidErrorCode = -1,
                            title = "Could not start recognizer",
                            message = "Failed to initialize Android SpeechRecognizer.",
                            shouldBackoffInContinuous = true,
                        ),
                    ),
                )
                return@post
            }

            activeRecognizer = recognizer
            val terminalHandled = AtomicBoolean(false)

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (activeSessionId != sessionId || terminalHandled.get()) return
                    _events.tryEmit(SpeechEngineEvent.Ready(sessionId))
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    if (activeSessionId != sessionId || terminalHandled.get()) return
                    _events.tryEmit(SpeechEngineEvent.RmsChanged(sessionId, rmsdB))
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (activeSessionId != sessionId || terminalHandled.get()) return
                    _events.tryEmit(SpeechEngineEvent.EndOfSpeech(sessionId))
                }

                override fun onError(error: Int) {
                    if (activeSessionId != sessionId) return
                    if (!terminalHandled.compareAndSet(false, true)) return
                    destroyRecognizerLocked()
                    _events.tryEmit(
                        SpeechEngineEvent.Error(
                            sessionId = sessionId,
                            failure = VoiceErrorMapper.mapAndroidError(error),
                        ),
                    )
                }

                override fun onResults(results: Bundle?) {
                    if (activeSessionId != sessionId) return
                    if (!terminalHandled.compareAndSet(false, true)) return
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val top = matches?.firstOrNull()?.trim().orEmpty()
                    destroyRecognizerLocked()
                    if (top.isEmpty()) {
                        _events.tryEmit(
                            SpeechEngineEvent.Error(
                                sessionId = sessionId,
                                failure = VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_NO_MATCH),
                            ),
                        )
                    } else {
                        _events.tryEmit(SpeechEngineEvent.FinalResult(sessionId, top))
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (activeSessionId != sessionId || terminalHandled.get()) return
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        _events.tryEmit(SpeechEngineEvent.PartialResult(sessionId, partial))
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
                if (language == VoiceLanguageOption.HINGLISH) {
                    putExtra(
                        RecognizerIntent.EXTRA_SUPPORTED_LANGUAGES,
                        arrayListOf("en-IN", "hi-IN"),
                    )
                }
            }

            runCatching {
                recognizer.startListening(intent)
            }.onFailure {
                if (terminalHandled.compareAndSet(false, true)) {
                    destroyRecognizerLocked()
                    _events.tryEmit(
                        SpeechEngineEvent.Error(
                            sessionId = sessionId,
                            failure = VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_CLIENT),
                        ),
                    )
                }
            }
        }
        return sessionId
    }

    override fun finishListening(sessionId: Long) {
        mainHandler.post {
            if (activeSessionId == sessionId) {
                runCatching { activeRecognizer?.stopListening() }
            }
        }
    }

    override fun cancelAndRelease() {
        activeSessionId = 0L
        mainHandler.post {
            destroyRecognizerLocked()
        }
    }

    private fun destroyRecognizerLocked() {
        runCatching {
            activeRecognizer?.cancel()
            activeRecognizer?.destroy()
        }
        activeRecognizer = null
    }
}
