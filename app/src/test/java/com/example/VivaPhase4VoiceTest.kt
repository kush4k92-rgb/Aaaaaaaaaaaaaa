package com.example

import android.content.Intent
import android.speech.SpeechRecognizer
import com.example.data.voice.AudioFocusController
import com.example.data.voice.AudioFocusEvent
import com.example.data.voice.SpeechEngineEvent
import com.example.data.voice.TtsPlaybackEvent
import com.example.data.voice.TtsSpeechManager
import com.example.data.voice.VoiceSpeechEngine
import com.example.domain.model.AuditLevel
import com.example.domain.voice.TtsStatusSnapshot
import com.example.domain.voice.TtsSupportStatus
import com.example.domain.voice.TtsTextSanitizer
import com.example.domain.voice.VoiceAiTurnOutcome
import com.example.domain.voice.VoiceErrorMapper
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoiceRecognitionErrorCode
import com.example.domain.voice.VoiceSessionController
import com.example.domain.voice.VoiceSessionState
import com.example.domain.voice.VoiceSettings
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VivaPhase4VoiceTest {

    // ---- Deterministic Test Doubles (Test-Only) ----

    private class FakeSpeechEngine(
        private val trace: MutableList<String>,
    ) : VoiceSpeechEngine {
        private val _events = MutableSharedFlow<SpeechEngineEvent>(extraBufferCapacity = 32)
        override val events: SharedFlow<SpeechEngineEvent> = _events.asSharedFlow()

        private val seq = AtomicLong(0L)
        var recognitionAvailable = true
        var micPermissionGranted = true
        var startCount = 0
        var cancelCount = 0
        var finishCount = 0
        var lastLanguage: VoiceLanguageOption? = null

        override fun isRecognitionAvailable(): Boolean = recognitionAvailable

        override fun hasMicrophonePermission(): Boolean = micPermissionGranted

        override fun startListening(language: VoiceLanguageOption): Long? {
            trace.add("speech.startListening")
            startCount++
            lastLanguage = language
            return seq.incrementAndGet()
        }

        override fun finishListening(sessionId: Long) {
            trace.add("speech.finishListening")
            finishCount++
        }

        override fun cancelAndRelease() {
            trace.add("speech.cancelAndRelease")
            cancelCount++
        }

        fun emit(event: SpeechEngineEvent) {
            _events.tryEmit(event)
        }
    }

    private class FakeTtsManager(
        private val trace: MutableList<String>,
    ) : TtsSpeechManager {
        private val _status = MutableStateFlow(TtsStatusSnapshot(supportStatus = TtsSupportStatus.READY))
        override val status: StateFlow<TtsStatusSnapshot> = _status.asStateFlow()

        private val _events = MutableSharedFlow<TtsPlaybackEvent>(extraBufferCapacity = 16)
        override val events: SharedFlow<TtsPlaybackEvent> = _events.asSharedFlow()

        private val seq = AtomicLong(0L)
        var failNextSpeak = false
        val spokenBatches = mutableListOf<List<String>>()
        var stopCount = 0

        override fun ensureInitialized(settings: VoiceSettings) {
            trace.add("tts.ensureInitialized")
        }

        override fun refreshLanguageSupport(settings: VoiceSettings) {
            trace.add("tts.refreshLanguageSupport")
        }

        override fun speakChunks(chunks: List<String>, settings: VoiceSettings): Long? {
            trace.add("tts.speakChunks")
            if (failNextSpeak) {
                _status.value = _status.value.copy(
                    supportStatus = TtsSupportStatus.UNAVAILABLE,
                    fallbackNotice = "TTS engine unavailable in test",
                )
                return null
            }
            spokenBatches.add(chunks)
            val id = seq.incrementAndGet()
            _status.value = _status.value.copy(isSpeaking = true, activeUtteranceIndex = 1, totalUtterances = chunks.size)
            _events.tryEmit(TtsPlaybackEvent.Started(id, chunks.size))
            return id
        }

        override fun previewSettings(settings: VoiceSettings): Long? = speakChunks(listOf("preview"), settings)

        override fun stopSpeaking() {
            trace.add("tts.stopSpeaking")
            stopCount++
            _status.value = _status.value.copy(isSpeaking = false, activeUtteranceIndex = 0, totalUtterances = 0)
        }

        override fun shutdown() {
            trace.add("tts.shutdown")
        }

        override fun buildInstallVoiceDataIntent(): Intent = Intent("TEST_INSTALL_TTS")

        fun emitCompleted(playbackId: Long) {
            _status.value = _status.value.copy(isSpeaking = false, activeUtteranceIndex = 0, totalUtterances = 0)
            _events.tryEmit(TtsPlaybackEvent.Completed(playbackId))
        }

        fun setFallbackNotice(notice: String?) {
            _status.value = _status.value.copy(fallbackNotice = notice)
        }
    }

    private class FakeAudioFocusController(
        private val trace: MutableList<String>,
    ) : AudioFocusController {
        private val _events = MutableSharedFlow<AudioFocusEvent>(extraBufferCapacity = 16)
        override val events: SharedFlow<AudioFocusEvent> = _events.asSharedFlow()

        private val _hasFocus = MutableStateFlow(false)
        override val hasFocus: StateFlow<Boolean> = _hasFocus.asStateFlow()

        private val _activeRouteLabel = MutableStateFlow<String?>("Phone speaker")
        override val activeRouteLabel: StateFlow<String?> = _activeRouteLabel.asStateFlow()

        var phoneCallActive = false
        var silentOrDnd = false
        var grantFocus = true
        var requestCount = 0
        var abandonCount = 0

        override fun isPhoneCallOrRingtoneActive(): Boolean = phoneCallActive

        override fun isDeviceSilentOrDndForSpeech(): Boolean = silentOrDnd

        override fun requestTransientFocus(): Boolean {
            trace.add("audioFocus.request")
            requestCount++
            if (phoneCallActive || !grantFocus) {
                _hasFocus.value = false
                return false
            }
            _hasFocus.value = true
            return true
        }

        override fun abandonFocus() {
            trace.add("audioFocus.abandon")
            abandonCount++
            _hasFocus.value = false
        }

        override fun registerDeviceRoutingMonitor() {
            trace.add("audioFocus.registerRoute")
        }

        override fun unregisterDeviceRoutingMonitor() {
            trace.add("audioFocus.unregisterRoute")
        }

        fun emitEvent(event: AudioFocusEvent) {
            if (event is AudioFocusEvent.Lost) {
                _hasFocus.value = false
            }
            _events.tryEmit(event)
        }
    }

    private data class Harness(
        val trace: MutableList<String>,
        val speech: FakeSpeechEngine,
        val tts: FakeTtsManager,
        val audioFocus: FakeAudioFocusController,
        val settings: MutableStateFlow<VoiceSettings>,
        val submittedTranscripts: MutableList<String>,
        val auditCodes: MutableList<Pair<AuditLevel, String>>,
        var nowMs: Long,
        var aiCancelCount: Int,
        var controller: VoiceSessionController,
    )

    private fun TestScope.createHarness(
        initialSettings: VoiceSettings = VoiceSettings(),
        aiHandler: suspend (String) -> VoiceAiTurnOutcome = { text ->
            VoiceAiTurnOutcome.Completed("c1", "Reply for $text")
        },
    ): Harness {
        val trace = mutableListOf<String>()
        val speech = FakeSpeechEngine(trace)
        val tts = FakeTtsManager(trace)
        val audioFocus = FakeAudioFocusController(trace)
        val settings = MutableStateFlow(initialSettings)
        val submitted = mutableListOf<String>()
        val audits = mutableListOf<Pair<AuditLevel, String>>()
        val harness = Harness(
            trace = trace,
            speech = speech,
            tts = tts,
            audioFocus = audioFocus,
            settings = settings,
            submittedTranscripts = submitted,
            auditCodes = audits,
            nowMs = 1_000L,
            aiCancelCount = 0,
            controller = VoiceSessionController(
                scope = backgroundScope,
                speechEngine = speech,
                ttsManager = tts,
                audioFocusController = audioFocus,
                voiceSettingsFlow = settings,
                onSubmitTranscriptToAi = { prompt ->
                    submitted.add(prompt)
                    aiHandler(prompt)
                },
                onCancelAiTurn = { },
                onRecordAudit = { _, _, _ -> },
            ),
        )

        harness.controller = VoiceSessionController(
            scope = backgroundScope,
            speechEngine = speech,
            ttsManager = tts,
            audioFocusController = audioFocus,
            voiceSettingsFlow = settings,
            onSubmitTranscriptToAi = { prompt ->
                submitted.add(prompt)
                aiHandler(prompt)
            },
            onCancelAiTurn = { harness.aiCancelCount++ },
            onRecordAudit = { level, code, _ -> audits.add(level to code) },
            clockMillis = { harness.nowMs },
            bargeInSettleDelayMs = 10L,
            continuousRestartDelayMs = 50L,
            continuousMaxDurationMs = 10_000L,
            maxConsecutiveIdleTurns = 3,
            maxConsecutiveServiceErrors = 3,
            errorBackoffBaseMs = 100L,
        )
        return harness
    }

    // 1. State-machine transitions + manual review mode
    @Test
    fun `push to talk transitions cleanly through permission listen recognize AI speak and idle`() = runTest(UnconfinedTestDispatcher()) {
        val aiDeferred = CompletableDeferred<VoiceAiTurnOutcome>()
        val h = createHarness { aiDeferred.await() }
        h.speech.micPermissionGranted = false
        h.controller.onVoiceScreenEntered()

        assertEquals(VoiceSessionState.IDLE, h.controller.uiState.value.sessionState)

        h.controller.onMicOrBargeInTapped()
        assertEquals(VoiceSessionState.REQUESTING_PERMISSION, h.controller.uiState.value.sessionState)

        h.speech.micPermissionGranted = true
        h.controller.onPermissionResult(true)
        assertEquals(VoiceSessionState.LISTENING, h.controller.uiState.value.sessionState)

        // Tap mic to finish utterance
        h.controller.onMicOrBargeInTapped()
        assertEquals(VoiceSessionState.RECOGNIZING, h.controller.uiState.value.sessionState)
        assertEquals(1, h.speech.finishCount)

        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "What is HTTPS?"))
        runCurrent()
        assertEquals(VoiceSessionState.AI_PROCESSING, h.controller.uiState.value.sessionState)

        aiDeferred.complete(VoiceAiTurnOutcome.Completed("c1", "HTTPS encrypts web traffic."))
        runCurrent()
        assertEquals(VoiceSessionState.SPEAKING, h.controller.uiState.value.sessionState)
        assertEquals(1, h.tts.spokenBatches.size)

        h.tts.emitCompleted(1L)
        runCurrent()
        assertEquals(VoiceSessionState.IDLE, h.controller.uiState.value.sessionState)
    }

    @Test
    fun `when autoSend is false transcript pauses in REVIEWING_TRANSCRIPT until user sends`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness(
            initialSettings = VoiceSettings(autoSendAfterRecognition = false, speakResponses = false),
        )
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped()
        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "draft question"))
        runCurrent()

        assertEquals(VoiceSessionState.REVIEWING_TRANSCRIPT, h.controller.uiState.value.sessionState)
        assertEquals("draft question", h.controller.uiState.value.editableTranscript)
        assertEquals(0, h.submittedTranscripts.size)

        h.controller.updateEditableTranscript("edited question")
        h.controller.sendEditedTranscript()
        runCurrent()

        assertEquals(listOf("edited question"), h.submittedTranscripts)
        assertEquals(VoiceSessionState.IDLE, h.controller.uiState.value.sessionState)
    }

    // 2. Duplicate final-transcript prevention
    @Test
    fun `duplicate FinalResult events for same speech session trigger only one AI request`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness(initialSettings = VoiceSettings(speakResponses = false))
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped()

        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "Send once please"))
        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "Send once please"))
        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "Duplicate variant"))
        runCurrent()

        assertEquals(listOf("Send once please"), h.submittedTranscripts)
    }

    // 3. Repeated start/stop cycles without leaked session state
    @Test
    fun `repeated start and cancel cycles clean up old session IDs and preserve healthy restart`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness(initialSettings = VoiceSettings(speakResponses = false))
        h.controller.onVoiceScreenEntered()

        repeat(4) {
            h.controller.onMicOrBargeInTapped()
            assertEquals(VoiceSessionState.LISTENING, h.controller.uiState.value.sessionState)
            h.controller.cancelListening()
            assertEquals(VoiceSessionState.PAUSED, h.controller.uiState.value.sessionState)
        }

        // Stale event from earlier session #2 must be ignored
        h.controller.onMicOrBargeInTapped() // session #5
        h.speech.emit(SpeechEngineEvent.FinalResult(2L, "stale ghost transcript"))
        runCurrent()
        assertTrue(h.submittedTranscripts.isEmpty())

        h.speech.emit(SpeechEngineEvent.FinalResult(5L, "fresh fifth session"))
        runCurrent()
        assertEquals(listOf("fresh fifth session"), h.submittedTranscripts)
    }

    // 4. Cancellation during recognition
    @Test
    fun `cancelling during recognition releases recognizer preserves partial text and skips AI`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness()
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped()
        h.speech.emit(SpeechEngineEvent.PartialResult(1L, "partial Hindi query"))
        runCurrent()

        h.controller.cancelListening()
        runCurrent()

        assertEquals(VoiceSessionState.PAUSED, h.controller.uiState.value.sessionState)
        assertEquals("partial Hindi query", h.controller.uiState.value.editableTranscript)
        assertEquals(1, h.speech.cancelCount)
        assertTrue(h.submittedTranscripts.isEmpty())
        assertTrue(h.tts.spokenBatches.isEmpty())
    }

    // 5. Cancellation during AI streaming
    @Test
    fun `stopping during AI generation cancels turn and does not start TTS`() = runTest(UnconfinedTestDispatcher()) {
        val aiDeferred = CompletableDeferred<VoiceAiTurnOutcome>()
        val h = createHarness { aiDeferred.await() }
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped()
        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "tell me a story"))
        runCurrent()
        assertEquals(VoiceSessionState.AI_PROCESSING, h.controller.uiState.value.sessionState)

        h.controller.stopGeneratingAi()
        runCurrent()

        assertEquals(1, h.aiCancelCount)
        assertEquals(VoiceSessionState.PAUSED, h.controller.uiState.value.sessionState)
        assertTrue(h.tts.spokenBatches.isEmpty())
    }

    // 6. Stop Speaking clears queued utterances
    @Test
    fun `stopSpeaking interrupts active TTS playback clears focus and returns to IDLE`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness()
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped()
        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "hello"))
        runCurrent()
        assertEquals(VoiceSessionState.SPEAKING, h.controller.uiState.value.sessionState)
        val stopsBefore = h.tts.stopCount

        h.controller.stopSpeaking()
        runCurrent()

        assertEquals(stopsBefore + 1, h.tts.stopCount)
        assertFalse(h.tts.status.value.isSpeaking)
        assertFalse(h.audioFocus.hasFocus.value)
        assertEquals(VoiceSessionState.IDLE, h.controller.uiState.value.sessionState)
    }

    // 7. Barge-in stops TTS BEFORE starting listening
    @Test
    fun `barge in stops TTS strictly before opening SpeechRecognizer`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness()
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped()
        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "long answer"))
        runCurrent()
        assertEquals(VoiceSessionState.SPEAKING, h.controller.uiState.value.sessionState)

        h.trace.clear()
        h.controller.onMicOrBargeInTapped() // Barge-in while SPEAKING
        advanceTimeBy(20L)
        runCurrent()

        val stopIdx = h.trace.indexOf("tts.stopSpeaking")
        val listenIdx = h.trace.indexOf("speech.startListening")
        assertTrue("Expected tts.stopSpeaking to be called, trace=${h.trace}", stopIdx >= 0)
        assertTrue("Expected speech.startListening to be called, trace=${h.trace}", listenIdx >= 0)
        assertTrue(
            "Expected tts.stopSpeaking before speech.startListening, trace=${h.trace}",
            stopIdx < listenIdx,
        )
        assertEquals(VoiceSessionState.LISTENING, h.controller.uiState.value.sessionState)
    }

    // 8. Recognition error mapping
    @Test
    fun `VoiceErrorMapper maps all Android SpeechRecognizer failure modes accurately`() {
        assertEquals(VoiceRecognitionErrorCode.AUDIO_RECORDING, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_AUDIO).code)
        assertEquals(VoiceRecognitionErrorCode.CLIENT_CANCELLED, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_CLIENT).code)

        val perm = VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        assertEquals(VoiceRecognitionErrorCode.INSUFFICIENT_PERMISSION, perm.code)
        assertTrue(perm.isPermissionIssue)

        val timeout = VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        assertEquals(VoiceRecognitionErrorCode.NO_SPEECH_TIMEOUT, timeout.code)
        assertTrue(timeout.isTransientNoSpeech)

        val noMatch = VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(VoiceRecognitionErrorCode.NO_MATCH, noMatch.code)
        assertTrue(noMatch.isTransientNoSpeech)

        assertEquals(VoiceRecognitionErrorCode.NETWORK_UNAVAILABLE, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_NETWORK).code)
        assertEquals(VoiceRecognitionErrorCode.NETWORK_TIMEOUT, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT).code)
        assertEquals(VoiceRecognitionErrorCode.RECOGNIZER_BUSY, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY).code)
        assertEquals(VoiceRecognitionErrorCode.SERVER_ERROR, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_SERVER).code)
        assertEquals(VoiceRecognitionErrorCode.SERVER_ERROR, VoiceErrorMapper.mapAndroidError(11).code)

        val langNotSupported = VoiceErrorMapper.mapAndroidError(12)
        assertEquals(VoiceRecognitionErrorCode.LANGUAGE_UNAVAILABLE, langNotSupported.code)
        assertTrue(langNotSupported.isLanguageIssue)

        assertEquals(VoiceRecognitionErrorCode.LANGUAGE_UNAVAILABLE, VoiceErrorMapper.mapAndroidError(13).code)
        assertEquals(VoiceRecognitionErrorCode.TOO_MANY_REQUESTS, VoiceErrorMapper.mapAndroidError(10).code)
    }

    // 9. TTS text cleanup & chunk ordering
    @Test
    fun `TtsTextSanitizer strips Markdown summarizes code and JSON simplifies URLs and orders chunks`() {
        val raw = """
            # Daily Summary
            Here is **bold** `inline` text and [OpenAI Docs](https://platform.openai.com/docs/overview) or https://example.org/path?a=1.

            ```kotlin
            fun hello() = println("secret?")
            ```

            {"status":"ok","items":[{"id":1,"name":"alpha"},{"id":2,"name":"beta"}]}
        """.trimIndent()

        val result = TtsTextSanitizer.prepareForSpeech(raw, maxChunkChars = 90)
        assertFalse(result.spokenText.contains("#"))
        assertFalse(result.spokenText.contains("**"))
        assertFalse(result.spokenText.contains("```"))
        assertFalse(result.spokenText.contains("https://"))
        assertTrue(result.spokenText.contains("OpenAI Docs"))
        assertTrue(result.spokenText.contains("link to example.org"))
        assertTrue(result.spokenText.contains("Code snippet in kotlin shown on screen."))
        assertTrue(result.spokenText.contains("JSON data block shown on screen."))
        assertTrue(result.hadCodeBlocks)
        assertEquals("""fun hello() = println("secret?")""", result.extractedCodeText)

        // Verify chunk bounds and strict ordering
        val orderedSource = "First sentence is short. Second sentence explains step two. Third sentence completes the explanation. Fourth sentence wraps up cleanly."
        val chunks = TtsTextSanitizer.splitIntoBoundedChunks(orderedSource, maxChunkChars = 65)
        assertTrue(chunks.size >= 2)
        chunks.forEach { chunk -> assertTrue("Chunk exceeded 65 chars: ${chunk.length}", chunk.length <= 65) }
        val reassembled = chunks.joinToString(" ")
        assertEquals(orderedSource, reassembled)
    }

    // 10. Audio-focus loss & recovery + phone call blocking
    @Test
    fun `audio focus loss pauses active speech and phone call blocks TTS over call`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness(initialSettings = VoiceSettings(continuousModeEnabled = true))
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped()
        h.speech.emit(SpeechEngineEvent.FinalResult(1L, "start"))
        runCurrent()
        assertEquals(VoiceSessionState.SPEAKING, h.controller.uiState.value.sessionState)
        val stopsBefore = h.tts.stopCount

        h.audioFocus.emitEvent(AudioFocusEvent.Lost("Phone call took focus", isPermanent = false))
        runCurrent()
        assertEquals(VoiceSessionState.PAUSED, h.controller.uiState.value.sessionState)
        assertFalse(h.controller.uiState.value.continuousSessionActive)
        assertEquals(stopsBefore + 1, h.tts.stopCount)

        // Now test phone call active blocks TTS on a completed AI response
        h.audioFocus.phoneCallActive = true
        h.controller.updateEditableTranscript("check status")
        h.controller.sendEditedTranscript()
        runCurrent()
        assertEquals(VoiceSessionState.PAUSED, h.controller.uiState.value.sessionState)
        assertEquals("Phone call active", h.controller.uiState.value.statusHeadline)
    }

    // 11. Speech and TTS unavailable fallbacks
    @Test
    fun `unavailable speech and failing TTS fall back cleanly to text chat`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness()
        h.controller.onVoiceScreenEntered()
        h.speech.recognitionAvailable = false
        h.controller.onMicOrBargeInTapped()
        runCurrent()

        assertEquals(VoiceSessionState.UNAVAILABLE, h.controller.uiState.value.sessionState)
        assertTrue(h.controller.uiState.value.canTypeInstead)

        // Even with STT re-enabled, if TTS fails on speak, text reply remains visible safely
        h.speech.recognitionAvailable = true
        h.tts.failNextSpeak = true
        h.controller.updateEditableTranscript("hello")
        h.controller.sendEditedTranscript()
        runCurrent()

        assertEquals(VoiceSessionState.IDLE, h.controller.uiState.value.sessionState)
        assertEquals("Reply for hello", h.controller.uiState.value.lastAssistantPreview)
        assertNotNull(h.controller.uiState.value.statusDetail)
    }

    // 12. Continuous mode timeout, error cap, backoff & background stopping
    @Test
    fun `continuous mode caps consecutive silence stops after duration and stops when backgrounded`() = runTest(UnconfinedTestDispatcher()) {
        val h = createHarness(initialSettings = VoiceSettings(continuousModeEnabled = true))
        h.controller.onVoiceScreenEntered()
        h.controller.onMicOrBargeInTapped() // session 1
        assertEquals(VoiceSessionState.LISTENING, h.controller.uiState.value.sessionState)
        assertTrue(h.controller.uiState.value.continuousSessionActive)

        // Emit 3 consecutive NO_MATCH timeouts -> should auto-pause after maxConsecutiveIdleTurns (3)
        h.speech.emit(SpeechEngineEvent.Error(1L, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_NO_MATCH)))
        advanceTimeBy(120L)
        runCurrent()
        assertEquals(VoiceSessionState.LISTENING, h.controller.uiState.value.sessionState) // retry #1 -> session 2

        h.speech.emit(SpeechEngineEvent.Error(2L, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_NO_MATCH)))
        advanceTimeBy(120L)
        runCurrent()
        assertEquals(VoiceSessionState.LISTENING, h.controller.uiState.value.sessionState) // retry #2 -> session 3

        h.speech.emit(SpeechEngineEvent.Error(3L, VoiceErrorMapper.mapAndroidError(SpeechRecognizer.ERROR_NO_MATCH)))
        advanceTimeBy(500L)
        runCurrent()
        assertFalse(h.controller.uiState.value.continuousSessionActive)
        assertEquals(VoiceSessionState.PAUSED, h.controller.uiState.value.sessionState)

        // Restart continuous mode, complete a turn, exceed max duration -> stops automatically
        h.controller.onMicOrBargeInTapped() // session 4
        h.nowMs += 15_000L // past 10_000L max duration
        h.speech.emit(SpeechEngineEvent.FinalResult(4L, "last turn"))
        runCurrent()
        h.tts.emitCompleted(1L)
        advanceTimeBy(100L)
        runCurrent()
        assertFalse(h.controller.uiState.value.continuousSessionActive)
        assertEquals(VoiceSessionState.IDLE, h.controller.uiState.value.sessionState)

        // Restart continuous mode and verify backgrounding immediately releases microphone
        h.nowMs = 1_000L
        h.controller.onMicOrBargeInTapped() // session 5
        assertEquals(VoiceSessionState.LISTENING, h.controller.uiState.value.sessionState)
        h.controller.onAppForegroundChanged(false)
        runCurrent()
        assertEquals(VoiceSessionState.PAUSED, h.controller.uiState.value.sessionState)
        assertFalse(h.controller.uiState.value.continuousSessionActive)
        assertTrue(h.speech.cancelCount >= 1)
    }
}
