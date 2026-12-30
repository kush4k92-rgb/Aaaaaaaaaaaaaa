package com.example.domain.voice

import com.example.data.voice.AudioFocusController
import com.example.data.voice.AudioFocusEvent
import com.example.data.voice.SpeechEngineEvent
import com.example.data.voice.TtsPlaybackEvent
import com.example.data.voice.TtsSpeechManager
import com.example.data.voice.VoiceSpeechEngine
import com.example.domain.model.AuditLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface VoiceUiEffect {
    data object RequestMicrophonePermission : VoiceUiEffect
    data class OpenTextChatWithDraft(val draft: String) : VoiceUiEffect
    data object NavigateToProviders : VoiceUiEffect
}

/**
 * Orchestrates Phase 4 push-to-talk & optional bounded continuous voice conversations:
 * - State machine: IDLE -> REQUESTING_PERMISSION -> LISTENING -> RECOGNIZING ->
 *   (REVIEWING_TRANSCRIPT ->) AI_PROCESSING -> SPEAKING -> (IDLE or bounded LISTENING).
 * - Enforces barge-in ordering (always stops TTS before opening SpeechRecognizer).
 * - Prevents duplicate final transcript submissions and infinite error/timeout loops.
 * - Never logs private user transcripts or AI spoken text.
 */
class VoiceSessionController(
    private val scope: CoroutineScope,
    private val speechEngine: VoiceSpeechEngine,
    private val ttsManager: TtsSpeechManager,
    private val audioFocusController: AudioFocusController,
    private val voiceSettingsFlow: StateFlow<VoiceSettings>,
    private val onSubmitTranscriptToAi: suspend (String) -> VoiceAiTurnOutcome,
    private val onCancelAiTurn: () -> Unit,
    private val onRecordAudit: (AuditLevel, String, String) -> Unit,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val bargeInSettleDelayMs: Long = 80L,
    private val continuousRestartDelayMs: Long = 350L,
    private val continuousMaxDurationMs: Long = 5 * 60_000L,
    private val maxConsecutiveIdleTurns: Int = 3,
    private val maxConsecutiveServiceErrors: Int = 3,
    private val errorBackoffBaseMs: Long = 1_000L,
) {

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    val ttsStatus: StateFlow<TtsStatusSnapshot> = ttsManager.status

    private val _effects = MutableSharedFlow<VoiceUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<VoiceUiEffect> = _effects.asSharedFlow()

    private var currentSpeechSessionId: Long = 0L
    private var lastProcessedSpeechSessionId: Long = -1L
    private var activeTtsPlaybackId: Long = 0L
    private var pendingCodeBlockSpeech: String? = null

    private var isAppInForeground: Boolean = true
    private var isVoiceScreenVisible: Boolean = false
    private var continuousStartedAtMs: Long = 0L
    private var consecutiveIdleTurns: Int = 0
    private var consecutiveServiceErrors: Int = 0

    private var activeAiJob: Job? = null
    private var pendingListenJob: Job? = null

    init {
        observeSpeechEvents()
        observeTtsEvents()
        observeAudioFocusEvents()
    }

    fun onVoiceScreenEntered() {
        isVoiceScreenVisible = true
        isAppInForeground = true
        audioFocusController.registerDeviceRoutingMonitor()
        ttsManager.ensureInitialized(voiceSettingsFlow.value)
        _uiState.update {
            it.copy(activeAudioRouteLabel = audioFocusController.activeRouteLabel.value)
        }
    }

    fun onVoiceScreenLeft() {
        isVoiceScreenVisible = false
        stopContinuousSessionInternal(reason = null, keepIdleState = true)
        audioFocusController.unregisterDeviceRoutingMonitor()
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (!inForeground) {
            val state = _uiState.value.sessionState
            if (state == VoiceSessionState.LISTENING ||
                state == VoiceSessionState.RECOGNIZING ||
                state == VoiceSessionState.SPEAKING ||
                _uiState.value.continuousSessionActive
            ) {
                stopContinuousSessionInternal(
                    reason = "Voice session paused while app is in background.",
                    keepIdleState = false,
                )
            }
        }
    }

    fun onPermissionResult(granted: Boolean) {
        if (_uiState.value.sessionState != VoiceSessionState.REQUESTING_PERMISSION) return
        if (granted) {
            onRecordAudit(AuditLevel.SUCCESS, "MIC_GRANTED", "Microphone permission granted for voice mode")
            beginListeningSession(enableContinuousIfConfigured = true)
        } else {
            onRecordAudit(AuditLevel.ERROR, "MIC_DENIED", "Microphone permission denied")
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PERMISSION_DENIED,
                    statusHeadline = "Microphone permission needed",
                    statusDetail = "Allow microphone access to speak, or switch to typed chat anytime.",
                    continuousSessionActive = false,
                    canRetrySpeech = true,
                    canTypeInstead = true,
                )
            }
        }
    }

    /**
     * Primary mic / barge-in control:
     * - If SPEAKING: stops TTS first (barge-in), then starts listening after brief drain.
     * - If LISTENING: completes current utterance so user can tap-to-finish reliably.
     * - Otherwise: requests mic permission if missing, checks availability, and listens.
     */
    fun onMicOrBargeInTapped() {
        val current = _uiState.value.sessionState
        when (current) {
            VoiceSessionState.LISTENING -> {
                val sid = currentSpeechSessionId
                if (sid != 0L) {
                    _uiState.update {
                        it.copy(
                            sessionState = VoiceSessionState.RECOGNIZING,
                            statusHeadline = "Processing speech…",
                            rmsDb = 0f,
                        )
                    }
                    speechEngine.finishListening(sid)
                }
            }
            VoiceSessionState.SPEAKING -> {
                bargeInStopTtsThenListen()
            }
            VoiceSessionState.REQUESTING_PERMISSION,
            VoiceSessionState.AI_PROCESSING,
            VoiceSessionState.RECOGNIZING,
            -> {
                // Ignore double-tap while permission dialog, speech finalizer, or AI turn is active
            }
            VoiceSessionState.IDLE,
            VoiceSessionState.REVIEWING_TRANSCRIPT,
            VoiceSessionState.PAUSED,
            VoiceSessionState.PERMISSION_DENIED,
            VoiceSessionState.UNAVAILABLE,
            VoiceSessionState.ERROR,
            -> {
                consecutiveIdleTurns = 0
                consecutiveServiceErrors = 0
                requestPermissionOrStartListening()
            }
        }
    }

    fun cancelListening() {
        pendingListenJob?.cancel()
        currentSpeechSessionId = 0L
        speechEngine.cancelAndRelease()
        audioFocusController.abandonFocus()
        val preserved = _uiState.value.partialTranscript.ifBlank { _uiState.value.editableTranscript }
        onRecordAudit(AuditLevel.INFO, "VOICE_LISTEN_CANCELLED", "Cancelled active speech recognition")
        _uiState.update {
            it.copy(
                sessionState = VoiceSessionState.PAUSED,
                rmsDb = 0f,
                editableTranscript = preserved,
                statusHeadline = "Listening cancelled",
                statusDetail = if (preserved.isNotBlank()) "Partial transcript preserved below." else null,
                continuousSessionActive = false,
                canRetrySpeech = true,
                canTypeInstead = true,
            )
        }
    }

    fun stopSpeaking() {
        pendingListenJob?.cancel()
        activeTtsPlaybackId = 0L
        ttsManager.stopSpeaking()
        audioFocusController.abandonFocus()
        onRecordAudit(AuditLevel.INFO, "VOICE_TTS_STOPPED", "Stopped assistant voice playback")
        _uiState.update {
            it.copy(
                sessionState = VoiceSessionState.IDLE,
                statusHeadline = "Speech stopped",
                statusDetail = null,
                continuousSessionActive = false,
                audioFocusHeld = false,
                canRetrySpeech = true,
            )
        }
    }

    fun stopGeneratingAi() {
        activeAiJob?.cancel()
        onCancelAiTurn()
        ttsManager.stopSpeaking()
        audioFocusController.abandonFocus()
        _uiState.update {
            it.copy(
                sessionState = VoiceSessionState.PAUSED,
                statusHeadline = "Response stopped",
                statusDetail = "You can retry or type a follow-up in chat.",
                continuousSessionActive = false,
                audioFocusHeld = false,
                canRetrySpeech = true,
                canRetryAi = it.editableTranscript.isNotBlank(),
            )
        }
    }

    fun stopContinuousSession() {
        stopContinuousSessionInternal(reason = "Continuous voice session stopped.", keepIdleState = true)
    }

    fun updateEditableTranscript(text: String) {
        _uiState.update { it.copy(editableTranscript = text) }
    }

    fun sendEditedTranscript() {
        val cleaned = _uiState.value.editableTranscript.trim()
        if (cleaned.isEmpty()) return
        if (_uiState.value.sessionState == VoiceSessionState.AI_PROCESSING) return
        dispatchTranscriptToAi(cleaned)
    }

    fun retryLastAiTranscript() {
        val cleaned = _uiState.value.editableTranscript.trim()
        if (cleaned.isEmpty() || _uiState.value.sessionState == VoiceSessionState.AI_PROCESSING) return
        dispatchTranscriptToAi(cleaned)
    }

    fun readPendingCodeBlockAloud() {
        val codeText = pendingCodeBlockSpeech ?: return
        if (audioFocusController.isPhoneCallOrRingtoneActive()) {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PAUSED,
                    statusHeadline = "Phone call active",
                    statusDetail = "Cannot play speech during a phone call.",
                )
            }
            return
        }
        if (!audioFocusController.requestTransientFocus()) {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PAUSED,
                    statusHeadline = "Audio focus unavailable",
                    statusDetail = "Another app controls audio focus.",
                )
            }
            return
        }
        val chunks = TtsTextSanitizer.splitIntoBoundedChunks(codeText)
        if (chunks.isEmpty()) return
        activeTtsPlaybackId = ttsManager.speakChunks(chunks, voiceSettingsFlow.value) ?: 0L
        if (activeTtsPlaybackId != 0L) {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.SPEAKING,
                    statusHeadline = "Reading code snippet…",
                    statusDetail = null,
                    audioFocusHeld = true,
                )
            }
        }
    }

    fun switchToTypedChat() {
        val draft = _uiState.value.editableTranscript.ifBlank { _uiState.value.partialTranscript }
        stopContinuousSessionInternal(reason = null, keepIdleState = true)
        _effects.tryEmit(VoiceUiEffect.OpenTextChatWithDraft(draft))
    }

    fun openProvidersFromVoiceError() {
        stopContinuousSessionInternal(reason = null, keepIdleState = true)
        _effects.tryEmit(VoiceUiEffect.NavigateToProviders)
    }

    private fun bargeInStopTtsThenListen() {
        pendingListenJob?.cancel()
        activeTtsPlaybackId = 0L
        // Barge-in order invariant: stop TTS FIRST before starting SpeechRecognizer
        ttsManager.stopSpeaking()
        audioFocusController.abandonFocus()
        onRecordAudit(AuditLevel.INFO, "VOICE_BARGE_IN", "Interrupted TTS playback to start voice input")

        pendingListenJob = scope.launch {
            if (bargeInSettleDelayMs > 0L) {
                delay(bargeInSettleDelayMs)
            }
            consecutiveIdleTurns = 0
            consecutiveServiceErrors = 0
            requestPermissionOrStartListening()
        }
    }

    private fun requestPermissionOrStartListening() {
        if (audioFocusController.isPhoneCallOrRingtoneActive()) {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PAUSED,
                    statusHeadline = "Phone call in progress",
                    statusDetail = "Microphone input is paused during calls.",
                    continuousSessionActive = false,
                    canRetrySpeech = true,
                )
            }
            return
        }

        if (!speechEngine.hasMicrophonePermission()) {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.REQUESTING_PERMISSION,
                    statusHeadline = "Requesting microphone access…",
                    statusDetail = "Used only when Voice Mic is active.",
                    canRetrySpeech = true,
                )
            }
            _effects.tryEmit(VoiceUiEffect.RequestMicrophonePermission)
            return
        }

        if (!speechEngine.isRecognitionAvailable()) {
            onRecordAudit(AuditLevel.ERROR, "STT_UNAVAILABLE", "Android SpeechRecognizer unavailable")
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.UNAVAILABLE,
                    statusHeadline = "Speech recognition unavailable",
                    statusDetail = "No speech service is available on this device. Use text chat anytime.",
                    continuousSessionActive = false,
                    canRetrySpeech = false,
                    canTypeInstead = true,
                )
            }
            return
        }

        beginListeningSession(enableContinuousIfConfigured = true)
    }

    private fun beginListeningSession(enableContinuousIfConfigured: Boolean) {
        if (!isAppInForeground) return

        // Safety: never start listening while TTS is speaking
        ttsManager.stopSpeaking()
        activeTtsPlaybackId = 0L

        val settings = voiceSettingsFlow.value
        val continuousOn = if (enableContinuousIfConfigured && settings.continuousModeEnabled) {
            if (!_uiState.value.continuousSessionActive) {
                continuousStartedAtMs = clockMillis()
            }
            true
        } else {
            _uiState.value.continuousSessionActive && settings.continuousModeEnabled
        }

        audioFocusController.requestTransientFocus()
        val sessionId = speechEngine.startListening(settings.language)
        if (sessionId != null) {
            currentSpeechSessionId = sessionId
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.LISTENING,
                    partialTranscript = "",
                    rmsDb = 0f,
                    statusHeadline = "Listening…",
                    statusDetail = if (settings.language.isBestEffort) {
                        "Hinglish (Best Effort) · Tap Mic again to send"
                    } else {
                        "${settings.language.displayName} · Tap Mic again to send"
                    },
                    showConfigureProviderAction = false,
                    continuousSessionActive = continuousOn,
                    continuousPauseReason = null,
                    audioFocusHeld = audioFocusController.hasFocus.value,
                    canRetrySpeech = false,
                    canRetryAi = false,
                )
            }
            onRecordAudit(
                AuditLevel.WORKING,
                "VOICE_LISTEN_START",
                "Started push-to-talk (${settings.language.id}, continuous=$continuousOn)",
            )
        }
    }

    private fun observeSpeechEvents() {
        scope.launch {
            speechEngine.events.collect { event ->
                when (event) {
                    is SpeechEngineEvent.Ready -> {
                        if (event.sessionId == currentSpeechSessionId) {
                            _uiState.update {
                                it.copy(
                                    sessionState = VoiceSessionState.LISTENING,
                                    statusHeadline = "Listening…",
                                )
                            }
                        }
                    }
                    is SpeechEngineEvent.RmsChanged -> {
                        if (event.sessionId == currentSpeechSessionId &&
                            _uiState.value.sessionState == VoiceSessionState.LISTENING
                        ) {
                            _uiState.update { it.copy(rmsDb = event.rmsDb.coerceIn(0f, 12f)) }
                        }
                    }
                    is SpeechEngineEvent.PartialResult -> {
                        if (event.sessionId == currentSpeechSessionId) {
                            _uiState.update {
                                it.copy(
                                    partialTranscript = event.text,
                                    editableTranscript = event.text,
                                )
                            }
                        }
                    }
                    is SpeechEngineEvent.EndOfSpeech -> {
                        if (event.sessionId == currentSpeechSessionId &&
                            _uiState.value.sessionState == VoiceSessionState.LISTENING
                        ) {
                            _uiState.update {
                                it.copy(
                                    sessionState = VoiceSessionState.RECOGNIZING,
                                    rmsDb = 0f,
                                    statusHeadline = "Processing speech…",
                                )
                            }
                        }
                    }
                    is SpeechEngineEvent.FinalResult -> {
                        handleFinalTranscript(event.sessionId, event.text)
                    }
                    is SpeechEngineEvent.Error -> {
                        handleRecognitionFailure(event.sessionId, event.failure)
                    }
                }
            }
        }
    }

    private fun handleFinalTranscript(sessionId: Long, rawText: String) {
        if (sessionId != currentSpeechSessionId) return
        if (sessionId == lastProcessedSpeechSessionId) return
        lastProcessedSpeechSessionId = sessionId
        currentSpeechSessionId = 0L

        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) {
            handleRecognitionFailure(
                sessionId = sessionId,
                failure = VoiceRecognitionFailure(
                    code = VoiceRecognitionErrorCode.NO_MATCH,
                    rawAndroidErrorCode = 7,
                    title = "No speech recognized",
                    message = "Nothing was captured. Try speaking again or type instead.",
                    shouldBackoffInContinuous = false,
                    isTransientNoSpeech = true,
                ),
            )
            return
        }

        consecutiveIdleTurns = 0
        consecutiveServiceErrors = 0
        onRecordAudit(AuditLevel.SUCCESS, "VOICE_STT_FINAL", "Captured speech transcript (len=${cleaned.length})")

        val settings = voiceSettingsFlow.value
        _uiState.update {
            it.copy(
                partialTranscript = cleaned,
                editableTranscript = cleaned,
                rmsDb = 0f,
            )
        }

        if (settings.autoSendAfterRecognition) {
            dispatchTranscriptToAi(cleaned)
        } else {
            audioFocusController.abandonFocus()
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.REVIEWING_TRANSCRIPT,
                    statusHeadline = "Review transcript",
                    statusDetail = "Edit below if needed, then tap Send to AI.",
                    audioFocusHeld = false,
                    canRetrySpeech = true,
                    canTypeInstead = true,
                )
            }
        }
    }

    private fun handleRecognitionFailure(sessionId: Long, failure: VoiceRecognitionFailure) {
        if (sessionId != 0L && currentSpeechSessionId != 0L && sessionId != currentSpeechSessionId) {
            return
        }
        currentSpeechSessionId = 0L
        audioFocusController.abandonFocus()

        val preservedPartial = _uiState.value.partialTranscript.ifBlank { _uiState.value.editableTranscript }
        onRecordAudit(AuditLevel.ERROR, "VOICE_STT_${failure.code.name}", failure.title)

        // If continuous mode is active and failure is transient no-speech/retryable, handle with bounded limits
        val isContinuous = _uiState.value.continuousSessionActive &&
            voiceSettingsFlow.value.continuousModeEnabled &&
            isAppInForeground &&
            isVoiceScreenVisible

        if (failure.isPermissionIssue) {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PERMISSION_DENIED,
                    rmsDb = 0f,
                    editableTranscript = preservedPartial,
                    statusHeadline = failure.title,
                    statusDetail = failure.message,
                    continuousSessionActive = false,
                    audioFocusHeld = false,
                    canRetrySpeech = true,
                    canTypeInstead = true,
                )
            }
            return
        }

        if (isContinuous && failure.isTransientNoSpeech) {
            consecutiveIdleTurns++
            if (consecutiveIdleTurns < maxConsecutiveIdleTurns && !hasContinuousTimedOut()) {
                _uiState.update {
                    it.copy(
                        sessionState = VoiceSessionState.PAUSED,
                        rmsDb = 0f,
                        editableTranscript = preservedPartial,
                        statusHeadline = failure.title,
                        statusDetail = "Listening again shortly (${consecutiveIdleTurns}/$maxConsecutiveIdleTurns)…",
                        audioFocusHeld = false,
                    )
                }
                scheduleContinuousRestart(delayMs = errorBackoffBaseMs)
                return
            } else {
                _uiState.update {
                    it.copy(
                        sessionState = VoiceSessionState.PAUSED,
                        rmsDb = 0f,
                        editableTranscript = preservedPartial,
                        statusHeadline = "Continuous voice paused",
                        statusDetail = "Paused after repeated inactivity. Tap Mic to resume or type instead.",
                        continuousSessionActive = false,
                        continuousPauseReason = "Inactivity timeout",
                        audioFocusHeld = false,
                        canRetrySpeech = true,
                        canTypeInstead = true,
                    )
                }
                return
            }
        }

        if (isContinuous && failure.shouldBackoffInContinuous &&
            failure.code != VoiceRecognitionErrorCode.LANGUAGE_UNAVAILABLE &&
            failure.code != VoiceRecognitionErrorCode.TOO_MANY_REQUESTS
        ) {
            consecutiveServiceErrors++
            if (consecutiveServiceErrors < maxConsecutiveServiceErrors && !hasContinuousTimedOut()) {
                val backoffMs = errorBackoffBaseMs * (1L shl (consecutiveServiceErrors - 1))
                _uiState.update {
                    it.copy(
                        sessionState = VoiceSessionState.ERROR,
                        rmsDb = 0f,
                        editableTranscript = preservedPartial,
                        statusHeadline = failure.title,
                        statusDetail = "${failure.message} Retrying (${consecutiveServiceErrors}/$maxConsecutiveServiceErrors)…",
                        audioFocusHeld = false,
                        canRetrySpeech = true,
                    )
                }
                scheduleContinuousRestart(delayMs = backoffMs)
                return
            }
        }

        _uiState.update {
            it.copy(
                sessionState = if (failure.code == VoiceRecognitionErrorCode.SERVICE_UNAVAILABLE) {
                    VoiceSessionState.UNAVAILABLE
                } else {
                    VoiceSessionState.ERROR
                },
                rmsDb = 0f,
                editableTranscript = preservedPartial,
                statusHeadline = failure.title,
                statusDetail = failure.message,
                continuousSessionActive = false,
                audioFocusHeld = false,
                canRetrySpeech = failure.code != VoiceRecognitionErrorCode.SERVICE_UNAVAILABLE,
                canTypeInstead = true,
            )
        }
    }

    private fun dispatchTranscriptToAi(transcript: String) {
        if (transcript.isBlank()) return
        activeAiJob?.cancel()
        pendingCodeBlockSpeech = null
        activeAiJob = scope.launch {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.AI_PROCESSING,
                    editableTranscript = transcript,
                    statusHeadline = "Waiting for AI…",
                    statusDetail = "Sending transcript to active provider",
                    showConfigureProviderAction = false,
                    canRetrySpeech = false,
                    canRetryAi = false,
                )
            }

            try {
                when (val outcome = onSubmitTranscriptToAi(transcript)) {
                    is VoiceAiTurnOutcome.Completed -> {
                        handleAiCompleted(outcome.responseText)
                    }
                    is VoiceAiTurnOutcome.Failed -> {
                        audioFocusController.abandonFocus()
                        _uiState.update {
                            it.copy(
                                sessionState = VoiceSessionState.ERROR,
                                statusHeadline = "AI request failed",
                                statusDetail = outcome.errorMessage,
                                continuousSessionActive = false,
                                audioFocusHeld = false,
                                canRetrySpeech = true,
                                canRetryAi = outcome.canRetry,
                                canTypeInstead = true,
                            )
                        }
                    }
                    VoiceAiTurnOutcome.MissingProvider -> {
                        audioFocusController.abandonFocus()
                        _uiState.update {
                            it.copy(
                                sessionState = VoiceSessionState.ERROR,
                                statusHeadline = "Configure AI Provider",
                                statusDetail = "No active AI provider is set. Your transcript is preserved.",
                                showConfigureProviderAction = true,
                                continuousSessionActive = false,
                                audioFocusHeld = false,
                                canRetrySpeech = true,
                                canRetryAi = false,
                            )
                        }
                    }
                    VoiceAiTurnOutcome.Cancelled -> {
                        audioFocusController.abandonFocus()
                        _uiState.update {
                            it.copy(
                                sessionState = VoiceSessionState.PAUSED,
                                statusHeadline = "Generation stopped",
                                statusDetail = "Response cancelled. Tap Mic or Retry.",
                                continuousSessionActive = false,
                                audioFocusHeld = false,
                                canRetrySpeech = true,
                                canRetryAi = true,
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    audioFocusController.abandonFocus()
                }
                throw ce
            }
        }
    }

    private fun handleAiCompleted(responseText: String) {
        val settings = voiceSettingsFlow.value
        val sanitized = TtsTextSanitizer.prepareForSpeech(responseText)
        pendingCodeBlockSpeech = sanitized.extractedCodeText

        val nextTurnCount = _uiState.value.continuousTurnCount + 1

        if (!settings.speakResponses || sanitized.chunks.isEmpty()) {
            audioFocusController.abandonFocus()
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.IDLE,
                    lastAssistantPreview = responseText,
                    hasSpokenCodeBlock = sanitized.hadCodeBlocks,
                    statusHeadline = "Reply ready",
                    statusDetail = if (!settings.speakResponses) "Spoken responses turned off in Voice Settings." else null,
                    continuousTurnCount = nextTurnCount,
                    continuousSessionActive = false,
                    audioFocusHeld = false,
                    canRetrySpeech = true,
                )
            }
            return
        }

        if (audioFocusController.isPhoneCallOrRingtoneActive()) {
            audioFocusController.abandonFocus()
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PAUSED,
                    lastAssistantPreview = responseText,
                    hasSpokenCodeBlock = sanitized.hadCodeBlocks,
                    statusHeadline = "Phone call active",
                    statusDetail = "Spoken output skipped during phone call. Reply shown in chat.",
                    continuousSessionActive = false,
                    audioFocusHeld = false,
                    canRetrySpeech = true,
                )
            }
            return
        }

        if (audioFocusController.isDeviceSilentOrDndForSpeech()) {
            audioFocusController.abandonFocus()
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PAUSED,
                    lastAssistantPreview = responseText,
                    hasSpokenCodeBlock = sanitized.hadCodeBlocks,
                    statusHeadline = "Silent / Do Not Disturb",
                    statusDetail = "Spoken output skipped due to silent mode. Reply shown in chat.",
                    continuousSessionActive = false,
                    audioFocusHeld = false,
                    canRetrySpeech = true,
                )
            }
            return
        }

        if (!audioFocusController.requestTransientFocus()) {
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.PAUSED,
                    lastAssistantPreview = responseText,
                    hasSpokenCodeBlock = sanitized.hadCodeBlocks,
                    statusHeadline = "Audio focus unavailable",
                    statusDetail = "Another app controls audio. Reply shown as text.",
                    continuousSessionActive = false,
                    audioFocusHeld = false,
                    canRetrySpeech = true,
                )
            }
            return
        }

        val playbackId = ttsManager.speakChunks(sanitized.chunks, settings)
        if (playbackId == null) {
            audioFocusController.abandonFocus()
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.IDLE,
                    lastAssistantPreview = responseText,
                    hasSpokenCodeBlock = sanitized.hadCodeBlocks,
                    statusHeadline = "Text reply ready",
                    statusDetail = ttsManager.status.value.fallbackNotice ?: "TTS unavailable on this device.",
                    continuousSessionActive = false,
                    audioFocusHeld = false,
                    canRetrySpeech = true,
                )
            }
        } else {
            activeTtsPlaybackId = playbackId
            onRecordAudit(AuditLevel.WORKING, "VOICE_TTS_STARTED", "Speaking reply (chunks=${sanitized.chunks.size})")
            _uiState.update {
                it.copy(
                    sessionState = VoiceSessionState.SPEAKING,
                    lastAssistantPreview = responseText,
                    hasSpokenCodeBlock = sanitized.hadCodeBlocks,
                    statusHeadline = "Speaking…",
                    statusDetail = ttsManager.status.value.fallbackNotice,
                    continuousTurnCount = nextTurnCount,
                    audioFocusHeld = true,
                    canRetrySpeech = false,
                )
            }
        }
    }

    private fun observeTtsEvents() {
        scope.launch {
            ttsManager.events.collect { event ->
                when (event) {
                    is TtsPlaybackEvent.Started -> Unit
                    is TtsPlaybackEvent.Completed -> {
                        if (event.playbackId != activeTtsPlaybackId) return@collect
                        activeTtsPlaybackId = 0L
                        audioFocusController.abandonFocus()
                        onRecordAudit(AuditLevel.SUCCESS, "VOICE_TTS_COMPLETED", "Completed spoken response")

                        val canContinue = _uiState.value.continuousSessionActive &&
                            voiceSettingsFlow.value.continuousModeEnabled &&
                            isAppInForeground &&
                            isVoiceScreenVisible &&
                            !audioFocusController.isPhoneCallOrRingtoneActive() &&
                            !hasContinuousTimedOut()

                        if (canContinue) {
                            scheduleContinuousRestart(delayMs = continuousRestartDelayMs)
                        } else {
                            val timedOut = _uiState.value.continuousSessionActive && hasContinuousTimedOut()
                            _uiState.update {
                                it.copy(
                                    sessionState = VoiceSessionState.IDLE,
                                    statusHeadline = if (timedOut) "Continuous session timed out" else "Ready",
                                    statusDetail = if (timedOut) "Reached max continuous voice session duration." else null,
                                    continuousSessionActive = false,
                                    audioFocusHeld = false,
                                    canRetrySpeech = true,
                                )
                            }
                        }
                    }
                    is TtsPlaybackEvent.Stopped -> {
                        if (event.playbackId == activeTtsPlaybackId) {
                            activeTtsPlaybackId = 0L
                            audioFocusController.abandonFocus()
                        }
                    }
                    is TtsPlaybackEvent.Error -> {
                        if (event.playbackId != activeTtsPlaybackId) return@collect
                        activeTtsPlaybackId = 0L
                        audioFocusController.abandonFocus()
                        _uiState.update {
                            it.copy(
                                sessionState = VoiceSessionState.IDLE,
                                statusHeadline = "Speech output failed",
                                statusDetail = event.message,
                                continuousSessionActive = false,
                                audioFocusHeld = false,
                                canRetrySpeech = true,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun observeAudioFocusEvents() {
        scope.launch {
            audioFocusController.events.collect { event ->
                when (event) {
                    is AudioFocusEvent.Lost,
                    is AudioFocusEvent.CallActive,
                    -> {
                        val reason = when (event) {
                            is AudioFocusEvent.Lost -> event.reason
                            is AudioFocusEvent.CallActive -> event.reason
                            else -> "Audio interrupted"
                        }
                        val state = _uiState.value.sessionState
                        if (state == VoiceSessionState.LISTENING ||
                            state == VoiceSessionState.RECOGNIZING ||
                            state == VoiceSessionState.SPEAKING ||
                            _uiState.value.continuousSessionActive
                        ) {
                            stopContinuousSessionInternal(reason = reason, keepIdleState = false)
                        }
                    }
                    AudioFocusEvent.Gained -> {
                        _uiState.update { it.copy(audioFocusHeld = true) }
                    }
                    is AudioFocusEvent.RouteChanged -> {
                        _uiState.update { it.copy(activeAudioRouteLabel = event.label) }
                    }
                }
            }
        }
    }

    private fun scheduleContinuousRestart(delayMs: Long) {
        pendingListenJob?.cancel()
        pendingListenJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (_uiState.value.continuousSessionActive &&
                voiceSettingsFlow.value.continuousModeEnabled &&
                isAppInForeground &&
                isVoiceScreenVisible &&
                !hasContinuousTimedOut()
            ) {
                beginListeningSession(enableContinuousIfConfigured = false)
            } else {
                stopContinuousSessionInternal(reason = "Continuous voice session ended.", keepIdleState = true)
            }
        }
    }

    private fun stopContinuousSessionInternal(reason: String?, keepIdleState: Boolean) {
        pendingListenJob?.cancel()
        currentSpeechSessionId = 0L
        activeTtsPlaybackId = 0L
        speechEngine.cancelAndRelease()
        ttsManager.stopSpeaking()
        audioFocusController.abandonFocus()

        _uiState.update {
            it.copy(
                sessionState = if (keepIdleState) VoiceSessionState.IDLE else VoiceSessionState.PAUSED,
                rmsDb = 0f,
                statusHeadline = reason ?: if (keepIdleState) "" else "Paused",
                statusDetail = null,
                continuousSessionActive = false,
                continuousPauseReason = reason,
                audioFocusHeld = false,
                canRetrySpeech = true,
            )
        }
    }

    private fun hasContinuousTimedOut(): Boolean {
        if (continuousStartedAtMs <= 0L) return false
        return (clockMillis() - continuousStartedAtMs) >= continuousMaxDurationMs
    }
}
