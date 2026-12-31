package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.AppContainer
import com.example.data.provider.ProviderAdapterRegistry
import com.example.data.repository.AuditLogRepository
import com.example.data.repository.ProviderStore
import com.example.domain.model.AuditLevel
import com.example.domain.provider.ProviderConfig
import com.example.domain.provider.ProviderConnectionState
import com.example.domain.provider.ProviderDraft
import com.example.domain.provider.ProviderPreset
import com.example.domain.provider.ProviderProtocol
import com.example.domain.provider.ProviderSetupMode
import com.example.domain.provider.ProviderValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ProviderUiState(
    val isSheetOpen: Boolean = false,
    val draft: ProviderDraft = ProviderDraft(),
    val validation: ProviderValidationResult? = null,
    val connectionState: ProviderConnectionState = ProviderConnectionState.Idle,
    val discoveredModels: List<String> = emptyList(),
    val isRefreshingModels: Boolean = false,
    val modelDiscoveryNote: String? = null,
    val showDiscardConfirm: Boolean = false,
    val statusBanner: String? = null,
)

class ProviderViewModel(
    private val providerStore: ProviderStore,
    private val adapterRegistry: ProviderAdapterRegistry,
    private val auditLogRepository: AuditLogRepository,
) : ViewModel() {

    val providers: StateFlow<List<ProviderConfig>> = providerStore.providers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeProviderId: StateFlow<String?> = providerStore.activeProviderId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val activeProvider: StateFlow<ProviderConfig?> = providerStore.activeProvider
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _uiState = MutableStateFlow(ProviderUiState())
    val uiState: StateFlow<ProviderUiState> = _uiState.asStateFlow()

    private var originalDraftSnapshot: ProviderDraft? = null
    private var activeTestJob: Job? = null
    private var activeModelsJob: Job? = null

    fun openAddSheet() {
        cancelNetworkOperations()
        val preset = ProviderPreset.ALL.first()
        val initial = ProviderDraft(
            editingId = null,
            setupMode = ProviderSetupMode.DIRECT,
            protocol = preset.protocol,
            presetId = preset.id,
            displayName = preset.displayName,
            baseUrl = preset.baseUrl,
            modelId = preset.defaultModel,
        )
        originalDraftSnapshot = initial
        _uiState.value = ProviderUiState(
            isSheetOpen = true,
            draft = initial,
        )
    }

    fun openEditSheet(config: ProviderConfig) {
        cancelNetworkOperations()
        val initial = ProviderDraft(
            editingId = config.id,
            setupMode = config.setupMode,
            protocol = config.protocol,
            presetId = config.presetId ?: ProviderPreset.ALL.first().id,
            displayName = config.displayName,
            baseUrl = config.baseUrl,
            modelId = config.modelId,
            apiKeyInput = "",
            hasExistingKey = config.hasApiKey,
            keyModified = false,
            clearStoredKey = false,
            showApiKey = false,
            allowLocalHttp = config.allowLocalHttp,
            supportsVisionInput = config.supportsVisionInput,
            timeoutInput = config.timeoutSeconds.toString(),
            temperatureInput = config.temperature?.toString().orEmpty(),
            maxTokensInput = config.maxOutputTokens?.toString().orEmpty(),
            advancedExpanded = config.temperature != null || config.maxOutputTokens != null ||
                config.supportsVisionInput != null ||
                config.timeoutSeconds != ProviderConfig.DEFAULT_TIMEOUT_SECONDS,
        )
        originalDraftSnapshot = initial
        _uiState.value = ProviderUiState(
            isSheetOpen = true,
            draft = initial,
        )
    }

    fun requestCloseSheet() {
        val current = _uiState.value
        if (isDirty(current.draft)) {
            _uiState.value = current.copy(showDiscardConfirm = true)
        } else {
            dismissSheetImmediately()
        }
    }

    fun dismissDiscardConfirm() {
        _uiState.value = _uiState.value.copy(showDiscardConfirm = false)
    }

    fun dismissSheetImmediately() {
        cancelNetworkOperations()
        originalDraftSnapshot = null
        _uiState.value = ProviderUiState(isSheetOpen = false)
    }

    fun cancelNetworkOperations() {
        activeTestJob?.cancel()
        activeTestJob = null
        activeModelsJob?.cancel()
        activeModelsJob = null
        val current = _uiState.value
        if (current.connectionState is ProviderConnectionState.Testing || current.isRefreshingModels) {
            _uiState.value = current.copy(
                connectionState = if (current.connectionState is ProviderConnectionState.Testing) {
                    ProviderConnectionState.Idle
                } else current.connectionState,
                isRefreshingModels = false,
            )
        }
    }

    fun clearStatusBanner() {
        _uiState.value = _uiState.value.copy(statusBanner = null)
    }

    fun switchSetupMode(mode: ProviderSetupMode) {
        val current = _uiState.value
        if (current.draft.setupMode == mode) return
        val updated = if (mode == ProviderSetupMode.DIRECT) {
            val preset = ProviderPreset.byId(current.draft.presetId)
            current.draft.copy(
                setupMode = mode,
                displayName = if (current.draft.isEditing) current.draft.displayName else preset.displayName,
                baseUrl = if (current.draft.isEditing) current.draft.baseUrl else preset.baseUrl,
                modelId = if (current.draft.isEditing) current.draft.modelId else preset.defaultModel,
                allowLocalHttp = false,
            )
        } else {
            current.draft.copy(setupMode = mode)
        }
        updateDraft(updated, resetTest = true)
    }

    fun selectPreset(preset: ProviderPreset) {
        val current = _uiState.value
        val updated = current.draft.copy(
            presetId = preset.id,
            protocol = preset.protocol,
            displayName = preset.displayName,
            baseUrl = preset.baseUrl,
            modelId = preset.defaultModel,
            allowLocalHttp = false,
        )
        _uiState.value = current.copy(
            draft = updated,
            validation = null,
            connectionState = ProviderConnectionState.Idle,
            discoveredModels = emptyList(),
            modelDiscoveryNote = null,
        )
    }

    fun selectProtocol(protocol: ProviderProtocol) {
        updateDraft(_uiState.value.draft.copy(protocol = protocol), resetTest = true)
    }

    fun updateDisplayName(name: String) {
        updateDraft(_uiState.value.draft.copy(displayName = name), resetTest = false)
    }

    fun updateBaseUrl(url: String) {
        updateDraft(_uiState.value.draft.copy(baseUrl = url), resetTest = true)
    }

    fun updateModelId(modelId: String) {
        updateDraft(_uiState.value.draft.copy(modelId = modelId), resetTest = true)
    }

    fun updateApiKey(key: String) {
        val draft = _uiState.value.draft
        updateDraft(
            draft.copy(
                apiKeyInput = key,
                keyModified = true,
                clearStoredKey = false,
            ),
            resetTest = true,
        )
    }

    fun markClearStoredKey() {
        val draft = _uiState.value.draft
        updateDraft(
            draft.copy(
                apiKeyInput = "",
                keyModified = true,
                clearStoredKey = true,
                showApiKey = false,
            ),
            resetTest = true,
        )
    }

    fun toggleShowApiKey() {
        val draft = _uiState.value.draft
        _uiState.value = _uiState.value.copy(draft = draft.copy(showApiKey = !draft.showApiKey))
    }

    fun updateAllowLocalHttp(allowed: Boolean) {
        updateDraft(_uiState.value.draft.copy(allowLocalHttp = allowed), resetTest = true)
    }

    fun updateSupportsVisionInput(supportsVisionInput: Boolean?) {
        updateDraft(_uiState.value.draft.copy(supportsVisionInput = supportsVisionInput), resetTest = false)
    }

    fun updateTimeout(timeout: String) {
        updateDraft(_uiState.value.draft.copy(timeoutInput = timeout), resetTest = false)
    }

    fun updateTemperature(temp: String) {
        updateDraft(_uiState.value.draft.copy(temperatureInput = temp), resetTest = false)
    }

    fun updateMaxTokens(tokens: String) {
        updateDraft(_uiState.value.draft.copy(maxTokensInput = tokens), resetTest = false)
    }

    fun toggleAdvancedExpanded() {
        val draft = _uiState.value.draft
        _uiState.value = _uiState.value.copy(
            draft = draft.copy(advancedExpanded = !draft.advancedExpanded),
        )
    }

    fun testConnection() {
        // Prevent duplicate concurrent requests
        if (activeTestJob?.isActive == true) return

        val draft = _uiState.value.draft
        val validation = adapterRegistry.validate(draft)
        if (!validation.isValid || validation.endpoints == null) {
            val firstError = validation.baseUrlError
                ?: validation.apiKeyError
                ?: validation.modelError
                ?: validation.nameError
                ?: validation.timeoutError
                ?: "Check provider settings before testing."
            _uiState.value = _uiState.value.copy(
                validation = validation,
                connectionState = ProviderConnectionState.InvalidUrlOrModel(firstError),
            )
            return
        }

        val effectiveTimeout = draft.timeoutInput.trim().toIntOrNull()
            ?: ProviderConfig.DEFAULT_TIMEOUT_SECONDS

        _uiState.value = _uiState.value.copy(
            validation = validation,
            connectionState = ProviderConnectionState.Testing("Checking ${validation.endpoints.normalizedBaseUrl}…"),
        )

        activeTestJob = viewModelScope.launch {
            try {
                val resolvedKey = resolveDraftApiKey(draft)
                val adapter = adapterRegistry.adapterFor(draft.protocol)
                val result = adapter.testConnection(
                    providerName = draft.displayName,
                    baseUrl = validation.endpoints.normalizedBaseUrl,
                    modelId = draft.modelId,
                    apiKey = resolvedKey,
                    allowLocalHttp = draft.allowLocalHttp,
                    timeoutSeconds = effectiveTimeout,
                )
                _uiState.value = _uiState.value.copy(connectionState = result)

                // Persist test outcome ONLY for an already-saved provider whose edited fields match
                val editingId = draft.editingId
                if (editingId != null && !isDirty(draft)) {
                    providerStore.recordTestOutcome(editingId, result)
                }

                auditLogRepository.record(
                    level = if (result is ProviderConnectionState.Connected) AuditLevel.SUCCESS else AuditLevel.ERROR,
                    module = "provider",
                    code = when (result) {
                        is ProviderConnectionState.Connected -> "TEST_CONNECTED"
                        is ProviderConnectionState.InvalidCredentials -> "TEST_AUTH_FAILED"
                        is ProviderConnectionState.InvalidUrlOrModel -> "TEST_INVALID_CONFIG"
                        is ProviderConnectionState.Offline -> "TEST_OFFLINE"
                        is ProviderConnectionState.Timeout -> "TEST_TIMEOUT"
                        is ProviderConnectionState.RateLimited -> "TEST_RATE_LIMITED"
                        is ProviderConnectionState.ServerError -> "TEST_SERVER_ERROR"
                        ProviderConnectionState.Idle, is ProviderConnectionState.Testing -> "TEST_DONE"
                    },
                    message = "Connection test finished for '${draft.displayName.trim()}' (${draft.modelId.trim()})",
                )
            } catch (_: CancellationException) {
                _uiState.value = _uiState.value.copy(connectionState = ProviderConnectionState.Idle)
                auditLogRepository.record(
                    level = AuditLevel.INFO,
                    module = "provider",
                    code = "TEST_CANCELLED",
                    message = "Cancelled connection test for '${draft.displayName.trim()}'",
                )
            } finally {
                activeTestJob = null
            }
        }
    }

    fun cancelTestConnection() {
        activeTestJob?.cancel()
        activeTestJob = null
        _uiState.value = _uiState.value.copy(connectionState = ProviderConnectionState.Idle)
    }

    fun refreshModels() {
        if (activeModelsJob?.isActive == true) return
        val draft = _uiState.value.draft
        val validation = adapterRegistry.validate(draft.copy(modelId = draft.modelId.ifBlank { "placeholder" }))
        val endpoints = validation.endpoints
        if (endpoints == null || validation.baseUrlError != null) {
            _uiState.value = _uiState.value.copy(
                validation = validation,
                modelDiscoveryNote = validation.baseUrlError ?: "Enter a valid Base URL first.",
            )
            return
        }

        val effectiveTimeout = draft.timeoutInput.trim().toIntOrNull()
            ?: ProviderConfig.DEFAULT_TIMEOUT_SECONDS
        _uiState.value = _uiState.value.copy(
            isRefreshingModels = true,
            modelDiscoveryNote = "Fetching models…",
        )

        activeModelsJob = viewModelScope.launch {
            try {
                val resolvedKey = resolveDraftApiKey(draft)
                val adapter = adapterRegistry.adapterFor(draft.protocol)
                val result = adapter.listModels(
                    baseUrl = endpoints.normalizedBaseUrl,
                    apiKey = resolvedKey,
                    allowLocalHttp = draft.allowLocalHttp,
                    timeoutSeconds = effectiveTimeout,
                )
                _uiState.value = _uiState.value.copy(
                    isRefreshingModels = false,
                    discoveredModels = result.models,
                    modelDiscoveryNote = result.message,
                    connectionState = result.errorState ?: _uiState.value.connectionState,
                )
                auditLogRepository.record(
                    level = if (result.supported) AuditLevel.SUCCESS else AuditLevel.INFO,
                    module = "provider",
                    code = if (result.supported) "MODELS_LOADED" else "MODELS_UNSUPPORTED",
                    message = "Model discovery for '${draft.displayName.trim()}': ${result.message}",
                )
            } catch (_: CancellationException) {
                _uiState.value = _uiState.value.copy(
                    isRefreshingModels = false,
                    modelDiscoveryNote = "Model refresh cancelled.",
                )
            } finally {
                activeModelsJob = null
            }
        }
    }

    fun saveProvider() {
        val current = _uiState.value
        val draft = current.draft
        val validation = adapterRegistry.validate(draft)
        if (!validation.isValid || validation.endpoints == null) {
            _uiState.value = current.copy(validation = validation)
            return
        }

        viewModelScope.launch {
            val saved = providerStore.saveProvider(draft, validation.endpoints.normalizedBaseUrl)
            // If user just ran a successful test on these exact settings, record it honestly
            val connState = current.connectionState
            if (connState is ProviderConnectionState.Connected &&
                connState.modelId.equals(saved.modelId, ignoreCase = true)
            ) {
                providerStore.recordTestOutcome(saved.id, connState)
            }
            auditLogRepository.record(
                level = AuditLevel.SUCCESS,
                module = "provider",
                code = if (draft.isEditing) "PROVIDER_UPDATED" else "PROVIDER_ADDED",
                message = "${if (draft.isEditing) "Updated" else "Saved"} provider '${saved.displayName}' (${saved.modelId}, keyStored=${saved.hasApiKey})",
            )
            cancelNetworkOperations()
            originalDraftSnapshot = null
            _uiState.value = ProviderUiState(
                isSheetOpen = false,
                statusBanner = "${saved.displayName} saved securely.",
            )
        }
    }

    fun duplicateProvider(config: ProviderConfig) {
        viewModelScope.launch {
            val copy = providerStore.duplicateProvider(config.id)
            if (copy != null) {
                auditLogRepository.record(
                    level = AuditLevel.INFO,
                    module = "provider",
                    code = "PROVIDER_DUPLICATED",
                    message = "Duplicated provider '${config.displayName}'",
                )
                _uiState.value = _uiState.value.copy(statusBanner = "Created copy: ${copy.displayName}")
            }
        }
    }

    fun deleteProvider(config: ProviderConfig) {
        viewModelScope.launch {
            val wasActive = providerStore.deleteProvider(config.id)
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "provider",
                code = "PROVIDER_DELETED",
                message = "Deleted provider '${config.displayName}' and its stored credential",
            )
            val note = if (wasActive) {
                "Deleted active provider '${config.displayName}'. Select another active provider."
            } else {
                "Deleted '${config.displayName}'."
            }
            _uiState.value = _uiState.value.copy(statusBanner = note)
        }
    }

    fun setActiveProvider(config: ProviderConfig) {
        viewModelScope.launch {
            providerStore.setActiveProvider(config.id)
            auditLogRepository.record(
                level = AuditLevel.INFO,
                module = "provider",
                code = "PROVIDER_SET_ACTIVE",
                message = "Set active provider to '${config.displayName}' (${config.modelId})",
            )
        }
    }

    private suspend fun resolveDraftApiKey(draft: ProviderDraft): String? {
        return when {
            draft.clearStoredKey -> null
            draft.keyModified -> draft.apiKeyInput.trim().takeIf { it.isNotEmpty() }
            draft.editingId != null && draft.hasExistingKey -> providerStore.loadApiKeyForTesting(draft.editingId)
            else -> draft.apiKeyInput.trim().takeIf { it.isNotEmpty() }
        }
    }

    private fun updateDraft(updated: ProviderDraft, resetTest: Boolean) {
        val current = _uiState.value
        _uiState.value = current.copy(
            draft = updated,
            validation = null,
            connectionState = if (resetTest) ProviderConnectionState.Idle else current.connectionState,
        )
    }

    private fun isDirty(draft: ProviderDraft): Boolean {
        val base = originalDraftSnapshot ?: return false
        return draft.setupMode != base.setupMode ||
            draft.protocol != base.protocol ||
            draft.presetId != base.presetId ||
            draft.displayName != base.displayName ||
            draft.baseUrl != base.baseUrl ||
            draft.modelId != base.modelId ||
            draft.keyModified ||
            draft.clearStoredKey ||
            draft.allowLocalHttp != base.allowLocalHttp ||
            draft.supportsVisionInput != base.supportsVisionInput ||
            draft.timeoutInput != base.timeoutInput ||
            draft.temperatureInput != base.temperatureInput ||
            draft.maxTokensInput != base.maxTokensInput
    }

    override fun onCleared() {
        cancelNetworkOperations()
        super.onCleared()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ProviderViewModel(
                providerStore = container.providerRepository,
                adapterRegistry = container.providerAdapterRegistry,
                auditLogRepository = container.auditLogRepository,
            ) as T
        }
    }
}
