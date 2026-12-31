package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.example.domain.files.AttachmentLimits
import com.example.domain.provider.ProviderConnectionState
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.VivaViewModel
import kotlin.math.roundToInt

@Composable
fun FileSettingsScreen(
    viewModel: VivaViewModel,
    onBack: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val hasVisionKey by viewModel.hasDedicatedVisionKey.collectAsStateWithLifecycle()
    val visionTest by viewModel.visionTestStatus.collectAsStateWithLifecycle()

    val limits = prefs.files.limits
    val vision = prefs.files.visionProvider

    var visionDisplayName by remember { mutableStateOf(vision.displayName) }
    var visionBaseUrl by remember { mutableStateOf(vision.baseUrl) }
    var visionModelId by remember { mutableStateOf(vision.modelId) }
    var visionKeyDraft by remember { mutableStateOf("") }
    var showVisionKey by remember { mutableStateOf(false) }

    LaunchedEffect(vision.displayName, vision.baseUrl, vision.modelId) {
        visionDisplayName = vision.displayName
        visionBaseUrl = vision.baseUrl
        visionModelId = vision.modelId
    }

    val perFileMb = (limits.maxPerFileBytes / (1024L * 1024L)).toInt()
        .coerceIn(AttachmentLimits.MIN_PER_FILE_MB, AttachmentLimits.MAX_PER_FILE_MB)
    val totalDraftMb = (limits.maxTotalDraftBytes / (1024L * 1024L)).toInt()
        .coerceIn(AttachmentLimits.MIN_TOTAL_DRAFT_MB, AttachmentLimits.MAX_TOTAL_DRAFT_MB)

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
                title = stringResource(R.string.settings_files_title),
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
                    FileSectionHeader("Processing Limits & Privacy")
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            LimitSliderRow(
                                label = "Max size per file",
                                valueLabel = "$perFileMb MB",
                                value = perFileMb.toFloat(),
                                range = AttachmentLimits.MIN_PER_FILE_MB.toFloat()..AttachmentLimits.MAX_PER_FILE_MB.toFloat(),
                                onValueChangeFinished = { mb ->
                                    val newBytes = mb.roundToInt().toLong() * 1024L * 1024L
                                    viewModel.updateAttachmentLimits { it.copy(maxPerFileBytes = newBytes) }
                                },
                                testTag = "file_max_per_file_slider",
                            )

                            LimitSliderRow(
                                label = "Max total attachments per draft",
                                valueLabel = "$totalDraftMb MB",
                                value = totalDraftMb.toFloat(),
                                range = AttachmentLimits.MIN_TOTAL_DRAFT_MB.toFloat()..AttachmentLimits.MAX_TOTAL_DRAFT_MB.toFloat(),
                                onValueChangeFinished = { mb ->
                                    val newBytes = mb.roundToInt().toLong() * 1024L * 1024L
                                    viewModel.updateAttachmentLimits { it.copy(maxTotalDraftBytes = newBytes) }
                                },
                                testTag = "file_max_total_slider",
                            )

                            LimitSliderRow(
                                label = "Max PDF pages processed per turn",
                                valueLabel = "${limits.maxPdfPagesToProcess} pages",
                                value = limits.maxPdfPagesToProcess.toFloat(),
                                range = AttachmentLimits.MIN_PDF_PAGES.toFloat()..AttachmentLimits.MAX_PDF_PAGES.toFloat(),
                                onValueChangeFinished = { pages ->
                                    viewModel.updateAttachmentLimits { it.copy(maxPdfPagesToProcess = pages.roundToInt()) }
                                },
                                testTag = "file_max_pdf_pages_slider",
                            )

                            LimitSliderRow(
                                label = "Max extracted characters per file",
                                valueLabel = "${limits.maxExtractedCharsPerFile} chars",
                                value = limits.maxExtractedCharsPerFile.toFloat(),
                                range = AttachmentLimits.MIN_EXTRACTED_CHARS.toFloat()..AttachmentLimits.MAX_EXTRACTED_CHARS.toFloat(),
                                onValueChangeFinished = { chars ->
                                    val rounded = (chars / 1000f).roundToInt() * 1000
                                    viewModel.updateAttachmentLimits { it.copy(maxExtractedCharsPerFile = rounded) }
                                },
                                testTag = "file_max_chars_slider",
                            )
                        }
                    }
                }

                item {
                    FileSwitchRow(
                        title = "On-device OCR fallback",
                        subtitle = "Run ML Kit Latin & Devanagari OCR on images and scanned PDFs locally on this device.",
                        checked = limits.enableOcrFallback,
                        onCheckedChange = { enabled ->
                            viewModel.updateAttachmentLimits { it.copy(enableOcrFallback = enabled) }
                        },
                        testTag = "file_ocr_fallback_switch",
                    )
                }

                item {
                    FileSwitchRow(
                        title = "Delete temporary files after response",
                        subtitle = "Automatically purge cached working copies & Base64 vision staging files after each reply.",
                        checked = limits.deleteTempFilesAfterResponse,
                        onCheckedChange = { enabled ->
                            viewModel.updateAttachmentLimits { it.copy(deleteTempFilesAfterResponse = enabled) }
                        },
                        testTag = "file_delete_temp_switch",
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    FileSectionHeader("Separate Vision Provider (Optional)")
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        viewModel.updateVisionFileProvider { it.copy(enabled = !it.enabled) }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Use separate Vision provider",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                    Text(
                                        text = "Used automatically when your active chat model is text-only and you attach an image or scanned PDF.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = semantic.textSecondary,
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Switch(
                                    checked = vision.enabled,
                                    onCheckedChange = { enabled ->
                                        viewModel.updateVisionFileProvider { it.copy(enabled = enabled) }
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                                    ),
                                    modifier = Modifier.testTag("vision_provider_enabled_switch"),
                                )
                            }

                            OutlinedTextField(
                                value = visionDisplayName,
                                onValueChange = { visionDisplayName = it },
                                label = { Text("Display Name") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vision_provider_name_input"),
                            )

                            OutlinedTextField(
                                value = visionBaseUrl,
                                onValueChange = { visionBaseUrl = it },
                                label = { Text("OpenAI-Compatible Base URL") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vision_provider_url_input"),
                            )

                            OutlinedTextField(
                                value = visionModelId,
                                onValueChange = { visionModelId = it },
                                label = { Text("Vision Model ID (e.g. gemini-2.5-flash, gpt-4o-mini)") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vision_provider_model_input"),
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        viewModel.updateVisionFileProvider { it.copy(allowLocalHttp = !it.allowLocalHttp) }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Allow local HTTP endpoints",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                    Text(
                                        text = "Permit plain HTTP only for localhost / LAN dev servers.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = semantic.textSecondary,
                                    )
                                }
                                Switch(
                                    checked = vision.allowLocalHttp,
                                    onCheckedChange = { allow ->
                                        viewModel.updateVisionFileProvider { it.copy(allowLocalHttp = allow) }
                                    },
                                )
                            }

                            OutlinedTextField(
                                value = visionKeyDraft,
                                onValueChange = { visionKeyDraft = it },
                                label = {
                                    Text(
                                        if (hasVisionKey) "Dedicated Vision API Key (Saved in Keystore)"
                                        else "Dedicated Vision API Key (optional; falls back to active chat key)",
                                    )
                                },
                                singleLine = true,
                                visualTransformation = if (showVisionKey) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showVisionKey = !showVisionKey }) {
                                        Icon(
                                            imageVector = if (showVisionKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = "Toggle key visibility",
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vision_provider_key_input"),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        val updated = vision.copy(
                                            displayName = visionDisplayName.trim().ifEmpty { "Vision Provider" },
                                            baseUrl = visionBaseUrl.trim(),
                                            modelId = visionModelId.trim(),
                                        )
                                        viewModel.updateVisionFileProvider { updated }
                                        if (visionKeyDraft.isNotBlank()) {
                                            viewModel.saveDedicatedVisionApiKey(visionKeyDraft)
                                            visionKeyDraft = ""
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("vision_provider_save_button"),
                                ) {
                                    Text("Save")
                                }

                                OutlinedButton(
                                    onClick = {
                                        val draft = vision.copy(
                                            displayName = visionDisplayName.trim().ifEmpty { "Vision Provider" },
                                            baseUrl = visionBaseUrl.trim(),
                                            modelId = visionModelId.trim(),
                                        )
                                        viewModel.updateVisionFileProvider { draft }
                                        if (visionKeyDraft.isNotBlank()) {
                                            viewModel.saveDedicatedVisionApiKey(visionKeyDraft)
                                            visionKeyDraft = ""
                                        }
                                        viewModel.testSeparateVisionProvider(draft)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("vision_provider_test_button"),
                                ) {
                                    Text("Test")
                                }

                                if (hasVisionKey) {
                                    IconButton(
                                        onClick = { viewModel.clearDedicatedVisionApiKey() },
                                        modifier = Modifier.testTag("vision_provider_clear_key_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Remove dedicated Vision API key",
                                            tint = semantic.error,
                                        )
                                    }
                                }
                            }

                            VisionTestStatusBanner(status = visionTest)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileSectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = VivaThemeDefaults.semantic.textTertiary,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
private fun LimitSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChangeFinished: (Float) -> Unit,
    testTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    var localValue by remember(value) { mutableStateOf(value) }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = localValue,
            onValueChange = { localValue = it },
            onValueChangeFinished = { onValueChangeFinished(localValue) },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun FileSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable { onCheckedChange(!checked) }
            .testTag(testTag),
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
private fun VisionTestStatusBanner(status: ProviderConnectionState) {
    val semantic = VivaThemeDefaults.semantic
    if (status == ProviderConnectionState.Idle) return

    val (text, color, bg) = when (status) {
        is ProviderConnectionState.Testing -> Triple(status.stage, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
        is ProviderConnectionState.Connected -> Triple("Connected · ${status.detail}", semantic.success, semantic.successContainer)
        is ProviderConnectionState.InvalidCredentials -> Triple(status.message, semantic.error, semantic.errorContainer)
        is ProviderConnectionState.InvalidUrlOrModel -> Triple(status.message, semantic.error, semantic.errorContainer)
        is ProviderConnectionState.Offline -> Triple(status.message, semantic.warning, semantic.warningContainer)
        is ProviderConnectionState.Timeout -> Triple(status.message, semantic.warning, semantic.warningContainer)
        is ProviderConnectionState.RateLimited -> Triple(status.message, semantic.warning, semantic.warningContainer)
        is ProviderConnectionState.ServerError -> Triple(status.message, semantic.error, semantic.errorContainer)
        ProviderConnectionState.Idle -> Triple("", semantic.textSecondary, MaterialTheme.colorScheme.surfaceContainer)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (status is ProviderConnectionState.Testing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = color,
                )
            } else {
                Icon(
                    imageVector = if (status is ProviderConnectionState.Connected) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
        }
    }
}
