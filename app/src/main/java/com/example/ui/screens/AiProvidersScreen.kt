package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.provider.ProviderUrlNormalizer
import com.example.data.provider.UrlNormalizationResult
import com.example.domain.provider.ProviderConfig
import com.example.domain.provider.ProviderConnectionState
import com.example.domain.provider.ProviderDraft
import com.example.domain.provider.ProviderPreset
import com.example.domain.provider.ProviderProtocol
import com.example.domain.provider.ProviderSetupMode
import com.example.domain.provider.ProviderValidationResult
import com.example.domain.provider.SavedTestStatus
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.ProviderUiState
import com.example.ui.viewmodel.ProviderViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiProvidersScreen(
    viewModel: ProviderViewModel,
    onBack: () -> Unit,
) {
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    val activeProviderId by viewModel.activeProviderId.collectAsStateWithLifecycle()
    val activeProvider by viewModel.activeProvider.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val semantic = VivaThemeDefaults.semantic

    var deleteTarget by remember { mutableStateOf<ProviderConfig?>(null) }

    // Cancel any in-flight connection/model requests when leaving this screen
    DisposableEffect(Unit) {
        onDispose { viewModel.cancelNetworkOperations() }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        floatingActionButton = {
            FloatingActionButton(
                onClick = viewModel::openAddSheet,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.testTag("add_provider_fab"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Add provider",
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Header inspired by user screenshot: bordered back button + Title + Keystore subtitle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("providers_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_navigate_back),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AI Providers",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Encrypted via Keystore",
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.textSecondary,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Status feedback banner (after save/duplicate/delete)
                uiState.statusBanner?.let { banner ->
                    item(key = "status_banner") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = banner,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = viewModel::clearStatusBanner) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss message",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Active Provider summary card
                item(key = "active_summary") {
                    ActiveProviderSummaryCard(
                        activeProvider = activeProvider,
                        totalProviders = providers.size,
                        onAddClick = viewModel::openAddSheet,
                    )
                }

                if (providers.isEmpty()) {
                    item(key = "empty_state") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, semantic.borderSubtle),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CloudQueue,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(40.dp),
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "No AI providers saved",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Add OpenAI, OpenRouter, Gemini, Groq, DeepSeek, or any OpenAI-compatible endpoint. Keys stay encrypted on this device.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.textSecondary,
                                )
                                Spacer(modifier = Modifier.height(18.dp))
                                Button(
                                    onClick = viewModel::openAddSheet,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier.testTag("empty_add_provider_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add Provider")
                                }
                            }
                        }
                    }
                } else {
                    item(key = "saved_label") {
                        Text(
                            text = "SAVED PROVIDERS (${providers.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = semantic.textTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }

                    items(providers, key = { it.id }) { config ->
                        ProviderListCard(
                            config = config,
                            isActive = config.id == activeProviderId,
                            onSetActive = { viewModel.setActiveProvider(config) },
                            onEdit = { viewModel.openEditSheet(config) },
                            onDuplicate = { viewModel.duplicateProvider(config) },
                            onDelete = { deleteTarget = config },
                        )
                    }
                }
            }
        }
    }

    if (uiState.isSheetOpen) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = viewModel::requestCloseSheet,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 6.dp)
                        .size(width = 40.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(semantic.borderStrong),
                )
            },
        ) {
            AddEditProviderSheetContent(
                uiState = uiState,
                onClose = viewModel::requestCloseSheet,
                onSwitchMode = viewModel::switchSetupMode,
                onSelectPreset = viewModel::selectPreset,
                onSelectProtocol = viewModel::selectProtocol,
                onDisplayNameChange = viewModel::updateDisplayName,
                onBaseUrlChange = viewModel::updateBaseUrl,
                onModelIdChange = viewModel::updateModelId,
                onApiKeyChange = viewModel::updateApiKey,
                onClearStoredKey = viewModel::markClearStoredKey,
                onToggleShowKey = viewModel::toggleShowApiKey,
                onAllowLocalHttpChange = viewModel::updateAllowLocalHttp,
                onSupportsVisionChange = viewModel::updateSupportsVisionInput,
                onTimeoutChange = viewModel::updateTimeout,
                onTemperatureChange = viewModel::updateTemperature,
                onMaxTokensChange = viewModel::updateMaxTokens,
                onToggleAdvanced = viewModel::toggleAdvancedExpanded,
                onRefreshModels = viewModel::refreshModels,
                onTestClick = viewModel::testConnection,
                onCancelTestClick = viewModel::cancelTestConnection,
                onSaveClick = viewModel::saveProvider,
            )
        }
    }

    if (uiState.showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDiscardConfirm,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Discard unsaved changes?") },
            text = {
                Text(
                    "Your edits to this provider have not been saved yet.",
                    color = semantic.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = viewModel::dismissSheetImmediately,
                    modifier = Modifier.testTag("discard_provider_confirm"),
                ) {
                    Text("Discard", color = semantic.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDiscardConfirm) {
                    Text("Keep editing")
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Delete ${target.displayName}?") },
            text = {
                Text(
                    "This removes the provider configuration and deletes its encrypted API key from this device.",
                    color = semantic.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteProvider(target)
                        deleteTarget = null
                    },
                    modifier = Modifier.testTag("delete_provider_confirm"),
                ) {
                    Text("Delete", color = semantic.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun ActiveProviderSummaryCard(
    activeProvider: ProviderConfig?,
    totalProviders: Int,
    onAddClick: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (activeProvider != null) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                semantic.borderSubtle
            },
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Active Provider",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (activeProvider != null) MaterialTheme.colorScheme.primary else semantic.textTertiary,
                )
                if (activeProvider != null) {
                    val (label, color, container) = statusChipStyle(activeProvider.lastTestStatus)
                    Surface(shape = RoundedCornerShape(8.dp), color = container) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = color,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            if (activeProvider != null) {
                Text(
                    text = activeProvider.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${activeProvider.modelId} · ${activeProvider.protocol.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Last test results are a snapshot and do not guarantee ongoing availability.",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textTertiary,
                )
            } else {
                Text(
                    text = if (totalProviders == 0) "None configured" else "None selected",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (totalProviders == 0) {
                        "Add a provider below to enable secure endpoint testing, chat, and file analysis."
                    } else {
                        "Tap 'Set Active' on one of your saved providers below."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
                if (totalProviders == 0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    TextButton(onClick = onAddClick) {
                        Text("Configure first provider", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderListCard(
    config: ProviderConfig,
    isActive: Boolean,
    onSetActive: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val (statusLabel, statusColor, statusBg) = statusChipStyle(config.lastTestStatus)
    val testedTime = remember(config.lastTestedAt) {
        config.lastTestedAt?.let {
            SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(it))
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("provider_card_${config.id}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else semantic.borderSubtle,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = config.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isActive) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = "ACTIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = config.modelId,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = config.baseUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = statusBg) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            if (config.hasApiKey || testedTime != null || config.allowLocalHttp) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (config.hasApiKey) "Key: ••••••••" else "Key: none",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.textSecondary,
                    )
                    if (testedTime != null) {
                        Text(
                            text = "Tested $testedTime",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.textTertiary,
                        )
                    }
                    if (config.supportsVisionInput != null) {
                        Text(
                            text = if (config.supportsVisionInput) "Vision" else "Text-only",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (config.allowLocalHttp) {
                        Text(
                            text = "Local HTTP",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.warning,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = semantic.borderSubtle)
            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isActive) {
                    TextButton(
                        onClick = onSetActive,
                        modifier = Modifier.testTag("set_active_${config.id}"),
                    ) {
                        Text("Set Active", color = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    Text(
                        text = "Active for Chat & Files",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.success,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.testTag("edit_provider_${config.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Edit ${config.displayName}",
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = onDuplicate,
                        modifier = Modifier.testTag("duplicate_provider_${config.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Duplicate ${config.displayName}",
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("delete_provider_${config.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete ${config.displayName}",
                            tint = semantic.error.copy(alpha = 0.85f),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddEditProviderSheetContent(
    uiState: ProviderUiState,
    onClose: () -> Unit,
    onSwitchMode: (ProviderSetupMode) -> Unit,
    onSelectPreset: (ProviderPreset) -> Unit,
    onSelectProtocol: (ProviderProtocol) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onModelIdChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onClearStoredKey: () -> Unit,
    onToggleShowKey: () -> Unit,
    onAllowLocalHttpChange: (Boolean) -> Unit,
    onSupportsVisionChange: (Boolean?) -> Unit,
    onTimeoutChange: (String) -> Unit,
    onTemperatureChange: (String) -> Unit,
    onMaxTokensChange: (String) -> Unit,
    onToggleAdvanced: () -> Unit,
    onRefreshModels: () -> Unit,
    onTestClick: () -> Unit,
    onCancelTestClick: () -> Unit,
    onSaveClick: () -> Unit,
) {
    val draft = uiState.draft
    val validation = uiState.validation
    val semantic = VivaThemeDefaults.semantic
    val isTesting = uiState.connectionState is ProviderConnectionState.Testing
    val isLocalHttpCandidate = remember(draft.baseUrl) {
        ProviderUrlNormalizer.isLocalHttpCandidate(draft.baseUrl)
    }
    val previewEndpoints = remember(draft.baseUrl, draft.allowLocalHttp) {
        (ProviderUrlNormalizer.normalize(draft.baseUrl, draft.allowLocalHttp) as? UrlNormalizationResult.Success)?.endpoints
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp),
    ) {
        // Header: Add/Edit Provider + X
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (draft.isEditing) "Edit Provider" else "Add Provider",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("sheet_close_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = semantic.textSecondary,
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Direct API / Custom API tabs (exact visual match to reference screenshots!)
        Row(modifier = Modifier.fillMaxWidth()) {
            SheetTabButton(
                label = "Direct API",
                selected = draft.setupMode == ProviderSetupMode.DIRECT,
                onClick = { onSwitchMode(ProviderSetupMode.DIRECT) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_direct_api"),
            )
            SheetTabButton(
                label = "Custom API",
                selected = draft.setupMode == ProviderSetupMode.CUSTOM,
                onClick = { onSwitchMode(ProviderSetupMode.CUSTOM) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_custom_api"),
            )
        }
        HorizontalDivider(color = semantic.borderSubtle)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (draft.setupMode == ProviderSetupMode.DIRECT) {
                PresetDropdownField(
                    selectedPresetId = draft.presetId,
                    onSelectPreset = onSelectPreset,
                )
            } else {
                ProtocolDropdownField(
                    selectedProtocol = draft.protocol,
                    onSelectProtocol = onSelectProtocol,
                )
                FieldBlock(label = "Base URL") {
                    OutlinedTextField(
                        value = draft.baseUrl,
                        onValueChange = onBaseUrlChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("provider_base_url_input"),
                        placeholder = { Text("https://openrouter.ai/api/v1") },
                        singleLine = true,
                        isError = validation?.baseUrlError != null,
                        supportingText = {
                            when {
                                validation?.baseUrlError != null -> Text(validation.baseUrlError)
                                previewEndpoints != null -> Text(
                                    "Endpoints: ${previewEndpoints.modelsUrl.substringAfter("://").take(42)}…",
                                    color = semantic.textTertiary,
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = providerFieldColors(),
                    )
                }

                if (isLocalHttpCandidate) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = semantic.warningContainer,
                        border = BorderStroke(1.dp, semantic.warning.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = semantic.warning,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Allow local HTTP (unencrypted)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = "Approved for local dev servers only.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.textSecondary,
                                )
                            }
                            Switch(
                                checked = draft.allowLocalHttp,
                                onCheckedChange = onAllowLocalHttpChange,
                                colors = SwitchDefaults.colors(checkedTrackColor = semantic.warning),
                            )
                        }
                    }
                }
            }

            // Provider Display Name
            FieldBlock(label = "Display Name") {
                OutlinedTextField(
                    value = draft.displayName,
                    onValueChange = onDisplayNameChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_name_input"),
                    placeholder = { Text("e.g. OpenAI, OpenRouter, Local Ollama") },
                    singleLine = true,
                    isError = validation?.nameError != null,
                    supportingText = validation?.nameError?.let { err -> { Text(err) } },
                    shape = RoundedCornerShape(12.dp),
                    colors = providerFieldColors(),
                )
            }

            // API Key input with lock icon, show/hide eye toggle, masked retention notice
            val keyLabel = if (draft.setupMode == ProviderSetupMode.CUSTOM) "API Key (optional)" else "API Key"
            FieldBlock(label = keyLabel) {
                OutlinedTextField(
                    value = draft.apiKeyInput,
                    onValueChange = onApiKeyChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_api_key_input"),
                    placeholder = {
                        Text(
                            if (draft.isEditing && draft.hasExistingKey && !draft.keyModified && !draft.clearStoredKey) {
                                "•••••••• (saved — leave blank to keep)"
                            } else {
                                "Paste encrypted API key…"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        IconButton(onClick = onToggleShowKey) {
                            Icon(
                                imageVector = if (draft.showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (draft.showApiKey) "Hide API key" else "Show API key",
                                tint = semantic.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    visualTransformation = if (draft.showApiKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    singleLine = true,
                    isError = validation?.apiKeyError != null,
                    supportingText = {
                        if (validation?.apiKeyError != null) {
                            Text(validation.apiKeyError)
                        } else if (draft.isEditing && draft.hasExistingKey && !draft.keyModified && !draft.clearStoredKey) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Stored key kept unless changed.", color = semantic.textTertiary)
                                Text(
                                    text = "Clear key",
                                    color = semantic.error,
                                    modifier = Modifier
                                        .clickable(onClick = onClearStoredKey)
                                        .padding(vertical = 2.dp),
                                )
                            }
                        } else if (draft.clearStoredKey) {
                            Text("Stored key will be deleted on Save.", color = semantic.warning)
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = providerFieldColors(),
                )
            }

            // Model ID field + Refresh models button (exact match to screenshot!)
            ModelIdSelectorRow(
                modelId = draft.modelId,
                discoveredModels = uiState.discoveredModels,
                isRefreshing = uiState.isRefreshingModels,
                discoveryNote = uiState.modelDiscoveryNote,
                error = validation?.modelError,
                onModelIdChange = onModelIdChange,
                onRefreshClick = onRefreshModels,
            )

            // Advanced collapsible section: Timeout, Temperature, Max Output Tokens
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onToggleAdvanced),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, semantic.borderSubtle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Advanced (timeout, temperature, tokens)",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary,
                    )
                    Icon(
                        imageVector = if (draft.advancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = semantic.textSecondary,
                    )
                }
            }

            AnimatedVisibility(visible = draft.advancedExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = draft.timeoutInput,
                            onValueChange = onTimeoutChange,
                            label = { Text("Timeout (s)") },
                            placeholder = { Text("30") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = validation?.timeoutError != null,
                            supportingText = validation?.timeoutError?.let { err -> { Text(err) } },
                            shape = RoundedCornerShape(12.dp),
                            colors = providerFieldColors(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("provider_timeout_input"),
                        )
                        OutlinedTextField(
                            value = draft.temperatureInput,
                            onValueChange = onTemperatureChange,
                            label = { Text("Temp (opt)") },
                            placeholder = { Text("0.7") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            isError = validation?.temperatureError != null,
                            supportingText = validation?.temperatureError?.let { err -> { Text(err) } },
                            shape = RoundedCornerShape(12.dp),
                            colors = providerFieldColors(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("provider_temperature_input"),
                        )
                    }
                    OutlinedTextField(
                        value = draft.maxTokensInput,
                        onValueChange = onMaxTokensChange,
                        label = { Text("Max output tokens (optional)") },
                        placeholder = { Text("e.g. 2048") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = validation?.maxTokensError != null,
                        supportingText = validation?.maxTokensError?.let { err -> { Text(err) } },
                        shape = RoundedCornerShape(12.dp),
                        colors = providerFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("provider_max_tokens_input"),
                    )

                    FieldBlock(label = "Image / Vision capability (File Analysis)") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                Triple(null, "Auto", "vision_cap_auto"),
                                Triple(true, "Vision", "vision_cap_yes"),
                                Triple(false, "Text-only", "vision_cap_no"),
                            ).forEach { (value, label, tag) ->
                                val selected = draft.supportsVisionInput == value
                                Surface(
                                    onClick = { onSupportsVisionChange(value) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else semantic.borderSubtle,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag(tag),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                semantic.textSecondary
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Live connection state feedback card
            ConnectionStateFeedback(state = uiState.connectionState)
        }

        // Bottom CTA row: Outlined cyan "Test" (or "Cancel") + Filled cyan "Save Provider"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = if (isTesting) onCancelTestClick else onTestClick,
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("provider_test_button"),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    1.5.dp,
                    if (isTesting) semantic.warning else MaterialTheme.colorScheme.primary,
                ),
            ) {
                if (isTesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = semantic.warning,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Cancel", color = semantic.warning)
                } else {
                    Text(
                        text = "Test",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Button(
                onClick = onSaveClick,
                modifier = Modifier
                    .weight(1.1f)
                    .height(50.dp)
                    .testTag("provider_save_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text(
                    text = "Save Provider",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun SheetTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(top = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) MaterialTheme.colorScheme.onBackground else VivaThemeDefaults.semantic.textTertiary,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetDropdownField(
    selectedPresetId: String,
    onSelectPreset: (ProviderPreset) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = remember(selectedPresetId) { ProviderPreset.byId(selectedPresetId) }

    FieldBlock(label = "Provider") {
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
        ) {
            OutlinedTextField(
                value = selected.displayName,
                onValueChange = {},
                readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth()
                    .testTag("provider_preset_dropdown"),
                shape = RoundedCornerShape(12.dp),
                colors = providerFieldColors(),
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                ProviderPreset.ALL.forEach { preset ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(preset.displayName, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    preset.baseUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VivaThemeDefaults.semantic.textTertiary,
                                )
                            }
                        },
                        onClick = {
                            onSelectPreset(preset)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProtocolDropdownField(
    selectedProtocol: ProviderProtocol,
    onSelectProtocol: (ProviderProtocol) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    FieldBlock(label = "Protocol") {
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
        ) {
            OutlinedTextField(
                value = "Protocol: ${selectedProtocol.label}",
                onValueChange = {},
                readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = providerFieldColors(),
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                ProviderProtocol.entries.forEach { proto ->
                    DropdownMenuItem(
                        text = { Text(proto.label) },
                        onClick = {
                            onSelectProtocol(proto)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelIdSelectorRow(
    modelId: String,
    discoveredModels: List<String>,
    isRefreshing: Boolean,
    discoveryNote: String?,
    error: String?,
    onModelIdChange: (String) -> Unit,
    onRefreshClick: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val semantic = VivaThemeDefaults.semantic

    FieldBlock(label = "Model ID") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExposedDropdownMenuBox(
                expanded = expanded && discoveredModels.isNotEmpty(),
                onExpandedChange = { if (discoveredModels.isNotEmpty()) expanded = it },
                modifier = Modifier.weight(1f),
            ) {
                OutlinedTextField(
                    value = modelId,
                    onValueChange = onModelIdChange,
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryEditable)
                        .fillMaxWidth()
                        .testTag("provider_model_input"),
                    placeholder = { Text("e.g. gpt-4o-mini") },
                    trailingIcon = {
                        if (discoveredModels.isNotEmpty()) {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                        }
                    },
                    singleLine = true,
                    isError = error != null,
                    supportingText = {
                        when {
                            error != null -> Text(error)
                            !discoveryNote.isNullOrBlank() -> Text(discoveryNote, color = semantic.textTertiary)
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = providerFieldColors(),
                )
                ExposedDropdownMenu(
                    expanded = expanded && discoveredModels.isNotEmpty(),
                    onDismissRequest = { expanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    discoveredModels.take(60).forEach { id ->
                        DropdownMenuItem(
                            text = { Text(id, style = MaterialTheme.typography.bodySmall) },
                            onClick = {
                                onModelIdChange(id)
                                expanded = false
                            },
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, semantic.borderStrong),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                IconButton(
                    onClick = onRefreshClick,
                    enabled = !isRefreshing,
                    modifier = Modifier.testTag("provider_refresh_models_button"),
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Discover models",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionStateFeedback(state: ProviderConnectionState) {
    val semantic = VivaThemeDefaults.semantic
    if (state is ProviderConnectionState.Idle) return

    val (title, body, icon, color, bg) = when (state) {
        is ProviderConnectionState.Testing -> Quintuple(
            "Testing connection…",
            state.stage,
            Icons.Outlined.Refresh,
            semantic.warning,
            semantic.warningContainer,
        )
        is ProviderConnectionState.Connected -> {
            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(state.testedAtMillis))
            Quintuple(
                "Connected · ${state.providerName} (${state.modelId})",
                "${state.detail} · Tested at $time",
                Icons.Outlined.CheckCircle,
                semantic.success,
                semantic.successContainer,
            )
        }
        is ProviderConnectionState.InvalidCredentials -> Quintuple(
            "Invalid credentials",
            state.message,
            Icons.Outlined.ErrorOutline,
            semantic.error,
            semantic.errorContainer,
        )
        is ProviderConnectionState.InvalidUrlOrModel -> Quintuple(
            "Invalid URL or model",
            state.message,
            Icons.Outlined.ErrorOutline,
            semantic.error,
            semantic.errorContainer,
        )
        is ProviderConnectionState.Offline -> Quintuple(
            "Offline",
            state.message,
            Icons.Outlined.WarningAmber,
            semantic.warning,
            semantic.warningContainer,
        )
        is ProviderConnectionState.Timeout -> Quintuple(
            "Timeout",
            state.message,
            Icons.Outlined.WarningAmber,
            semantic.warning,
            semantic.warningContainer,
        )
        is ProviderConnectionState.RateLimited -> Quintuple(
            "Rate limited",
            state.message,
            Icons.Outlined.WarningAmber,
            semantic.warning,
            semantic.warningContainer,
        )
        is ProviderConnectionState.ServerError -> Quintuple(
            "Server error",
            state.message,
            Icons.Outlined.ErrorOutline,
            semantic.error,
            semantic.errorContainer,
        )
        ProviderConnectionState.Idle -> return
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("connection_state_card"),
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = color,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

private data class Quintuple<A, B, C, D, E>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
    val fifth: E,
)

@Composable
private fun FieldBlock(
    label: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = VivaThemeDefaults.semantic.textSecondary,
        )
        content()
    }
}

@Composable
private fun providerFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = VivaThemeDefaults.semantic.borderStrong,
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
)

@Composable
private fun statusChipStyle(status: SavedTestStatus): Triple<String, Color, Color> {
    val semantic = VivaThemeDefaults.semantic
    return when (status) {
        SavedTestStatus.CONNECTED -> Triple("Connected", semantic.success, semantic.successContainer)
        SavedTestStatus.FAILED -> Triple("Failed", semantic.error, semantic.errorContainer)
        SavedTestStatus.UNTESTED -> Triple("Untested", semantic.neutral, semantic.neutralContainer)
    }
}
