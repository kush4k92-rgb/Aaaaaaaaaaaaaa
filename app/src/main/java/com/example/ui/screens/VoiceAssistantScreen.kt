package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HeadsetMic
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import com.example.domain.voice.VoiceAudioUtils
import com.example.domain.voice.VoicePipelineState
import com.example.domain.voice.VoiceStage
import com.example.domain.voice.VoiceUiEffect
import com.example.ui.components.AssistantOrbCanvas
import com.example.ui.components.SafeMarkdownText
import com.example.ui.components.VoiceWaveformStrip
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel

@OptIn(ExperimentalLayoutApi::class)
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
    val orbState by viewModel.orbState.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val activeGeneration by viewModel.activeGeneration.collectAsStateWithLifecycle()
    val draftAttachments by viewModel.draftAttachments.collectAsStateWithLifecycle()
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
        if (autoStartListening &&
            (voiceState.state == VoicePipelineState.IDLE || voiceState.state == VoicePipelineState.STOPPED)
        ) {
            viewModel.onVoiceMicTapped()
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

    val accentColor = when (voiceState.state) {
        VoicePipelineState.IDLE,
        VoicePipelineState.RECORDING,
        -> MaterialTheme.colorScheme.primary
        VoicePipelineState.PLAYING_API_AUDIO -> semantic.success
        VoicePipelineState.REQUESTING_MIC_PERMISSION,
        VoicePipelineState.UPLOADING_AUDIO,
        VoicePipelineState.TRANSCRIBING,
        VoicePipelineState.TRANSCRIPT_READY,
        VoicePipelineState.AI_PROCESSING,
        VoicePipelineState.SYNTHESIZING_SPEECH,
        VoicePipelineState.BUFFERING_AUDIO,
        -> semantic.warning
        VoicePipelineState.PAUSED,
        VoicePipelineState.STOPPED,
        -> semantic.neutral
        VoicePipelineState.FAILED -> semantic.error
    }

    val rmsVisualDb = (voiceState.rmsAmplitude * 12f).coerceIn(0f, 12f)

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
                // Top Bar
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
                                        text = "API Voice · ${prefs.voice.stt.language.shortBadge}",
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

                // Active Three-Role Strip (STT · Chat · TTS)
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RoleStatusPill(
                        role = "STT",
                        value = prefs.voice.stt.providerType.displayName,
                        isWarning = !prefs.voice.stt.providerType.supportsAudioCapabilityByDefault,
                        onClick = onOpenVoiceSettings,
                    )
                    RoleStatusPill(
                        role = "Chat",
                        value = activeProvider?.displayName ?: "Not set",
                        isWarning = activeProvider == null,
                        onClick = onOpenProviders,
                    )
                    RoleStatusPill(
                        role = "TTS",
                        value = prefs.voice.tts.providerType.displayName,
                        isWarning = !prefs.voice.tts.providerType.supportsAudioCapabilityByDefault,
                        onClick = onOpenVoiceSettings,
                    )
                }

                if (draftAttachments.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        onClick = {
                            viewModel.onVoiceScreenLeft()
                            onSwitchToTextChat()
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, semantic.borderSubtle),
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("voice_draft_files_notice"),
                    ) {
                        Text(
                            text = "${draftAttachments.size} attached file(s) waiting in Chat · Tap to review",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                // Main Scrollable Content
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(modifier = Modifier.height(6.dp))

                    AssistantOrbCanvas(
                        state = orbState,
                        accentColor = accentColor,
                        rmsDb = rmsVisualDb,
                        reducedMotion = prefs.reducedMotion,
                        size = 156.dp,
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    val headline = voiceState.statusHeadline.ifBlank {
                        when (voiceState.state) {
                            VoicePipelineState.IDLE, VoicePipelineState.STOPPED -> stringResource(R.string.voice_idle_headline)
                            VoicePipelineState.REQUESTING_MIC_PERMISSION -> "Requesting microphone…"
                            VoicePipelineState.RECORDING -> "Recording…"
                            VoicePipelineState.UPLOADING_AUDIO -> "Uploading audio…"
                            VoicePipelineState.TRANSCRIBING -> "Transcribing speech…"
                            VoicePipelineState.TRANSCRIPT_READY -> "Transcript ready"
                            VoicePipelineState.AI_PROCESSING -> stringResource(R.string.voice_waiting_ai)
                            VoicePipelineState.SYNTHESIZING_SPEECH -> "Generating speech…"
                            VoicePipelineState.BUFFERING_AUDIO -> "Buffering audio…"
                            VoicePipelineState.PLAYING_API_AUDIO -> stringResource(R.string.voice_speaking)
                            VoicePipelineState.PAUSED -> "Paused"
                            VoicePipelineState.FAILED -> "Voice pipeline error"
                        }
                    }

                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleLarge,
                        color = if (voiceState.state == VoicePipelineState.RECORDING ||
                            voiceState.state == VoicePipelineState.PLAYING_API_AUDIO
                        ) {
                            accentColor
                        } else {
                            MaterialTheme.colorScheme.onBackground
                        },
                        textAlign = TextAlign.Center,
                    )

                    // Recording Timer
                    if (voiceState.state == VoicePipelineState.RECORDING) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${VoiceAudioUtils.formatDuration(voiceState.recordingElapsedSec)} / ${VoiceAudioUtils.formatDuration(voiceState.maxRecordingSec)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("voice_recording_timer"),
                        )
                    }

                    voiceState.statusDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }

                    if (voiceState.state == VoicePipelineState.IDLE || voiceState.state == VoicePipelineState.STOPPED) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { viewModel.onVoiceMicTapped() },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.testTag("voice_start_call_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Start Voice Call")
                        }
                    }

                    // Active Audio Badge ("API Voice · <provider> · <model> · <voice>")
                    voiceState.activeApiVoiceBadge?.let { badge ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = semantic.successContainer.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, semantic.success.copy(alpha = 0.35f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.GraphicEq,
                                    contentDescription = null,
                                    tint = semantic.success,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.success,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("voice_active_api_badge"),
                                )
                            }
                        }
                    }

                    // Live Waveform / Progress Indicator
                    when (voiceState.state) {
                        VoicePipelineState.RECORDING,
                        VoicePipelineState.PLAYING_API_AUDIO,
                        -> {
                            Spacer(modifier = Modifier.height(14.dp))
                            VoiceWaveformStrip(
                                color = accentColor,
                                rmsDb = if (voiceState.state == VoicePipelineState.PLAYING_API_AUDIO) 6f else rmsVisualDb,
                                reducedMotion = prefs.reducedMotion,
                            )
                        }
                        VoicePipelineState.REQUESTING_MIC_PERMISSION,
                        VoicePipelineState.UPLOADING_AUDIO,
                        VoicePipelineState.TRANSCRIBING,
                        VoicePipelineState.AI_PROCESSING,
                        VoicePipelineState.SYNTHESIZING_SPEECH,
                        VoicePipelineState.BUFFERING_AUDIO,
                        -> {
                            Spacer(modifier = Modifier.height(14.dp))
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = accentColor,
                            )
                        }
                        else -> Unit
                    }

                    // Honest Error Card (exact failing stage + actionable buttons)
                    voiceState.error?.let { err ->
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = semantic.errorContainer.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, semantic.error.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = semantic.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "${err.stage.label} · ${err.title}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = semantic.error,
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = err.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (err.stage == VoiceStage.PERMISSION) {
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
                                    if (voiceState.hasPreservedRecordingForRetry) {
                                        Button(
                                            onClick = { viewModel.retryVoiceTranscription() },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("voice_retry_transcription_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Retry Transcription")
                                        }
                                        TextButton(
                                            onClick = { viewModel.discardPreservedRecording() },
                                            modifier = Modifier.testTag("voice_discard_recording_button"),
                                        ) {
                                            Text("Discard Audio")
                                        }
                                    }
                                    if (err.stage == VoiceStage.CHAT && voiceState.transcriptText.isNotBlank() && err.isRetryable) {
                                        FilledTonalButton(
                                            onClick = { viewModel.retryVoiceAiTurn() },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("voice_retry_ai_button"),
                                        ) {
                                            Text(stringResource(R.string.action_retry))
                                        }
                                    }
                                    if ((err.stage == VoiceStage.TTS || err.stage == VoiceStage.DECODE || err.stage == VoiceStage.PLAYBACK) &&
                                        voiceState.lastAssistantText.isNotBlank() && err.isRetryable
                                    ) {
                                        FilledTonalButton(
                                            onClick = { viewModel.retryVoiceSpeechSynthesis() },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("voice_retry_tts_button"),
                                        ) {
                                            Text("Retry Voice")
                                        }
                                    }
                                    if (err.canEditVoiceSettings) {
                                        OutlinedButton(
                                            onClick = onOpenVoiceSettings,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("voice_error_edit_settings_button"),
                                        ) {
                                            Text("Voice Settings")
                                        }
                                    }
                                    if (err.canEditChatProviders) {
                                        OutlinedButton(
                                            onClick = { viewModel.openProvidersFromVoiceError() },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.testTag("voice_configure_provider_button"),
                                        ) {
                                            Text(stringResource(R.string.composer_open_provider))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Transcript review / editable card
                    if (voiceState.transcriptText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        val isEditable = voiceState.state == VoicePipelineState.TRANSCRIPT_READY ||
                            voiceState.state == VoicePipelineState.FAILED ||
                            voiceState.state == VoicePipelineState.STOPPED ||
                            voiceState.state == VoicePipelineState.IDLE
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
                                ) {
                                    Text(
                                        text = if (isEditable) "API Transcript (editable)" else stringResource(R.string.voice_you_said_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    voiceState.detectedLanguage?.let { lang ->
                                        Text(
                                            text = lang,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantic.textTertiary,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                if (isEditable && voiceState.state == VoicePipelineState.TRANSCRIPT_READY) {
                                    OutlinedTextField(
                                        value = voiceState.transcriptText,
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
                                            onClick = { viewModel.sendVoiceTranscript() },
                                            enabled = voiceState.transcriptText.trim().isNotEmpty(),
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
                                } else {
                                    Text(
                                        text = voiceState.transcriptText,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.testTag("voice_live_transcript_text"),
                                    )
                                }
                            }
                        }
                    }

                    // Live / Completed AI Assistant Text Preview
                    val assistantPreview = activeGeneration?.partialText?.takeIf { it.isNotBlank() }
                        ?: voiceState.lastAssistantText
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
                                            tint = if (voiceState.state == VoicePipelineState.PLAYING_API_AUDIO) {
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
                                    if (voiceState.totalPlaybackSegments > 1 && voiceState.activePlaybackSegment > 0) {
                                        Text(
                                            text = "${voiceState.activePlaybackSegment}/${voiceState.totalPlaybackSegments}",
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
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (voiceState.hasCodeBlockToRead &&
                                        voiceState.state != VoicePipelineState.PLAYING_API_AUDIO &&
                                        voiceState.state != VoicePipelineState.SYNTHESIZING_SPEECH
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
                }

                // Bottom Control Dock
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, semantic.borderSubtle),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Left action: Cancel recording / Pause-Resume playback / Type instead
                        when {
                            voiceState.state == VoicePipelineState.RECORDING -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.Close,
                                    label = stringResource(R.string.dialog_cancel),
                                    contentDescription = "Cancel recording",
                                    sizeDp = 52,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    iconTint = MaterialTheme.colorScheme.onBackground,
                                    testTag = "voice_cancel_button",
                                    onClick = { viewModel.cancelVoiceRecording() },
                                )
                            }
                            voiceState.state == VoicePipelineState.PLAYING_API_AUDIO -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.Pause,
                                    label = "Pause",
                                    contentDescription = "Pause audio playback",
                                    sizeDp = 52,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    iconTint = MaterialTheme.colorScheme.onBackground,
                                    testTag = "voice_pause_button",
                                    onClick = { viewModel.toggleVoicePauseResume() },
                                )
                            }
                            voiceState.state == VoicePipelineState.PAUSED &&
                                voiceState.pausedFromState == VoicePipelineState.PLAYING_API_AUDIO -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.PlayArrow,
                                    label = "Resume",
                                    contentDescription = "Resume audio playback",
                                    sizeDp = 52,
                                    containerColor = semantic.successContainer,
                                    iconTint = semantic.success,
                                    testTag = "voice_resume_button",
                                    onClick = { viewModel.toggleVoicePauseResume() },
                                )
                            }
                            else -> {
                                DockCircleButton(
                                    icon = Icons.Outlined.Keyboard,
                                    label = stringResource(R.string.voice_type_instead),
                                    contentDescription = stringResource(R.string.cd_type_instead),
                                    sizeDp = 52,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    iconTint = MaterialTheme.colorScheme.onBackground,
                                    testTag = "voice_type_instead_button",
                                    onClick = { viewModel.switchVoiceToTypedChat() },
                                )
                            }
                        }

                        // Center primary action
                        when (voiceState.state) {
                            VoicePipelineState.RECORDING -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.Stop,
                                    label = "Stop & Send",
                                    contentDescription = "Stop recording and transcribe",
                                    sizeDp = 72,
                                    containerColor = semantic.errorContainer,
                                    iconTint = semantic.error,
                                    iconSizeDp = 30,
                                    testTag = "voice_primary_mic_button",
                                    onClick = {
                                        if (prefs.hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                        viewModel.onVoiceMicTapped()
                                    },
                                )
                            }
                            VoicePipelineState.UPLOADING_AUDIO,
                            VoicePipelineState.TRANSCRIBING,
                            VoicePipelineState.AI_PROCESSING,
                            VoicePipelineState.SYNTHESIZING_SPEECH,
                            VoicePipelineState.BUFFERING_AUDIO,
                            -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.Stop,
                                    label = "Stop All",
                                    contentDescription = "Stop active voice request",
                                    sizeDp = 72,
                                    containerColor = semantic.warningContainer,
                                    iconTint = semantic.warning,
                                    iconSizeDp = 30,
                                    testTag = "voice_stop_all_button",
                                    onClick = { viewModel.stopAllVoice() },
                                )
                            }
                            VoicePipelineState.PLAYING_API_AUDIO -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.Stop,
                                    label = "Stop",
                                    contentDescription = "Stop audio playback",
                                    sizeDp = 72,
                                    containerColor = semantic.errorContainer,
                                    iconTint = semantic.error,
                                    iconSizeDp = 30,
                                    testTag = "voice_stop_speaking_button",
                                    onClick = { viewModel.stopAllVoice() },
                                )
                            }
                            else -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.Mic,
                                    label = "Speak",
                                    contentDescription = "Start recording audio",
                                    sizeDp = 72,
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    iconTint = MaterialTheme.colorScheme.onPrimary,
                                    iconSizeDp = 30,
                                    enabled = voiceState.state != VoicePipelineState.REQUESTING_MIC_PERMISSION,
                                    testTag = "voice_primary_mic_button",
                                    onClick = {
                                        if (prefs.hapticsEnabled) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        viewModel.onVoiceMicTapped()
                                    },
                                )
                            }
                        }

                        // Right action: Type / Barge-in / Settings
                        when (voiceState.state) {
                            VoicePipelineState.PLAYING_API_AUDIO -> {
                                DockCircleButton(
                                    icon = Icons.Rounded.Mic,
                                    label = stringResource(R.string.voice_barge_in),
                                    contentDescription = stringResource(R.string.cd_barge_in_mic),
                                    sizeDp = 52,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    iconTint = MaterialTheme.colorScheme.primary,
                                    testTag = "voice_barge_in_button",
                                    onClick = { viewModel.onVoiceMicTapped() },
                                )
                            }
                            else -> {
                                DockCircleButton(
                                    icon = Icons.Outlined.Tune,
                                    label = "Settings",
                                    contentDescription = stringResource(R.string.cd_voice_settings),
                                    sizeDp = 52,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    iconTint = MaterialTheme.colorScheme.onBackground,
                                    testTag = "voice_dock_settings_button",
                                    onClick = onOpenVoiceSettings,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // First-use STT privacy disclosure dialog
    if (voiceState.showSttPrivacyDialog) {
        AlertDialog(
            onDismissRequest = viewModel::declineSttPrivacyAndDiscard,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Send audio to STT API?") },
            text = {
                Text(
                    text = "Your microphone recording will be sent to the selected STT provider (${prefs.voice.stt.providerType.displayName} · ${prefs.voice.stt.modelId}). Temporary recordings are deleted after transcription.",
                    color = semantic.textSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmSttPrivacyAndUpload,
                    modifier = Modifier.testTag("stt_privacy_accept_button"),
                ) {
                    Text("Upload & Transcribe")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::declineSttPrivacyAndDiscard,
                    modifier = Modifier.testTag("stt_privacy_decline_button"),
                ) {
                    Text("Discard Audio")
                }
            },
        )
    }

    // First-use TTS privacy disclosure dialog
    if (voiceState.showTtsPrivacyDialog) {
        AlertDialog(
            onDismissRequest = viewModel::declineTtsPrivacy,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Send reply text to TTS API?") },
            text = {
                Text(
                    text = "Assistant response text will be sent to the selected TTS provider (${prefs.voice.tts.providerType.displayName} · ${prefs.voice.tts.modelId}) to generate spoken API audio.",
                    color = semantic.textSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmTtsPrivacyAndSpeak,
                    modifier = Modifier.testTag("tts_privacy_accept_button"),
                ) {
                    Text("Generate Audio")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::declineTtsPrivacy,
                    modifier = Modifier.testTag("tts_privacy_decline_button"),
                ) {
                    Text("Skip Audio")
                }
            },
        )
    }
}

@Composable
private fun RoleStatusPill(
    role: String,
    value: String,
    isWarning: Boolean,
    onClick: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isWarning) {
            semantic.warningContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isWarning) semantic.warning.copy(alpha = 0.4f) else semantic.borderSubtle,
        ),
        modifier = Modifier.minimumInteractiveComponentSize(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$role:",
                style = MaterialTheme.typography.labelSmall,
                color = if (isWarning) semantic.warning else MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DockCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    sizeDp: Int,
    containerColor: androidx.compose.ui.graphics.Color,
    iconTint: androidx.compose.ui.graphics.Color,
    testTag: String,
    iconSizeDp: Int = 22,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled, onClick = onClick)
                .testTag(testTag),
            shape = CircleShape,
            color = if (enabled) containerColor else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (enabled) iconTint else semantic.textTertiary,
                    modifier = Modifier.size(iconSizeDp.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = semantic.textSecondary,
        )
    }
}
