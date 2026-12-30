package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.AppContainer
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
import com.example.domain.chat.ContextWindowBuilder
import com.example.domain.chat.ConversationSummarizer
import com.example.domain.model.AuditLevel
import com.example.domain.model.MessageRole
import com.example.domain.model.MessageState
import com.example.domain.model.OrbVisualState
import com.example.domain.model.sanitizeExportFilename
import com.example.domain.provider.ActiveProviderHandle
import com.example.domain.provider.ChatCompletionRequest
import com.example.domain.provider.ChatStreamEvent
import com.example.domain.provider.ProviderConnectionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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

@OptIn(ExperimentalCoroutinesApi::class)
class VivaViewModel(
    private val conversationRepository: ConversationRepository,
    private val auditLogRepository: AuditLogRepository,
    private val settingsStore: SettingsStore,
    private val providerStore: ProviderStore,
    private val adapterRegistry: ProviderAdapterRegistry,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _composerOpen = MutableStateFlow(false)
    val composerOpen: StateFlow<Boolean> = _composerOpen.asStateFlow()

    private val _composerText = MutableStateFlow("")
    val composerText: StateFlow<String> = _composerText.asStateFlow()

    private val _orbState = MutableStateFlow(OrbVisualState.IDLE)
    val orbState: StateFlow<OrbVisualState> = _orbState.asStateFlow()

    private val _voiceStatusMessage = MutableStateFlow<String?>(null)
    val voiceStatusMessage: StateFlow<String?> = _voiceStatusMessage.asStateFlow()

    private val _voiceRmsDb = MutableStateFlow(0f)
    val voiceRmsDb: StateFlow<Float> = _voiceRmsDb.asStateFlow()

    private val _showMissingProviderPrompt = MutableStateFlow(false)
    val showMissingProviderPrompt: StateFlow<Boolean> = _showMissingProviderPrompt.asStateFlow()

    private val _activeGeneration = MutableStateFlow<ActiveGenerationState?>(null)
    val activeGeneration: StateFlow<ActiveGenerationState?> = _activeGeneration.asStateFlow()

    private val _contextOverflowMessageId = MutableStateFlow<String?>(null)
    val contextOverflowMessageId: StateFlow<String?> = _contextOverflowMessageId.asStateFlow()

    private var activeStreamJob: Job? = null
    private var draftSaveJob: Job? = null

    val conversations: StateFlow<List<ConversationEntity>> = _searchQuery
        .flatMapLatest { query -> conversationRepository.observeConversations(query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeMessages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(emptyList())
            else conversationRepository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeSummary: StateFlow<ConversationSummaryEntity?> = _activeConversationId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(null)
            else conversationRepository.observeSummary(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val preferences: StateFlow<VivaPreferences> = settingsStore.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VivaPreferences())

    val auditLogs: StateFlow<List<AuditLogEntity>> = auditLogRepository.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            // Convert any in-flight turn interrupted by process death to CANCELLED
            conversationRepository.recoverInterruptedTurns()

            val restored = settingsStore.loadDraftState()
            if (_composerText.value.isEmpty() && restored.draftText.isNotEmpty()) {
                _composerText.value = restored.draftText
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
            } else if (restored.composerOpen && _composerText.value.isNotEmpty()) {
                _composerOpen.value = true
            }

            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "app",
                code = "SESSION_INIT",
                message = "viva v0.3.0 initialized (Phase 3 AI Chat & Memory)",
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun startNewChat(openComposer: Boolean = false) {
        cancelActiveGeneration()
        _activeConversationId.value = null
        _showMissingProviderPrompt.value = false
        _contextOverflowMessageId.value = null
        _composerOpen.value = openComposer
        resetVoiceToIdle()
        persistSessionFocus(null, openComposer)
    }

    fun selectConversation(conversationId: String) {
        if (_activeConversationId.value != conversationId) {
            cancelActiveGeneration()
        }
        _activeConversationId.value = conversationId
        _composerOpen.value = true
        _showMissingProviderPrompt.value = false
        _contextOverflowMessageId.value = null
        resetVoiceToIdle()
        persistSessionFocus(conversationId, true)
    }

    fun openComposer() {
        _composerOpen.value = true
        resetVoiceToIdle()
        persistSessionFocus(_activeConversationId.value, true)
    }

    fun returnToIdleHome() {
        cancelActiveGeneration()
        _activeConversationId.value = null
        _composerOpen.value = false
        _showMissingProviderPrompt.value = false
        _contextOverflowMessageId.value = null
        resetVoiceToIdle()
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

    fun dismissMissingProviderPrompt() {
        _showMissingProviderPrompt.value = false
    }

    fun submitCurrentMessage() {
        val text = _composerText.value.trim()
        if (text.isEmpty()) return
        if (_activeGeneration.value != null || activeStreamJob?.isActive == true) {
            return
        }

        viewModelScope.launch {
            val handle = providerStore.getActiveProviderHandle()
            if (handle == null) {
                // Keep typed draft intact and show actionable setup prompt; never fake a reply.
                _showMissingProviderPrompt.value = true
                auditLogRepository.record(
                    level = AuditLevel.INFO,
                    module = "chat",
                    code = "CHAT_NO_PROVIDER",
                    message = "Prompted user to configure active AI provider before sending",
                )
                return@launch
            }

            _showMissingProviderPrompt.value = false
            _contextOverflowMessageId.value = null

            val turn = conversationRepository.createTurnForSend(
                conversationId = _activeConversationId.value,
                userText = text,
                providerId = handle.config.id,
                providerName = handle.config.displayName,
                modelId = handle.config.modelId,
            )

            _activeConversationId.value = turn.conversationId
            _composerOpen.value = true
            _composerText.value = ""
            draftSaveJob?.cancel()
            settingsStore.saveDraftText("")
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
            )
        }
    }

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

            launchAssistantStream(
                conversationId = target.conversationId,
                assistantMessageId = target.assistantMessageId,
                targetUserOrderIndex = target.targetUserOrderIndex,
                versionNumber = target.newVersionNumber,
                totalVersions = target.newVersionNumber,
                handle = handle,
                charBudget = ContextWindowBuilder.DEFAULT_CHAR_BUDGET,
                forceCompactSummary = false,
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

            launchAssistantStream(
                conversationId = target.conversationId,
                assistantMessageId = target.assistantMessageId,
                targetUserOrderIndex = target.targetUserOrderIndex,
                versionNumber = target.newVersionNumber,
                totalVersions = target.newVersionNumber,
                handle = handle,
                charBudget = ContextWindowBuilder.COMPACT_CHAR_BUDGET,
                forceCompactSummary = true,
            )
        }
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
    ) {
        activeStreamJob?.cancel()
        activeStreamJob = viewModelScope.launch {
            val accumulated = StringBuilder()
            var lastDbFlushTime = 0L
            var terminalRecorded = false

            _activeGeneration.value = ActiveGenerationState(
                conversationId = conversationId,
                assistantMessageId = assistantMessageId,
                partialText = "",
                awaitingFirstToken = true,
                modelId = handle.config.modelId,
            )

            try {
                val history = conversationRepository.getMessagesSnapshot(conversationId)
                var existingSummary = conversationRepository.getSummarySnapshot(conversationId)

                val initialBuilt = ContextWindowBuilder.build(
                    orderedMessages = history,
                    targetUserOrderIndex = targetUserOrderIndex,
                    summary = existingSummary,
                    charBudget = charBudget,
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
                    message = "Sending ${finalBuilt.promptMessages.size} context msgs (~${finalBuilt.estimatedTokens} tok) to ${handle.config.displayName}/${handle.config.modelId}",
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
                                conversationRepository.finishAssistantTurn(
                                    conversationId = conversationId,
                                    assistantMessageId = assistantMessageId,
                                    content = "",
                                    state = MessageState.FAILED,
                                    errorMessage = "Provider completed without returning any message text.",
                                    errorCode = null,
                                    modelId = handle.config.modelId,
                                    versionNumber = versionNumber,
                                    totalVersions = totalVersions,
                                )
                                auditLogRepository.record(
                                    level = AuditLevel.ERROR,
                                    module = "chat",
                                    code = "CHAT_EMPTY_RESPONSE",
                                    message = "${handle.config.displayName}/${handle.config.modelId} returned empty response",
                                )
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
                                auditLogRepository.record(
                                    level = AuditLevel.SUCCESS,
                                    module = "chat",
                                    code = "CHAT_COMPLETED",
                                    message = "Completed reply (${finalText.length} chars, stream=${event.usedStreaming}) via ${handle.config.displayName}/${handle.config.modelId}",
                                )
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
                            auditLogRepository.record(
                                level = AuditLevel.ERROR,
                                module = "chat",
                                code = if (event.isContextLengthExceeded) "CHAT_CONTEXT_LIMIT" else "CHAT_FAILED",
                                message = errorMsg,
                            )
                        }
                    }
                }

                // Fallback safeguard if flow closed without emitting Completed or Failed
                if (!terminalRecorded) {
                    val partial = accumulated.toString()
                    conversationRepository.finishAssistantTurn(
                        conversationId = conversationId,
                        assistantMessageId = assistantMessageId,
                        content = partial,
                        state = if (partial.isNotBlank()) MessageState.COMPLETED else MessageState.FAILED,
                        errorMessage = if (partial.isNotBlank()) null else "Connection closed before a response completed.",
                        errorCode = null,
                        modelId = handle.config.modelId,
                        versionNumber = versionNumber,
                        totalVersions = totalVersions,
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
                        }
                        auditLogRepository.record(
                            level = AuditLevel.INFO,
                            module = "chat",
                            code = "CHAT_CANCELLED",
                            message = "Stopped streaming response (${accumulated.length} partial chars saved)",
                        )
                    }
                }
                throw ce
            } catch (t: Throwable) {
                if (!terminalRecorded) {
                    withContext(NonCancellable) {
                        val msg = t.message?.take(120)?.ifBlank { null } ?: "Unexpected chat error."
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
                        auditLogRepository.record(
                            level = AuditLevel.ERROR,
                            module = "chat",
                            code = "CHAT_UNEXPECTED_ERROR",
                            message = msg,
                        )
                    }
                }
            } finally {
                if (_activeGeneration.value?.assistantMessageId == assistantMessageId) {
                    _activeGeneration.value = null
                }
            }
        }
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
        val filename = sanitizeExportFilename(convo.title)
        val markdown = conversationRepository.formatConversationExport(convo, messages, summary)
        auditLogRepository.record(
            level = AuditLevel.INFO,
            module = "chat",
            code = "CHAT_EXPORTED",
            message = "Prepared Markdown export ($filename, ${messages.size} messages)",
        )
        return filename to markdown
    }

    fun setOrbState(state: OrbVisualState, message: String? = null) {
        _orbState.value = state
        _voiceStatusMessage.value = message
        if (state != OrbVisualState.LISTENING) {
            _voiceRmsDb.value = 0f
        }
    }

    fun updateVoiceRms(rmsDb: Float) {
        _voiceRmsDb.value = rmsDb.coerceIn(0f, 12f)
    }

    fun onVoiceTranscript(text: String) {
        val cleaned = text.trim()
        if (cleaned.isNotEmpty()) {
            _composerText.value = cleaned
            _composerOpen.value = true
            scheduleDraftPersistence(cleaned)
            persistSessionFocus(_activeConversationId.value, true)
            viewModelScope.launch {
                auditLogRepository.record(
                    level = AuditLevel.SUCCESS,
                    module = "voice",
                    code = "STT_RESULT",
                    message = "Captured speech transcript (${cleaned.length} chars) into composer",
                )
            }
        }
        resetVoiceToIdle()
    }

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

    fun resetVoiceToIdle() {
        _orbState.value = OrbVisualState.IDLE
        _voiceStatusMessage.value = null
        _voiceRmsDb.value = 0f
    }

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
        super.onCleared()
    }

    companion object {
        private const val STREAM_FLUSH_INTERVAL_MS = 400L
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VivaViewModel(
                conversationRepository = container.conversationRepository,
                auditLogRepository = container.auditLogRepository,
                settingsStore = container.settingsStore,
                providerStore = container.providerRepository,
                adapterRegistry = container.providerAdapterRegistry,
            ) as T
        }
    }
}
