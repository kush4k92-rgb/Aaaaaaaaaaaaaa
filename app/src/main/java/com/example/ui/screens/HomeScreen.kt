package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.entity.AttachmentEntity
import com.example.data.local.entity.ConversationSummaryEntity
import com.example.data.local.entity.MessageEntity
import com.example.domain.files.AttachmentLimits
import com.example.domain.files.AttachmentRoutePlan
import com.example.domain.files.AttachmentState
import com.example.domain.files.DraftAttachment
import com.example.domain.files.SupportedFileType
import com.example.domain.model.AuditLevel
import com.example.domain.model.MessageRole
import com.example.domain.model.MessageState
import com.example.domain.model.OrbVisualState
import com.example.domain.model.formatFileSize
import com.example.ui.components.AssistantOrbSection
import com.example.ui.components.AttachmentPreviewDialog
import com.example.ui.components.ComposerAttachmentTray
import com.example.ui.components.FilePickerSourceDialog
import com.example.ui.components.FilePrivacyDisclosureDialog
import com.example.ui.components.MessageAttachmentSection
import com.example.ui.components.PdfPageRangeDialog
import com.example.ui.components.SafeMarkdownText
import com.example.ui.components.VivaDrawerContent
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.ActiveGenerationState
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import org.json.JSONArray

@Composable
fun HomeScreen(
    viewModel: VivaViewModel,
    providerViewModel: ProviderViewModel,
    onOpenVoiceAssistant: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProviderSettings: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val activeMessages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val activeAttachmentsByMessageId by viewModel.activeAttachmentsByMessageId.collectAsStateWithLifecycle()
    val activeSummary by viewModel.activeSummary.collectAsStateWithLifecycle()
    val activeProvider by providerViewModel.activeProvider.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val composerOpen by viewModel.composerOpen.collectAsStateWithLifecycle()
    val composerText by viewModel.composerText.collectAsStateWithLifecycle()
    val draftAttachments by viewModel.draftAttachments.collectAsStateWithLifecycle()
    val attachmentRoutesById by viewModel.attachmentRoutesById.collectAsStateWithLifecycle()
    val pendingFilePrivacyPrompt by viewModel.pendingFilePrivacyPrompt.collectAsStateWithLifecycle()
    val fileNoticeMessage by viewModel.fileNoticeMessage.collectAsStateWithLifecycle()
    val orbState by viewModel.orbState.collectAsStateWithLifecycle()
    val voiceUiState by viewModel.voiceUiState.collectAsStateWithLifecycle()
    val showMissingProviderPrompt by viewModel.showMissingProviderPrompt.collectAsStateWithLifecycle()
    val activeGeneration by viewModel.activeGeneration.collectAsStateWithLifecycle()
    val contextOverflowMessageId by viewModel.contextOverflowMessageId.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()

    val semantic = VivaThemeDefaults.semantic
    var pendingExportConversationId by remember { mutableStateOf<String?>(null) }
    var showFilePickerDialog by remember { mutableStateOf(false) }
    var previewPayload by remember { mutableStateOf<AttachmentPreviewPayload?>(null) }
    var pdfRangeTarget by remember { mutableStateOf<DraftAttachment?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(AttachmentLimits.DEFAULT_MAX_ATTACHMENTS),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.onFilesPicked(uris)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.onFilesPicked(uris)
        }
    }

    fun openVoiceMode() {
        if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onOpenVoiceAssistant()
    }

    BackHandler(enabled = drawerState.isOpen || composerOpen) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            else -> viewModel.returnToIdleHome()
        }
    }

    val listState = rememberLazyListState()
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) return@derivedStateOf true
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= total - 2
        }
    }

    // Scroll automatically when new message items are added
    LaunchedEffect(activeConversationId, activeMessages.size) {
        if (activeMessages.isNotEmpty() && isNearBottom) {
            listState.animateScrollToItem(activeMessages.lastIndex)
        }
    }

    // Follow streaming growth ONLY while user remains near bottom (never interrupt reading older messages)
    LaunchedEffect(activeGeneration?.partialText?.length) {
        if (activeGeneration != null && activeMessages.isNotEmpty() && isNearBottom) {
            listState.scrollToItem(activeMessages.lastIndex)
        }
    }

    val activeConversation = remember(conversations, activeConversationId) {
        conversations.firstOrNull { it.id == activeConversationId }
    }
    val isGenerating = activeGeneration != null

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            VivaDrawerContent(
                conversations = conversations,
                activeConversationId = activeConversationId,
                searchQuery = searchQuery,
                onSearchQueryChange = viewModel::updateSearchQuery,
                onNewChat = {
                    if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.startNewChat(openComposer = true)
                    scope.launch { drawerState.close() }
                },
                onSelectConversation = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onRenameConversation = viewModel::renameConversation,
                onExportConversation = { id ->
                    scope.launch { drawerState.close() }
                    pendingExportConversationId = id
                },
                onDeleteConversation = viewModel::deleteConversation,
            )
        },
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.background,
                                MaterialTheme.colorScheme.surfaceContainerLowest,
                            ),
                        ),
                    )
                    .padding(innerPadding)
                    .imePadding(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 680.dp)
                        .align(Alignment.Center),
                ) {
                    val subtitleLabel = remember(activeConversation, activeProvider, isGenerating) {
                        when {
                            isGenerating -> "Generating · ${activeProvider?.modelId ?: activeConversation?.modelId ?: "AI"}"
                            activeConversation != null -> listOfNotNull(
                                activeConversation.providerName ?: activeProvider?.displayName,
                                activeConversation.modelId ?: activeProvider?.modelId,
                            ).joinToString(" · ").takeIf { it.isNotBlank() }
                            activeProvider != null -> "${activeProvider?.displayName} · ${activeProvider?.modelId}"
                            else -> null
                        }
                    }

                    HomeTopBar(
                        activeTitle = activeConversation?.title,
                        subtitle = subtitleLabel,
                        canExport = activeConversationId != null && activeMessages.isNotEmpty(),
                        onMenuClick = {
                            if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch { drawerState.open() }
                        },
                        onWordmarkClick = {
                            viewModel.returnToIdleHome()
                        },
                        onExportClick = {
                            activeConversationId?.let { pendingExportConversationId = it }
                        },
                        onSettingsClick = {
                            onOpenSettings()
                        },
                    )

                    // Center stage
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        val centerStageMode = when {
                            !composerOpen && activeMessages.isEmpty() && draftAttachments.isEmpty() -> CenterStageMode.ORB_IDLE
                            activeMessages.isEmpty() -> CenterStageMode.EMPTY_CHAT
                            else -> CenterStageMode.TIMELINE
                        }

                        AnimatedContent(
                            targetState = centerStageMode,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "home_center_transition",
                        ) { mode ->
                            when (mode) {
                                CenterStageMode.ORB_IDLE -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 24.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        AssistantOrbSection(
                                            state = orbState,
                                            rmsDb = (voiceUiState.rmsAmplitude * 12f).coerceIn(0f, 12f),
                                            reducedMotion = prefs.reducedMotion,
                                            statusMessage = voiceUiState.statusHeadline.takeIf { it.isNotBlank() },
                                            onStopVoice = {
                                                viewModel.stopAllVoice()
                                            },
                                        )
                                    }
                                }
                                CenterStageMode.EMPTY_CHAT -> {
                                    EmptyChatPromptState(
                                        activeProviderLabel = activeProvider?.let { "${it.displayName} · ${it.modelId}" },
                                        onSelectStarterPrompt = viewModel::applyStarterPrompt,
                                        onOpenProviderSettings = onOpenProviderSettings,
                                    )
                                }
                                CenterStageMode.TIMELINE -> {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        LazyColumn(
                                            state = listState,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("chat_messages_list"),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            if (activeSummary != null) {
                                                item(key = "context_summary_pill") {
                                                    ContextSummaryNotice(summary = activeSummary!!)
                                                }
                                            }

                                            items(activeMessages, key = { it.id }) { message ->
                                                val isLiveMsg = activeGeneration?.assistantMessageId == message.id
                                                val liveState = if (isLiveMsg) activeGeneration else null
                                                val role = runCatching { MessageRole.valueOf(message.role) }
                                                    .getOrDefault(MessageRole.USER)

                                                if (role == MessageRole.USER) {
                                                    val msgAttachments = activeAttachmentsByMessageId[message.id].orEmpty()
                                                    UserMessageBubble(
                                                        message = message,
                                                        attachments = msgAttachments,
                                                        onPreviewAttachment = { entity ->
                                                            previewPayload = entityToPreviewPayload(entity)
                                                        },
                                                        onCopy = { copyToClipboard(context, message.content) },
                                                    )
                                                } else {
                                                    AssistantMessageCard(
                                                        message = message,
                                                        liveGeneration = liveState,
                                                        anyGenerationActive = isGenerating,
                                                        showCompactRetry = contextOverflowMessageId == message.id || message.errorCode == 413,
                                                        onCopy = {
                                                            val contentToCopy = liveState?.partialText?.ifBlank { message.content }
                                                                ?: message.content
                                                            copyToClipboard(context, contentToCopy)
                                                        },
                                                        onRegenerate = { viewModel.regenerateAssistantMessage(message.id) },
                                                        onCompactAndRetry = { viewModel.compactContextAndRetry(message.id) },
                                                        onSelectVersion = { version ->
                                                            viewModel.selectAssistantVersion(message.id, version)
                                                        },
                                                        onOpenProviders = onOpenProviderSettings,
                                                    )
                                                }
                                            }
                                        }

                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = !isNearBottom && activeMessages.isNotEmpty(),
                                            enter = fadeIn(),
                                            exit = fadeOut(),
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = 12.dp),
                                        ) {
                                            Surface(
                                                onClick = {
                                                    scope.launch {
                                                        if (activeMessages.isNotEmpty()) {
                                                            listState.animateScrollToItem(activeMessages.lastIndex)
                                                        }
                                                    }
                                                },
                                                shape = RoundedCornerShape(999.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                                                tonalElevation = 6.dp,
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("jump_to_latest_button"),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.ArrowDownward,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = stringResource(R.string.jump_to_latest),
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom area: either 3 core actions OR active message composer + attachment tray
                    AnimatedContent(
                        targetState = composerOpen || activeMessages.isNotEmpty() || draftAttachments.isNotEmpty(),
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "bottom_bar_transition",
                    ) { isComposing ->
                        if (!isComposing) {
                            IdleCoreActionsBar(
                                isListening = orbState == OrbVisualState.LISTENING,
                                onChatClick = {
                                    if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.openComposer()
                                },
                                onFileClick = {
                                    if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showFilePickerDialog = true
                                },
                                onVoiceClick = ::openVoiceMode,
                            )
                        } else {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                fileNoticeMessage?.let { notice ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = semantic.warningContainer,
                                        border = BorderStroke(1.dp, semantic.warning.copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 4.dp)
                                            .testTag("file_notice_banner"),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.ErrorOutline,
                                                contentDescription = null,
                                                tint = semantic.warning,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = notice,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = semantic.warning,
                                                modifier = Modifier.weight(1f),
                                            )
                                            IconButton(
                                                onClick = viewModel::clearFileNotice,
                                                modifier = Modifier.testTag("dismiss_file_notice_button"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = stringResource(R.string.dialog_cancel),
                                                    tint = semantic.warning,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                ComposerAttachmentTray(
                                    attachments = draftAttachments,
                                    routesById = attachmentRoutesById,
                                    limits = prefs.files.limits,
                                    onPreview = { att ->
                                        previewPayload = draftToPreviewPayload(att)
                                    },
                                    onRetry = viewModel::retryAttachmentProcessing,
                                    onCancel = viewModel::cancelAttachmentProcessing,
                                    onRemove = viewModel::removeDraftAttachment,
                                    onClearAll = viewModel::clearDraftAttachments,
                                    onChangePdfRange = { att -> pdfRangeTarget = att },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                )

                                ComposerBar(
                                    text = composerText,
                                    onTextChange = viewModel::updateComposerText,
                                    attachmentsCount = draftAttachments.size,
                                    isAttachmentBusy = draftAttachments.any {
                                        it.state == AttachmentState.SELECTED ||
                                            it.state == AttachmentState.READING ||
                                            it.state == AttachmentState.PROCESSING
                                    },
                                    isGenerating = isGenerating,
                                    isListening = orbState == OrbVisualState.LISTENING,
                                    canCollapseToOrb = activeConversationId == null &&
                                        activeMessages.isEmpty() &&
                                        draftAttachments.isEmpty(),
                                    onAttachClick = { showFilePickerDialog = true },
                                    onVoiceClick = ::openVoiceMode,
                                    onSendClick = {
                                        if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.submitCurrentMessage()
                                    },
                                    onStopClick = {
                                        if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.stopGenerating()
                                    },
                                    onCollapseToOrb = {
                                        viewModel.returnToIdleHome()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMissingProviderPrompt) {
        AlertDialog(
            onDismissRequest = viewModel::dismissMissingProviderPrompt,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.configure_provider_dialog_title)) },
            text = {
                Text(
                    text = stringResource(R.string.configure_provider_dialog_body),
                    color = semantic.textSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.dismissMissingProviderPrompt()
                        onOpenProviderSettings()
                    },
                    modifier = Modifier.testTag("confirm_configure_provider_button"),
                ) {
                    Text(stringResource(R.string.composer_open_provider))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::dismissMissingProviderPrompt,
                    modifier = Modifier.testTag("dismiss_configure_provider_button"),
                ) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }

    if (showFilePickerDialog) {
        FilePickerSourceDialog(
            onPickPhotos = {
                showFilePickerDialog = false
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            onPickDocuments = {
                showFilePickerDialog = false
                documentPickerLauncher.launch(
                    arrayOf(
                        "image/jpeg",
                        "image/png",
                        "image/webp",
                        "application/pdf",
                        "text/plain",
                        "text/markdown",
                        "text/csv",
                        "text/comma-separated-values",
                        "application/csv",
                        "application/json",
                    ),
                )
            },
            onDismiss = { showFilePickerDialog = false },
        )
    }

    previewPayload?.let { payload ->
        AttachmentPreviewDialog(
            title = payload.title,
            subtitle = payload.subtitle,
            provenanceLabel = payload.provenance,
            imagePath = payload.imagePath,
            extractedText = payload.extractedText,
            warnings = payload.warnings,
            onDismiss = { previewPayload = null },
        )
    }

    pdfRangeTarget?.let { targetAtt ->
        PdfPageRangeDialog(
            attachment = targetAtt,
            maxPagesPerTurn = prefs.files.limits.maxPdfPagesToProcess,
            onConfirmRange = { start, end ->
                viewModel.updatePdfPageRange(targetAtt.id, start, end)
            },
            onDismiss = { pdfRangeTarget = null },
        )
    }

    pendingFilePrivacyPrompt?.let { prompt ->
        FilePrivacyDisclosureDialog(
            prompt = prompt,
            onAllowAndSend = viewModel::acceptFilePrivacyAndSend,
            onCancel = viewModel::dismissFilePrivacyPrompt,
        )
    }

    pendingExportConversationId?.let { exportId ->
        val exportTarget = conversations.firstOrNull { it.id == exportId }
        AlertDialog(
            onDismissRequest = { pendingExportConversationId = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.export_dialog_title)) },
            text = {
                Text(
                    text = stringResource(
                        R.string.export_dialog_body,
                        exportTarget?.title ?: "this chat",
                    ),
                    color = semantic.textSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val idToExport = exportId
                        pendingExportConversationId = null
                        scope.launch {
                            val result = viewModel.buildExportForConversation(idToExport)
                            if (result == null) {
                                Toast.makeText(context, "Conversation unavailable", Toast.LENGTH_SHORT).show()
                            } else {
                                val (filename, markdown) = result
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, filename)
                                    putExtra(Intent.EXTRA_TEXT, markdown)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "Export $filename"))
                            }
                        }
                    },
                    modifier = Modifier.testTag("export_chat_confirm_button"),
                ) {
                    Text(stringResource(R.string.export_dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExportConversationId = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

private enum class CenterStageMode {
    ORB_IDLE,
    EMPTY_CHAT,
    TIMELINE,
}

@Composable
private fun HomeTopBar(
    activeTitle: String?,
    subtitle: String?,
    canExport: Boolean,
    onMenuClick: () -> Unit,
    onWordmarkClick: () -> Unit,
    onExportClick: () -> Unit,
    onSettingsClick: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(
            onClick = onMenuClick,
            modifier = Modifier.testTag("home_menu_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = stringResource(R.string.cd_open_menu),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onWordmarkClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = activeTitle ?: stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (canExport) {
                IconButton(
                    onClick = onExportClick,
                    modifier = Modifier.testTag("home_export_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = stringResource(R.string.cd_export_chat),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier.testTag("home_settings_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = stringResource(R.string.cd_open_settings),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyChatPromptState(
    activeProviderLabel: String?,
    onSelectStarterPrompt: (String) -> Unit,
    onOpenProviderSettings: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val starters = remember {
        listOf(
            "Explain how HTTPS certificates work in simple terms",
            "Write a clean Kotlin coroutine retry helper",
            "Help me break down a project plan into small steps",
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.widthIn(max = 460.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            Text(
                text = stringResource(R.string.empty_chat_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )

            Text(
                text = if (activeProviderLabel != null) {
                    "Connected to $activeProviderLabel. Try a prompt below or ask anything."
                } else {
                    stringResource(R.string.empty_chat_no_provider_subtitle)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = semantic.textSecondary,
            )

            if (activeProviderLabel == null) {
                FilledTonalButton(
                    onClick = onOpenProviderSettings,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("empty_chat_configure_provider_button"),
                ) {
                    Text(stringResource(R.string.composer_open_provider))
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                starters.forEachIndexed { idx, prompt ->
                    Surface(
                        onClick = { onSelectStarterPrompt(prompt) },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, semantic.borderSubtle),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("starter_prompt_$idx"),
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextSummaryNotice(summary: ConversationSummaryEntity) {
    val semantic = VivaThemeDefaults.semantic
    var expanded by remember { mutableStateOf(false) }

    Surface(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, semantic.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Context memory summary (${summary.sourceMessageCount} earlier turns)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = if (expanded) "Hide" else "View",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textTertiary,
                )
            }
            if (expanded) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = summary.summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun IdleCoreActionsBar(
    isListening: Boolean,
    onChatClick: () -> Unit,
    onFileClick: () -> Unit,
    onVoiceClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoreActionOrbButton(
            icon = Icons.Outlined.ChatBubbleOutline,
            label = stringResource(R.string.action_chat),
            sublabel = null,
            contentDescription = stringResource(R.string.cd_chat_action),
            emphasized = false,
            muted = false,
            onClick = onChatClick,
            testTag = "core_action_chat",
        )

        CoreActionOrbButton(
            icon = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
            label = if (isListening) stringResource(R.string.voice_stop) else stringResource(R.string.action_voice),
            sublabel = null,
            contentDescription = if (isListening) stringResource(R.string.cd_stop_voice) else stringResource(R.string.cd_voice_mic),
            emphasized = true,
            muted = false,
            onClick = onVoiceClick,
            testTag = "core_action_voice",
        )

        CoreActionOrbButton(
            icon = Icons.Outlined.AttachFile,
            label = stringResource(R.string.action_file),
            sublabel = stringResource(R.string.action_files_sublabel),
            contentDescription = stringResource(R.string.cd_attach_file),
            emphasized = false,
            muted = false,
            onClick = onFileClick,
            testTag = "core_action_file",
        )
    }
}

@Composable
private fun CoreActionOrbButton(
    icon: ImageVector,
    label: String,
    sublabel: String?,
    contentDescription: String,
    emphasized: Boolean,
    muted: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.semantics(mergeDescendants = true) {
            this.contentDescription = contentDescription
        },
    ) {
        Surface(
            modifier = Modifier
                .size(if (emphasized) 72.dp else 56.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick)
                .testTag(testTag),
            shape = CircleShape,
            color = when {
                emphasized -> MaterialTheme.colorScheme.primary
                muted -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
            tonalElevation = if (emphasized) 6.dp else 2.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = when {
                        emphasized -> MaterialTheme.colorScheme.onPrimary
                        muted -> semantic.textTertiary
                        else -> MaterialTheme.colorScheme.onBackground
                    },
                    modifier = Modifier.size(if (emphasized) 30.dp else 24.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                emphasized -> MaterialTheme.colorScheme.primary
                muted -> semantic.textTertiary
                else -> semantic.textSecondary
            },
        )
        if (!sublabel.isNullOrBlank()) {
            Text(
                text = sublabel,
                style = MaterialTheme.typography.labelSmall,
                color = semantic.textTertiary,
            )
        }
    }
}

@Composable
private fun ComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    attachmentsCount: Int,
    isAttachmentBusy: Boolean,
    isGenerating: Boolean,
    isListening: Boolean,
    canCollapseToOrb: Boolean,
    onAttachClick: () -> Unit,
    onVoiceClick: () -> Unit,
    onSendClick: () -> Unit,
    onStopClick: () -> Unit,
    onCollapseToOrb: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                IconButton(
                    onClick = onAttachClick,
                    enabled = !isGenerating,
                    modifier = Modifier.testTag("composer_attach_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = stringResource(R.string.cd_attach_file),
                        tint = if (attachmentsCount > 0) MaterialTheme.colorScheme.primary else semantic.textSecondary,
                    )
                }

                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("composer_text_input"),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.composer_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = semantic.textTertiary,
                        )
                    },
                    maxLines = 5,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                        focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                )

                IconButton(
                    onClick = onVoiceClick,
                    enabled = !isGenerating,
                    modifier = Modifier.testTag("composer_voice_button"),
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Rounded.Stop else Icons.Outlined.Mic,
                        contentDescription = stringResource(R.string.cd_voice_mic),
                        tint = if (isListening) MaterialTheme.colorScheme.primary else semantic.textSecondary,
                    )
                }

                val hasContentToSend = (text.trim().isNotEmpty() || attachmentsCount > 0) && !isAttachmentBusy
                when {
                    isGenerating -> {
                        IconButton(
                            onClick = onStopClick,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(semantic.warningContainer)
                                .testTag("composer_stop_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = stringResource(R.string.cd_stop_generating),
                                tint = semantic.warning,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    hasContentToSend -> {
                        IconButton(
                            onClick = onSendClick,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .testTag("composer_send_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.cd_send_message),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    canCollapseToOrb -> {
                        IconButton(
                            onClick = onCollapseToOrb,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .testTag("composer_collapse_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_back_to_orb),
                                tint = semantic.textSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    else -> {
                        IconButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                                .testTag("composer_send_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.cd_send_message),
                                tint = semantic.textTertiary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserMessageBubble(
    message: MessageEntity,
    attachments: List<AttachmentEntity>,
    onPreviewAttachment: (AttachmentEntity) -> Unit,
    onCopy: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val timeLabel = remember(message.createdAt) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.createdAt))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
    ) {
        if (attachments.isNotEmpty()) {
            MessageAttachmentSection(
                attachments = attachments,
                onPreviewEntity = onPreviewAttachment,
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .padding(bottom = if (message.content.isNotBlank()) 6.dp else 0.dp),
            )
        } else if (!message.attachmentName.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, semantic.borderSubtle),
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .padding(bottom = if (message.content.isNotBlank()) 6.dp else 0.dp),
            ) {
                Text(
                    text = message.attachmentName!!,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        if (message.content.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = semantic.textTertiary,
            )
            if (message.content.isNotBlank()) {
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier.testTag("copy_msg_${message.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_message),
                        tint = semantic.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMessageCard(
    message: MessageEntity,
    liveGeneration: ActiveGenerationState?,
    anyGenerationActive: Boolean,
    showCompactRetry: Boolean,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onCompactAndRetry: () -> Unit,
    onSelectVersion: (Int) -> Unit,
    onOpenProviders: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val timeLabel = remember(message.createdAt) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.createdAt))
    }

    val effectiveState = when {
        liveGeneration == null -> MessageState.fromStored(message.status)
        liveGeneration.awaitingFirstToken -> MessageState.SENDING
        else -> MessageState.STREAMING
    }
    val displayText = if (liveGeneration != null && liveGeneration.partialText.isNotEmpty()) {
        liveGeneration.partialText
    } else {
        message.content
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("assistant_msg_${message.id}"),
        horizontalAlignment = Alignment.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = when (effectiveState) {
                MessageState.FAILED -> BorderStroke(1.dp, semantic.error.copy(alpha = 0.45f))
                MessageState.CANCELLED -> BorderStroke(1.dp, semantic.warning.copy(alpha = 0.35f))
                MessageState.STREAMING -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                else -> BorderStroke(1.dp, semantic.borderSubtle)
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                // Header row: status + optional version switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when (effectiveState) {
                                        MessageState.FAILED -> semantic.error
                                        MessageState.CANCELLED -> semantic.warning
                                        MessageState.SENDING, MessageState.STREAMING -> MaterialTheme.colorScheme.primary
                                        else -> semantic.success
                                    },
                                ),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when (effectiveState) {
                                MessageState.SENDING -> "Waiting for response…"
                                MessageState.STREAMING -> "viva · Streaming"
                                MessageState.CANCELLED -> "viva · Stopped"
                                MessageState.FAILED -> "viva · Failed"
                                else -> "viva"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = when (effectiveState) {
                                MessageState.FAILED -> semantic.error
                                MessageState.CANCELLED -> semantic.warning
                                MessageState.STREAMING -> MaterialTheme.colorScheme.primary
                                else -> semantic.textSecondary
                            },
                        )
                    }

                    if (message.totalVersions > 1 && liveGeneration == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onSelectVersion(message.activeVersion - 1) },
                                enabled = !anyGenerationActive && message.activeVersion > 1,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                    contentDescription = stringResource(R.string.cd_previous_version),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Text(
                                text = "${message.activeVersion}/${message.totalVersions}",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.textSecondary,
                            )
                            IconButton(
                                onClick = { onSelectVersion(message.activeVersion + 1) },
                                enabled = !anyGenerationActive && message.activeVersion < message.totalVersions,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = stringResource(R.string.cd_next_version),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (effectiveState == MessageState.SENDING && displayText.isBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 4.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Contacting ${liveGeneration?.modelId ?: "AI provider"}…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.textSecondary,
                        )
                    }
                }

                if (displayText.isNotBlank()) {
                    SafeMarkdownText(
                        markdown = displayText,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (effectiveState == MessageState.CANCELLED) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.PauseCircleOutline,
                            contentDescription = null,
                            tint = semantic.warning,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = message.errorMessage ?: "Generation stopped",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.warning,
                        )
                    }
                }

                if (effectiveState == MessageState.FAILED) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = semantic.errorContainer.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = semantic.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = message.errorMessage ?: "Request failed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.error,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = onRegenerate,
                            enabled = !anyGenerationActive,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("retry_msg_${message.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_retry))
                        }

                        if (showCompactRetry) {
                            OutlinedButton(
                                onClick = onCompactAndRetry,
                                enabled = !anyGenerationActive,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("compact_retry_msg_${message.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Compress,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_compact_retry))
                            }
                        }

                        TextButton(
                            onClick = onOpenProviders,
                            modifier = Modifier.testTag("edit_provider_msg_${message.id}"),
                        ) {
                            Text(stringResource(R.string.composer_open_provider))
                        }
                    }
                }
            }
        }

        // Bottom metadata & actions row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
            modifier = Modifier.padding(start = 4.dp),
        ) {
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = semantic.textTertiary,
            )
            if (displayText.isNotBlank()) {
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier.testTag("copy_msg_${message.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_message),
                        tint = semantic.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (liveGeneration == null && effectiveState != MessageState.FAILED) {
                IconButton(
                    onClick = onRegenerate,
                    enabled = !anyGenerationActive,
                    modifier = Modifier.testTag("regen_msg_${message.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.cd_regenerate_response),
                        tint = semantic.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

private data class AttachmentPreviewPayload(
    val title: String,
    val subtitle: String,
    val provenance: String,
    val imagePath: String?,
    val extractedText: String?,
    val warnings: List<String>,
)

private fun draftToPreviewPayload(att: DraftAttachment): AttachmentPreviewPayload {
    val subtitle = buildString {
        append(att.formattedSize)
        append(" · ")
        append(att.detectedType.displayName)
        if (att.imageWidth != null && att.imageHeight != null) {
            append(" · ${att.imageWidth}×${att.imageHeight}")
        }
        if (att.totalPages > 0) {
            append(" · ${att.pagesProcessed}/${att.totalPages} pages")
        }
    }
    val provenance = when {
        att.ocrUsed -> "Provenance: On-device OCR text (${att.extractionMethod.label})"
        att.detectedType.isImage -> "Provenance: EXIF-safe image preview"
        else -> "Provenance: Exact local extraction (${att.extractionMethod.label})"
    }
    return AttachmentPreviewPayload(
        title = att.displayName,
        subtitle = subtitle,
        provenance = provenance,
        imagePath = att.workingCopyPath ?: att.previewPath,
        extractedText = att.extractedText,
        warnings = (att.warnings + att.ocrWarnings).distinct(),
    )
}

private fun entityToPreviewPayload(entity: AttachmentEntity): AttachmentPreviewPayload {
    val fileType = SupportedFileType.fromId(entity.fileTypeId)
    val subtitle = buildString {
        append(formatFileSize(entity.sizeBytes))
        append(" · ")
        append(fileType?.displayName ?: entity.mimeType)
        if (entity.totalPages > 0) {
            append(" · ${entity.pagesProcessed}/${entity.totalPages} pages")
        }
    }
    val provenance = when {
        entity.ocrUsed -> "Provenance: On-device OCR text"
        fileType?.isImage == true -> "Provenance: Visual image thumbnail"
        else -> "Provenance: Exact local extraction"
    }
    val warnings = runCatching {
        val arr = JSONArray(entity.warningsJson ?: "[]")
        List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())
    return AttachmentPreviewPayload(
        title = entity.displayName,
        subtitle = subtitle,
        provenance = provenance,
        imagePath = entity.thumbnailPath,
        extractedText = entity.retainedContent,
        warnings = warnings,
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("viva message", text))
    Toast.makeText(context, context.getString(R.string.copied_to_clipboard), Toast.LENGTH_SHORT).show()
}
