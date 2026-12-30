package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.voice.TtsSupportStatus
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoiceSettings
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.VivaViewModel
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsScreen(
    viewModel: VivaViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val semantic = VivaThemeDefaults.semantic
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val ttsStatus by viewModel.ttsStatus.collectAsStateWithLifecycle()
    val voicePrefs = prefs.voice
    val sttAvailable = remember { viewModel.isSpeechRecognitionAvailable() }
    val matchingVoices = remember(ttsStatus.availableVoices, voicePrefs.language) {
        val targetLang = voicePrefs.language.toLocale().language
        val filtered = ttsStatus.availableVoices.filter {
            it.localeTag.startsWith(targetLang, ignoreCase = true)
        }
        (filtered.ifEmpty { ttsStatus.availableVoices }).take(12)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshTtsSupport()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    VoiceDiagnosticsCard(
                        title = "Speech Recognition (STT)",
                        statusText = if (sttAvailable) "Available" else "Unavailable",
                        isPositive = sttAvailable,
                        detail = if (sttAvailable) {
                            "Android SpeechRecognizer service is ready. Push-to-talk is default; continuous mode is bounded to active foreground voice screen."
                        } else {
                            "No SpeechRecognizer service is present on this device or emulator. Typed text chat remains fully functional."
                        },
                    )
                }

                item {
                    val ttsLabel = when (ttsStatus.supportStatus) {
                        TtsSupportStatus.READY -> "Ready"
                        TtsSupportStatus.CHECKING -> "Initializing…"
                        TtsSupportStatus.MISSING_VOICE_DATA -> "Voice data missing"
                        TtsSupportStatus.LANGUAGE_UNSUPPORTED -> "Language unsupported"
                        TtsSupportStatus.UNAVAILABLE -> "Unavailable"
                    }
                    VoiceDiagnosticsCard(
                        title = "Text-to-Speech (TTS)",
                        statusText = ttsLabel,
                        isPositive = ttsStatus.supportStatus == TtsSupportStatus.READY,
                        detail = ttsStatus.fallbackNotice
                            ?: "Native Android TextToSpeech ready (${voicePrefs.language.displayName}).",
                        actionButton = if (ttsStatus.supportStatus == TtsSupportStatus.MISSING_VOICE_DATA) {
                            {
                                Button(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(viewModel.buildInstallTtsDataIntent())
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("settings_install_tts_data_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Install voice data")
                                }
                            }
                        } else {
                            null
                        },
                    )
                }

                item {
                    VoiceToggleCard(
                        title = stringResource(R.string.voice_pref_speak_responses),
                        subtitle = stringResource(R.string.voice_pref_speak_responses_desc),
                        checked = voicePrefs.speakResponses,
                        onCheckedChange = viewModel::setSpeakResponses,
                        testTag = "voice_speak_responses_switch",
                    )
                }

                item {
                    VoiceToggleCard(
                        title = stringResource(R.string.voice_pref_auto_send),
                        subtitle = stringResource(R.string.voice_pref_auto_send_desc),
                        checked = voicePrefs.autoSendAfterRecognition,
                        onCheckedChange = viewModel::setAutoSendVoice,
                        testTag = "voice_auto_send_switch",
                    )
                }

                item {
                    VoiceToggleCard(
                        title = stringResource(R.string.voice_pref_continuous),
                        subtitle = stringResource(R.string.voice_pref_continuous_desc),
                        checked = voicePrefs.continuousModeEnabled,
                        onCheckedChange = viewModel::setContinuousVoiceMode,
                        testTag = "voice_continuous_mode_switch",
                    )
                }

                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = stringResource(R.string.voice_pref_language_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Select speech recognition & TTS language. Hinglish uses best-effort mixed en-IN/hi-IN hints depending on your device engine.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.textSecondary,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VoiceLanguageOption.entries.forEach { option ->
                                    val selected = option == voicePrefs.language
                                    FilterChip(
                                        selected = selected,
                                        onClick = { viewModel.setVoiceLanguage(option) },
                                        label = { Text(option.displayName) },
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
                                        modifier = Modifier.testTag("voice_lang_${option.id}"),
                                    )
                                }
                            }
                        }
                    }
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
                                    text = stringResource(R.string.voice_pref_rate_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = String.format(Locale.US, "%.2fx", voicePrefs.speechRate),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = voicePrefs.speechRate,
                                onValueChange = viewModel::setVoiceSpeechRate,
                                valueRange = VoiceSettings.MIN_SPEECH_RATE..VoiceSettings.MAX_SPEECH_RATE,
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                ),
                                modifier = Modifier.testTag("voice_rate_slider"),
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.voice_pref_pitch_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = String.format(Locale.US, "%.2fx", voicePrefs.pitch),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = voicePrefs.pitch,
                                onValueChange = viewModel::setVoicePitch,
                                valueRange = VoiceSettings.MIN_PITCH..VoiceSettings.MAX_PITCH,
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                ),
                                modifier = Modifier.testTag("voice_pitch_slider"),
                            )

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        if (ttsStatus.isSpeaking) {
                                            viewModel.stopTtsPreview()
                                        } else {
                                            viewModel.previewTtsSettings()
                                        }
                                    },
                                    enabled = ttsStatus.supportStatus == TtsSupportStatus.READY ||
                                        ttsStatus.isSpeaking,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier.testTag("voice_test_tts_button"),
                                ) {
                                    Icon(
                                        imageVector = if (ttsStatus.isSpeaking) Icons.Rounded.Stop else Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (ttsStatus.isSpeaking) "Stop Preview" else "Preview Voice")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent("com.android.settings.TTS_SETTINGS")
                                        runCatching { context.startActivity(intent) }
                                            .onFailure {
                                                context.startActivity(Intent(Settings.ACTION_SETTINGS))
                                            }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.testTag("voice_system_tts_settings_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("System TTS")
                                }
                            }
                        }
                    }
                }

                // Voice selector from installed TTS engine voices matching language (or top available)
                if (matchingVoices.isNotEmpty()) {
                    item {
                        Text(
                            text = "ON-DEVICE / SYSTEM TTS VOICES",
                            style = MaterialTheme.typography.labelMedium,
                            color = semantic.textTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                    item {
                        TtsVoiceOptionRow(
                            label = "System default for ${voicePrefs.language.displayName}",
                            meta = "Recommended automatic match",
                            selected = voicePrefs.selectedTtsVoiceName == null,
                            onSelect = { viewModel.setSelectedTtsVoiceName(null) },
                            testTag = "tts_voice_default",
                        )
                    }
                    items(matchingVoices, key = { it.name }) { voice ->
                        TtsVoiceOptionRow(
                            label = voice.displayLabel,
                            meta = if (voice.requiresNetwork) "Network voice · ${voice.localeTag}" else "Offline voice · ${voice.localeTag}",
                            selected = voicePrefs.selectedTtsVoiceName == voice.name,
                            onSelect = { viewModel.setSelectedTtsVoiceName(voice.name) },
                            testTag = "tts_voice_${voice.name.hashCode()}",
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Physical-device verification is required for Hindi/Hinglish SpeechRecognizer accuracy, Bluetooth SCO/A2DP audio routing, and incoming phone-call interruption behavior.",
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
private fun VoiceDiagnosticsCard(
    title: String,
    statusText: String,
    isPositive: Boolean,
    detail: String,
    actionButton: (@Composable () -> Unit)? = null,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isPositive) semantic.successContainer else semantic.warningContainer,
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isPositive) semantic.success else semantic.warning,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.textSecondary,
            )
            if (actionButton != null) {
                Spacer(modifier = Modifier.height(10.dp))
                actionButton()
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
private fun TtsVoiceOptionRow(
    label: String,
    meta: String,
    selected: Boolean,
    onSelect: () -> Unit,
    testTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onSelect)
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = onSelect,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textSecondary,
                )
            }
        }
    }
}
