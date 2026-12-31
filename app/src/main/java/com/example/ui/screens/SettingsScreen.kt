package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.ProviderViewModel
import com.example.ui.viewmodel.VivaViewModel

@Composable
fun SettingsScreen(
    viewModel: VivaViewModel,
    providerViewModel: ProviderViewModel,
    onBack: () -> Unit,
    onOpenProvider: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenController: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val activeProvider by providerViewModel.activeProvider.collectAsStateWithLifecycle()
    val savedCount by providerViewModel.providers.collectAsStateWithLifecycle()
    val semantic = VivaThemeDefaults.semantic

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
                title = stringResource(R.string.settings_title),
                onBack = onBack,
                modifier = Modifier.widthIn(max = 680.dp),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    SectionLabel(stringResource(R.string.settings_section_core))
                }
                item {
                    val providerSubtitle = when {
                        activeProvider != null -> "${activeProvider!!.displayName} · ${activeProvider!!.modelId}"
                        savedCount.isNotEmpty() -> "${savedCount.size} saved · No active provider"
                        else -> stringResource(R.string.settings_provider_subtitle)
                    }
                    SettingsNavCard(
                        icon = Icons.Outlined.CloudQueue,
                        title = stringResource(R.string.settings_provider_title),
                        subtitle = providerSubtitle,
                        badge = if (activeProvider != null) "Active" else "Keystore",
                        badgePositive = activeProvider != null,
                        onClick = onOpenProvider,
                        testTag = "settings_nav_provider",
                    )
                }
                item {
                    val sttName = prefs.voice.stt.providerType.displayName
                    val ttsName = prefs.voice.tts.providerType.displayName
                    val autoPlay = if (prefs.voice.behavior.autoPlayAssistantAudio) "Auto-play" else "Manual play"
                    SettingsNavCard(
                        icon = Icons.Outlined.Mic,
                        title = stringResource(R.string.settings_voice_title),
                        subtitle = "STT: $sttName · TTS: $ttsName · $autoPlay",
                        badge = "API Voice",
                        badgePositive = prefs.voice.stt.providerType.supportsAudioCapabilityByDefault &&
                            prefs.voice.tts.providerType.supportsAudioCapabilityByDefault,
                        onClick = onOpenVoice,
                        testTag = "settings_nav_voice",
                    )
                }
                item {
                    val fileLimits = prefs.files.limits
                    val vision = prefs.files.visionProvider
                    val maxMb = (fileLimits.maxPerFileBytes / (1024L * 1024L)).toInt()
                    val visionNote = if (vision.enabled) "Vision: ${vision.modelId}" else "Vision: Auto"
                    SettingsNavCard(
                        icon = Icons.Outlined.AttachFile,
                        title = stringResource(R.string.settings_files_title),
                        subtitle = "Max ${maxMb}MB · ${fileLimits.maxPdfPagesToProcess}p PDF · $visionNote",
                        badge = "Phase 5",
                        badgePositive = true,
                        onClick = onOpenFiles,
                        testTag = "settings_nav_files",
                    )
                }
                item {
                    SettingsNavCard(
                        icon = Icons.Outlined.Extension,
                        title = stringResource(R.string.settings_skills_title),
                        subtitle = stringResource(R.string.settings_skills_subtitle),
                        badge = "Phase 10",
                        onClick = onOpenSkills,
                        testTag = "settings_nav_skills",
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    SectionLabel(stringResource(R.string.settings_section_system))
                }
                item {
                    SettingsNavCard(
                        icon = Icons.Outlined.Security,
                        title = stringResource(R.string.settings_permissions_title),
                        subtitle = stringResource(R.string.settings_permissions_subtitle),
                        badge = "Live",
                        badgePositive = true,
                        onClick = onOpenPermissions,
                        testTag = "settings_nav_permissions",
                    )
                }
                item {
                    SettingsNavCard(
                        icon = Icons.Outlined.Tune,
                        title = stringResource(R.string.settings_controller_title),
                        subtitle = stringResource(R.string.settings_controller_subtitle),
                        badge = "Logs",
                        badgePositive = true,
                        onClick = onOpenController,
                        testTag = "settings_nav_controller",
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    SectionLabel(stringResource(R.string.settings_section_prefs))
                }
                item {
                    SettingsSwitchCard(
                        title = stringResource(R.string.pref_reduced_motion),
                        subtitle = stringResource(R.string.pref_reduced_motion_desc),
                        checked = prefs.reducedMotion,
                        onCheckedChange = viewModel::setReducedMotion,
                        testTag = "pref_reduced_motion_switch",
                    )
                }
                item {
                    SettingsSwitchCard(
                        title = stringResource(R.string.pref_haptics),
                        subtitle = stringResource(R.string.pref_haptics_desc),
                        checked = prefs.hapticsEnabled,
                        onCheckedChange = viewModel::setHapticsEnabled,
                        testTag = "pref_haptics_switch",
                    )
                }
                item {
                    SettingsSwitchCard(
                        title = stringResource(R.string.pref_confirm_actions),
                        subtitle = stringResource(R.string.pref_confirm_actions_desc),
                        checked = prefs.confirmSensitiveActions,
                        onCheckedChange = viewModel::setConfirmSensitiveActions,
                        testTag = "pref_confirm_actions_switch",
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingsNavCard(
                        icon = Icons.Outlined.Info,
                        title = stringResource(R.string.settings_about_title),
                        subtitle = stringResource(R.string.settings_about_subtitle),
                        onClick = onOpenAbout,
                        testTag = "settings_nav_about",
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "viva uses local Room + DataStore storage. No API keys are hardcoded.",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.textTertiary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("settings_back_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.cd_navigate_back),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = VivaThemeDefaults.semantic.textTertiary,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

@Composable
private fun SettingsNavCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
    badge: String? = null,
    badgePositive: Boolean = false,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    if (badge != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (badgePositive) {
                                semantic.successContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (badgePositive) semantic.success else semantic.textSecondary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = semantic.textTertiary,
            )
        }
    }
}

@Composable
private fun SettingsSwitchCard(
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
