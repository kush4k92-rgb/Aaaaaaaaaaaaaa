package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.voice.TtsProviderConfig
import com.example.domain.voice.VoiceAudioFormat
import com.example.domain.voice.VoiceAudioUtils
import com.example.domain.voice.VoiceBehaviorSettings
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoiceProviderType
import com.example.domain.voice.VoiceTestStatus
import com.example.domain.voice.VoiceUiEffect
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.VivaViewModel
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsScreen(
    viewModel: VivaViewModel,
    onBack: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val hasSttKey by viewModel.hasDedicatedSttKey.collectAsStateWithLifecycle()
    val hasTtsKey by viewModel.hasDedicatedTtsKey.collectAsStateWithLifecycle()
    val sttTest by viewModel.sttTestStatus.collectAsStateWithLifecycle()
    val ttsTest by viewModel.ttsTestStatus.collectAsStateWithLifecycle()
    val loadedVoices by viewModel.loadedTtsVoices.collectAsStateWithLifecycle()
    val isLoadingVoices by viewModel.isLoadingVoices.collectAsStateWithLifecycle()
    val voicesMessage by viewModel.voicesLoadMessage.collectAsStateWithLifecycle()

    val stt = prefs.voice.stt
    val tts = prefs.voice.tts
    val behavior = prefs.voice.behavior

    // Local transient text states for editing non-secret fields without thrashing DataStore per keystroke
    var sttBaseUrl by remember(stt.providerType) { mutableStateOf(stt.baseUrl) }
    var sttModelId by remember(stt.providerType) { mutableStateOf(stt.modelId) }
    var sttApiKeyDraft by remember { mutableStateOf("") }
    var showSttKey by remember { mutableStateOf(false) }

    var ttsBaseUrl by remember(tts.providerType) { mutableStateOf(tts.baseUrl) }
    var ttsModelId by remember(tts.providerType) { mutableStateOf(tts.modelId) }
    var ttsVoiceId by remember(tts.providerType) { mutableStateOf(tts.voiceId) }
    var ttsApiKeyDraft by remember { mutableStateOf("") }
    var showTtsKey by remember { mutableStateOf(false) }

    LaunchedEffect(stt.baseUrl) { if (stt.baseUrl != sttBaseUrl) sttBaseUrl = stt.baseUrl }
    LaunchedEffect(stt.modelId) { if (stt.modelId != sttModelId) sttModelId = stt.modelId }
    LaunchedEffect(tts.baseUrl) { if (tts.baseUrl != ttsBaseUrl) ttsBaseUrl = tts.baseUrl }
    LaunchedEffect(tts.modelId) { if (tts.modelId != ttsModelId) ttsModelId = tts.modelId }
    LaunchedEffect(tts.voiceId) { if (tts.voiceId != ttsVoiceId) ttsVoiceId = tts.voiceId }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onVoicePermissionResult(granted)
    }

    LaunchedEffect(viewModel) {
        viewModel.voiceEffects.collect { effect ->
            if (effect is VoiceUiEffect.RequestMicrophonePermission) {
                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SettingsTopBar(
                title = stringResource(R.string.settings_voice_title),
                onBack = onBack,
                modifier = Modifier.widthIn(max = 680.dp),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "API-Based Voice Pipeline",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Recorded mic audio is sent to your STT API, replies come from your Phase 3 Chat provider, and spoken output is decoded from audio returned by your TTS API. Dedicated keys are encrypted with Android Keystore.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.textSecondary,
                            )
                        }
                    }
                }

                // =========================================================
                // 1. SPEECH RECOGNITION (STT)
                // =========================================================
                item {
                    SectionHeading("1. SPEECH RECOGNITION (STT)")
                }

                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "STT Provider",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VoiceProviderType.entries.forEach { provider ->
                                    val selected = stt.providerType == provider
                                    FilterChip(
                                        selected = selected,
                                        onClick = { viewModel.selectSttProviderType(provider) },
                                        label = { Text(provider.displayName) },
                                        leadingIcon = if (selected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Outlined.CheckCircle,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                                        ),
                                        modifier = Modifier.testTag("stt_provider_${provider.id}"),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            CapabilityBanner(
                                text = stt.providerType.capabilitySummary,
                                isWarning = !stt.providerType.supportsAudioCapabilityByDefault,
                            )

                            Spacer(modifier = Modifier.height(12.dp))
                            InlineToggleRow(
                                title = "Use Chat Provider Credentials",
                                subtitle = "Reuse active Chat provider API key; STT model & language stay separate",
                                checked = stt.useChatProviderCredentials,
                                onCheckedChange = { useChat ->
                                    viewModel.updateSttConfig { it.copy(useChatProviderCredentials = useChat) }
                                },
                                testTag = "stt_use_chat_creds_switch",
                            )

                            if (!stt.useChatProviderCredentials) {
                                Spacer(modifier = Modifier.height(10.dp))
                                DedicatedApiKeySection(
                                    label = "STT API Key (Keystore)",
                                    hasSavedKey = hasSttKey,
                                    draft = sttApiKeyDraft,
                                    onDraftChange = { sttApiKeyDraft = it },
                                    showKey = showSttKey,
                                    onToggleShow = { showSttKey = !showSttKey },
                                    onSave = {
                                        viewModel.saveDedicatedSttApiKey(sttApiKeyDraft)
                                        sttApiKeyDraft = ""
                                    },
                                    onClear = {
                                        viewModel.clearDedicatedSttApiKey()
                                        sttApiKeyDraft = ""
                                    },
                                    inputTestTag = "stt_api_key_input",
                                    saveTestTag = "stt_api_key_save_button",
                                    clearTestTag = "stt_api_key_clear_button",
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = sttBaseUrl,
                                onValueChange = {
                                    sttBaseUrl = it
                                    viewModel.updateSttConfig { cfg -> cfg.copy(baseUrl = it) }
                                },
                                label = { Text("STT Base URL") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("stt_base_url_input"),
                                colors = textFieldColors(),
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = sttModelId,
                                onValueChange = {
                                    sttModelId = it
                                    viewModel.updateSttConfig { cfg -> cfg.copy(modelId = it) }
                                },
                                label = { Text("STT Model ID") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("stt_model_id_input"),
                                colors = textFieldColors(),
                            )

                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Language",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VoiceLanguageOption.entries.forEach { lang ->
                                    val selected = stt.language == lang
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            viewModel.updateSttConfig { it.copy(language = lang) }
                                        },
                                        label = { Text(lang.displayName) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                                        ),
                                        modifier = Modifier.testTag("stt_lang_${lang.id}"),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { viewModel.toggleSttTestRecording() },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (sttTest.isRecordingSample) semantic.error else MaterialTheme.colorScheme.primary,
                                        contentColor = if (sttTest.isRecordingSample) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    enabled = !sttTest.isRunning || sttTest.isRecordingSample,
                                    modifier = Modifier.testTag("voice_test_stt_button"),
                                ) {
                                    Icon(
                                        imageVector = if (sttTest.isRecordingSample) Icons.Rounded.Stop else Icons.Outlined.Mic,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (sttTest.isRecordingSample) {
                                            "Stop & Transcribe (${sttTest.recordingElapsedSec}s)"
                                        } else {
                                            "Test STT"
                                        },
                                    )
                                }
                                if (sttTest.isRunning && !sttTest.isRecordingSample) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else if (sttTest.isRecordingSample) {
                                    OutlinedButton(
                                        onClick = { viewModel.cancelSttTest() },
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Text("Cancel")
                                    }
                                }
                            }

                            TestStatusPanel(status = sttTest)
                        }
                    }
                }

                // =========================================================
                // 2. ASSISTANT VOICE (TTS)
                // =========================================================
                item {
                    SectionHeading("2. ASSISTANT VOICE (TTS)")
                }

                item {
                    val supportedFormats = remember(tts.providerType) {
                        VoiceAudioFormat.supportedForTts(tts.providerType)
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "TTS Provider",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VoiceProviderType.entries.forEach { provider ->
                                    val selected = tts.providerType == provider
                                    FilterChip(
                                        selected = selected,
                                        onClick = { viewModel.selectTtsProviderType(provider) },
                                        label = { Text(provider.displayName) },
                                        leadingIcon = if (selected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Outlined.CheckCircle,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                                        ),
                                        modifier = Modifier.testTag("tts_provider_${provider.id}"),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            CapabilityBanner(
                                text = tts.providerType.capabilitySummary,
                                isWarning = !tts.providerType.supportsAudioCapabilityByDefault,
                            )

                            Spacer(modifier = Modifier.height(12.dp))
                            InlineToggleRow(
                                title = "Use Chat Provider Credentials",
                                subtitle = "Reuse active Chat provider API key; TTS model & voice stay separate",
                                checked = tts.useChatProviderCredentials,
                                onCheckedChange = { useChat ->
                                    viewModel.updateTtsConfig { it.copy(useChatProviderCredentials = useChat) }
                                },
                                testTag = "tts_use_chat_creds_switch",
                            )

                            if (!tts.useChatProviderCredentials) {
                                Spacer(modifier = Modifier.height(10.dp))
                                DedicatedApiKeySection(
                                    label = "TTS API Key (Keystore)",
                                    hasSavedKey = hasTtsKey,
                                    draft = ttsApiKeyDraft,
                                    onDraftChange = { ttsApiKeyDraft = it },
                                    showKey = showTtsKey,
                                    onToggleShow = { showTtsKey = !showTtsKey },
                                    onSave = {
                                        viewModel.saveDedicatedTtsApiKey(ttsApiKeyDraft)
                                        ttsApiKeyDraft = ""
                                    },
                                    onClear = {
                                        viewModel.clearDedicatedTtsApiKey()
                                        ttsApiKeyDraft = ""
                                    },
                                    inputTestTag = "tts_api_key_input",
                                    saveTestTag = "tts_api_key_save_button",
                                    clearTestTag = "tts_api_key_clear_button",
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = ttsBaseUrl,
                                onValueChange = {
                                    ttsBaseUrl = it
                                    viewModel.updateTtsConfig { cfg -> cfg.copy(baseUrl = it) }
                                },
                                label = { Text("TTS Base URL") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("tts_base_url_input"),
                                colors = textFieldColors(),
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = ttsModelId,
                                onValueChange = {
                                    ttsModelId = it
                                    viewModel.updateTtsConfig { cfg -> cfg.copy(modelId = it) }
                                },
                                label = { Text("TTS Model ID") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("tts_model_id_input"),
                                colors = textFieldColors(),
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = ttsVoiceId,
                                    onValueChange = {
                                        ttsVoiceId = it
                                        viewModel.updateTtsConfig { cfg -> cfg.copy(voiceId = it) }
                                    },
                                    label = {
                                        Text(
                                            when (tts.providerType) {
                                                VoiceProviderType.GEMINI -> "Gemini Voice Name (e.g. Kore, Puck)"
                                                VoiceProviderType.OPENAI_COMPATIBLE -> "Voice Name (e.g. alloy, verse)"
                                                VoiceProviderType.ELEVENLABS -> "ElevenLabs Voice ID"
                                                VoiceProviderType.OPENROUTER -> "Voice ID"
                                            },
                                        )
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("tts_voice_id_input"),
                                    colors = textFieldColors(),
                                )
                                if (tts.providerType.supportsListVoices) {
                                    OutlinedButton(
                                        onClick = { viewModel.loadTtsVoices() },
                                        enabled = !isLoadingVoices,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.testTag("tts_load_voices_button"),
                                    ) {
                                        if (isLoadingVoices) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Outlined.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Load Voices")
                                    }
                                }
                            }

                            voicesMessage?.let { msg ->
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.textSecondary,
                                )
                            }

                            if (loadedVoices.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                loadedVoices.take(15).forEach { voice ->
                                    val selected = tts.voiceId == voice.voiceId
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                ttsVoiceId = voice.voiceId
                                                viewModel.updateTtsConfig { it.copy(voiceId = voice.voiceId) }
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            RadioButton(
                                                selected = selected,
                                                onClick = {
                                                    ttsVoiceId = voice.voiceId
                                                    viewModel.updateTtsConfig { it.copy(voiceId = voice.voiceId) }
                                                },
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = voice.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                )
                                                Text(
                                                    text = listOfNotNull(voice.category, voice.voiceId).joinToString(" · "),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = semantic.textSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Output Format",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                supportedFormats.forEach { format ->
                                    val selected = tts.outputFormat == format
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            viewModel.updateTtsConfig { it.copy(outputFormat = format) }
                                        },
                                        label = { Text(format.displayName) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                                        ),
                                        modifier = Modifier.testTag("tts_format_${format.id}"),
                                    )
                                }
                            }

                            if (tts.providerType.supportsSpeed) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Voice Speed",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.2fx", tts.speed),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Slider(
                                    value = tts.speed,
                                    onValueChange = { value ->
                                        viewModel.updateTtsConfig { it.copy(speed = value) }
                                    },
                                    valueRange = TtsProviderConfig.MIN_SPEED..TtsProviderConfig.MAX_SPEED,
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                    ),
                                    modifier = Modifier.testTag("tts_speed_slider"),
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = {
                                        if (ttsTest.isRunning) {
                                            viewModel.stopTtsTest()
                                        } else {
                                            viewModel.runTtsTest()
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("voice_test_tts_button"),
                                ) {
                                    Icon(
                                        imageVector = if (ttsTest.isRunning) Icons.Rounded.Stop else Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (ttsTest.isRunning) "Stop Preview" else "Preview API Voice")
                                }
                                if (ttsTest.isRunning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }

                            TestStatusPanel(status = ttsTest)
                        }
                    }
                }

                // =========================================================
                // 3. VOICE BEHAVIOR
                // =========================================================
                item {
                    SectionHeading("3. VOICE BEHAVIOR")
                }

                item {
                    VoiceToggleCard(
                        title = "Auto-send transcript",
                        subtitle = "Send STT transcript immediately to your Chat provider; turn off to edit before sending",
                        checked = behavior.autoSendTranscript,
                        onCheckedChange = viewModel::setVoiceAutoSend,
                        testTag = "voice_auto_send_switch",
                    )
                }

                item {
                    VoiceToggleCard(
                        title = "Auto-play assistant audio",
                        subtitle = "Generate and play API TTS audio automatically after each voice reply",
                        checked = behavior.autoPlayAssistantAudio,
                        onCheckedChange = viewModel::setVoiceAutoPlay,
                        testTag = "voice_auto_play_switch",
                    )
                }

                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Max recording duration",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = VoiceAudioUtils.formatDuration(behavior.maxRecordingDurationSeconds),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = behavior.maxRecordingDurationSeconds.toFloat(),
                                onValueChange = { viewModel.setVoiceMaxRecordingSeconds(it.toInt()) },
                                valueRange = VoiceBehaviorSettings.MIN_MAX_RECORDING_SECONDS.toFloat()..
                                    VoiceBehaviorSettings.MAX_MAX_RECORDING_SECONDS.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                ),
                                modifier = Modifier.testTag("voice_max_duration_slider"),
                            )
                        }
                    }
                }

                item {
                    VoiceToggleCard(
                        title = "Spoken progress updates",
                        subtitle = "Optional short cue via TTS API while waiting for AI (adds latency and API usage)",
                        checked = behavior.spokenProgressUpdates,
                        onCheckedChange = viewModel::setVoiceSpokenProgressUpdates,
                        testTag = "voice_spoken_progress_switch",
                    )
                }

                item {
                    VoiceToggleCard(
                        title = "Stop audio when leaving screen",
                        subtitle = "Stop active recording or API audio playback immediately when exiting Voice mode",
                        checked = behavior.stopAudioOnLeaveScreen,
                        onCheckedChange = viewModel::setVoiceStopAudioOnLeaveScreen,
                        testTag = "voice_stop_on_leave_switch",
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "API usage note: STT and TTS requests consume your configured provider’s API quota. Real microphone recording, decoded audio playback, Bluetooth routing, and call interruption must be verified on a physical Android device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = VivaThemeDefaults.semantic.textTertiary,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
private fun CapabilityBanner(
    text: String,
    isWarning: Boolean,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isWarning) {
            semantic.warningContainer.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (isWarning) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = semantic.warning,
                    modifier = Modifier
                        .size(16.dp)
                        .padding(top = 2.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isWarning) semantic.warning else semantic.textSecondary,
            )
        }
    }
}

@Composable
private fun InlineToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.textSecondary,
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

@Composable
private fun DedicatedApiKeySection(
    label: String,
    hasSavedKey: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    showKey: Boolean,
    onToggleShow: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
    inputTestTag: String,
    saveTestTag: String,
    clearTestTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            label = {
                Text(if (hasSavedKey) "$label · Saved" else label)
            },
            placeholder = {
                Text(if (hasSavedKey) "Enter new key to replace saved key" else "Paste API key…")
            },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = onToggleShow) {
                    Icon(
                        imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showKey) "Hide API key" else "Show API key",
                    )
                }
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(inputTestTag),
            colors = textFieldColors(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onSave,
                enabled = draft.trim().isNotEmpty(),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag(saveTestTag),
            ) {
                Text("Save Key")
            }
            if (hasSavedKey) {
                OutlinedButton(
                    onClick = onClear,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag(clearTestTag),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = semantic.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Clear Key", color = semantic.error)
                }
            }
        }
    }
}

@Composable
private fun TestStatusPanel(status: VoiceTestStatus) {
    if (status.headline == null && status.transcriptPreview == null && status.detail == null) return
    val semantic = VivaThemeDefaults.semantic
    val bgColor = when (status.succeeded) {
        true -> semantic.successContainer.copy(alpha = 0.55f)
        false -> semantic.errorContainer.copy(alpha = 0.55f)
        null -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val titleColor = when (status.succeeded) {
        true -> semantic.success
        false -> semantic.error
        null -> MaterialTheme.colorScheme.onBackground
    }

    Spacer(modifier = Modifier.height(10.dp))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            status.headline?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelLarge,
                    color = titleColor,
                )
            }
            status.apiVoiceLabel?.let { badge ->
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            status.detail?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
            }
            status.transcriptPreview?.let { transcript ->
                Text(
                    text = "“$transcript”",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

@Composable
private fun VoiceToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable { onCheckedChange(!checked) }
            .testTag(testTag),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }
    }
}

@Composable
private fun textFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = VivaThemeDefaults.semantic.borderSubtle,
)
