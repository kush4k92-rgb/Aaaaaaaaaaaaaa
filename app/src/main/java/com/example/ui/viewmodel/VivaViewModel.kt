package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.AppContainer
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.MessageEntity
import com.example.data.repository.AuditLogRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.SettingsStore
import com.example.data.repository.VivaPreferences
import com.example.domain.model.AttachedFileMeta
import com.example.domain.model.AuditLevel
import com.example.domain.model.OrbVisualState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class VivaViewModel(
    private val conversationRepository: ConversationRepository,
    private val auditLogRepository: AuditLogRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _composerOpen = MutableStateFlow(false)
    val composerOpen: StateFlow<Boolean> = _composerOpen.asStateFlow()

    private val _composerText = MutableStateFlow("")
    val composerText: StateFlow<String> = _composerText.asStateFlow()

    private val _attachedFile = MutableStateFlow<AttachedFileMeta?>(null)
    val attachedFile: StateFlow<AttachedFileMeta?> = _attachedFile.asStateFlow()

    private val _orbState = MutableStateFlow(OrbVisualState.IDLE)
    val orbState: StateFlow<OrbVisualState> = _orbState.asStateFlow()

    private val _voiceStatusMessage = MutableStateFlow<String?>(null)
    val voiceStatusMessage: StateFlow<String?> = _voiceStatusMessage.asStateFlow()

    private val _voiceRmsDb = MutableStateFlow(0f)
    val voiceRmsDb: StateFlow<Float> = _voiceRmsDb.asStateFlow()

    private val _showNoProviderBanner = MutableStateFlow(false)
    val showNoProviderBanner: StateFlow<Boolean> = _showNoProviderBanner.asStateFlow()

    val conversations: StateFlow<List<ConversationEntity>> = _searchQuery
        .flatMapLatest { query -> conversationRepository.observeConversations(query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeMessages: StateFlow<List<MessageEntity>> = _activeConversationId
        .flatMapLatest { id ->
            if (id.isNullOrBlank()) flowOf(emptyList())
            else conversationRepository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val preferences: StateFlow<VivaPreferences> = settingsStore.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), VivaPreferences())

    val auditLogs: StateFlow<List<AuditLogEntity>> = auditLogRepository.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "app",
                code = "SESSION_INIT",
                message = "viva v0.1.0 shell initialized (Phase 1)",
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun startNewChat(openComposer: Boolean = false) {
        _activeConversationId.value = null
        _composerText.value = ""
        _attachedFile.value = null
        _showNoProviderBanner.value = false
        _composerOpen.value = openComposer
        resetVoiceToIdle()
    }

    fun selectConversation(conversationId: String) {
        _activeConversationId.value = conversationId
        _composerOpen.value = true
        _showNoProviderBanner.value = false
        resetVoiceToIdle()
    }

    fun openComposer() {
        _composerOpen.value = true
        resetVoiceToIdle()
    }

    fun closeComposerToOrb() {
        if (_activeConversationId.value == null && _composerText.value.isBlank() && _attachedFile.value == null) {
            _composerOpen.value = false
        }
    }

    fun returnToIdleHome() {
        _activeConversationId.value = null
        _composerOpen.value = false
        _showNoProviderBanner.value = false
        resetVoiceToIdle()
    }

    fun updateComposerText(text: String) {
        _composerText.value = text
    }

    fun attachFile(meta: AttachedFileMeta) {
        _attachedFile.value = meta
        _composerOpen.value = true
        resetVoiceToIdle()
        viewModelScope.launch {
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "files",
                code = "FILE_ATTACHED",
                message = "Selected local file ${meta.displayName} (${meta.mimeType}, ${meta.sizeBytes} B)",
            )
        }
    }

    fun removeAttachment() {
        val current = _attachedFile.value
        _attachedFile.value = null
        if (current != null) {
            viewModelScope.launch {
                auditLogRepository.record(
                    level = AuditLevel.INFO,
                    module = "files",
                    code = "FILE_REMOVED",
                    message = "Removed pending attachment ${current.displayName}",
                )
            }
        }
    }

    fun submitCurrentMessage() {
        val text = _composerText.value.trim()
        val file = _attachedFile.value
        if (text.isEmpty() && file == null) return

        viewModelScope.launch {
            val savedId = conversationRepository.saveUserMessage(
                conversationId = _activeConversationId.value,
                content = text,
                attachment = file,
            )
            _activeConversationId.value = savedId
            _composerText.value = ""
            _attachedFile.value = null
            _composerOpen.value = true
            _showNoProviderBanner.value = true
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "chat",
                code = "MSG_SAVED_LOCAL",
                message = "Saved user message locally (provider not yet configured in Phase 1)",
            )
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
            conversationRepository.deleteConversation(id)
            if (_activeConversationId.value == id) {
                _activeConversationId.value = null
                _showNoProviderBanner.value = false
                _composerOpen.value = false
            }
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "chat",
                code = "CHAT_DELETED",
                message = "Deleted local conversation and its messages",
            )
        }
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

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VivaViewModel(
                conversationRepository = container.conversationRepository,
                auditLogRepository = container.auditLogRepository,
                settingsStore = container.settingsStore,
            ) as T
        }
    }
}
