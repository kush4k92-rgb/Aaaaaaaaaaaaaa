package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.local.entity.AuditLogEntity
import com.example.domain.model.AuditLevel
import com.example.domain.model.VivaPermissionState
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.VivaViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProviderPhaseScreen(onBack: () -> Unit) {
    PhasePlaceholderDetail(
        title = stringResource(R.string.settings_provider_title),
        phaseLabel = "Scheduled for Phase 2 · v0.2.0",
        summary = "Third-party OpenAI-compatible provider management is intentionally unconfigured in Phase 1 so no fake API responses or hardcoded credentials exist.",
        plannedItems = listOf(
            "Provider name, base URL normalization, model ID, optional temperature & max tokens",
            "Android Keystore-backed encrypted API key storage with show/hide toggle",
            "Real Test Connection call with HTTP 400–5xx actionable error mapping",
            "Multiple saved providers with one active provider",
            "Streaming responses, cancellation, timeouts, and tool-capability checks",
        ),
        onBack = onBack,
    )
}

@Composable
fun SkillsPhaseScreen(onBack: () -> Unit) {
    PhasePlaceholderDetail(
        title = stringResource(R.string.settings_skills_title),
        phaseLabel = "Scheduled for Phase 10 · v0.10.0",
        summary = "The versioned skill importer and safety validator are queued for Phase 10 after provider, voice, files, and agent tool infrastructure are verified.",
        plannedItems = listOf(
            "Canonical skill package (skill.json, instructions, required tools, checksum)",
            "Import from local file or pasted text (untrusted data parsing)",
            "Safety scan for prompt injection, secret access, and excessive permissions",
            "Original vs. adapted instruction diff before user approval",
            "Sandboxed dry run, versioning, disable, and rollback",
        ),
        onBack = onBack,
    )
}

@Composable
fun VoiceDiagnosticsScreen(
    viewModel: VivaViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val semantic = VivaThemeDefaults.semantic
    val sttAvailable = remember { SpeechRecognizer.isRecognitionAvailable(context) }
    var ttsStatus by remember { mutableStateOf("Checking…") }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                ttsStatus = "Available on device"
            } else {
                ttsReady = false
                ttsStatus = "Unavailable (code $status)"
            }
        }
        ttsEngine = engine
        onDispose {
            runCatching {
                engine.stop()
                engine.shutdown()
            }
            ttsEngine = null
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
                    StatusInfoCard(
                        title = "Speech Recognition (STT)",
                        statusText = if (sttAvailable) "Available" else "Unavailable",
                        statusColor = if (sttAvailable) semantic.success else semantic.error,
                        statusContainer = if (sttAvailable) semantic.successContainer else semantic.errorContainer,
                        detail = if (sttAvailable) {
                            "Android SpeechRecognizer service is present. Voice mic on Home runs real recognition once RECORD_AUDIO is granted."
                        } else {
                            "No SpeechRecognizer service detected on this device or emulator. Text chat remains fully usable."
                        },
                    )
                }
                item {
                    StatusInfoCard(
                        title = "Text-to-Speech (TTS)",
                        statusText = ttsStatus,
                        statusColor = if (ttsReady) semantic.success else semantic.warning,
                        statusContainer = if (ttsReady) semantic.successContainer else semantic.warningContainer,
                        detail = "Assistant speech uses native Android TextToSpeech. Hindi/Hinglish voice packs, rate/pitch sliders, and barge-in arrive in Phase 4.",
                    )
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                if (ttsReady) {
                                    ttsEngine?.speak(
                                        "viva voice diagnostics ready.",
                                        TextToSpeech.QUEUE_FLUSH,
                                        null,
                                        "viva_tts_check",
                                    )
                                    viewModel.logVoiceEvent(
                                        AuditLevel.SUCCESS,
                                        "TTS_TEST_TRIGGERED",
                                        "Ran native TTS playback check",
                                    )
                                } else {
                                    Toast.makeText(context, "TTS not ready on this device", Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = ttsReady,
                            modifier = Modifier.testTag("voice_test_tts_button"),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("Test TTS Output")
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
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("TTS Settings")
                        }
                    }
                }
                item {
                    Text(
                        text = "Physical-device verification is required for Hindi/Hinglish recognition accuracy, audio focus during phone calls, and Bluetooth headset routing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
fun PermissionsHubScreen(
    viewModel: VivaViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val semantic = VivaThemeDefaults.semantic
    var refreshTick by remember { mutableIntStateOf(0) }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        refreshTick++
        viewModel.logEvent(
            if (granted) AuditLevel.SUCCESS else AuditLevel.ERROR,
            "permissions",
            if (granted) "MIC_GRANTED" else "MIC_DENIED",
            "Microphone permission result: granted=$granted",
        )
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        refreshTick++
        viewModel.logEvent(
            if (granted) AuditLevel.SUCCESS else AuditLevel.INFO,
            "permissions",
            if (granted) "NOTIF_GRANTED" else "NOTIF_DENIED",
            "Notifications permission result: granted=$granted",
        )
    }

    val micState = remember(refreshTick) {
        when (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)) {
            PackageManager.PERMISSION_GRANTED -> VivaPermissionState.GRANTED
            else -> VivaPermissionState.DENIED
        }
    }

    val notifState = remember(refreshTick) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            VivaPermissionState.GRANTED
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            VivaPermissionState.GRANTED
        } else {
            VivaPermissionState.NOT_REQUESTED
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
                .padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SettingsTopBar(
                title = stringResource(R.string.settings_permissions_title),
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
                    PermissionCard(
                        name = "Microphone",
                        reason = "Used only while you tap Voice Mic to transcribe speech via native Android SpeechRecognizer. Core text chat works without it.",
                        state = micState,
                        onEnable = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onOpenSystemSettings = { openAppSettings(context) },
                        testTag = "perm_mic_enable_button",
                    )
                }

                item {
                    PermissionCard(
                        name = "Notifications",
                        reason = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            "Granted automatically on Android 12 and lower. Used in later phases for long-running task alerts."
                        } else {
                            "Optional on Android 13+. Used in later phases for foreground task progress and completion alerts."
                        },
                        state = notifState,
                        onEnable = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onOpenSystemSettings = { openAppSettings(context) },
                        enableSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                        testTag = "perm_notif_enable_button",
                    )
                }

                item {
                    StatusInfoCard(
                        title = "Document & Media Access",
                        statusText = "Zero-permission SAF",
                        statusColor = semantic.success,
                        statusContainer = semantic.successContainer,
                        detail = "Files are selected through the Android system Storage Access Framework picker. No broad storage or media permissions are requested.",
                    )
                }
            }
        }
    }
}

@Composable
fun ControllerLogsScreen(
    viewModel: VivaViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val logs by viewModel.auditLogs.collectAsStateWithLifecycle()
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
                title = stringResource(R.string.settings_controller_title),
                onBack = onBack,
                modifier = Modifier.widthIn(max = 680.dp),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "Redacted Local Audit Log",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Real lifecycle events recorded in Room. API keys, bearer tokens, passwords, and OTP patterns are masked before storage or export. Automated diagnosis & safe repairs arrive in Phase 9.",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.textSecondary,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    val exportText = viewModel.formatLogsForExport()
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "viva v0.1.0 redacted logs")
                                        putExtra(Intent.EXTRA_TEXT, exportText)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Export redacted logs"))
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("export_logs_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export")
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.clearAuditLogs()
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.logs_cleared),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                enabled = logs.isNotEmpty(),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("clear_logs_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Clear")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (logs.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Text(
                            text = "No audit entries recorded.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.textTertiary,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(logs, key = { it.id }) { entry ->
                            AuditLogCard(entry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AboutVivaScreen(onBack: () -> Unit) {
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
                title = stringResource(R.string.settings_about_title),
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
                    StatusInfoCard(
                        title = "viva",
                        statusText = "v${BuildConfig.VERSION_NAME}",
                        statusColor = MaterialTheme.colorScheme.primary,
                        statusContainer = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        detail = "Package: ${BuildConfig.APPLICATION_ID}\nBuild type: ${BuildConfig.BUILD_TYPE}\nPhase: 1 of 12 (Foundation & Minimal UI Shell)\nAndroid SDK target: 37 (minSdk 24)",
                    )
                }
                item {
                    StatusInfoCard(
                        title = "Phase 1 Scope Verification",
                        statusText = "Shell Ready",
                        statusColor = semantic.success,
                        statusContainer = semantic.successContainer,
                        detail = "Included: Minimal dark-navy/cyan shell, animated orb & waveform, reduced-motion preference, Room-persisted drawer chats (new/search/rename/delete), SAF document picker metadata, live microphone permission & SpeechRecognizer check, TTS availability check, live Permission Hub, and redacted local audit log export.",
                    )
                }
            }
        }
    }
}

@Composable
private fun PhasePlaceholderDetail(
    title: String,
    phaseLabel: String,
    summary: String,
    plannedItems: List<String>,
    onBack: () -> Unit,
) {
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
                title = title,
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
                    StatusInfoCard(
                        title = title,
                        statusText = phaseLabel,
                        statusColor = semantic.warning,
                        statusContainer = semantic.warningContainer,
                        detail = summary,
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
                                text = "Planned deliverables",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            plannedItems.forEach { item ->
                                Text(
                                    text = "• $item",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = semantic.textSecondary,
                                    modifier = Modifier.padding(vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusInfoCard(
    title: String,
    statusText: String,
    statusColor: Color,
    statusContainer: Color,
    detail: String,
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
                    color = statusContainer,
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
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
        }
    }
}

@Composable
private fun PermissionCard(
    name: String,
    reason: String,
    state: VivaPermissionState,
    onEnable: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    testTag: String,
    enableSupported: Boolean = true,
) {
    val semantic = VivaThemeDefaults.semantic
    val (label, color, container) = when (state) {
        VivaPermissionState.GRANTED -> Triple("Granted", semantic.success, semantic.successContainer)
        VivaPermissionState.DENIED -> Triple("Denied", semantic.error, semantic.errorContainer)
        VivaPermissionState.NOT_REQUESTED -> Triple("Not requested", semantic.neutral, semantic.neutralContainer)
        VivaPermissionState.UNAVAILABLE -> Triple("Unavailable", semantic.warning, semantic.warningContainer)
        VivaPermissionState.PERMANENTLY_DENIED -> Triple("Permanently denied", semantic.error, semantic.errorContainer)
        VivaPermissionState.RESTRICTED -> Triple("Restricted", semantic.warning, semantic.warningContainer)
    }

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
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Surface(shape = RoundedCornerShape(8.dp), color = container) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = reason,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.textSecondary,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state != VivaPermissionState.GRANTED && enableSupported) {
                    Button(
                        onClick = onEnable,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier.testTag(testTag),
                    ) {
                        Text("Enable")
                    }
                }
                OutlinedButton(
                    onClick = onOpenSystemSettings,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("System settings")
                }
            }
        }
    }
}

@Composable
private fun AuditLogCard(entry: AuditLogEntity) {
    val semantic = VivaThemeDefaults.semantic
    val level = runCatching { AuditLevel.valueOf(entry.level) }.getOrDefault(AuditLevel.INFO)
    val badgeColor = when (level) {
        AuditLevel.SUCCESS -> semantic.success
        AuditLevel.WORKING -> semantic.warning
        AuditLevel.ERROR -> semantic.error
        AuditLevel.INFO -> semantic.neutral
    }
    val timeText = remember(entry.timestamp) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestamp))
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${entry.module} · ${entry.code}",
                    style = MaterialTheme.typography.labelMedium,
                    color = badgeColor,
                )
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textTertiary,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

private fun openAppSettings(context: android.content.Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }
    runCatching { context.startActivity(intent) }
}
