package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HeadsetMic
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.OrbVisualState
import com.example.domain.voice.TtsSupportStatus
import com.example.domain.voice.VoiceSessionState
import com.example.domain.voice.VoiceUiEffect
import com.example.ui.components.AssistantOrbCanvas
import com.example.ui.components.SafeMarkdownText
import com.example.ui.components.VoiceWaveformStrip
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel

@Composable
fun VoiceAssistantScreen(
    viewModel: VivaViewModel,
    providerViewModel: ProviderViewModel,
    autoStartListening: Boolean,
    onBack: () -> Unit,
    onSwitchToTextChat: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenProviders: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val semantic = VivaThemeDefaults.semantic

    val voiceState by viewModel.voiceUiState.collectAsStateWithLifecycle()
    val ttsStatus by viewModel.ttsStatus.collectAsStateWithLifecycle()
    val orbState by viewModel.orbState.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val activeGeneration by viewModel.activeGeneration.collectAsStateWithLifecycle()
    val activeProvider by providerViewModel.activeProvider.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onVoicePermissionResult(granted)
    }

    DisposableEffect(Unit) {
        viewModel.onVoiceScreenEntered()
        onDispose {
            viewModel.onVoiceScreenLeft()
        }
    }

    LaunchedEffect(autoStartListening) {
        if (autoStartListening && voiceState.sessionState == VoiceSessionState.IDLE) {
            viewModel.onVoiceMicOrBargeInTapped()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.voiceEffects.collect { effect ->
            when (effect) {
                VoiceUiEffect.RequestMicrophonePermission -> {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                is VoiceUiEffect.OpenTextChatWithDraft -> {
                    viewModel.applyVoiceDraftAndOpenChat(effect.draft)
                    onSwitchToTextChat()
                }
                VoiceUiEffect.NavigateToProviders -> {
                    onOpenProviders()
                }
            }
        }
    }

    BackHandler {
        viewModel.onVoiceScreenLeft()
        onBack()
    }

    val accentColor = when (voiceState.sessionState) {
        VoiceSessionState.IDLE, VoiceSessionState.LISTENING -> MaterialTheme.colorScheme.primary
        VoiceSessionState.SPEAKING -> semantic.success
        VoiceSessionState.RECOGNIZING,
        VoiceSessionState.REVIEWING_TRANSCRIPT,
        VoiceSessionState.AI_PROCESSING,
        VoiceSessionState.REQUESTING_PERMISSION,
        -> semantic.warning
        VoiceSessionState.PAUSED -> semantic.neutral
        VoiceSessionState.PERMISSION_DENIED,
        VoiceSessionState.UNAVAILABLE,
        VoiceSessionState.ERROR,
        -> semantic.error
    }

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
                // Top bar: Back, Language quick-chip, Route indicator, Voice Settings
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = {
                            viewModel.onVoiceScreenLeft()
                            onBack()
                        },
                        modifier = Modifier.testTag("voice_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_navigate_back),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                onClick = onOpenVoiceSettings,
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, semantic.borderSubtle),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("voice_language_chip"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = prefs.voice.language.shortBadge,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                }
                            }

                            voiceState.activeAudioRouteLabel?.let { routeLabel ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.HeadsetMic,
                                            contentDescription = null,
                                            tint = semantic.textSecondary,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = routeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantic.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        if (activeProvider != null) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${activeProvider!!.displayName} · ${activeProvider!!.modelId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    IconButton(
                        onClick = onOpenVoiceSettings,
                        modifier = Modifier.testTag("voice_settings_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.cd_voice_settings),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }

                // Continuous conversation indicator banner
                AnimatedVisibility(visible = voiceState.continuousSessionActive) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Continuous mode · Turn ${voiceState.continuousTurnCount + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                            TextButton(
                                onClick = { viewModel.stopContinuousVoiceSession() },
                                modifier = Modifier.testTag("voice_stop_continuous_button"),
                            ) {
                                Text(
                                    text = "Stop session",
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                // Main Scrollable Stage: Orb + Status + Transcript / AI Preview
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(modifier = Modifier.height(8.dp))

                    AssistantOrbCanvas(
                        state = orbState,
                        accentColor = accentColor,
                        rmsDb = voiceState.rmsDb,
                        reducedMotion = prefs.reducedMotion,
                        size = 160.dp,
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    val headline = voiceState.statusHeadline.ifBlank {
                        when (voiceState.sessionState) {
                            VoiceSessionState.IDLE -> stringResource(R.string.voice_idle_headline)
                            VoiceSessionState.LISTENING -> stringResource(R.string.voice_listening)
                            VoiceSessionState.RECOGNIZING -> stringResource(R.string.voice_processing)
                            VoiceSessionState.AI_PROCESSING -> stringResource(R.string.voice_waiting_ai)
                            VoiceSessionState.SPEAKING -> stringResource(R.string.voice_speaking)
                            else -> stringResource(R.string.voice_idle_headline)
                        }
                    }

                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleLarge,
                        color = if (voiceState.sessionState == VoiceSessionState.LISTENING ||
                            voiceState.sessionState == VoiceSessionState.SPEAKING
                        ) {
                            accentColor
                        } else {
                            MaterialTheme.colorScheme.onBackground
                        },
                        textAlign = TextAlign.Center,
                    )

                    voiceState.statusDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }

                    if (voiceState.sessionState == VoiceSessionState.LISTENING ||
                        voiceState.sessionState == VoiceSessionState.SPEAKING
                    ) {
                        Spacer(modifier = Modifier.height(14.dp))
                        VoiceWaveformStrip(
                            color = accentColor,
                            rmsDb = if (voiceState.sessionState == VoiceSessionState.SPEAKING) 6f else voiceState.rmsDb,
                            reducedMotion = prefs.reducedMotion,
                        )
                    } else if (voiceState.sessionState == VoiceSessionState.RECOGNIZING ||
                        voiceState.sessionState == VoiceSessionState.AI_PROCESSING
                    ) {
                        Spacer(modifier = Modifier.height(14.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                            color = accentColor,
                        )
                    }

                    // Explicit TTS fallback or missing data banner
                    ttsStatus.fallbackNotice?.takeIf {
                        prefs.voice.speakResponses && it != voiceState.statusDetail
                    }?.let { notice ->
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = semantic.warningContainer.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = notice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.warning,
                                    modifier = Modifier.weight(1f),
                                )
                                if (ttsStatus.supportStatus == TtsSupportStatus.MISSING_VOICE_DATA) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    TextButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(viewModel.buildInstallTtsDataIntent())
                                            }
                                        },
                                        modifier = Modifier.testTag("voice_install_tts_data_button"),
                                    ) {
                                        Text("Install voice")
                                    }
                                }
                            }
                        }
                    }

                    // Transcript review or live partial display
                    val showEditableTranscript = voiceState.sessionState == VoiceSessionState.REVIEWING_TRANSCRIPT ||
                        (
                            (voiceState.sessionState == VoiceSessionState.ERROR ||
                                voiceState.sessionState == VoiceSessionState.PAUSED) &&
                                voiceState.editableTranscript.isNotBlank()
                            )

                    if (showEditableTranscript) {
                        Spacer(modifier = Modifier.height(18.dp))
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, semantic.borderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = stringResource(R.string.voice_recognized_transcript_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = voiceState.editableTranscript,
                                    onValueChange = viewModel::updateVoiceEditableTranscript,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("voice_editable_transcript_input"),
                                    maxLines = 5,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                                        unfocusedBorderColor = semantic.borderSubtle,
                                    ),
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    Button(
                                        onClick = { viewModel.sendVoiceEditedTranscript() },
                                        enabled = voiceState.editableTranscript.trim().isNotEmpty(),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.testTag("voice_send_transcript_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Send,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.voice_send_to_ai))
                                    }
                                }
                            }
                        }
                    } else if (voiceState.partialTranscript.isNotBlank()) {
                        Spacer(modifier = Modifier.height(18.dp))
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = stringResource(R.string.voice_you_said_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = voiceState.partialTranscript,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.testTag("voice_live_transcript_text"),
                                )
                            }
                        }
                    }

                    // Live AI Reply or Completed Reply Card
                    val assistantPreview = activeGeneration?.partialText?.takeIf { it.isNotBlank() }
                        ?: voiceState.lastAssistantPreview
                    if (assistantPreview.isNotBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, semantic.borderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Outlined.VolumeUp,
                                            contentDescription = null,
                                            tint = if (voiceState.sessionState == VoiceSessionState.SPEAKING) {
                                                semantic.success
                                            } else {
                                                semantic.textSecondary
                                            },
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (activeGeneration != null) "viva · Responding" else "viva",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = semantic.textSecondary,
                                        )
                                    }
                                    if (ttsStatus.isSpeaking && ttsStatus.totalUtterances > 1) {
                                        Text(
                                            text = "${ttsStatus.activeUtteranceIndex}/${ttsStatus.totalUtterances}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantic.success,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                SafeMarkdownText(
                                    markdown = assistantPreview,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (voiceState.hasSpokenCodeBlock &&
                                        voiceState.sessionState != VoiceSessionState.SPEAKING
                                    ) {
                                        OutlinedButton(
                                            onClick = { viewModel.readPendingCodeBlockAloud() },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.testTag("voice_read_code_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Code,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(R.string.voice_read_code))
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            viewModel.onVoiceScreenLeft()
                                            onSwitchToTextChat()
                                        },
                                        modifier = Modifier.testTag("voice_view_in_chat_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ChatBubbleOutline,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.voice_view_in_chat))
                                    }
                                }
                            }
                        }
                    }

                    // Contextual quick recovery actions when denied / missing provider / retryable AI failure
                    if (voiceState.sessionState == VoiceSessionState.PERMISSION_DENIED ||
                        voiceState.showConfigureProviderAction ||
                        voiceState.canRetryAi
                    ) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (voiceState.sessionState == VoiceSessionState.PERMISSION_DENIED) {
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.fromParts("package", context.packageName, null)
                                        }
                                        runCatching { context.startActivity(intent) }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("voice_open_app_settings_button"),
                                ) {
                                    Text(stringResource(R.string.voice_open_system_settings))
                                }
                            }
                            if (voiceState.showConfigureProviderAction) {
                                Button(
                                    onClick = { viewModel.openProvidersFromVoiceError() },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("voice_configure_provider_button"),
                                ) {
                                    Text(stringResource(R.string.composer_open_provider))
                                }
                            }
                            if (voiceState.canRetryAi) {
                                FilledTonalButton(
                                    onClick = { viewModel.retryVoiceAiTurn() },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("voice_retry_ai_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_retry))
                                }
                            }
                        }
                    }
                }

                // Bottom Control Dock: transparent active controls + always-reachable typed chat
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Left slot: Cancel (while listening) OR Type Instead
                            when (voiceState.sessionState) {
                                VoiceSessionState.LISTENING -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Surface(
                                            modifier = Modifier
                                                .size(52.dp)
                                                .clip(CircleShape)
                                                .clickable { viewModel.cancelVoiceListening() }
                                                .testTag("voice_cancel_button"),
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = stringResource(R.string.cd_voice_cancel),
                                                    tint = MaterialTheme.colorScheme.onBackground,
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.dialog_cancel),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantic.textSecondary,
                                        )
                                    }
                                }
                                else -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Surface(
                                            modifier = Modifier
                                                .size(52.dp)
                                                .clip(CircleShape)
                                                .clickable { viewModel.switchVoiceToTypedChat() }
                                                .testTag("voice_type_instead_button"),
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Keyboard,
                                                    contentDescription = stringResource(R.string.cd_type_instead),
                                                    tint = MaterialTheme.colorScheme.onBackground,
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.voice_type_instead),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantic.textSecondary,
                                        )
                                    }
                                }
                            }

                            // Center primary action
                            when (voiceState.sessionState) {
                                VoiceSessionState.AI_PROCESSING -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Surface(
                                            modifier = Modifier
                                                .size(72.dp)
                                                .clip(CircleShape)
                                                .clickable { viewModel.stopVoiceAiGeneration() }
                                                .testTag("voice_stop_ai_button"),
                                            shape = CircleShape,
                                            color = semantic.warningContainer,
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Stop,
                                                    contentDescription = stringResource(R.string.cd_stop_generating),
                                                    tint = semantic.warning,
                                                    modifier = Modifier.size(30.dp),
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.voice_stop_ai),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = semantic.warning,
                                        )
                                    }
                                }
                                VoiceSessionState.SPEAKING -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Surface(
                                            modifier = Modifier
                                                .size(72.dp)
                                                .clip(CircleShape)
                                                .clickable { viewModel.stopVoiceSpeaking() }
                                                .testTag("voice_stop_speaking_button"),
                                            shape = CircleShape,
                                            color = semantic.errorContainer,
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Stop,
                                                    contentDescription = stringResource(R.string.cd_stop_speaking),
                                                    tint = semantic.error,
                                                    modifier = Modifier.size(30.dp),
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = stringResource(R.string.voice_stop_speaking),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = semantic.error,
                                        )
                                    }
                                }
                                else -> {
                                    val isListeningNow = voiceState.sessionState == VoiceSessionState.LISTENING
                                    val isEnabled = voiceState.sessionState != VoiceSessionState.UNAVAILABLE &&
                                        voiceState.sessionState != VoiceSessionState.REQUESTING_PERMISSION &&
                                        voiceState.sessionState != VoiceSessionState.RECOGNIZING
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Surface(
                                            modifier = Modifier
                                                .size(72.dp)
                                                .clip(CircleShape)
                                                .clickable(enabled = isEnabled) {
                                                    if (prefs.hapticsEnabled) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                    viewModel.onVoiceMicOrBargeInTapped()
                                                }
                                                .testTag("voice_primary_mic_button"),
                                            shape = CircleShape,
                                            color = if (!isEnabled) {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            } else if (isListeningNow) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.primary
                                            },
                                            tonalElevation = 6.dp,
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (isListeningNow) Icons.AutoMirrored.Rounded.Send else Icons.Rounded.Mic,
                                                    contentDescription = if (isListeningNow) {
                                                        stringResource(R.string.cd_finish_and_send_voice)
                                                    } else {
                                                        stringResource(R.string.cd_voice_mic)
                                                    },
                                                    tint = if (isEnabled) MaterialTheme.colorScheme.onPrimary else semantic.textTertiary,
                                                    modifier = Modifier.size(30.dp),
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = when {
                                                isListeningNow -> stringResource(R.string.voice_tap_to_send)
                                                voiceState.sessionState == VoiceSessionState.PERMISSION_DENIED -> stringResource(R.string.voice_enable_mic)
                                                voiceState.sessionState == VoiceSessionState.ERROR -> stringResource(R.string.action_retry)
                                                else -> stringResource(R.string.voice_tap_to_speak)
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isEnabled) MaterialTheme.colorScheme.primary else semantic.textTertiary,
                                        )
                                    }
                                }
                            }

                            // Right slot: Barge-in Mic while speaking, OR Chat view button
                            if (voiceState.sessionState == VoiceSessionState.SPEAKING) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Surface(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                if (prefs.hapticsEnabled) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                                viewModel.onVoiceMicOrBargeInTapped()
                                            }
                                            .testTag("voice_barge_in_button"),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.Mic,
                                                contentDescription = stringResource(R.string.cd_barge_in_mic),
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = stringResource(R.string.voice_barge_in),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            } else {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Surface(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                viewModel.onVoiceScreenLeft()
                                                onSwitchToTextChat()
                                            }
                                            .testTag("voice_open_chat_button"),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.ChatBubbleOutline,
                                                contentDescription = stringResource(R.string.voice_view_in_chat),
                                                tint = MaterialTheme.colorScheme.onBackground,
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = stringResource(R.string.action_chat),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = semantic.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
