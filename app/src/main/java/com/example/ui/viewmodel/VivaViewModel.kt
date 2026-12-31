package com.example.ui.viewmodel

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.AppContainer
import com.example.data.local.entity.AttachmentEntity
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ConversationSummaryEntity
import com.example.data.local.entity.MessageEntity
import com.example.data.provider.ProviderAdapterRegistry
import com.example.data.repository.AuditLogRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.ProviderStore
import com.example.data.repository.SettingsStore
import com.example.data.repository.VivaPreferences
import com.example.data.security.CredentialVault
import com.example.data.voice.AudioFocusController
import com.example.data.voice.VoiceAdapterRegistry
import com.example.data.voice.VoiceApiAudioPlayer
import com.example.data.voice.VoiceAudioRecorder
import com.example.domain.chat.ContextWindowBuilder
import com.example.domain.chat.ConversationSummarizer
import com.example.domain.files.AnalysisRoute
import com.example.domain.files.AttachmentLimits
import com.example.domain.files.AttachmentRoutePlan
import com.example.domain.files.AttachmentState
import com.example.domain.files.DocumentChunkRetriever
import com.example.domain.files.DraftAttachment
import com.example.domain.files.ExtractionMethod
import com.example.domain.files.FileAnalysisRouter
import com.example.domain.files.FileProcessor
import com.example.domain.files.PageRangeSelection
import com.example.domain.files.SupportedFileType
import com.example.domain.files.VisionFileProviderConfig
import com.example.domain.model.AuditLevel
import com.example.domain.model.MessageRole
import com.example.domain.model.MessageState
import com.example.domain.model.OrbVisualState
import com.example.domain.model.sanitizeExportFilename
import com.example.domain.provider.ActiveProviderHandle
import com.example.domain.provider.ChatCompletionRequest
import com.example.domain.provider.ChatPromptMessage
import com.example.domain.provider.ChatPromptRole
import com.example.domain.provider.ChatStreamEvent
import com.example.domain.provider.PromptImagePart
import com.example.domain.provider.ProviderConnectionState
import com.example.domain.provider.ProviderProtocol
import com.example.domain.voice.ApiVoiceSettingsBundle
import com.example.domain.voice.ApiVoiceUiState
import com.example.domain.voice.ResolvedVoiceCredentials
import com.example.domain.voice.SttProviderConfig
import com.example.domain.voice.TtsProviderConfig
import com.example.domain.voice.TtsVoiceInfo
import com.example.domain.voice.VoiceAiTurnOutcome
import com.example.domain.voice.VoiceAudioFormat
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoicePipelineController
import com.example.domain.voice.VoicePipelineState
import com.example.domain.voice.VoiceProviderType
import com.example.domain.voice.VoiceTestStatus
import com.example.domain.voice.VoiceUiEffect
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ActiveGenerationState(
    val conversationId: String,
    val assistantMessageId: String,
    val partialText: String = "",
    val awaitingFirstToken: Boolean = true,
    val modelId: String? = null,
)

data class PendingFilePrivacyPrompt(
    val needsFileDisclosure: Boolean,
    val needsVisionProviderDisclosure: Boolean,
    val targetProviderLabel: String,
    val visionProviderLabel: String?,
    val filesCount: Int,
)

@OptIn(ExperimentalCoroutinesApi::class)
class VivaViewModel(
    private val appContext: Context,
    private val conversationRepository: ConversationRepository,
    private val auditLogRepository: AuditLogRepository,
    private val settingsStore: SettingsStore,
    private val providerStore: ProviderStore,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val credentialVault: CredentialVault,
    private val voiceAdapterRegistry: VoiceAdapterRegistry,
    private val audioRecorder: VoiceAudioRecorder,
    private val apiAudioPlayer: VoiceApiAudioPlayer,
    private val audioFocusController: AudioFocusController,
    private val fileProcessor: FileProcessor,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _composerOpen = MutableStateFlow(false)
    val composerOpen: StateFlow<Boolean> = _composerOpen.asStateFlow()

    private val _composerText = MutableStateFlow("")
    val composerText: StateFlow<String> = _composerText.asStateFlow()

    private val _draftAttachments = MutableStateFlow<List<DraftAttachment>>(emptyList())
    val draftAttachments: StateFlow<List<DraftAttachment>> = _draftAttachments.asStateFlow()

    private val _pendingFilePrivacyPrompt = MutableStateFlow<PendingFilePrivacyPrompt?>(null)
    val pendingFilePrivacyPrompt: StateFlow<PendingFilePrivacyPrompt?> = _pendingFilePrivacyPrompt.asStateFlow()

    private val _fileNoticeMessage = MutableStateFlow<String?>(null)
    val fileNoticeMessage: StateFlow<String?> = _fileNoticeMessage.asStateFlow()

    private val _visionTestStatus = MutableStateFlow<ProviderConnectionState>(ProviderConnectionState.Idle)
    val visionTestStatus: StateFlow<ProviderConnectionState> = _visionTestStatus.asStateFlow()

    private val _showMissingProviderPrompt = MutableStateFlow(false)
    val showMissingProviderPrompt: StateFlow<Boolean> = _showMissingProviderPrompt.asStateFlow()

    private val _activeGeneration = MutableStateFlow<ActiveGenerationState?>(null)
    val activeGeneration: StateFlow<ActiveGenerationState?> = _activeGeneration.asStateFlow()

    private val _contextOverflowMessageId = MutableStateFlow<String?>(null)
    val contextOverflowMessageId: StateFlow<String?> = _contextOverflowMessageId.asStateFlow()

    private var activeStreamJob: Job? = null
    private var draftSaveJob: Job? = null
    private var lastVoiceFailedAssistantId: String? = null
    private val attachmentJobs = mutableMapOf<String, Job>()

    val conversations: StateFlow<List<ConversationEntity>> = _searchQuery
        .flatMapLatest { query -> conversationRepository.observeConversations(query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeMessages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(emptyList())
            else conversationRepository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeAttachmentsByMessageId: StateFlow<Map<String, List<AttachmentEntity>>> = _activeConversationId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(emptyMap())
            else conversationRepository.observeAttachments(id).map { list -> list.groupBy { it.messageId } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val activeSummary: StateFlow<ConversationSummaryEntity?> = _activeConversationId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(null)
            else conversationRepository.observeSummary(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val preferences: StateFlow<VivaPreferences> = settingsStore.preferences
        .stateIn(viewModelScope, SharingStarted.Eagerly, VivaPreferences())

    private val _hasDedicatedSttKey = MutableStateFlow(credentialVault.hasKey(SttProviderConfig.VAULT_SLOT_KEY))
    val hasDedicatedSttKey: StateFlow<Boolean> = _hasDedicatedSttKey.asStateFlow()

    private val _hasDedicatedTtsKey = MutableStateFlow(credentialVault.hasKey(TtsProviderConfig.VAULT_SLOT_KEY))
    val hasDedicatedTtsKey: StateFlow<Boolean> = _hasDedicatedTtsKey.asStateFlow()

    private val _hasDedicatedVisionKey = MutableStateFlow(credentialVault.hasKey(VisionFileProviderConfig.VAULT_SLOT_KEY))
    val hasDedicatedVisionKey: StateFlow<Boolean> = _hasDedicatedVisionKey.asStateFlow()

    val attachmentRoutesById: StateFlow<Map<String, AttachmentRoutePlan>> = combine(
        _draftAttachments,
        providerStore.activeProvider,
        preferences,
        _hasDedicatedVisionKey,
    ) { drafts, activeChat, prefs, hasVisionKey ->
        drafts.associate { att ->
            att.id to FileAnalysisRouter.planRoute(
                attachment = att,
                activeChatProvider = activeChat,
                separateVisionProvider = prefs.files.visionProvider,
                hasDedicatedVisionKey = hasVisionKey,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val voiceSettingsFlow: StateFlow<ApiVoiceSettingsBundle> = preferences
        .map { it.voice }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ApiVoiceSettingsBundle())

    val auditLogs: StateFlow<List<AuditLogEntity>> = auditLogRepository.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val voiceController: VoicePipelineController = VoicePipelineController(
        scope = viewModelScope,
        recorder = audioRecorder,
        player = apiAudioPlayer,
        audioFocusController = audioFocusController,
        adapterRegistry = voiceAdapterRegistry,
        settingsFlow = voiceSettingsFlow,
        resolveSttCredentials = ::resolveSttCredentials,
        resolveTtsCredentials = ::resolveTtsCredentials,
        hasMicPermission = ::hasMicrophonePermission,
        onSubmitTranscriptToAi = ::submitVoiceTranscriptAndAwaitReply,
        onCancelAiTurn = ::stopGenerating,
        onAcceptSttPrivacy = {
            viewModelScope.launch {
                settingsStore.setSttPrivacyDisclosureAccepted(true)
                auditLogRepository.record(
                    AuditLevel.INFO,
                    "voice",
                    "VOICE_PRIVACY_STT_OK",
                    "User acknowledged first-use STT audio upload disclosure",
                )
            }
        },
        onAcceptTtsPrivacy = {
            viewModelScope.launch {
                settingsStore.setTtsPrivacyDisclosureAccepted(true)
                auditLogRepository.record(
                    AuditLevel.INFO,
                    "voice",
                    "VOICE_PRIVACY_TTS_OK",
                    "User acknowledged first-use TTS text upload disclosure",
                )
            }
        },
        onRecordAudit = { level, code, msg ->
            viewModelScope.launch {
                auditLogRepository.record(level, "voice", code, msg)
            }
        },
    )

    val voiceUiState: StateFlow<ApiVoiceUiState> = voiceController.uiState
    val voiceEffects: SharedFlow<VoiceUiEffect> = voiceController.effects
    val sttTestStatus: StateFlow<VoiceTestStatus> = voiceController.sttTestStatus
    val ttsTestStatus: StateFlow<VoiceTestStatus> = voiceController.ttsTestStatus
    val loadedTtsVoices: StateFlow<List<TtsVoiceInfo>> = voiceController.loadedTtsVoices
    val isLoadingVoices: StateFlow<Boolean> = voiceController.isLoadingVoices
    val voicesLoadMessage: StateFlow<String?> = voiceController.voicesLoadMessage

    val orbState: StateFlow<OrbVisualState> = voiceUiState
        .map { state ->
            when (state.state) {
                VoicePipelineState.IDLE, VoicePipelineState.STOPPED -> OrbVisualState.IDLE
                VoicePipelineState.REQUESTING_MIC_PERMISSION -> OrbVisualState.REQUESTING_PERMISSION
                VoicePipelineState.RECORDING -> OrbVisualState.LISTENING
                VoicePipelineState.UPLOADING_AUDIO,
                VoicePipelineState.TRANSCRIBING,
                VoicePipelineState.TRANSCRIPT_READY,
                VoicePipelineState.AI_PROCESSING,
                VoicePipelineState.SYNTHESIZING_SPEECH,
                VoicePipelineState.BUFFERING_AUDIO,
                -> OrbVisualState.PROCESSING
                VoicePipelineState.PLAYING_API_AUDIO -> OrbVisualState.SPEAKING
                VoicePipelineState.PAUSED -> OrbVisualState.IDLE
                VoicePipelineState.FAILED -> when (state.error?.stage) {
                    com.example.domain.voice.VoiceStage.PERMISSION -> OrbVisualState.DENIED
                    else -> OrbVisualState.ERROR
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OrbVisualState.IDLE)

    init {
        viewModelScope.launch {
            // Convert any in-flight turn interrupted by process death to CANCELLED
            conversationRepository.recoverInterruptedTurns()

            val restored = settingsStore.loadDraftState()
            if (_composerText.value.isEmpty() && restored.draftText.isNotEmpty()) {
                _composerText.value = restored.draftText
            }
            if (_draftAttachments.value.isEmpty() && restored.draftAttachments.isNotEmpty()) {
                _draftAttachments.value = restored.draftAttachments.map { att ->
                    val workExists = att.workingCopyPath?.let { File(it).exists() } == true
                    val previewExists = att.previewPath?.let { File(it).exists() } == true
                    att.copy(
                        workingCopyPath = if (workExists) att.workingCopyPath else null,
                        previewPath = if (previewExists) att.previewPath else null,
                    )
                }
            }
            val savedId = restored.activeConversationId
            if (_activeConversationId.value == null && savedId != null) {
                val existing = conversationRepository.getConversation(savedId)
                if (existing != null) {
                    _activeConversationId.value = savedId
                    _composerOpen.value = true
                } else {
                    settingsStore.saveSessionFocus(null, restored.composerOpen)
                }
            } else if (restored.composerOpen && (_composerText.value.isNotEmpty() || _draftAttachments.value.isNotEmpty())) {
                _composerOpen.value = true
            }

            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "app",
                code = "SESSION_INIT",
                message = "viva v0.5.0 initialized — file attachments, document processing & analysis",
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun startNewChat(openComposer: Boolean = false) {
        cancelActiveGeneration()
        lastVoiceFailedAssistantId = null
        _activeConversationId.value = null
        _showMissingProviderPrompt.value = false
        _contextOverflowMessageId.value = null
        _composerOpen.value = openComposer
        persistSessionFocus(null, openComposer)
    }

    fun selectConversation(conversationId: String) {
        if (_activeConversationId.value != conversationId) {
            cancelActiveGeneration()
            lastVoiceFailedAssistantId = null
        }
        _activeConversationId.value = conversationId
        _composerOpen.value = true
        _showMissingProviderPrompt.value = false
        _contextOverflowMessageId.value = null
        persistSessionFocus(conversationId, true)
    }

    fun openComposer() {
        _composerOpen.value = true
        persistSessionFocus(_activeConversationId.value, true)
    }

    fun returnToIdleHome() {
        cancelActiveGeneration()
        lastVoiceFailedAssistantId = null
        _activeConversationId.value = null
        _composerOpen.value = false
        _showMissingProviderPrompt.value = false
        _contextOverflowMessageId.value = null
        persistSessionFocus(null, false)
    }

    fun updateComposerText(text: String) {
        _composerText.value = text
        scheduleDraftPersistence(text)
    }

    fun applyStarterPrompt(prompt: String) {
        _composerText.value = prompt
        _composerOpen.value = true
        scheduleDraftPersistence(prompt)
    }

    fun applyVoiceDraftAndOpenChat(draft: String) {
        val cleaned = draft.trim()
        if (cleaned.isNotEmpty()) {
            _composerText.value = cleaned
            scheduleDraftPersistence(cleaned)
        }
        _composerOpen.value = true
        persistSessionFocus(_activeConversationId.value, true)
    }

    fun dismissMissingProviderPrompt() {
        _showMissingProviderPrompt.value = false
    }

    // ---- Phase 5: File Attachment Ingestion & Draft Lifecycle ----

    fun clearFileNotice() {
        _fileNoticeMessage.value = null
    }

    fun dismissFilePrivacyPrompt() {
        _pendingFilePrivacyPrompt.value = null
    }

    fun acceptFilePrivacyAndSend() {
        val pending = _pendingFilePrivacyPrompt.value ?: return
        _pendingFilePrivacyPrompt.value = null
        viewModelScope.launch {
            if (pending.needsFileDisclosure) {
                settingsStore.setFilePrivacyDisclosureAccepted(true)
                auditLogRepository.record(
                    AuditLevel.INFO,
                    "files",
                    "FILE_PRIVACY_OK",
                    "User acknowledged first-use file upload disclosure",
                )
            }
            if (pending.needsVisionProviderDisclosure) {
                settingsStore.setVisionProviderPrivacyAccepted(true)
                auditLogRepository.record(
                    AuditLevel.INFO,
                    "files",
                    "VISION_PRIVACY_OK",
                    "User acknowledged separate Vision provider upload disclosure",
                )
            }
            submitCurrentMessage()
        }
    }

    fun onFilesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _composerOpen.value = true
        persistSessionFocus(_activeConversationId.value, true)
        _fileNoticeMessage.value = null

        val limits = preferences.value.files.limits
        val existingCount = _draftAttachments.value.size
        val remainingSlots = (limits.maxAttachmentsPerDraft - existingCount).coerceAtLeast(0)
        if (remainingSlots == 0) {
            _fileNoticeMessage.value = "Draft attachment limit reached (max ${limits.maxAttachmentsPerDraft} files)."
            return
        }

        val acceptedUris = uris.take(remainingSlots)
        if (uris.size > remainingSlots) {
            _fileNoticeMessage.value = "Added $remainingSlots file(s); limit is ${limits.maxAttachmentsPerDraft} attachments per message."
        }

        for (uri in acceptedUris) {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val attachmentId = UUID.randomUUID().toString()
            val placeholderName = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected file"
            val placeholder = DraftAttachment(
                id = attachmentId,
                sourceUriString = uri.toString(),
                displayName = placeholderName,
                extension = "",
                mimeType = appContext.contentResolver.getType(uri) ?: "application/octet-stream",
                detectedType = SupportedFileType.TXT,
                sizeBytes = 0L,
                state = AttachmentState.SELECTED,
                extractionMethod = ExtractionMethod.NONE,
                analysisRoute = AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT,
            )
            _draftAttachments.value = _draftAttachments.value + placeholder
            startAttachmentProcessingJob(attachmentId = attachmentId, uri = uri)
        }
    }

    private fun startAttachmentProcessingJob(
        attachmentId: String,
        uri: Uri,
        requestedRange: PageRangeSelection? = null,
    ) {
        attachmentJobs[attachmentId]?.cancel()
        attachmentJobs[attachmentId] = viewModelScope.launch {
            var workingCopyPath: String? = null
            var previewPath: String? = null
            try {
                updateDraftAttachment(attachmentId) {
                    it.copy(state = AttachmentState.READING, errorMessage = null)
                }

                val inspection = fileProcessor.inspect(
                    uriString = uri.toString(),
                    displayNameHint = null,
                    mimeHint = null,
                )
                workingCopyPath = inspection.workingCopyPath

                val otherDrafts = _draftAttachments.value.filter { it.id != attachmentId }
                val otherValidBytes = otherDrafts
                    .filter { it.state != AttachmentState.FAILED && it.state != AttachmentState.CANCELLED }
                    .sumOf { it.sizeBytes }
                val otherActiveCount = otherDrafts.count {
                    it.state != AttachmentState.FAILED && it.state != AttachmentState.CANCELLED
                }
                val limits = preferences.value.files.limits
                val validation = fileProcessor.validate(
                    inspection = inspection,
                    limits = limits,
                    currentDraftTotalBytes = otherValidBytes,
                    currentDraftCount = otherActiveCount,
                )

                if (!validation.isValid || inspection.detectedType == null) {
                    workingCopyPath?.let { fileProcessor.cleanup(listOf(it)) }
                    val err = validation.errorMessage ?: inspection.rejectionReason ?: "Unsupported file."
                    updateDraftAttachment(attachmentId) {
                        it.copy(
                            displayName = inspection.sanitizedName,
                            extension = inspection.extension,
                            mimeType = inspection.reportedMime ?: it.mimeType,
                            sizeBytes = inspection.sizeBytes,
                            state = AttachmentState.FAILED,
                            workingCopyPath = null,
                            errorMessage = err,
                        )
                    }
                    settingsStore.saveDraftAttachments(_draftAttachments.value)
                    auditLogRepository.record(
                        AuditLevel.ERROR,
                        "files",
                        "FILE_VALIDATION_FAILED",
                        "Rejected ${inspection.sanitizedName}: $err",
                    )
                    return@launch
                }

                val detectedType = inspection.detectedType
                val initialRange = if (detectedType == SupportedFileType.PDF && (inspection.pdfTotalPages ?: 0) > 0) {
                    val total = inspection.pdfTotalPages ?: 1
                    requestedRange?.normalized(total)
                        ?: PageRangeSelection(1, minOf(total, limits.maxPdfPagesToProcess))
                } else null

                val staged = DraftAttachment(
                    id = attachmentId,
                    sourceUriString = uri.toString(),
                    displayName = inspection.sanitizedName,
                    extension = inspection.extension,
                    mimeType = inspection.reportedMime ?: detectedType.primaryMime,
                    detectedType = detectedType,
                    sizeBytes = inspection.sizeBytes,
                    state = AttachmentState.PROCESSING,
                    extractionMethod = ExtractionMethod.NONE,
                    analysisRoute = AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT,
                    totalPages = inspection.pdfTotalPages ?: 0,
                    selectedPageRange = initialRange,
                    imageWidth = inspection.imageWidth,
                    imageHeight = inspection.imageHeight,
                    workingCopyPath = inspection.workingCopyPath,
                    warnings = validation.warnings,
                )
                updateDraftAttachment(attachmentId) { staged }

                val previewInfo = runCatching { fileProcessor.createPreview(staged) }.getOrNull()
                previewPath = previewInfo?.thumbnailPath

                val extraction = fileProcessor.extractText(
                    attachment = staged,
                    limits = limits,
                    pageRange = initialRange,
                )

                if (!extraction.success && !detectedType.isImage) {
                    val err = extraction.errorMessage ?: "Could not process ${staged.displayName}."
                    updateDraftAttachment(attachmentId) {
                        it.copy(
                            state = AttachmentState.FAILED,
                            previewPath = previewPath,
                            errorMessage = err,
                        )
                    }
                    settingsStore.saveDraftAttachments(_draftAttachments.value)
                    auditLogRepository.record(
                        AuditLevel.ERROR,
                        "files",
                        "FILE_EXTRACT_FAILED",
                        "Failed processing ${staged.displayName}: $err",
                    )
                    return@launch
                }

                val combinedWarnings = (validation.warnings + extraction.warnings).distinct()
                val textOrNull = extraction.extractedText.takeIf { it.isNotBlank() }
                val activeChat = providerStore.activeProvider.first()
                val preliminary = staged.copy(
                    state = AttachmentState.ATTACHED_TO_DRAFT,
                    extractionMethod = if (detectedType.isImage && !extraction.isOcrDerived) {
                        ExtractionMethod.NATIVE_VISION
                    } else {
                        extraction.extractionMethod
                    },
                    ocrUsed = extraction.isOcrDerived && !textOrNull.isNullOrBlank(),
                    ocrWarnings = extraction.ocrWarnings,
                    pagesProcessed = extraction.pagesProcessed,
                    totalPages = maxOf(staged.totalPages, extraction.totalPages),
                    selectedPageRange = if (detectedType == SupportedFileType.PDF && extraction.totalPages > 0) {
                        initialRange ?: PageRangeSelection(1, minOf(extraction.totalPages, limits.maxPdfPagesToProcess))
                    } else null,
                    bytesProcessed = extraction.bytesProcessed,
                    extractedChars = textOrNull?.length ?: 0,
                    estimatedTokens = DocumentChunkRetriever.estimateAttachmentTokens(textOrNull, detectedType.isImage),
                    isTruncated = extraction.isTruncated,
                    truncationNote = extraction.truncationNote,
                    scannedPdfDetected = extraction.scannedPdfDetected,
                    exifStripped = detectedType.isImage,
                    previewPath = previewPath,
                    extractedText = textOrNull,
                    warnings = combinedWarnings,
                    errorMessage = null,
                )
                val plan = FileAnalysisRouter.planRoute(
                    attachment = preliminary,
                    activeChatProvider = activeChat,
                    separateVisionProvider = preferences.value.files.visionProvider,
                    hasDedicatedVisionKey = _hasDedicatedVisionKey.value,
                )
                val finalized = preliminary.copy(analysisRoute = plan.route)
                updateDraftAttachment(attachmentId) { finalized }
                settingsStore.saveDraftAttachments(_draftAttachments.value)

                auditLogRepository.record(
                    AuditLevel.SUCCESS,
                    "files",
                    "FILE_ATTACHED",
                    "Attached ${finalized.displayName} (${finalized.detectedType.id}, ${finalized.formattedSize}, route=${plan.route.name}, ocr=${finalized.ocrUsed})",
                )
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    val paths = listOfNotNull(workingCopyPath, previewPath)
                    if (paths.isNotEmpty()) fileProcessor.cleanup(paths)
                    updateDraftAttachment(attachmentId) {
                        it.copy(
                            state = AttachmentState.CANCELLED,
                            workingCopyPath = null,
                            previewPath = null,
                            errorMessage = "Cancelled",
                        )
                    }
                    settingsStore.saveDraftAttachments(_draftAttachments.value)
                    auditLogRepository.record(
                        AuditLevel.INFO,
                        "files",
                        "FILE_CANCELLED",
                        "Cancelled processing attachment id=$attachmentId",
                    )
                }
                throw ce
            } catch (t: Throwable) {
                val paths = listOfNotNull(workingCopyPath, previewPath)
                if (paths.isNotEmpty()) fileProcessor.cleanup(paths)
                val msg = t.message?.take(120)?.ifBlank { null } ?: "Unexpected file processing error."
                updateDraftAttachment(attachmentId) {
                    it.copy(
                        state = AttachmentState.FAILED,
                        workingCopyPath = null,
                        previewPath = null,
                        errorMessage = msg,
                    )
                }
                settingsStore.saveDraftAttachments(_draftAttachments.value)
                auditLogRepository.record(
                    AuditLevel.ERROR,
                    "files",
                    "FILE_PROCESS_ERROR",
                    "Attachment processing error: $msg",
                )
            } finally {
                attachmentJobs.remove(attachmentId)
            }
        }
    }

    fun cancelAttachmentProcessing(attachmentId: String) {
        attachmentJobs[attachmentId]?.cancel()
    }

    fun retryAttachmentProcessing(attachmentId: String) {
        val current = _draftAttachments.value.firstOrNull { it.id == attachmentId } ?: return
        val uri = runCatching { Uri.parse(current.sourceUriString) }.getOrNull() ?: return
        startAttachmentProcessingJob(attachmentId, uri, current.selectedPageRange)
    }

    fun updatePdfPageRange(attachmentId: String, startPage: Int, endPage: Int) {
        val current = _draftAttachments.value.firstOrNull { it.id == attachmentId } ?: return
        if (current.detectedType != SupportedFileType.PDF) return
        val limits = preferences.value.files.limits
        val total = current.totalPages.coerceAtLeast(1)
        val normalized = PageRangeSelection(startPage, endPage).normalized(total)
        val boundedEnd = minOf(normalized.endPage, normalized.startPage + limits.maxPdfPagesToProcess - 1)
        val finalRange = PageRangeSelection(normalized.startPage, boundedEnd)

        attachmentJobs[attachmentId]?.cancel()
        attachmentJobs[attachmentId] = viewModelScope.launch {
            updateDraftAttachment(attachmentId) {
                it.copy(
                    state = AttachmentState.PROCESSING,
                    selectedPageRange = finalRange,
                    errorMessage = null,
                )
            }
            val workExists = current.workingCopyPath?.let { File(it).exists() } == true
            val staged = if (workExists) {
                current.copy(selectedPageRange = finalRange)
            } else {
                val inspected = fileProcessor.inspect(current.sourceUriString, current.displayName, current.mimeType)
                if (inspected.workingCopyPath == null) {
                    updateDraftAttachment(attachmentId) {
                        it.copy(
                            state = AttachmentState.FAILED,
                            errorMessage = inspected.rejectionReason ?: "Source PDF unavailable.",
                        )
                    }
                    return@launch
                }
                current.copy(workingCopyPath = inspected.workingCopyPath, selectedPageRange = finalRange)
            }

            val extraction = fileProcessor.extractText(staged, limits, finalRange)
            if (!extraction.success) {
                updateDraftAttachment(attachmentId) {
                    it.copy(
                        state = AttachmentState.FAILED,
                        errorMessage = extraction.errorMessage ?: "Failed extracting selected pages.",
                    )
                }
                settingsStore.saveDraftAttachments(_draftAttachments.value)
                return@launch
            }
            val textOrNull = extraction.extractedText.takeIf { it.isNotBlank() }
            updateDraftAttachment(attachmentId) {
                it.copy(
                    state = AttachmentState.ATTACHED_TO_DRAFT,
                    extractionMethod = extraction.extractionMethod,
                    ocrUsed = extraction.isOcrDerived && !textOrNull.isNullOrBlank(),
                    ocrWarnings = extraction.ocrWarnings,
                    pagesProcessed = extraction.pagesProcessed,
                    totalPages = maxOf(it.totalPages, extraction.totalPages),
                    selectedPageRange = finalRange,
                    bytesProcessed = extraction.bytesProcessed,
                    extractedChars = textOrNull?.length ?: 0,
                    estimatedTokens = DocumentChunkRetriever.estimateAttachmentTokens(textOrNull, false),
                    isTruncated = extraction.isTruncated,
                    truncationNote = extraction.truncationNote,
                    scannedPdfDetected = extraction.scannedPdfDetected,
                    workingCopyPath = staged.workingCopyPath,
                    extractedText = textOrNull,
                    warnings = extraction.warnings,
                    errorMessage = null,
                )
            }
            settingsStore.saveDraftAttachments(_draftAttachments.value)
        }
    }

    fun removeDraftAttachment(attachmentId: String) {
        attachmentJobs[attachmentId]?.cancel()
        attachmentJobs.remove(attachmentId)
        val removed = _draftAttachments.value.firstOrNull { it.id == attachmentId } ?: return
        _draftAttachments.value = _draftAttachments.value.filterNot { it.id == attachmentId }
        viewModelScope.launch {
            fileProcessor.cleanup(listOfNotNull(removed.workingCopyPath, removed.previewPath, removed.visionCachePath))
            settingsStore.saveDraftAttachments(_draftAttachments.value)
            auditLogRepository.record(
                AuditLevel.INFO,
                "files",
                "FILE_REMOVED",
                "Removed draft attachment ${removed.displayName}",
            )
        }
    }

    fun clearDraftAttachments() {
        val current = _draftAttachments.value
        if (current.isEmpty()) return
        current.forEach { att ->
            attachmentJobs[att.id]?.cancel()
            attachmentJobs.remove(att.id)
        }
        _draftAttachments.value = emptyList()
        _fileNoticeMessage.value = null
        viewModelScope.launch {
            val paths = current.flatMap { listOfNotNull(it.workingCopyPath, it.previewPath, it.visionCachePath) }
            fileProcessor.cleanup(paths)
            settingsStore.saveDraftAttachments(emptyList())
            auditLogRepository.record(
                AuditLevel.INFO,
                "files",
                "FILES_CLEARED",
                "Cleared ${current.size} draft attachment(s)",
            )
        }
    }

    private fun updateDraftAttachment(
        id: String,
        transform: (DraftAttachment) -> DraftAttachment,
    ) {
        _draftAttachments.value = _draftAttachments.value.map { att ->
            if (att.id == id) transform(att) else att
        }
    }

    fun submitCurrentMessage() {
        val text = _composerText.value.trim()
        val currentAttachments = _draftAttachments.value
        if (text.isEmpty() && currentAttachments.isEmpty()) return
        if (_activeGeneration.value != null || activeStreamJob?.isActive == true) {
            return
        }

        val stillProcessing = currentAttachments.any {
            it.state == AttachmentState.SELECTED ||
                it.state == AttachmentState.READING ||
                it.state == AttachmentState.PROCESSING
        }
        if (stillProcessing) {
            _fileNoticeMessage.value = "Wait for file processing to finish (or cancel it) before sending."
            return
        }

        val anyFailedOrCancelled = currentAttachments.any {
            it.state == AttachmentState.FAILED || it.state == AttachmentState.CANCELLED
        }
        if (anyFailedOrCancelled) {
            _fileNoticeMessage.value = "Remove or retry failed/cancelled attachments before sending."
            return
        }

        viewModelScope.launch {
            val handle = providerStore.getActiveProviderHandle()
            if (handle == null) {
                // Keep typed draft & attachments intact and show actionable setup prompt; never fake a reply.
                _showMissingProviderPrompt.value = true
                auditLogRepository.record(
                    level = AuditLevel.INFO,
                    module = "chat",
                    code = "CHAT_NO_PROVIDER",
                    message = "Prompted user to configure active AI provider before sending",
                )
                return@launch
            }

            val fileSettings = preferences.value.files
            val routes = currentAttachments.associate { att ->
                att.id to FileAnalysisRouter.planRoute(
                    attachment = att,
                    activeChatProvider = handle.config,
                    separateVisionProvider = fileSettings.visionProvider,
                    hasDedicatedVisionKey = _hasDedicatedVisionKey.value,
                )
            }

            val unsupported = routes.values.firstOrNull { !it.canProceed || it.route == AnalysisRoute.UNSUPPORTED }
            if (unsupported != null) {
                _fileNoticeMessage.value = unsupported.reason
                auditLogRepository.record(
                    level = AuditLevel.ERROR,
                    module = "files",
                    code = "FILE_ROUTE_UNSUPPORTED",
                    message = unsupported.reason,
                )
                return@launch
            }

            val usesSeparateVision = routes.values.any { it.usesSeparateVisionProvider }
            val needsFileConsent = currentAttachments.isNotEmpty() && !fileSettings.limits.filePrivacyDisclosureAccepted
            val needsVisionConsent = usesSeparateVision && !fileSettings.limits.visionProviderPrivacyAccepted
            if (needsFileConsent || needsVisionConsent) {
                _pendingFilePrivacyPrompt.value = PendingFilePrivacyPrompt(
                    needsFileDisclosure = needsFileConsent,
                    needsVisionProviderDisclosure = needsVisionConsent,
                    targetProviderLabel = "${handle.config.displayName} (${handle.config.modelId})",
                    visionProviderLabel = if (usesSeparateVision) {
                        "${fileSettings.visionProvider.displayName} (${fileSettings.visionProvider.modelId})"
                    } else null,
                    filesCount = currentAttachments.size,
                )
                return@launch
            }

            _showMissingProviderPrompt.value = false
            _contextOverflowMessageId.value = null
            _fileNoticeMessage.value = null
            lastVoiceFailedAssistantId = null

            val attachmentsToSend = currentAttachments.map { att ->
                val planned = routes[att.id]?.route ?: att.analysisRoute
                att.copy(
                    state = AttachmentState.UPLOADING,
                    analysisRoute = planned,
                )
            }

            val turn = conversationRepository.createTurnForSend(
                conversationId = _activeConversationId.value,
                userText = text,
                providerId = handle.config.id,
                providerName = handle.config.displayName,
                modelId = handle.config.modelId,
                attachments = attachmentsToSend,
            )

            _activeConversationId.value = turn.conversationId
            _composerOpen.value = true
            _composerText.value = ""
            _draftAttachments.value = emptyList()
            draftSaveJob?.cancel()
            settingsStore.saveDraftText("")
            settingsStore.saveDraftAttachments(emptyList())
            settingsStore.saveSessionFocus(turn.conversationId, true)

            launchAssistantStream(
                conversationId = turn.conversationId,
                assistantMessageId = turn.assistantMessageId,
                targetUserOrderIndex = turn.userOrderIndex,
                versionNumber = 1,
                totalVersions = 1,
                handle = handle,
                charBudget = ContextWindowBuilder.DEFAULT_CHAR_BUDGET,
                forceCompactSummary = false,
                targetAttachments = attachmentsToSend,
                attachmentRoutes = routes,
                userMessageId = turn.userMessageId,
            )
        }
    }

    private suspend fun submitVoiceTranscriptAndAwaitReply(transcript: String): VoiceAiTurnOutcome {
        val cleaned = transcript.trim()
        if (cleaned.isEmpty()) return VoiceAiTurnOutcome.Cancelled

        val handle = providerStore.getActiveProviderHandle()
        if (handle == null) {
            applyVoiceDraftAndOpenChat(cleaned)
            return VoiceAiTurnOutcome.MissingProvider
        }

        val failedIdToRetry = lastVoiceFailedAssistantId
        val targetInfo = if (failedIdToRetry != null) {
            val regen = conversationRepository.prepareAssistantRegeneration(
                assistantMessageId = failedIdToRetry,
                modelId = handle.config.modelId,
            )
            if (regen != null) {
                QuadTurnTarget(
                    conversationId = regen.conversationId,
                    assistantMessageId = regen.assistantMessageId,
                    userOrderIndex = regen.targetUserOrderIndex,
                    version = regen.newVersionNumber,
                )
            } else {
                null
            }
        } else {
            null
        } ?: run {
            val turn = conversationRepository.createTurnForSend(
                conversationId = _activeConversationId.value,
                userText = cleaned,
                providerId = handle.config.id,
                providerName = handle.config.displayName,
                modelId = handle.config.modelId,
            )
            _activeConversationId.value = turn.conversationId
            _composerOpen.value = true
            settingsStore.saveSessionFocus(turn.conversationId, true)
            QuadTurnTarget(
                conversationId = turn.conversationId,
                assistantMessageId = turn.assistantMessageId,
                userOrderIndex = turn.userOrderIndex,
                version = 1,
            )
        }

        val outcomeDeferred = CompletableDeferred<VoiceAiTurnOutcome>()
        launchAssistantStream(
            conversationId = targetInfo.conversationId,
            assistantMessageId = targetInfo.assistantMessageId,
            targetUserOrderIndex = targetInfo.userOrderIndex,
            versionNumber = targetInfo.version,
            totalVersions = targetInfo.version,
            handle = handle,
            charBudget = ContextWindowBuilder.DEFAULT_CHAR_BUDGET,
            forceCompactSummary = false,
            outcomeDeferred = outcomeDeferred,
        )

        val outcome = outcomeDeferred.await()
        lastVoiceFailedAssistantId = when (outcome) {
            is VoiceAiTurnOutcome.Failed, VoiceAiTurnOutcome.Cancelled -> targetInfo.assistantMessageId
            else -> null
        }
        return outcome
    }

    private data class QuadTurnTarget(
        val conversationId: String,
        val assistantMessageId: String,
        val userOrderIndex: Int,
        val version: Int,
    )

    fun stopGenerating() {
        activeStreamJob?.cancel()
    }

    fun regenerateAssistantMessage(assistantMessageId: String) {
        if (_activeGeneration.value != null || activeStreamJob?.isActive == true) return
        viewModelScope.launch {
            val handle = providerStore.getActiveProviderHandle()
            if (handle == null) {
                _showMissingProviderPrompt.value = true
                return@launch
            }
            _showMissingProviderPrompt.value = false
            _contextOverflowMessageId.value = null

            val target = conversationRepository.prepareAssistantRegeneration(
                assistantMessageId = assistantMessageId,
                modelId = handle.config.modelId,
            ) ?: return@launch

            val (regenAttachments, regenRoutes, regenUserMsgId) = loadAttachmentsForRegeneration(
                conversationId = target.conversationId,
                targetUserOrderIndex = target.targetUserOrderIndex,
                handle = handle,
            )

            launchAssistantStream(
                conversationId = target.conversationId,
                assistantMessageId = target.assistantMessageId,
                targetUserOrderIndex = target.targetUserOrderIndex,
                versionNumber = target.newVersionNumber,
                totalVersions = target.newVersionNumber,
                handle = handle,
                charBudget = ContextWindowBuilder.DEFAULT_CHAR_BUDGET,
                forceCompactSummary = false,
                targetAttachments = regenAttachments,
                attachmentRoutes = regenRoutes,
                userMessageId = regenUserMsgId,
            )
        }
    }

    fun compactContextAndRetry(assistantMessageId: String) {
        if (_activeGeneration.value != null || activeStreamJob?.isActive == true) return
        viewModelScope.launch {
            val handle = providerStore.getActiveProviderHandle()
            if (handle == null) {
                _showMissingProviderPrompt.value = true
                return@launch
            }
            _showMissingProviderPrompt.value = false
            _contextOverflowMessageId.value = null

            val target = conversationRepository.prepareAssistantRegeneration(
                assistantMessageId = assistantMessageId,
                modelId = handle.config.modelId,
            ) ?: return@launch

            val (regenAttachments, regenRoutes, regenUserMsgId) = loadAttachmentsForRegeneration(
                conversationId = target.conversationId,
                targetUserOrderIndex = target.targetUserOrderIndex,
                handle = handle,
            )

            launchAssistantStream(
                conversationId = target.conversationId,
                assistantMessageId = target.assistantMessageId,
                targetUserOrderIndex = target.targetUserOrderIndex,
                versionNumber = target.newVersionNumber,
                totalVersions = target.newVersionNumber,
                handle = handle,
                charBudget = ContextWindowBuilder.COMPACT_CHAR_BUDGET,
                forceCompactSummary = true,
                targetAttachments = regenAttachments,
                attachmentRoutes = regenRoutes,
                userMessageId = regenUserMsgId,
            )
        }
    }

    private suspend fun loadAttachmentsForRegeneration(
        conversationId: String,
        targetUserOrderIndex: Int,
        handle: ActiveProviderHandle,
    ): Triple<List<DraftAttachment>, Map<String, AttachmentRoutePlan>, String?> {
        val msgs = conversationRepository.getMessagesSnapshot(conversationId)
        val userMsg = msgs.firstOrNull {
            it.role == MessageRole.USER.name && it.orderIndex == targetUserOrderIndex
        } ?: return Triple(emptyList(), emptyMap(), null)

        val entities = conversationRepository.getAttachmentsForMessage(userMsg.id)
        if (entities.isEmpty()) return Triple(emptyList(), emptyMap(), userMsg.id)

        val drafts = entities.map { entity ->
            val fileType = SupportedFileType.fromId(entity.fileTypeId) ?: SupportedFileType.TXT
            val method = runCatching { ExtractionMethod.valueOf(entity.extractionMethod) }
                .getOrDefault(ExtractionMethod.NONE)
            val route = runCatching { AnalysisRoute.valueOf(entity.analysisRoute) }
                .getOrDefault(AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT)
            DraftAttachment(
                id = entity.id,
                sourceUriString = entity.uriString,
                displayName = entity.displayName,
                extension = entity.extension,
                mimeType = entity.mimeType,
                detectedType = fileType,
                sizeBytes = entity.sizeBytes,
                state = AttachmentState.READY,
                extractionMethod = method,
                analysisRoute = route,
                ocrUsed = entity.ocrUsed,
                pagesProcessed = entity.pagesProcessed,
                totalPages = entity.totalPages,
                bytesProcessed = entity.bytesProcessed,
                extractedChars = entity.extractedChars,
                estimatedTokens = entity.estimatedTokens,
                isTruncated = entity.isTruncated,
                truncationNote = entity.truncationNote,
                scannedPdfDetected = entity.scannedPdfDetected,
                previewPath = entity.thumbnailPath,
                extractedText = entity.retainedContent,
                createdAt = entity.createdAt,
            )
        }
        val fileSettings = preferences.value.files
        val routes = drafts.associate { att ->
            att.id to FileAnalysisRouter.planRoute(
                attachment = att,
                activeChatProvider = handle.config,
                separateVisionProvider = fileSettings.visionProvider,
                hasDedicatedVisionKey = _hasDedicatedVisionKey.value,
            )
        }
        return Triple(drafts, routes, userMsg.id)
    }

    fun selectAssistantVersion(assistantMessageId: String, targetVersion: Int) {
        if (_activeGeneration.value?.assistantMessageId == assistantMessageId) return
        viewModelScope.launch {
            conversationRepository.selectAssistantVersion(assistantMessageId, targetVersion)
        }
    }

    private fun launchAssistantStream(
        conversationId: String,
        assistantMessageId: String,
        targetUserOrderIndex: Int,
        versionNumber: Int,
        totalVersions: Int,
        handle: ActiveProviderHandle,
        charBudget: Int,
        forceCompactSummary: Boolean,
        targetAttachments: List<DraftAttachment> = emptyList(),
        attachmentRoutes: Map<String, AttachmentRoutePlan> = emptyMap(),
        userMessageId: String? = null,
        outcomeDeferred: CompletableDeferred<VoiceAiTurnOutcome>? = null,
    ) {
        activeStreamJob?.cancel()
        activeStreamJob = viewModelScope.launch {
            val accumulated = StringBuilder()
            var lastDbFlushTime = 0L
            var terminalRecorded = false
            val tempVisionPathsToCleanup = mutableListOf<String>()

            _activeGeneration.value = ActiveGenerationState(
                conversationId = conversationId,
                assistantMessageId = assistantMessageId,
                partialText = "",
                awaitingFirstToken = true,
                modelId = handle.config.modelId,
            )

            try {
                val fileSettings = preferences.value.files
                val limits = fileSettings.limits
                val preparedImages = mutableListOf<PromptImagePart>()
                val effectiveAttachments = mutableListOf<DraftAttachment>()

                if (targetAttachments.isNotEmpty() && userMessageId != null) {
                    conversationRepository.updateAttachmentOutcomeForMessage(
                        messageId = userMessageId,
                        state = AttachmentState.UPLOADING,
                    )
                }

                for (att in targetAttachments) {
                    val plan = attachmentRoutes[att.id]
                    when (plan?.route) {
                        AnalysisRoute.NATIVE_MULTIMODAL_VISION -> {
                            val prepared = fileProcessor.prepareImageForVision(att, limits)
                            prepared.base64CachePath?.let { tempVisionPathsToCleanup.add(it) }
                            tempVisionPathsToCleanup.addAll(prepared.renderedPdfPagePaths)

                            if (!prepared.success) {
                                // Only fallback if local OCR/text was already present
                                if (att.extractedText.isNullOrBlank()) {
                                    throw IllegalStateException(
                                        prepared.errorMessage ?: "Could not prepare visual payload for ${att.displayName}.",
                                    )
                                } else {
                                    effectiveAttachments.add(att)
                                }
                            } else {
                                val dataUri = prepared.base64DataUri
                                if (dataUri != null) {
                                    preparedImages.add(PromptImagePart(dataUri = dataUri, detail = "auto"))
                                } else {
                                    for (pagePath in prepared.renderedPdfPagePaths) {
                                        val bytes = runCatching { File(pagePath).readBytes() }.getOrNull()
                                        if (bytes != null && bytes.isNotEmpty()) {
                                            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                            preparedImages.add(PromptImagePart("data:image/jpeg;base64,$b64"))
                                        }
                                    }
                                }
                                effectiveAttachments.add(att)
                            }
                        }
                        AnalysisRoute.SEPARATE_VISION_PROVIDER -> {
                            val inspectedNote = analyzeWithSeparateVisionProvider(
                                attachment = att,
                                limits = limits,
                                visionConfig = fileSettings.visionProvider,
                                activeChatHandle = handle,
                                tempVisionPathsToCleanup = tempVisionPathsToCleanup,
                            )
                            val mergedText = buildString {
                                if (!att.extractedText.isNullOrBlank()) {
                                    append(att.extractedText)
                                    append("\n\n")
                                }
                                append("[Separate Vision Analysis (${fileSettings.visionProvider.modelId})]\n")
                                append(inspectedNote)
                            }
                            effectiveAttachments.add(
                                att.copy(
                                    extractedText = mergedText,
                                    extractedChars = mergedText.length,
                                ),
                            )
                        }
                        else -> effectiveAttachments.add(att)
                    }
                }

                if (userMessageId != null && effectiveAttachments.isNotEmpty()) {
                    conversationRepository.updateAttachmentOutcomeForMessage(
                        messageId = userMessageId,
                        state = AttachmentState.ANALYZING,
                    )
                }

                val history = conversationRepository.getMessagesSnapshot(conversationId)
                var existingSummary = conversationRepository.getSummarySnapshot(conversationId)

                val initialBuilt = ContextWindowBuilder.build(
                    orderedMessages = history,
                    targetUserOrderIndex = targetUserOrderIndex,
                    summary = existingSummary,
                    charBudget = charBudget,
                    targetAttachments = effectiveAttachments,
                    targetImages = preparedImages,
                )

                val shouldUpdateSummary = forceCompactSummary || ConversationSummarizer.shouldRefreshSummary(
                    allMessages = history,
                    includedOrderIndices = initialBuilt.includedOrderIndices,
                    existingSummary = existingSummary,
                )

                val finalBuilt = if (shouldUpdateSummary) {
                    val untilOrder = if (forceCompactSummary) {
                        targetUserOrderIndex
                    } else {
                        initialBuilt.includedOrderIndices.minOrNull() ?: targetUserOrderIndex
                    }
                    val refreshed = ConversationSummarizer.buildExtractiveSummary(
                        conversationId = conversationId,
                        allMessages = history,
                        untilOrderExclusive = untilOrder,
                        existingSummary = existingSummary,
                    )
                    if (refreshed != null) {
                        conversationRepository.saveSummary(refreshed)
                        existingSummary = refreshed
                        ContextWindowBuilder.build(
                            orderedMessages = history,
                            targetUserOrderIndex = targetUserOrderIndex,
                            summary = refreshed,
                            charBudget = charBudget,
                            targetAttachments = effectiveAttachments,
                            targetImages = preparedImages,
                        )
                    } else {
                        initialBuilt
                    }
                } else {
                    initialBuilt
                }

                val apiKey = handle.loadApiKey()
                val request = ChatCompletionRequest(
                    baseUrl = handle.config.baseUrl,
                    modelId = handle.config.modelId,
                    apiKey = apiKey,
                    allowLocalHttp = handle.config.allowLocalHttp,
                    timeoutSeconds = handle.config.timeoutSeconds,
                    temperature = handle.config.temperature,
                    maxOutputTokens = handle.config.maxOutputTokens,
                    messages = finalBuilt.promptMessages,
                    preferStreaming = true,
                )

                auditLogRepository.record(
                    level = AuditLevel.WORKING,
                    module = "chat",
                    code = "CHAT_REQUEST_START",
                    message = "Sending ${finalBuilt.promptMessages.size} context msgs (~${finalBuilt.estimatedTokens} tok, ${effectiveAttachments.size} files, ${preparedImages.size} imgs) to ${handle.config.displayName}/${handle.config.modelId}",
                )

                val adapter = adapterRegistry.adapterFor(handle.config.protocol)
                adapter.streamChatCompletion(request).collect { event ->
                    when (event) {
                        ChatStreamEvent.Started -> {
                            _activeGeneration.value = ActiveGenerationState(
                                conversationId = conversationId,
                                assistantMessageId = assistantMessageId,
                                partialText = accumulated.toString(),
                                awaitingFirstToken = accumulated.isEmpty(),
                                modelId = handle.config.modelId,
                            )
                        }
                        is ChatStreamEvent.Delta -> {
                            accumulated.append(event.text)
                            val partial = accumulated.toString()
                            _activeGeneration.value = ActiveGenerationState(
                                conversationId = conversationId,
                                assistantMessageId = assistantMessageId,
                                partialText = partial,
                                awaitingFirstToken = false,
                                modelId = handle.config.modelId,
                            )
                            val now = System.currentTimeMillis()
                            if (now - lastDbFlushTime >= STREAM_FLUSH_INTERVAL_MS) {
                                lastDbFlushTime = now
                                conversationRepository.updateStreamingProgress(
                                    assistantMessageId = assistantMessageId,
                                    partialContent = partial,
                                    activeVersion = versionNumber,
                                    totalVersions = totalVersions,
                                )
                            }
                        }
                        is ChatStreamEvent.Completed -> {
                            val finalText = event.fullText.ifEmpty { accumulated.toString() }
                            terminalRecorded = true
                            if (finalText.isBlank()) {
                                val msg = "Provider completed without returning any message text."
                                conversationRepository.finishAssistantTurn(
                                    conversationId = conversationId,
                                    assistantMessageId = assistantMessageId,
                                    content = "",
                                    state = MessageState.FAILED,
                                    errorMessage = msg,
                                    errorCode = null,
                                    modelId = handle.config.modelId,
                                    versionNumber = versionNumber,
                                    totalVersions = totalVersions,
                                )
                                if (userMessageId != null && effectiveAttachments.isNotEmpty()) {
                                    conversationRepository.updateAttachmentOutcomeForMessage(
                                        messageId = userMessageId,
                                        state = AttachmentState.FAILED,
                                        errorMessage = msg,
                                    )
                                }
                                auditLogRepository.record(
                                    level = AuditLevel.ERROR,
                                    module = "chat",
                                    code = "CHAT_EMPTY_RESPONSE",
                                    message = "${handle.config.displayName}/${handle.config.modelId} returned empty response",
                                )
                                outcomeDeferred?.complete(VoiceAiTurnOutcome.Failed(msg))
                            } else {
                                conversationRepository.finishAssistantTurn(
                                    conversationId = conversationId,
                                    assistantMessageId = assistantMessageId,
                                    content = finalText,
                                    state = MessageState.COMPLETED,
                                    errorMessage = null,
                                    errorCode = null,
                                    modelId = handle.config.modelId,
                                    versionNumber = versionNumber,
                                    totalVersions = totalVersions,
                                )
                                if (userMessageId != null && effectiveAttachments.isNotEmpty()) {
                                    conversationRepository.updateAttachmentOutcomeForMessage(
                                        messageId = userMessageId,
                                        state = AttachmentState.COMPLETED,
                                        providerUsed = handle.config.displayName,
                                        modelUsed = handle.config.modelId,
                                        errorMessage = null,
                                    )
                                }
                                auditLogRepository.record(
                                    level = AuditLevel.SUCCESS,
                                    module = "chat",
                                    code = "CHAT_COMPLETED",
                                    message = "Completed reply (${finalText.length} chars, stream=${event.usedStreaming}) via ${handle.config.displayName}/${handle.config.modelId}",
                                )
                                outcomeDeferred?.complete(VoiceAiTurnOutcome.Completed(conversationId, finalText))
                            }
                        }
                        is ChatStreamEvent.Failed -> {
                            terminalRecorded = true
                            val partial = accumulated.toString()
                            val errorMsg = humanConnectionError(event.connectionState)
                            val httpCode = extractHttpCode(event.connectionState)
                            if (event.isContextLengthExceeded) {
                                _contextOverflowMessageId.value = assistantMessageId
                            }
                            conversationRepository.finishAssistantTurn(
                                conversationId = conversationId,
                                assistantMessageId = assistantMessageId,
                                content = partial,
                                state = MessageState.FAILED,
                                errorMessage = errorMsg,
                                errorCode = httpCode,
                                modelId = handle.config.modelId,
                                versionNumber = versionNumber,
                                totalVersions = totalVersions,
                            )
                            if (userMessageId != null && effectiveAttachments.isNotEmpty()) {
                                conversationRepository.updateAttachmentOutcomeForMessage(
                                    messageId = userMessageId,
                                    state = AttachmentState.FAILED,
                                    errorMessage = errorMsg,
                                )
                            }
                            auditLogRepository.record(
                                level = AuditLevel.ERROR,
                                module = "chat",
                                code = if (event.isContextLengthExceeded) "CHAT_CONTEXT_LIMIT" else "CHAT_FAILED",
                                message = errorMsg,
                            )
                            outcomeDeferred?.complete(VoiceAiTurnOutcome.Failed(errorMsg))
                        }
                    }
                }

                if (!terminalRecorded) {
                    val partial = accumulated.toString()
                    val ok = partial.isNotBlank()
                    val errMsg = if (ok) null else "Connection closed before a response completed."
                    conversationRepository.finishAssistantTurn(
                        conversationId = conversationId,
                        assistantMessageId = assistantMessageId,
                        content = partial,
                        state = if (ok) MessageState.COMPLETED else MessageState.FAILED,
                        errorMessage = errMsg,
                        errorCode = null,
                        modelId = handle.config.modelId,
                        versionNumber = versionNumber,
                        totalVersions = totalVersions,
                    )
                    if (userMessageId != null && effectiveAttachments.isNotEmpty()) {
                        conversationRepository.updateAttachmentOutcomeForMessage(
                            messageId = userMessageId,
                            state = if (ok) AttachmentState.COMPLETED else AttachmentState.FAILED,
                            errorMessage = errMsg,
                        )
                    }
                    outcomeDeferred?.complete(
                        if (ok) VoiceAiTurnOutcome.Completed(conversationId, partial)
                        else VoiceAiTurnOutcome.Failed(errMsg ?: "Connection closed"),
                    )
                }
            } catch (ce: CancellationException) {
                if (!terminalRecorded) {
                    withContext(NonCancellable) {
                        val existingConvo = conversationRepository.getConversation(conversationId)
                        if (existingConvo != null) {
                            conversationRepository.finishAssistantTurn(
                                conversationId = conversationId,
                                assistantMessageId = assistantMessageId,
                                content = accumulated.toString(),
                                state = MessageState.CANCELLED,
                                errorMessage = "Stopped by user",
                                errorCode = null,
                                modelId = handle.config.modelId,
                                versionNumber = versionNumber,
                                totalVersions = totalVersions,
                            )
                            if (userMessageId != null && targetAttachments.isNotEmpty()) {
                                conversationRepository.updateAttachmentOutcomeForMessage(
                                    messageId = userMessageId,
                                    state = AttachmentState.CANCELLED,
                                    errorMessage = "Stopped by user",
                                )
                            }
                        }
                        auditLogRepository.record(
                            level = AuditLevel.INFO,
                            module = "chat",
                            code = "CHAT_CANCELLED",
                            message = "Stopped streaming response (${accumulated.length} partial chars saved)",
                        )
                    }
                }
                outcomeDeferred?.complete(VoiceAiTurnOutcome.Cancelled)
                throw ce
            } catch (t: Throwable) {
                if (!terminalRecorded) {
                    withContext(NonCancellable) {
                        val msg = t.message?.take(140)?.ifBlank { null } ?: "Unexpected chat error."
                        conversationRepository.finishAssistantTurn(
                            conversationId = conversationId,
                            assistantMessageId = assistantMessageId,
                            content = accumulated.toString(),
                            state = MessageState.FAILED,
                            errorMessage = msg,
                            errorCode = null,
                            modelId = handle.config.modelId,
                            versionNumber = versionNumber,
                            totalVersions = totalVersions,
                        )
                        if (userMessageId != null && targetAttachments.isNotEmpty()) {
                            conversationRepository.updateAttachmentOutcomeForMessage(
                                messageId = userMessageId,
                                state = AttachmentState.FAILED,
                                errorMessage = msg,
                            )
                        }
                        auditLogRepository.record(
                            level = AuditLevel.ERROR,
                            module = "chat",
                            code = "CHAT_UNEXPECTED_ERROR",
                            message = msg,
                        )
                        outcomeDeferred?.complete(VoiceAiTurnOutcome.Failed(msg))
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    if (tempVisionPathsToCleanup.isNotEmpty()) {
                        fileProcessor.cleanup(tempVisionPathsToCleanup)
                    }
                    if (preferences.value.files.limits.deleteTempFilesAfterResponse && targetAttachments.isNotEmpty()) {
                        // Purge full working copies & staging vision files after turn completes (keep lightweight thumbnails)
                        val workPaths = targetAttachments.mapNotNull { it.workingCopyPath } +
                            targetAttachments.mapNotNull { it.visionCachePath }
                        if (workPaths.isNotEmpty()) {
                            fileProcessor.cleanup(workPaths)
                        }
                    }
                }
                if (_activeGeneration.value?.assistantMessageId == assistantMessageId) {
                    _activeGeneration.value = null
                }
            }
        }
    }

    private suspend fun analyzeWithSeparateVisionProvider(
        attachment: DraftAttachment,
        limits: AttachmentLimits,
        visionConfig: VisionFileProviderConfig,
        activeChatHandle: ActiveProviderHandle,
        tempVisionPathsToCleanup: MutableList<String>,
    ): String {
        val prepared = fileProcessor.prepareImageForVision(attachment, limits)
        prepared.base64CachePath?.let { tempVisionPathsToCleanup.add(it) }
        tempVisionPathsToCleanup.addAll(prepared.renderedPdfPagePaths)
        if (!prepared.success) {
            throw IllegalStateException(
                prepared.errorMessage ?: "Unable to prepare image for separate Vision provider.",
            )
        }

        val images = buildList {
            if (prepared.base64DataUri != null) {
                add(PromptImagePart(prepared.base64DataUri))
            } else {
                for (path in prepared.renderedPdfPagePaths) {
                    val bytes = runCatching { File(path).readBytes() }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        add(PromptImagePart("data:image/jpeg;base64,$b64"))
                    }
                }
            }
        }
        if (images.isEmpty()) {
            throw IllegalStateException("No visual image frames available for ${attachment.displayName}.")
        }

        val visionApiKey = credentialVault.getKey(VisionFileProviderConfig.VAULT_SLOT_KEY)
            ?: activeChatHandle.loadApiKey()

        val visionRequest = ChatCompletionRequest(
            baseUrl = visionConfig.baseUrl,
            modelId = visionConfig.modelId,
            apiKey = visionApiKey,
            allowLocalHttp = visionConfig.allowLocalHttp,
            timeoutSeconds = visionConfig.timeoutSeconds,
            temperature = 0.1,
            maxOutputTokens = 1200,
            messages = listOf(
                ChatPromptMessage(
                    role = ChatPromptRole.SYSTEM,
                    content = "Describe the attached image(s) accurately and objectively, transcribing any legible text, tables, charts, or UI elements without hallucinating unreadable parts.",
                ),
                ChatPromptMessage(
                    role = ChatPromptRole.USER,
                    content = "Inspect ${attachment.displayName} (${attachment.detectedType.displayName}).",
                    images = images,
                ),
            ),
            preferStreaming = false,
        )

        var resultText: String? = null
        var failureMsg: String? = null
        val adapter = adapterRegistry.adapterFor(ProviderProtocol.OPENAI_COMPATIBLE)
        adapter.streamChatCompletion(visionRequest).collect { ev ->
            when (ev) {
                is ChatStreamEvent.Completed -> resultText = ev.fullText
                is ChatStreamEvent.Failed -> failureMsg = humanConnectionError(ev.connectionState)
                else -> Unit
            }
        }
        if (failureMsg != null || resultText.isNullOrBlank()) {
            throw IllegalStateException(
                "Separate Vision provider failed: ${failureMsg ?: "Empty response"}",
            )
        }
        auditLogRepository.record(
            AuditLevel.SUCCESS,
            "files",
            "SEPARATE_VISION_OK",
            "Analyzed ${attachment.displayName} via ${visionConfig.displayName}/${visionConfig.modelId}",
        )
        return resultText!!
    }

    fun renameConversation(id: String, newTitle: String) {
        viewModelScope.launch {
            conversationRepository.renameConversation(id, newTitle)
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "chat",
                code = "CHAT_RENAMED",
                message = "Renamed conversation to '${newTitle.trim().take(48)}'",
            )
        }
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            if (_activeGeneration.value?.conversationId == id || _activeConversationId.value == id) {
                val job = activeStreamJob
                job?.cancel()
                job?.join()
                lastVoiceFailedAssistantId = null
            }
            val attachments = conversationRepository.getAttachmentsSnapshot(id)
            if (attachments.isNotEmpty()) {
                fileProcessor.cleanup(attachments.mapNotNull { it.thumbnailPath })
            }
            conversationRepository.deleteConversation(id)
            if (_activeConversationId.value == id) {
                _activeConversationId.value = null
                _showMissingProviderPrompt.value = false
                _contextOverflowMessageId.value = null
                _composerOpen.value = false
                settingsStore.saveSessionFocus(null, false)
            }
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "chat",
                code = "CHAT_DELETED",
                message = "Deleted local conversation and its messages",
            )
        }
    }

    suspend fun buildExportForConversation(conversationId: String): Pair<String, String>? {
        val convo = conversationRepository.getConversation(conversationId) ?: return null
        val messages = conversationRepository.getMessagesSnapshot(conversationId)
        val summary = conversationRepository.getSummarySnapshot(conversationId)
        val attachmentsByMsg = conversationRepository.getAttachmentsSnapshot(conversationId)
            .groupBy { it.messageId }
        val filename = sanitizeExportFilename(convo.title)
        val markdown = conversationRepository.formatConversationExport(
            conversation = convo,
            messages = messages,
            summary = summary,
            attachmentsByMessageId = attachmentsByMsg,
        )
        auditLogRepository.record(
            level = AuditLevel.INFO,
            module = "chat",
            code = "CHAT_EXPORTED",
            message = "Prepared Markdown export ($filename, ${messages.size} messages)",
        )
        return filename to markdown
    }

    // ---- Revised Phase 4: API-Based Voice Pipeline Actions ----

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private suspend fun resolveSttCredentials(config: SttProviderConfig): ResolvedVoiceCredentials {
        if (config.useChatProviderCredentials) {
            val chatHandle = providerStore.getActiveProviderHandle()
            val apiKey = chatHandle?.loadApiKey()
            val baseUrl = if (config.providerType == VoiceProviderType.GEMINI &&
                chatHandle?.config?.baseUrl?.contains("generativelanguage.googleapis.com", ignoreCase = true) == true
            ) {
                chatHandle.config.baseUrl
            } else {
                config.baseUrl.ifBlank { config.providerType.defaultSttBaseUrl }
            }
            return ResolvedVoiceCredentials(
                baseUrl = baseUrl,
                apiKey = apiKey,
                allowLocalHttp = config.allowLocalHttp || (chatHandle?.config?.allowLocalHttp ?: false),
                sourceLabel = chatHandle?.let { "Chat Provider (${it.config.displayName})" }
                    ?: "No active Chat provider",
            )
        }
        return ResolvedVoiceCredentials(
            baseUrl = config.baseUrl.ifBlank { config.providerType.defaultSttBaseUrl },
            apiKey = credentialVault.getKey(SttProviderConfig.VAULT_SLOT_KEY),
            allowLocalHttp = config.allowLocalHttp,
            sourceLabel = "Dedicated STT Key (Keystore)",
        )
    }

    private suspend fun resolveTtsCredentials(config: TtsProviderConfig): ResolvedVoiceCredentials {
        if (config.useChatProviderCredentials) {
            val chatHandle = providerStore.getActiveProviderHandle()
            val apiKey = chatHandle?.loadApiKey()
            val baseUrl = if (config.providerType == VoiceProviderType.GEMINI &&
                chatHandle?.config?.baseUrl?.contains("generativelanguage.googleapis.com", ignoreCase = true) == true
            ) {
                chatHandle.config.baseUrl
            } else {
                config.baseUrl.ifBlank { config.providerType.defaultTtsBaseUrl }
            }
            return ResolvedVoiceCredentials(
                baseUrl = baseUrl,
                apiKey = apiKey,
                allowLocalHttp = config.allowLocalHttp || (chatHandle?.config?.allowLocalHttp ?: false),
                sourceLabel = chatHandle?.let { "Chat Provider (${it.config.displayName})" }
                    ?: "No active Chat provider",
            )
        }
        return ResolvedVoiceCredentials(
            baseUrl = config.baseUrl.ifBlank { config.providerType.defaultTtsBaseUrl },
            apiKey = credentialVault.getKey(TtsProviderConfig.VAULT_SLOT_KEY),
            allowLocalHttp = config.allowLocalHttp,
            sourceLabel = "Dedicated TTS Key (Keystore)",
        )
    }

    fun onVoiceScreenEntered() = voiceController.onVoiceScreenEntered()

    fun onVoiceScreenLeft() = voiceController.onVoiceScreenLeft()

    fun onAppForegroundChanged(inForeground: Boolean) = voiceController.onAppForegroundChanged(inForeground)

    fun onVoicePermissionResult(granted: Boolean) = voiceController.onPermissionResult(granted)

    fun onVoiceMicTapped() = voiceController.onPrimaryMicActionTapped()

    fun cancelVoiceRecording() = voiceController.cancelRecording()

    fun retryVoiceTranscription() = voiceController.retryTranscription()

    fun discardPreservedRecording() = voiceController.discardPreservedRecording()

    fun updateVoiceEditableTranscript(text: String) = voiceController.updateEditableTranscript(text)

    fun sendVoiceTranscript() = voiceController.sendTranscript()

    fun retryVoiceAiTurn() = voiceController.retryAiTurn()

    fun retryVoiceSpeechSynthesis() = voiceController.retrySpeechSynthesis()

    fun readPendingCodeBlockAloud() = voiceController.readPendingCodeBlockAloud()

    fun toggleVoicePauseResume() = voiceController.togglePauseResumePlayback()

    fun stopAllVoice() = voiceController.stopAll(clearTranscript = false, reason = null)

    fun switchVoiceToTypedChat() = voiceController.switchToTypedChat()

    fun openProvidersFromVoiceError() = voiceController.openChatProviders()

    fun confirmSttPrivacyAndUpload() = voiceController.confirmSttPrivacyAndUpload()

    fun declineSttPrivacyAndDiscard() = voiceController.declineSttPrivacyAndDiscard()

    fun confirmTtsPrivacyAndSpeak() = voiceController.confirmTtsPrivacyAndSpeak()

    fun declineTtsPrivacy() = voiceController.declineTtsPrivacy()

    // ---- Voice Settings Persistence & Encrypted Keys ----

    fun updateSttConfig(transform: (SttProviderConfig) -> SttProviderConfig) {
        viewModelScope.launch {
            val current = preferences.value.voice.stt
            val updated = transform(current)
            settingsStore.saveSttConfig(updated)
        }
    }

    fun selectSttProviderType(type: VoiceProviderType) {
        updateSttConfig {
            it.copy(
                providerType = type,
                baseUrl = type.defaultSttBaseUrl,
                modelId = type.suggestedSttModel,
            )
        }
        viewModelScope.launch {
            auditLogRepository.record(AuditLevel.INFO, "voice", "STT_PROVIDER_CHANGED", "Selected STT provider=${type.id}")
        }
    }

    fun saveDedicatedSttApiKey(plainKey: String) {
        val trimmed = plainKey.trim()
        if (trimmed.isEmpty()) return
        credentialVault.saveKey(SttProviderConfig.VAULT_SLOT_KEY, trimmed)
        _hasDedicatedSttKey.value = credentialVault.hasKey(SttProviderConfig.VAULT_SLOT_KEY)
        viewModelScope.launch {
            auditLogRepository.record(AuditLevel.SUCCESS, "voice", "STT_KEY_SAVED", "Saved encrypted dedicated STT API key")
        }
    }

    fun clearDedicatedSttApiKey() {
        credentialVault.deleteKey(SttProviderConfig.VAULT_SLOT_KEY)
        _hasDedicatedSttKey.value = credentialVault.hasKey(SttProviderConfig.VAULT_SLOT_KEY)
        viewModelScope.launch {
            auditLogRepository.record(AuditLevel.INFO, "voice", "STT_KEY_CLEARED", "Removed dedicated STT API key")
        }
    }

    fun updateTtsConfig(transform: (TtsProviderConfig) -> TtsProviderConfig) {
        viewModelScope.launch {
            val current = preferences.value.voice.tts
            val updated = transform(current)
            settingsStore.saveTtsConfig(updated)
        }
    }

    fun selectTtsProviderType(type: VoiceProviderType) {
        val supportedFormats = VoiceAudioFormat.supportedForTts(type)
        voiceController.clearLoadedVoices()
        updateTtsConfig {
            it.copy(
                providerType = type,
                baseUrl = type.defaultTtsBaseUrl,
                modelId = type.suggestedTtsModel,
                voiceId = type.suggestedVoiceId,
                outputFormat = supportedFormats.first(),
            )
        }
        viewModelScope.launch {
            auditLogRepository.record(AuditLevel.INFO, "voice", "TTS_PROVIDER_CHANGED", "Selected TTS provider=${type.id}")
        }
    }

    fun saveDedicatedTtsApiKey(plainKey: String) {
        val trimmed = plainKey.trim()
        if (trimmed.isEmpty()) return
        credentialVault.saveKey(TtsProviderConfig.VAULT_SLOT_KEY, trimmed)
        _hasDedicatedTtsKey.value = credentialVault.hasKey(TtsProviderConfig.VAULT_SLOT_KEY)
        viewModelScope.launch {
            auditLogRepository.record(AuditLevel.SUCCESS, "voice", "TTS_KEY_SAVED", "Saved encrypted dedicated TTS API key")
        }
    }

    fun clearDedicatedTtsApiKey() {
        credentialVault.deleteKey(TtsProviderConfig.VAULT_SLOT_KEY)
        _hasDedicatedTtsKey.value = credentialVault.hasKey(TtsProviderConfig.VAULT_SLOT_KEY)
        viewModelScope.launch {
            auditLogRepository.record(AuditLevel.INFO, "voice", "TTS_KEY_CLEARED", "Removed dedicated TTS API key")
        }
    }

    fun setVoiceAutoSend(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setVoiceAutoSend(enabled) }
    }

    fun setVoiceAutoPlay(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setVoiceAutoPlay(enabled)
            if (!enabled) apiAudioPlayer.stopAndRelease()
        }
    }

    fun setVoiceMaxRecordingSeconds(seconds: Int) {
        viewModelScope.launch { settingsStore.setVoiceMaxRecordingSeconds(seconds) }
    }

    fun setVoiceSpokenProgressUpdates(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setVoiceSpokenProgressUpdates(enabled) }
    }

    fun setVoiceStopAudioOnLeaveScreen(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setVoiceStopAudioOnLeaveScreen(enabled) }
    }

    fun toggleSttTestRecording() = voiceController.toggleSttTestRecording()

    fun cancelSttTest() = voiceController.cancelSttTest()

    fun runTtsTest() = voiceController.runTtsTest()

    fun stopTtsTest() = voiceController.stopTtsTest()

    fun loadTtsVoices() = voiceController.loadTtsVoices()

    fun logVoiceEvent(level: AuditLevel, code: String, message: String) {
        viewModelScope.launch {
            auditLogRepository.record(level, "voice", code, message)
        }
    }

    fun logEvent(level: AuditLevel, module: String, code: String, message: String) {
        viewModelScope.launch {
            auditLogRepository.record(level, module, code, message)
        }
    }

    // ---- Phase 5: File Limits & Separate Vision Provider Settings ----

    fun updateAttachmentLimits(transform: (AttachmentLimits) -> AttachmentLimits) {
        viewModelScope.launch {
            val updated = transform(preferences.value.files.limits)
            settingsStore.saveAttachmentLimits(updated)
            auditLogRepository.record(
                AuditLevel.INFO,
                "files",
                "FILE_LIMITS_UPDATED",
                "Updated file limits (maxFile=${updated.maxPerFileBytes / (1024 * 1024)}MB, pdfPages=${updated.maxPdfPagesToProcess}, ocr=${updated.enableOcrFallback})",
            )
        }
    }

    fun updateVisionFileProvider(transform: (VisionFileProviderConfig) -> VisionFileProviderConfig) {
        viewModelScope.launch {
            val updated = transform(preferences.value.files.visionProvider)
            settingsStore.saveVisionFileProvider(updated)
            _visionTestStatus.value = ProviderConnectionState.Idle
            auditLogRepository.record(
                AuditLevel.INFO,
                "files",
                "VISION_PROVIDER_UPDATED",
                "Updated separate Vision provider enabled=${updated.enabled} model=${updated.modelId}",
            )
        }
    }

    fun saveDedicatedVisionApiKey(plainKey: String) {
        val trimmed = plainKey.trim()
        if (trimmed.isEmpty()) return
        credentialVault.saveKey(VisionFileProviderConfig.VAULT_SLOT_KEY, trimmed)
        _hasDedicatedVisionKey.value = credentialVault.hasKey(VisionFileProviderConfig.VAULT_SLOT_KEY)
        _visionTestStatus.value = ProviderConnectionState.Idle
        viewModelScope.launch {
            auditLogRepository.record(
                AuditLevel.SUCCESS,
                "files",
                "VISION_KEY_SAVED",
                "Saved encrypted dedicated Vision API key",
            )
        }
    }

    fun clearDedicatedVisionApiKey() {
        credentialVault.deleteKey(VisionFileProviderConfig.VAULT_SLOT_KEY)
        _hasDedicatedVisionKey.value = credentialVault.hasKey(VisionFileProviderConfig.VAULT_SLOT_KEY)
        _visionTestStatus.value = ProviderConnectionState.Idle
        viewModelScope.launch {
            auditLogRepository.record(
                AuditLevel.INFO,
                "files",
                "VISION_KEY_CLEARED",
                "Removed dedicated Vision API key",
            )
        }
    }

    fun testSeparateVisionProvider(draftConfig: VisionFileProviderConfig? = null) {
        viewModelScope.launch {
            val config = draftConfig ?: preferences.value.files.visionProvider
            _visionTestStatus.value = ProviderConnectionState.Testing("Checking Vision endpoint…")
            val activeHandle = providerStore.getActiveProviderHandle()
            val key = credentialVault.getKey(VisionFileProviderConfig.VAULT_SLOT_KEY)
                ?: activeHandle?.loadApiKey()
            val adapter = adapterRegistry.adapterFor(ProviderProtocol.OPENAI_COMPATIBLE)
            val outcome = adapter.testConnection(
                providerName = config.displayName,
                baseUrl = config.baseUrl,
                modelId = config.modelId,
                apiKey = key,
                allowLocalHttp = config.allowLocalHttp,
                timeoutSeconds = config.timeoutSeconds,
            )
            _visionTestStatus.value = outcome
        }
    }

    // ---- General Preferences ----

    fun setReducedMotion(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setReducedMotion(enabled)
            auditLogRepository.record(
                AuditLevel.INFO,
                "settings",
                "PREF_REDUCED_MOTION",
                "Set reducedMotion=$enabled",
            )
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setHapticsEnabled(enabled)
            auditLogRepository.record(
                AuditLevel.INFO,
                "settings",
                "PREF_HAPTICS",
                "Set hapticsEnabled=$enabled",
            )
        }
    }

    fun setConfirmSensitiveActions(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setConfirmSensitiveActions(enabled)
            auditLogRepository.record(
                AuditLevel.INFO,
                "settings",
                "PREF_CONFIRM_SENSITIVE",
                "Set confirmSensitiveActions=$enabled",
            )
        }
    }

    fun clearAuditLogs() {
        viewModelScope.launch {
            auditLogRepository.clearAll()
        }
    }

    fun formatLogsForExport(): String = auditLogRepository.formatExport(auditLogs.value)

    private fun cancelActiveGeneration() {
        activeStreamJob?.cancel()
    }

    private fun scheduleDraftPersistence(text: String) {
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(250L)
            settingsStore.saveDraftText(text)
        }
    }

    private fun persistSessionFocus(conversationId: String?, open: Boolean) {
        viewModelScope.launch {
            settingsStore.saveSessionFocus(conversationId, open)
        }
    }

    private fun humanConnectionError(state: ProviderConnectionState): String = when (state) {
        is ProviderConnectionState.InvalidCredentials -> state.message
        is ProviderConnectionState.InvalidUrlOrModel -> state.message
        is ProviderConnectionState.Offline -> state.message
        is ProviderConnectionState.Timeout -> state.message
        is ProviderConnectionState.RateLimited -> state.message
        is ProviderConnectionState.ServerError -> state.message
        is ProviderConnectionState.Connected -> state.detail
        is ProviderConnectionState.Testing -> state.stage
        ProviderConnectionState.Idle -> "Request could not be completed."
    }

    private fun extractHttpCode(state: ProviderConnectionState): Int? = when (state) {
        is ProviderConnectionState.InvalidCredentials -> state.httpCode
        is ProviderConnectionState.InvalidUrlOrModel -> state.httpCode
        is ProviderConnectionState.RateLimited -> state.httpCode
        is ProviderConnectionState.ServerError -> state.httpCode
        else -> null
    }

    override fun onCleared() {
        activeStreamJob?.cancel()
        attachmentJobs.values.forEach { it.cancel() }
        voiceController.release()
        super.onCleared()
    }

    companion object {
        private const val STREAM_FLUSH_INTERVAL_MS = 400L
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VivaViewModel(
                appContext = container.appContext,
                conversationRepository = container.conversationRepository,
                auditLogRepository = container.auditLogRepository,
                settingsStore = container.settingsStore,
                providerStore = container.providerRepository,
                adapterRegistry = container.providerAdapterRegistry,
                credentialVault = container.credentialVault,
                voiceAdapterRegistry = container.voiceAdapterRegistry,
                audioRecorder = container.audioRecorderManager,
                apiAudioPlayer = container.apiAudioPlayer,
                audioFocusController = container.audioFocusController,
                fileProcessor = container.fileProcessor,
            ) as T
        }
    }
}
