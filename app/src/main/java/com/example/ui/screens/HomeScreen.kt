package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.entity.MessageEntity
import com.example.domain.model.AttachedFileMeta
import com.example.domain.model.AuditLevel
import com.example.domain.model.OrbVisualState
import com.example.ui.components.AssistantOrbSection
import com.example.ui.components.VivaDrawerContent
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    viewModel: VivaViewModel,
    providerViewModel: ProviderViewModel,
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
    val activeProvider by providerViewModel.activeProvider.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val composerOpen by viewModel.composerOpen.collectAsStateWithLifecycle()
    val composerText by viewModel.composerText.collectAsStateWithLifecycle()
    val attachedFile by viewModel.attachedFile.collectAsStateWithLifecycle()
    val orbState by viewModel.orbState.collectAsStateWithLifecycle()
    val voiceStatusMessage by viewModel.voiceStatusMessage.collectAsStateWithLifecycle()
    val voiceRmsDb by viewModel.voiceRmsDb.collectAsStateWithLifecycle()
    val showNoProviderBanner by viewModel.showNoProviderBanner.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()

    val semantic = VivaThemeDefaults.semantic

    // Manage SpeechRecognizer cleanly and release on dispose
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    fun stopAndReleaseSpeech() {
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    DisposableEffect(Unit) {
        onDispose {
            stopAndReleaseSpeech()
            viewModel.resetVoiceToIdle()
        }
    }

    fun startRealVoiceRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            viewModel.setOrbState(
                OrbVisualState.UNAVAILABLE,
                context.getString(R.string.voice_unavailable),
            )
            viewModel.logVoiceEvent(
                AuditLevel.ERROR,
                "STT_UNAVAILABLE",
                "SpeechRecognizer unavailable on this device",
            )
            return
        }

        stopAndReleaseSpeech()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                viewModel.setOrbState(OrbVisualState.LISTENING, context.getString(R.string.voice_listening))
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                viewModel.updateVoiceRms(rmsdB)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                viewModel.setOrbState(OrbVisualState.PROCESSING, context.getString(R.string.voice_processing))
            }

            override fun onError(error: Int) {
                stopAndReleaseSpeech()
                val label = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                    SpeechRecognizer.ERROR_CLIENT -> "Client error"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                    SpeechRecognizer.ERROR_NETWORK -> "Network required for speech recognition"
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech network timeout"
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Try again."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy"
                    SpeechRecognizer.ERROR_SERVER -> "Speech service error"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out"
                    else -> "Speech error ($error)"
                }
                viewModel.setOrbState(OrbVisualState.ERROR, label)
                viewModel.logVoiceEvent(AuditLevel.ERROR, "STT_ERROR_$error", label)
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val top = matches?.firstOrNull().orEmpty()
                stopAndReleaseSpeech()
                if (top.isBlank()) {
                    viewModel.setOrbState(OrbVisualState.ERROR, "No speech detected.")
                } else {
                    viewModel.onVoiceTranscript(top)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    viewModel.setOrbState(OrbVisualState.LISTENING, partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        viewModel.setOrbState(OrbVisualState.LISTENING, context.getString(R.string.voice_listening))
        viewModel.logVoiceEvent(AuditLevel.WORKING, "STT_STARTED", "Started native SpeechRecognizer session")
        recognizer.startListening(intent)
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.logVoiceEvent(AuditLevel.SUCCESS, "MIC_GRANTED", "RECORD_AUDIO permission granted")
            startRealVoiceRecognition()
        } else {
            viewModel.setOrbState(
                OrbVisualState.DENIED,
                context.getString(R.string.voice_permission_needed),
            )
            viewModel.logVoiceEvent(AuditLevel.ERROR, "MIC_DENIED", "RECORD_AUDIO permission denied by user")
        }
    }

    fun triggerVoiceAction() {
        if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (orbState == OrbVisualState.LISTENING || orbState == OrbVisualState.PROCESSING) {
            stopAndReleaseSpeech()
            viewModel.resetVoiceToIdle()
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startRealVoiceRecognition()
        } else {
            viewModel.setOrbState(OrbVisualState.REQUESTING_PERMISSION, "Requesting microphone access…")
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val meta = queryFileMeta(context, uri)
            viewModel.attachFile(meta)
        }
    }

    BackHandler(enabled = drawerState.isOpen || composerOpen || orbState != OrbVisualState.IDLE) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            orbState == OrbVisualState.LISTENING -> {
                stopAndReleaseSpeech()
                viewModel.resetVoiceToIdle()
            }
            composerOpen && activeConversationId == null -> viewModel.returnToIdleHome()
            else -> {
                stopAndReleaseSpeech()
                viewModel.returnToIdleHome()
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(activeMessages.size) {
        if (activeMessages.isNotEmpty()) {
            listState.animateScrollToItem(activeMessages.lastIndex)
        }
    }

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
                    // Top bar
                    HomeTopBar(
                        activeTitle = conversations.firstOrNull { it.id == activeConversationId }?.title,
                        onMenuClick = {
                            if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch { drawerState.open() }
                        },
                        onWordmarkClick = {
                            stopAndReleaseSpeech()
                            viewModel.returnToIdleHome()
                        },
                        onSettingsClick = {
                            stopAndReleaseSpeech()
                            onOpenSettings()
                        },
                    )

                    // Center stage
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        val showChatTimeline = composerOpen && (activeMessages.isNotEmpty() || showNoProviderBanner)
                        AnimatedContent(
                            targetState = showChatTimeline,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "home_center_transition",
                        ) { timelineVisible ->
                            if (!timelineVisible) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    AssistantOrbSection(
                                        state = orbState,
                                        rmsDb = voiceRmsDb,
                                        reducedMotion = prefs.reducedMotion,
                                        statusMessage = voiceStatusMessage,
                                        onStopVoice = {
                                            stopAndReleaseSpeech()
                                            viewModel.resetVoiceToIdle()
                                        },
                                    )
                                }
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(activeMessages, key = { it.id }) { message ->
                                        UserMessageBubble(
                                            message = message,
                                            onCopy = {
                                                copyToClipboard(context, message.content)
                                            },
                                        )
                                    }

                                    if (showNoProviderBanner || activeMessages.isNotEmpty()) {
                                        item(key = "no_provider_notice") {
                                            NoProviderStatusCard(
                                                activeProviderLabel = activeProvider?.let { "${it.displayName} (${it.modelId})" },
                                                onOpenProviderSettings = onOpenProviderSettings,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom area: either 3 core actions OR active message composer
                    AnimatedContent(
                        targetState = composerOpen,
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
                                    filePickerLauncher.launch(arrayOf("*/*"))
                                },
                                onVoiceClick = ::triggerVoiceAction,
                            )
                        } else {
                            ComposerBar(
                                text = composerText,
                                onTextChange = viewModel::updateComposerText,
                                attachedFile = attachedFile,
                                onRemoveAttachment = viewModel::removeAttachment,
                                onAttachClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                                onVoiceClick = ::triggerVoiceAction,
                                isListening = orbState == OrbVisualState.LISTENING,
                                onSendClick = {
                                    if (prefs.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.submitCurrentMessage()
                                },
                                onCollapseToOrb = {
                                    stopAndReleaseSpeech()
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

@Composable
private fun HomeTopBar(
    activeTitle: String?,
    onMenuClick: () -> Unit,
    onWordmarkClick: () -> Unit,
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
            if (activeTitle != null) {
                Text(
                    text = "Local chat · v0.2.0",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textTertiary,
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
            contentDescription = stringResource(R.string.cd_chat_action),
            emphasized = false,
            onClick = onChatClick,
            testTag = "core_action_chat",
        )

        CoreActionOrbButton(
            icon = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
            label = if (isListening) stringResource(R.string.voice_stop) else stringResource(R.string.action_voice),
            contentDescription = if (isListening) stringResource(R.string.cd_stop_voice) else stringResource(R.string.cd_voice_mic),
            emphasized = true,
            onClick = onVoiceClick,
            testTag = "core_action_voice",
        )

        CoreActionOrbButton(
            icon = Icons.Outlined.AttachFile,
            label = stringResource(R.string.action_file),
            contentDescription = stringResource(R.string.cd_attach_file),
            emphasized = false,
            onClick = onFileClick,
            testTag = "core_action_file",
        )
    }
}

@Composable
private fun CoreActionOrbButton(
    icon: ImageVector,
    label: String,
    contentDescription: String,
    emphasized: Boolean,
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
            color = if (emphasized) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            tonalElevation = if (emphasized) 6.dp else 2.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (emphasized) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onBackground
                    },
                    modifier = Modifier.size(if (emphasized) 30.dp else 24.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (emphasized) MaterialTheme.colorScheme.primary else semantic.textSecondary,
        )
    }
}

@Composable
private fun ComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    attachedFile: AttachedFileMeta?,
    onRemoveAttachment: () -> Unit,
    onAttachClick: () -> Unit,
    onVoiceClick: () -> Unit,
    isListening: Boolean,
    onSendClick: () -> Unit,
    onCollapseToOrb: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (attachedFile != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = attachedFile.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${attachedFile.mimeType} · ${attachedFile.formattedSize}",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onRemoveAttachment) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_remove_attachment),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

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
                    modifier = Modifier.testTag("composer_attach_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = stringResource(R.string.cd_attach_file),
                        tint = semantic.textSecondary,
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
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                        focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    ),
                )

                IconButton(
                    onClick = onVoiceClick,
                    modifier = Modifier.testTag("composer_voice_button"),
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Rounded.Stop else Icons.Outlined.Mic,
                        contentDescription = stringResource(R.string.cd_voice_mic),
                        tint = if (isListening) MaterialTheme.colorScheme.primary else semantic.textSecondary,
                    )
                }

                val canSend = text.trim().isNotEmpty() || attachedFile != null
                IconButton(
                    onClick = { if (canSend) onSendClick() else onCollapseToOrb() },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        )
                        .testTag("composer_send_button"),
                ) {
                    Icon(
                        imageVector = if (canSend) Icons.AutoMirrored.Rounded.Send else Icons.Rounded.Close,
                        contentDescription = if (canSend) stringResource(R.string.cd_send_message) else "Back to orb",
                        tint = if (canSend) MaterialTheme.colorScheme.onPrimary else semantic.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UserMessageBubble(
    message: MessageEntity,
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
        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.widthIn(max = 310.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!message.attachmentName.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = if (message.content.isNotBlank()) 6.dp else 0.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = message.attachmentName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (message.content.isNotBlank()) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = "Saved locally · $timeLabel",
                style = MaterialTheme.typography.labelSmall,
                color = semantic.textTertiary,
            )
            if (message.content.isNotBlank()) {
                IconButton(onClick = onCopy) {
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
private fun NoProviderStatusCard(
    activeProviderLabel: String?,
    onOpenProviderSettings: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val hasProvider = activeProviderLabel != null
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = (if (hasProvider) MaterialTheme.colorScheme.primaryContainer else semantic.warningContainer)
            .copy(alpha = 0.72f),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = if (hasProvider) MaterialTheme.colorScheme.primary else semantic.warning,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (hasProvider) {
                        "Provider saved · Chat activates in Phase 3"
                    } else {
                        stringResource(R.string.composer_no_provider_title)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (hasProvider) {
                    "Your message is saved locally. Active provider: $activeProviderLabel. Live streaming chat is scheduled for Phase 3."
                } else {
                    stringResource(R.string.composer_no_provider_body)
                },
                style = MaterialTheme.typography.bodySmall,
                color = semantic.textSecondary,
            )
            Spacer(modifier = Modifier.height(10.dp))
            FilledTonalButton(
                onClick = onOpenProviderSettings,
                modifier = Modifier.testTag("open_provider_from_banner"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
            ) {
                Text(
                    text = stringResource(R.string.composer_open_provider),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private fun queryFileMeta(context: Context, uri: Uri): AttachedFileMeta {
    var displayName = uri.lastPathSegment ?: "document"
    var sizeBytes = -1L
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    displayName = cursor.getString(nameIndex)
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    sizeBytes = cursor.getLong(sizeIndex)
                }
            }
        }
    }
    val mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream"
    return AttachedFileMeta(
        uriString = uri.toString(),
        displayName = displayName,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("viva message", text))
    Toast.makeText(context, context.getString(R.string.copied_to_clipboard), Toast.LENGTH_SHORT).show()
}
