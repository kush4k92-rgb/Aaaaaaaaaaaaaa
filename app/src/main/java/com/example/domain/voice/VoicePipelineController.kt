package com.example.domain.voice

import com.example.data.voice.AudioFocusController
import com.example.data.voice.AudioFocusEvent
import com.example.data.voice.PlaybackOutcome
import com.example.data.voice.RecordedAudioResult
import com.example.data.voice.RecordingStartOutcome
import com.example.data.voice.VoiceAdapterRegistry
import com.example.data.voice.VoiceApiAudioPlayer
import com.example.data.voice.VoiceAudioRecorder
import com.example.domain.model.AuditLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface VoiceUiEffect {
    data object RequestMicrophonePermission : VoiceUiEffect
    data class OpenTextChatWithDraft(val draft: String) : VoiceUiEffect
    data object NavigateToProviders : VoiceUiEffect
}

/**
 * Orchestrates the end-to-end API Voice Pipeline:
 *
 * MIC RECORDING (AudioRecord WAV)
 *   → API SPEECH-TO-TEXT (configured STT adapter)
 *   → TRANSCRIPT (editable or auto-sent)
 *   → EXISTING PHASE 3 CHAT PROVIDER
 *   → AI TEXT RESPONSE
 *   → API TEXT-TO-SPEECH (configured TTS adapter)
 *   → DECODE & PLAY RETURNED API AUDIO (AudioTrack / MediaPlayer)
 *
 * Guarantees:
 * - Zero Android SpeechRecognizer or Android TextToSpeech usage.
 * - Zero silent fallbacks to phone voice or fake audio.
 * - First-use privacy disclosure dialogs before first STT upload and TTS synthesis.
 * - Preserved temp WAV recording on STT failure for explicit Retry Transcription.
 * - Ordered single-playback multi-segment synthesis with full cancellation propagation.
 * - Zero logging of raw audio, Base64 payloads, transcripts, or API keys.
 */
class VoicePipelineController(
    private val scope: CoroutineScope,
    private val recorder: VoiceAudioRecorder,
    private val player: VoiceApiAudioPlayer,
    private val audioFocusController: AudioFocusController,
    private val adapterRegistry: VoiceAdapterRegistry,
    private val settingsFlow: StateFlow<ApiVoiceSettingsBundle>,
    private val resolveSttCredentials: suspend (SttProviderConfig) -> ResolvedVoiceCredentials,
    private val resolveTtsCredentials: suspend (TtsProviderConfig) -> ResolvedVoiceCredentials,
    private val hasMicPermission: () -> Boolean,
    private val onSubmitTranscriptToAi: suspend (String) -> VoiceAiTurnOutcome,
    private val onCancelAiTurn: () -> Unit,
    private val onAcceptSttPrivacy: () -> Unit,
    private val onAcceptTtsPrivacy: () -> Unit,
    private val onRecordAudit: (level: AuditLevel, code: String, message: String) -> Unit,
) {
    private val _uiState = MutableStateFlow(
        ApiVoiceUiState(maxRecordingSec = settingsFlow.value.behavior.maxRecordingDurationSeconds),
    )
    val uiState: StateFlow<ApiVoiceUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<VoiceUiEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<VoiceUiEffect> = _effects.asSharedFlow()

    private val _sttTestStatus = MutableStateFlow(VoiceTestStatus())
    val sttTestStatus: StateFlow<VoiceTestStatus> = _sttTestStatus.asStateFlow()

    private val _ttsTestStatus = MutableStateFlow(VoiceTestStatus())
    val ttsTestStatus: StateFlow<VoiceTestStatus> = _ttsTestStatus.asStateFlow()

    private val _loadedTtsVoices = MutableStateFlow<List<TtsVoiceInfo>>(emptyList())
    val loadedTtsVoices: StateFlow<List<TtsVoiceInfo>> = _loadedTtsVoices.asStateFlow()

    private val _isLoadingVoices = MutableStateFlow(false)
    val isLoadingVoices: StateFlow<Boolean> = _isLoadingVoices.asStateFlow()

    private val _voicesLoadMessage = MutableStateFlow<String?>(null)
    val voicesLoadMessage: StateFlow<String?> = _voicesLoadMessage.asStateFlow()

    private var pipelineJob: Job? = null
    private var sttTestJob: Job? = null
    private var ttsTestJob: Job? = null

    private var preservedRecording: RecordedAudioResult? = null
    private var pendingTtsResponseText: String? = null
    private var pendingCodeBlockText: String? = null
    private var pendingActionAfterMicPermission: MicPermissionPurpose? = null
    private var isVoiceScreenVisible = false

    private enum class MicPermissionPurpose {
        CONVERSATION,
        SETTINGS_STT_TEST,
    }

    init {
        recorder.cleanupStaleTempFiles()
        player.cleanupStaleTempFiles()

        scope.launch {
            recorder.elapsedSeconds.collect { sec ->
                if (_uiState.value.state == VoicePipelineState.RECORDING) {
                    _uiState.update { it.copy(recordingElapsedSec = sec) }
                }
                if (_sttTestStatus.value.isRecordingSample) {
                    _sttTestStatus.update { it.copy(recordingElapsedSec = sec) }
                }
            }
        }

        scope.launch {
            recorder.rmsAmplitude.collect { amp ->
                if (_uiState.value.state == VoicePipelineState.RECORDING) {
                    _uiState.update { it.copy(rmsAmplitude = amp) }
                }
            }
        }

        scope.launch {
            audioFocusController.activeRouteLabel.collect { label ->
                _uiState.update { it.copy(activeAudioRouteLabel = label) }
            }
        }

        scope.launch {
            audioFocusController.events.collect { event ->
                handleAudioFocusEvent(event)
            }
        }
    }

    fun onVoiceScreenEntered() {
        isVoiceScreenVisible = true
        audioFocusController.registerDeviceRoutingMonitor()
        _uiState.update {
            it.copy(
                maxRecordingSec = settingsFlow.value.behavior.maxRecordingDurationSeconds,
                activeAudioRouteLabel = audioFocusController.activeRouteLabel.value,
            )
        }
    }

    fun onVoiceScreenLeft() {
        isVoiceScreenVisible = false
        val stopOnLeave = settingsFlow.value.behavior.stopAudioOnLeaveScreen
        if (recorder.isRecording.value) {
            recorder.cancelAndDelete()
        }
        if (stopOnLeave) {
            stopAll(clearTranscript = false, reason = "Voice screen closed")
            clearPreservedRecording()
        }
        audioFocusController.unregisterDeviceRoutingMonitor()
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        if (!inForeground) {
            if (recorder.isRecording.value) {
                stopAll(clearTranscript = false, reason = "Recording stopped when app moved to background")
            }
            if (settingsFlow.value.behavior.stopAudioOnLeaveScreen &&
                (_uiState.value.state == VoicePipelineState.PLAYING_API_AUDIO ||
                    _uiState.value.state == VoicePipelineState.BUFFERING_AUDIO)
            ) {
                pausePlayback("Paused when app moved to background.")
            }
        }
    }

    fun onPrimaryMicActionTapped() {
        when (_uiState.value.state) {
            VoicePipelineState.RECORDING -> finishRecordingAndProcess()
            VoicePipelineState.PLAYING_API_AUDIO,
            VoicePipelineState.BUFFERING_AUDIO,
            VoicePipelineState.SYNTHESIZING_SPEECH,
            -> {
                // Barge-in: stop API playback/synthesis cleanly before starting new recording
                stopPlaybackAndSynthesis()
                startRecordingTurn()
            }
            VoicePipelineState.AI_PROCESSING,
            VoicePipelineState.UPLOADING_AUDIO,
            VoicePipelineState.TRANSCRIBING,
            VoicePipelineState.REQUESTING_MIC_PERMISSION,
            -> Unit
            else -> startRecordingTurn()
        }
    }

    fun onPermissionResult(granted: Boolean) {
        val purpose = pendingActionAfterMicPermission ?: MicPermissionPurpose.CONVERSATION
        pendingActionAfterMicPermission = null

        if (!granted) {
            onRecordAudit(AuditLevel.INFO, "VOICE_MIC_DENIED", "Microphone permission denied by user")
            if (purpose == MicPermissionPurpose.SETTINGS_STT_TEST) {
                _sttTestStatus.value = VoiceTestStatus(
                    succeeded = false,
                    headline = "Microphone permission required",
                    detail = "Allow microphone access to record a live sample for STT testing.",
                )
            } else {
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.FAILED,
                        statusHeadline = "Microphone permission required",
                        statusDetail = "Allow microphone access or switch to typed chat.",
                        error = VoicePipelineError(
                            stage = VoiceStage.PERMISSION,
                            code = "MIC_PERMISSION_DENIED",
                            title = "Microphone access denied",
                            message = "viva needs Microphone permission to record your voice for the configured Speech-to-Text API.",
                            isRetryable = true,
                        ),
                    )
                }
            }
            return
        }

        when (purpose) {
            MicPermissionPurpose.CONVERSATION -> startRecordingTurn()
            MicPermissionPurpose.SETTINGS_STT_TEST -> startSttTestRecording()
        }
    }

    private fun startRecordingTurn() {
        if (audioFocusController.isPhoneCallOrRingtoneActive()) {
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.PAUSED,
                    statusHeadline = "Phone call in progress",
                    statusDetail = "Finish the call before recording voice audio.",
                    error = VoicePipelineError(
                        stage = VoiceStage.AUDIO_FOCUS,
                        code = "CALL_ACTIVE",
                        title = "Call in progress",
                        message = "Microphone recording is unavailable while a phone call or ringtone is active.",
                        isRetryable = true,
                        isInterrupted = true,
                    ),
                )
            }
            return
        }

        if (!hasMicPermission()) {
            pendingActionAfterMicPermission = MicPermissionPurpose.CONVERSATION
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.REQUESTING_MIC_PERMISSION,
                    statusHeadline = "Requesting microphone access…",
                    statusDetail = "Required to capture audio for API Speech-to-Text.",
                    error = null,
                )
            }
            _effects.tryEmit(VoiceUiEffect.RequestMicrophonePermission)
            return
        }

        val bundle = settingsFlow.value
        clearPreservedRecording()
        audioFocusController.abandonFocus()

        val maxSec = bundle.behavior.maxRecordingDurationSeconds
        val outcome = recorder.startRecording(
            maxDurationSeconds = maxSec,
            onMaxDurationReached = {
                if (_uiState.value.state == VoicePipelineState.RECORDING) {
                    finishRecordingAndProcess()
                }
            },
        )

        when (outcome) {
            RecordingStartOutcome.Started -> {
                onRecordAudit(
                    AuditLevel.WORKING,
                    "VOICE_RECORD_START",
                    "Started WAV mic recording (max ${maxSec}s, STT=${bundle.stt.providerType.id})",
                )
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.RECORDING,
                        statusHeadline = "Recording…",
                        statusDetail = "Tap stop when finished speaking",
                        recordingElapsedSec = 0,
                        maxRecordingSec = maxSec,
                        rmsAmplitude = 0f,
                        error = null,
                        activeApiVoiceBadge = null,
                        activePlaybackSegment = 0,
                        totalPlaybackSegments = 0,
                    )
                }
            }
            is RecordingStartOutcome.Failed -> {
                onRecordAudit(AuditLevel.ERROR, outcome.error.code, outcome.error.title)
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.FAILED,
                        statusHeadline = outcome.error.title,
                        statusDetail = outcome.error.message,
                        error = outcome.error,
                    )
                }
            }
        }
    }

    fun finishRecordingAndProcess() {
        if (!recorder.isRecording.value) return
        pipelineJob?.cancel()
        pipelineJob = scope.launch {
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.UPLOADING_AUDIO,
                    statusHeadline = "Preparing recording…",
                    statusDetail = null,
                    rmsAmplitude = 0f,
                )
            }

            val recorded = recorder.stopRecording()
            if (recorded == null || recorded.input.bytes.size <= 44) {
                recorded?.deleteTempFile()
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.IDLE,
                        statusHeadline = "Recording was empty",
                        statusDetail = "Hold still and try speaking again.",
                        error = null,
                    )
                }
                return@launch
            }

            preservedRecording = recorded
            _uiState.update { it.copy(hasPreservedRecordingForRetry = true) }

            val bundle = settingsFlow.value
            if (!bundle.behavior.sttPrivacyDisclosureAccepted) {
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.PAUSED,
                        statusHeadline = "Confirm audio upload",
                        statusDetail = "First-use disclosure required before sending mic audio to ${bundle.stt.providerType.displayName}.",
                        showSttPrivacyDialog = true,
                    )
                }
                return@launch
            }

            transcribePreservedRecording()
        }
    }

    fun confirmSttPrivacyAndUpload() {
        onAcceptSttPrivacy()
        _uiState.update { it.copy(showSttPrivacyDialog = false) }
        if (preservedRecording != null) {
            pipelineJob?.cancel()
            pipelineJob = scope.launch {
                transcribePreservedRecording()
            }
        } else {
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.IDLE,
                    statusHeadline = "",
                    statusDetail = null,
                )
            }
        }
    }

    fun declineSttPrivacyAndDiscard() {
        clearPreservedRecording()
        _uiState.update {
            it.copy(
                state = VoicePipelineState.IDLE,
                statusHeadline = "Audio discarded",
                statusDetail = "Recording was deleted without uploading.",
                showSttPrivacyDialog = false,
                error = null,
            )
        }
    }

    fun retryTranscription() {
        if (preservedRecording == null) return
        val bundle = settingsFlow.value
        if (!bundle.behavior.sttPrivacyDisclosureAccepted) {
            _uiState.update { it.copy(showSttPrivacyDialog = true) }
            return
        }
        pipelineJob?.cancel()
        pipelineJob = scope.launch {
            transcribePreservedRecording()
        }
    }

    fun discardPreservedRecording() {
        clearPreservedRecording()
        _uiState.update {
            it.copy(
                state = VoicePipelineState.IDLE,
                statusHeadline = "",
                statusDetail = null,
                error = null,
            )
        }
    }

    private suspend fun transcribePreservedRecording() {
        val recording = preservedRecording ?: return
        val bundle = settingsFlow.value
        val sttConfig = bundle.stt
        val adapter = adapterRegistry.sttFor(sttConfig.providerType)
        val creds = resolveSttCredentials(sttConfig)

        val validationError = adapter.validateConfiguration(sttConfig, creds)
        if (validationError != null) {
            onRecordAudit(AuditLevel.ERROR, validationError.code, "STT validation failed: ${validationError.title}")
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.FAILED,
                    statusHeadline = validationError.title,
                    statusDetail = validationError.message,
                    error = validationError,
                    hasPreservedRecordingForRetry = true,
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                state = VoicePipelineState.UPLOADING_AUDIO,
                statusHeadline = "Uploading audio to ${sttConfig.providerType.displayName}…",
                statusDetail = "${sttConfig.modelId} · ${VoiceAudioUtils.formatDuration((recording.input.durationMs / 1000L).toInt())}",
                error = null,
            )
        }

        // Transition promptly to TRANSCRIBING as OkHttp executes
        _uiState.update {
            it.copy(
                state = VoicePipelineState.TRANSCRIBING,
                statusHeadline = "Transcribing speech…",
                statusDetail = "Waiting for ${sttConfig.providerType.displayName} (${sttConfig.modelId})",
            )
        }

        val outcome = try {
            adapter.transcribe(recording.input, sttConfig, creds)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SttAdapterOutcome.Failure(
                VoicePipelineError(
                    stage = VoiceStage.STT,
                    code = "STT_UNEXPECTED",
                    title = "Transcription error",
                    message = "Unexpected error while calling STT provider.",
                    isRetryable = true,
                ),
            )
        }

        when (outcome) {
            is SttAdapterOutcome.Failure -> {
                onRecordAudit(
                    AuditLevel.ERROR,
                    outcome.error.code,
                    "STT failed (${sttConfig.providerType.id}, http=${outcome.error.httpCode ?: "-"})",
                )
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.FAILED,
                        statusHeadline = outcome.error.title,
                        statusDetail = outcome.error.message,
                        error = outcome.error,
                        hasPreservedRecordingForRetry = true,
                    )
                }
            }
            is SttAdapterOutcome.Success -> {
                // Delete temporary WAV recording immediately upon successful transcription
                clearPreservedRecording()
                val transcript = outcome.result.transcript.trim()
                onRecordAudit(
                    AuditLevel.SUCCESS,
                    "VOICE_STT_OK",
                    "Transcribed ${transcript.length} chars via ${sttConfig.providerType.id}/${sttConfig.modelId}",
                )

                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.TRANSCRIPT_READY,
                        statusHeadline = "Transcript ready",
                        statusDetail = outcome.result.detectedLanguage?.let { lang -> "Detected: $lang" },
                        transcriptText = transcript,
                        detectedLanguage = outcome.result.detectedLanguage,
                        error = null,
                    )
                }

                if (bundle.behavior.autoSendTranscript) {
                    sendTranscriptInternal(transcript)
                }
            }
        }
    }

    fun updateEditableTranscript(text: String) {
        _uiState.update { it.copy(transcriptText = text) }
    }

    fun sendTranscript() {
        val text = _uiState.value.transcriptText.trim()
        if (text.isEmpty()) return
        pipelineJob?.cancel()
        pipelineJob = scope.launch {
            sendTranscriptInternal(text)
        }
    }

    fun retryAiTurn() {
        val text = _uiState.value.transcriptText.trim()
        if (text.isEmpty()) return
        pipelineJob?.cancel()
        pipelineJob = scope.launch {
            sendTranscriptInternal(text)
        }
    }

    private suspend fun sendTranscriptInternal(transcript: String) {
        val bundle = settingsFlow.value
        _uiState.update {
            it.copy(
                state = VoicePipelineState.AI_PROCESSING,
                statusHeadline = "Waiting for AI response…",
                statusDetail = "Using active Phase 3 Chat provider",
                error = null,
                lastAssistantText = "",
                hasCodeBlockToRead = false,
                activeApiVoiceBadge = null,
                activePlaybackSegment = 0,
                totalPlaybackSegments = 0,
            )
        }

        // Optional brief progress update strictly through configured API TTS (never phone TTS)
        if (bundle.behavior.spokenProgressUpdates &&
            bundle.behavior.autoPlayAssistantAudio &&
            bundle.behavior.ttsPrivacyDisclosureAccepted &&
            bundle.tts.providerType.supportsAudioCapabilityByDefault
        ) {
            speakBriefProgressCue("Working on that.")
        }

        val outcome = try {
            onSubmitTranscriptToAi(transcript)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            VoiceAiTurnOutcome.Failed("Unexpected error while waiting for chat provider.")
        }

        when (outcome) {
            VoiceAiTurnOutcome.Cancelled -> {
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.STOPPED,
                        statusHeadline = "Stopped",
                        statusDetail = "AI response cancelled.",
                    )
                }
            }
            VoiceAiTurnOutcome.MissingProvider -> {
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.FAILED,
                        statusHeadline = "No chat provider configured",
                        statusDetail = "Open AI Providers to configure and activate a Chat model.",
                        error = VoicePipelineError(
                            stage = VoiceStage.CHAT,
                            code = "CHAT_NO_PROVIDER",
                            title = "Chat provider missing",
                            message = "Add and activate a Chat AI provider before sending voice messages.",
                            isRetryable = false,
                            canEditChatProviders = true,
                        ),
                    )
                }
            }
            is VoiceAiTurnOutcome.Failed -> {
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.FAILED,
                        statusHeadline = "Chat provider failed",
                        statusDetail = outcome.errorMessage,
                        error = VoicePipelineError(
                            stage = VoiceStage.CHAT,
                            code = "CHAT_TURN_FAILED",
                            title = "AI response failed",
                            message = outcome.errorMessage,
                            isRetryable = outcome.canRetry,
                            canEditChatProviders = true,
                        ),
                    )
                }
            }
            is VoiceAiTurnOutcome.Completed -> {
                val prepared = TtsTextSanitizer.prepareForSpeech(outcome.responseText)
                pendingCodeBlockText = prepared.extractedCodeText
                _uiState.update {
                    it.copy(
                        lastAssistantText = outcome.responseText,
                        hasCodeBlockToRead = prepared.hadCodeBlocks && !prepared.extractedCodeText.isNullOrBlank(),
                    )
                }

                if (!bundle.behavior.autoPlayAssistantAudio) {
                    _uiState.update {
                        it.copy(
                            state = VoicePipelineState.IDLE,
                            statusHeadline = "Reply ready",
                            statusDetail = "Auto-play API voice is off in Voice Settings.",
                        )
                    }
                    return
                }

                if (!bundle.behavior.ttsPrivacyDisclosureAccepted) {
                    pendingTtsResponseText = outcome.responseText
                    _uiState.update {
                        it.copy(
                            state = VoicePipelineState.PAUSED,
                            statusHeadline = "Confirm text-to-speech",
                            statusDetail = "First-use disclosure required before sending reply text to ${bundle.tts.providerType.displayName}.",
                            showTtsPrivacyDialog = true,
                        )
                    }
                    return
                }

                synthesizeAndPlayText(prepared.chunks)
            }
        }
    }

    fun confirmTtsPrivacyAndSpeak() {
        onAcceptTtsPrivacy()
        val pending = pendingTtsResponseText
        pendingTtsResponseText = null
        _uiState.update { it.copy(showTtsPrivacyDialog = false) }
        if (!pending.isNullOrBlank()) {
            val chunks = TtsTextSanitizer.prepareForSpeech(pending).chunks
            pipelineJob?.cancel()
            pipelineJob = scope.launch {
                synthesizeAndPlayText(chunks)
            }
        } else {
            _uiState.update { it.copy(state = VoicePipelineState.IDLE, statusHeadline = "") }
        }
    }

    fun declineTtsPrivacy() {
        pendingTtsResponseText = null
        _uiState.update {
            it.copy(
                showTtsPrivacyDialog = false,
                state = VoicePipelineState.IDLE,
                statusHeadline = "Text reply ready",
                statusDetail = "Spoken API output skipped.",
            )
        }
    }

    fun readPendingCodeBlockAloud() {
        val code = pendingCodeBlockText?.takeIf { it.isNotBlank() } ?: return
        val bundle = settingsFlow.value
        if (!bundle.behavior.ttsPrivacyDisclosureAccepted) {
            pendingTtsResponseText = code
            _uiState.update { it.copy(showTtsPrivacyDialog = true) }
            return
        }
        val chunks = TtsTextSanitizer.splitIntoBoundedChunks(code, maxChunkChars = 320)
        pipelineJob?.cancel()
        pipelineJob = scope.launch {
            synthesizeAndPlayText(chunks)
        }
    }

    fun retrySpeechSynthesis() {
        val text = _uiState.value.lastAssistantText.takeIf { it.isNotBlank() } ?: return
        val chunks = TtsTextSanitizer.prepareForSpeech(text).chunks
        pipelineJob?.cancel()
        pipelineJob = scope.launch {
            synthesizeAndPlayText(chunks)
        }
    }

    private suspend fun speakBriefProgressCue(text: String) {
        val ttsConfig = settingsFlow.value.tts
        val adapter = adapterRegistry.ttsFor(ttsConfig.providerType)
        val creds = resolveTtsCredentials(ttsConfig)
        if (adapter.validateConfiguration(ttsConfig, creds) != null) return
        val outcome = runCatching { adapter.synthesize(text, ttsConfig, creds) }.getOrNull()
        if (outcome is TtsAdapterOutcome.Success) {
            if (audioFocusController.requestTransientFocus()) {
                player.playAndAwait(outcome.audio)
            }
        }
    }

    private suspend fun synthesizeAndPlayText(rawChunks: List<String>) {
        val segments = rawChunks.map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.IDLE,
                    statusHeadline = "Reply ready",
                    statusDetail = null,
                )
            }
            return
        }

        val ttsConfig = settingsFlow.value.tts
        val adapter = adapterRegistry.ttsFor(ttsConfig.providerType)
        val creds = resolveTtsCredentials(ttsConfig)

        val validationError = adapter.validateConfiguration(ttsConfig, creds)
        if (validationError != null) {
            onRecordAudit(AuditLevel.ERROR, validationError.code, "TTS validation failed: ${validationError.title}")
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.FAILED,
                    statusHeadline = validationError.title,
                    statusDetail = validationError.message,
                    error = validationError,
                )
            }
            return
        }

        val voiceLabel = ttsConfig.voiceId.ifBlank { "default" }
        val apiBadge = "API Voice · ${ttsConfig.providerType.displayName} · ${ttsConfig.modelId} · $voiceLabel"

        try {
            for ((index, segment) in segments.withIndex()) {
                val segmentNum = index + 1
                _uiState.update {
                    it.copy(
                        state = VoicePipelineState.SYNTHESIZING_SPEECH,
                        statusHeadline = if (segments.size > 1) {
                            "Generating speech ($segmentNum/${segments.size})…"
                        } else {
                            "Generating speech…"
                        },
                        statusDetail = "${ttsConfig.providerType.displayName} · ${ttsConfig.modelId}",
                        activePlaybackSegment = segmentNum,
                        totalPlaybackSegments = segments.size,
                        activeApiVoiceBadge = apiBadge,
                        error = null,
                    )
                }

                val synthOutcome = adapter.synthesize(segment, ttsConfig, creds)
                when (synthOutcome) {
                    is TtsAdapterOutcome.Failure -> {
                        onRecordAudit(
                            AuditLevel.ERROR,
                            synthOutcome.error.code,
                            "TTS failed (${ttsConfig.providerType.id}, http=${synthOutcome.error.httpCode ?: "-"})",
                        )
                        _uiState.update {
                            it.copy(
                                state = VoicePipelineState.FAILED,
                                statusHeadline = synthOutcome.error.title,
                                statusDetail = synthOutcome.error.message,
                                error = synthOutcome.error,
                                activeApiVoiceBadge = null,
                            )
                        }
                        return
                    }
                    is TtsAdapterOutcome.Success -> {
                        if (audioFocusController.isPhoneCallOrRingtoneActive()) {
                            _uiState.update {
                                it.copy(
                                    state = VoicePipelineState.PAUSED,
                                    pausedFromState = VoicePipelineState.PLAYING_API_AUDIO,
                                    statusHeadline = "Audio paused (call active)",
                                    statusDetail = "Resume playback after the call ends.",
                                    error = VoicePipelineError(
                                        stage = VoiceStage.AUDIO_FOCUS,
                                        code = "CALL_ACTIVE",
                                        title = "Interrupted by phone call",
                                        message = "Playback was paused because a phone call is active.",
                                        isRetryable = true,
                                        isInterrupted = true,
                                    ),
                                )
                            }
                            return
                        }

                        if (!audioFocusController.requestTransientFocus()) {
                            _uiState.update {
                                it.copy(
                                    state = VoicePipelineState.PAUSED,
                                    pausedFromState = VoicePipelineState.PLAYING_API_AUDIO,
                                    statusHeadline = "Audio focus unavailable",
                                    statusDetail = "Another app is holding audio focus.",
                                )
                            }
                            return
                        }

                        _uiState.update {
                            it.copy(
                                state = VoicePipelineState.BUFFERING_AUDIO,
                                statusHeadline = "Buffering API audio…",
                                statusDetail = "${synthOutcome.audio.format.displayName} · ${synthOutcome.audio.bytes.size / 1024} KB",
                                activeApiVoiceBadge = apiBadge,
                            )
                        }

                        onRecordAudit(
                            AuditLevel.INFO,
                            "VOICE_TTS_PLAY",
                            "Playing segment $segmentNum/${segments.size} (${synthOutcome.audio.format.id}, ${synthOutcome.audio.bytes.size} bytes) via ${ttsConfig.providerType.id}",
                        )

                        _uiState.update {
                            it.copy(
                                state = VoicePipelineState.PLAYING_API_AUDIO,
                                statusHeadline = if (segments.size > 1) {
                                    "Speaking ($segmentNum/${segments.size})…"
                                } else {
                                    "Speaking…"
                                },
                                statusDetail = if (audioFocusController.isDeviceSilentOrDndForSpeech()) {
                                    "Device is silent/DND — check volume if you cannot hear audio."
                                } else {
                                    null
                                },
                                activeApiVoiceBadge = apiBadge,
                            )
                        }

                        when (val playOutcome = player.playAndAwait(synthOutcome.audio)) {
                            PlaybackOutcome.Completed -> Unit
                            PlaybackOutcome.Stopped -> {
                                audioFocusController.abandonFocus()
                                _uiState.update {
                                    it.copy(
                                        state = VoicePipelineState.STOPPED,
                                        statusHeadline = "Playback stopped",
                                        statusDetail = null,
                                        activePlaybackSegment = 0,
                                        totalPlaybackSegments = 0,
                                    )
                                }
                                return
                            }
                            is PlaybackOutcome.Failed -> {
                                audioFocusController.abandonFocus()
                                onRecordAudit(AuditLevel.ERROR, playOutcome.error.code, playOutcome.error.title)
                                _uiState.update {
                                    it.copy(
                                        state = VoicePipelineState.FAILED,
                                        statusHeadline = playOutcome.error.title,
                                        statusDetail = playOutcome.error.message,
                                        error = playOutcome.error,
                                    )
                                }
                                return
                            }
                        }
                    }
                }
            }

            audioFocusController.abandonFocus()
            _uiState.update {
                it.copy(
                    state = VoicePipelineState.IDLE,
                    statusHeadline = "",
                    statusDetail = null,
                    activePlaybackSegment = 0,
                    totalPlaybackSegments = 0,
                    error = null,
                )
            }
        } catch (ce: CancellationException) {
            player.stopAndRelease()
            audioFocusController.abandonFocus()
            throw ce
        }
    }

    fun togglePauseResumePlayback() {
        when (_uiState.value.state) {
            VoicePipelineState.PLAYING_API_AUDIO -> pausePlayback("Paused by user.")
            VoicePipelineState.PAUSED -> {
                if (_uiState.value.pausedFromState == VoicePipelineState.PLAYING_API_AUDIO) {
                    if (audioFocusController.requestTransientFocus()) {
                        player.resume()
                        _uiState.update {
                            it.copy(
                                state = VoicePipelineState.PLAYING_API_AUDIO,
                                pausedFromState = null,
                                statusHeadline = "Speaking…",
                                statusDetail = null,
                                error = null,
                            )
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun pausePlayback(reason: String) {
        player.pause()
        _uiState.update {
            it.copy(
                state = VoicePipelineState.PAUSED,
                pausedFromState = VoicePipelineState.PLAYING_API_AUDIO,
                statusHeadline = "Playback paused",
                statusDetail = reason,
            )
        }
    }

    private fun stopPlaybackAndSynthesis() {
        pipelineJob?.cancel()
        pipelineJob = null
        player.stopAndRelease()
        audioFocusController.abandonFocus()
    }

    fun stopAll(clearTranscript: Boolean = false, reason: String? = null) {
        pipelineJob?.cancel()
        pipelineJob = null
        if (recorder.isRecording.value) {
            recorder.cancelAndDelete()
        }
        onCancelAiTurn()
        player.stopAndRelease()
        audioFocusController.abandonFocus()

        if (clearTranscript) {
            clearPreservedRecording()
        }

        _uiState.update {
            it.copy(
                state = VoicePipelineState.STOPPED,
                statusHeadline = "Stopped",
                statusDetail = reason,
                rmsAmplitude = 0f,
                recordingElapsedSec = 0,
                transcriptText = if (clearTranscript) "" else it.transcriptText,
                activePlaybackSegment = 0,
                totalPlaybackSegments = 0,
                pausedFromState = null,
                showSttPrivacyDialog = false,
                showTtsPrivacyDialog = false,
            )
        }
    }

    fun cancelRecording() {
        if (recorder.isRecording.value) {
            recorder.cancelAndDelete()
        }
        _uiState.update {
            it.copy(
                state = VoicePipelineState.IDLE,
                statusHeadline = "Recording cancelled",
                statusDetail = null,
                rmsAmplitude = 0f,
                recordingElapsedSec = 0,
                error = null,
            )
        }
    }

    fun switchToTypedChat() {
        val draft = _uiState.value.transcriptText
        stopAll(clearTranscript = false, reason = null)
        _effects.tryEmit(VoiceUiEffect.OpenTextChatWithDraft(draft))
    }

    fun openChatProviders() {
        stopAll(clearTranscript = false, reason = null)
        _effects.tryEmit(VoiceUiEffect.NavigateToProviders)
    }

    private fun handleAudioFocusEvent(event: AudioFocusEvent) {
        val current = _uiState.value.state
        when (event) {
            is AudioFocusEvent.CallActive -> {
                if (current == VoicePipelineState.RECORDING) {
                    stopAll(clearTranscript = false, reason = event.reason)
                } else if (current == VoicePipelineState.PLAYING_API_AUDIO) {
                    pausePlayback(event.reason)
                }
            }
            is AudioFocusEvent.Lost -> {
                if (current == VoicePipelineState.PLAYING_API_AUDIO) {
                    pausePlayback(event.reason)
                } else if (current == VoicePipelineState.RECORDING && event.isPermanent) {
                    stopAll(clearTranscript = false, reason = event.reason)
                }
            }
            is AudioFocusEvent.RouteChanged -> {
                _uiState.update { it.copy(activeAudioRouteLabel = event.label) }
            }
            AudioFocusEvent.Gained -> Unit
        }
    }

    private fun clearPreservedRecording() {
        preservedRecording?.deleteTempFile()
        preservedRecording = null
        _uiState.update { it.copy(hasPreservedRecordingForRetry = false) }
    }

    // ---- Voice Settings Live API Tests (No SpeechRecognizer / No Android TextToSpeech) ----

    fun toggleSttTestRecording() {
        if (_sttTestStatus.value.isRecordingSample) {
            stopAndRunSttTest()
        } else {
            startSttTestRecording()
        }
    }

    private fun startSttTestRecording() {
        if (!hasMicPermission()) {
            pendingActionAfterMicPermission = MicPermissionPurpose.SETTINGS_STT_TEST
            _effects.tryEmit(VoiceUiEffect.RequestMicrophonePermission)
            return
        }
        // Cancel any active conversation playback/recording first
        stopAll(clearTranscript = false, reason = null)
        val outcome = recorder.startRecording(
            maxDurationSeconds = STT_TEST_MAX_SECONDS,
            onMaxDurationReached = {
                if (_sttTestStatus.value.isRecordingSample) {
                    stopAndRunSttTest()
                }
            },
        )
        when (outcome) {
            RecordingStartOutcome.Started -> {
                _sttTestStatus.value = VoiceTestStatus(
                    isRunning = true,
                    isRecordingSample = true,
                    recordingElapsedSec = 0,
                    headline = "Recording test sample… (max ${STT_TEST_MAX_SECONDS}s)",
                    detail = "Speak a short sentence, then tap Stop & Transcribe.",
                )
            }
            is RecordingStartOutcome.Failed -> {
                _sttTestStatus.value = VoiceTestStatus(
                    succeeded = false,
                    headline = outcome.error.title,
                    detail = outcome.error.message,
                )
            }
        }
    }

    private fun stopAndRunSttTest() {
        sttTestJob?.cancel()
        sttTestJob = scope.launch {
            _sttTestStatus.value = VoiceTestStatus(
                isRunning = true,
                headline = "Uploading sample to STT API…",
            )
            val recorded = recorder.stopRecording()
            if (recorded == null || recorded.input.bytes.size <= 44) {
                recorded?.deleteTempFile()
                _sttTestStatus.value = VoiceTestStatus(
                    succeeded = false,
                    headline = "No audio captured",
                    detail = "Try speaking closer to the microphone and stop after 1–2 seconds.",
                )
                return@launch
            }
            try {
                val sttConfig = settingsFlow.value.stt
                val adapter = adapterRegistry.sttFor(sttConfig.providerType)
                val creds = resolveSttCredentials(sttConfig)
                when (val result = adapter.transcribe(recorded.input, sttConfig, creds)) {
                    is SttAdapterOutcome.Success -> {
                        onRecordAudit(
                            AuditLevel.SUCCESS,
                            "VOICE_STT_TEST_OK",
                            "STT test succeeded via ${sttConfig.providerType.id}/${sttConfig.modelId}",
                        )
                        _sttTestStatus.value = VoiceTestStatus(
                            succeeded = true,
                            headline = "STT connected · ${sttConfig.providerType.displayName}",
                            detail = "Model: ${sttConfig.modelId} · Returned real transcript from API",
                            transcriptPreview = result.result.transcript,
                        )
                    }
                    is SttAdapterOutcome.Failure -> {
                        onRecordAudit(
                            AuditLevel.ERROR,
                            result.error.code,
                            "STT test failed (${sttConfig.providerType.id}, http=${result.error.httpCode ?: "-"})",
                        )
                        _sttTestStatus.value = VoiceTestStatus(
                            succeeded = false,
                            headline = result.error.title,
                            detail = result.error.message,
                        )
                    }
                }
            } finally {
                recorded.deleteTempFile()
            }
        }
    }

    fun cancelSttTest() {
        sttTestJob?.cancel()
        if (_sttTestStatus.value.isRecordingSample) {
            recorder.cancelAndDelete()
        }
        _sttTestStatus.value = VoiceTestStatus()
    }

    fun runTtsTest() {
        ttsTestJob?.cancel()
        ttsTestJob = scope.launch {
            stopAll(clearTranscript = false, reason = null)
            val ttsConfig = settingsFlow.value.tts
            val adapter = adapterRegistry.ttsFor(ttsConfig.providerType)
            val creds = resolveTtsCredentials(ttsConfig)

            val voiceLabel = ttsConfig.voiceId.ifBlank { "default" }
            val apiVoiceLabel = "API Voice · ${ttsConfig.providerType.displayName} · ${ttsConfig.modelId} · $voiceLabel"

            _ttsTestStatus.value = VoiceTestStatus(
                isRunning = true,
                headline = "Requesting preview from ${ttsConfig.providerType.displayName}…",
                detail = "Model: ${ttsConfig.modelId} · Voice: $voiceLabel · Format: ${ttsConfig.outputFormat.displayName}",
            )

            val sampleText = "Hello! This is viva testing your configured API voice."
            when (val outcome = adapter.synthesize(sampleText, ttsConfig, creds)) {
                is TtsAdapterOutcome.Failure -> {
                    onRecordAudit(
                        AuditLevel.ERROR,
                        outcome.error.code,
                        "TTS test failed (${ttsConfig.providerType.id}, http=${outcome.error.httpCode ?: "-"})",
                    )
                    _ttsTestStatus.value = VoiceTestStatus(
                        succeeded = false,
                        headline = outcome.error.title,
                        detail = outcome.error.message,
                    )
                }
                is TtsAdapterOutcome.Success -> {
                    _ttsTestStatus.value = VoiceTestStatus(
                        isRunning = true,
                        headline = "Playing API audio…",
                        detail = "${outcome.audio.format.displayName} · ${outcome.audio.bytes.size / 1024} KB",
                        apiVoiceLabel = apiVoiceLabel,
                    )
                    if (!audioFocusController.requestTransientFocus()) {
                        _ttsTestStatus.value = VoiceTestStatus(
                            succeeded = false,
                            headline = "Audio focus busy",
                            detail = "API returned ${outcome.audio.bytes.size} bytes, but another app holds audio focus.",
                            apiVoiceLabel = apiVoiceLabel,
                        )
                        return@launch
                    }
                    when (val play = player.playAndAwait(outcome.audio)) {
                        PlaybackOutcome.Completed -> {
                            audioFocusController.abandonFocus()
                            onRecordAudit(
                                AuditLevel.SUCCESS,
                                "VOICE_TTS_TEST_OK",
                                "TTS test played ${outcome.audio.bytes.size} bytes (${outcome.audio.format.id}) via ${ttsConfig.providerType.id}",
                            )
                            _ttsTestStatus.value = VoiceTestStatus(
                                succeeded = true,
                                headline = "Preview played successfully",
                                detail = "${outcome.audio.format.displayName} · ${outcome.audio.bytes.size / 1024} KB returned from API",
                                apiVoiceLabel = apiVoiceLabel,
                            )
                        }
                        PlaybackOutcome.Stopped -> {
                            audioFocusController.abandonFocus()
                            _ttsTestStatus.value = VoiceTestStatus(
                                succeeded = null,
                                headline = "Preview stopped",
                                apiVoiceLabel = apiVoiceLabel,
                            )
                        }
                        is PlaybackOutcome.Failed -> {
                            audioFocusController.abandonFocus()
                            _ttsTestStatus.value = VoiceTestStatus(
                                succeeded = false,
                                headline = play.error.title,
                                detail = play.error.message,
                                apiVoiceLabel = apiVoiceLabel,
                            )
                        }
                    }
                }
            }
        }
    }

    fun stopTtsTest() {
        ttsTestJob?.cancel()
        player.stopAndRelease()
        audioFocusController.abandonFocus()
        _ttsTestStatus.value = VoiceTestStatus(headline = "Preview stopped")
    }

    fun loadTtsVoices() {
        scope.launch {
            _isLoadingVoices.value = true
            _voicesLoadMessage.value = null
            val ttsConfig = settingsFlow.value.tts
            val adapter = adapterRegistry.ttsFor(ttsConfig.providerType)
            val creds = resolveTtsCredentials(ttsConfig)
            when (val result = adapter.listVoices(ttsConfig, creds)) {
                is TtsVoicesOutcome.Supported -> {
                    _loadedTtsVoices.value = result.voices
                    _voicesLoadMessage.value = "Loaded ${result.voices.size} API voices from ${ttsConfig.providerType.displayName}."
                }
                is TtsVoicesOutcome.Unsupported -> {
                    _loadedTtsVoices.value = emptyList()
                    _voicesLoadMessage.value = result.message
                }
                is TtsVoicesOutcome.Failure -> {
                    _loadedTtsVoices.value = emptyList()
                    _voicesLoadMessage.value = result.error.message
                }
            }
            _isLoadingVoices.value = false
        }
    }

    fun clearLoadedVoices() {
        _loadedTtsVoices.value = emptyList()
        _voicesLoadMessage.value = null
    }

    fun release() {
        stopAll(clearTranscript = true)
        sttTestJob?.cancel()
        ttsTestJob?.cancel()
        audioFocusController.unregisterDeviceRoutingMonitor()
        audioFocusController.abandonFocus()
    }

    companion object {
        const val STT_TEST_MAX_SECONDS = 6
    }
}
