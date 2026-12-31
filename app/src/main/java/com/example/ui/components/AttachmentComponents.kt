package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.entity.AttachmentEntity
import com.example.domain.files.AnalysisRoute
import com.example.domain.files.AttachmentLimits
import com.example.domain.files.AttachmentRoutePlan
import com.example.domain.files.AttachmentState
import com.example.domain.files.DraftAttachment
import com.example.domain.files.SupportedFileType
import com.example.domain.model.formatFileSize
import com.example.ui.theme.VivaThemeDefaults
import com.example.ui.viewmodel.PendingFilePrivacyPrompt
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

@Composable
private fun rememberDecodedThumbnail(path: String?, maxDim: Int = 512): Bitmap? {
    val bmp by produceState<Bitmap?>(initialValue = null, path, maxDim) {
        value = withContext(Dispatchers.IO) {
            if (path.isNullOrBlank()) return@withContext null
            val f = File(path)
            if (!f.exists()) return@withContext null
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, opts)
                var sample = 1
                val maxSide = maxOf(opts.outWidth, opts.outHeight)
                if (maxSide > maxDim) {
                    while ((maxSide / sample) > maxDim) sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample.coerceAtLeast(1)
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeFile(path, decodeOpts)
            }.getOrNull()
        }
    }
    return bmp
}

private fun fileTypeIcon(type: SupportedFileType?): ImageVector = when (type) {
    SupportedFileType.JPEG, SupportedFileType.PNG, SupportedFileType.WEBP -> Icons.Outlined.Image
    SupportedFileType.PDF -> Icons.Outlined.PictureAsPdf
    SupportedFileType.CSV -> Icons.Outlined.TableChart
    SupportedFileType.JSON -> Icons.Outlined.DataObject
    else -> Icons.Outlined.Description
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposerAttachmentTray(
    attachments: List<DraftAttachment>,
    routesById: Map<String, AttachmentRoutePlan>,
    limits: AttachmentLimits,
    onPreview: (DraftAttachment) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit,
    onChangePdfRange: (DraftAttachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return
    val semantic = VivaThemeDefaults.semantic
    val totalBytes = attachments
        .filter { it.state != AttachmentState.FAILED && it.state != AttachmentState.CANCELLED }
        .sumOf { it.sizeBytes }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, semantic.borderSubtle),
        modifier = modifier
            .fillMaxWidth()
            .testTag("composer_attachment_tray"),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Files (${attachments.size}/${limits.maxAttachmentsPerDraft} · ${formatFileSize(totalBytes)}) · On device until Send",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onClearAll,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("clear_all_attachments_button"),
                ) {
                    Text(
                        text = stringResource(R.string.attachments_clear_all),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                attachments.forEach { att ->
                    DraftAttachmentCard(
                        attachment = att,
                        routePlan = routesById[att.id],
                        onPreview = { onPreview(att) },
                        onRetry = { onRetry(att.id) },
                        onCancel = { onCancel(att.id) },
                        onRemove = { onRemove(att.id) },
                        onChangePdfRange = { onChangePdfRange(att) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftAttachmentCard(
    attachment: DraftAttachment,
    routePlan: AttachmentRoutePlan?,
    onPreview: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onChangePdfRange: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val thumbBmp = rememberDecodedThumbnail(attachment.previewPath ?: attachment.workingCopyPath, maxDim = 220)
    val inProgress = attachment.state == AttachmentState.SELECTED ||
        attachment.state == AttachmentState.READING ||
        attachment.state == AttachmentState.PROCESSING
    val isFailedOrCancelled = attachment.state == AttachmentState.FAILED ||
        attachment.state == AttachmentState.CANCELLED
    val isUnsupportedRoute = routePlan != null && (!routePlan.canProceed || routePlan.route == AnalysisRoute.UNSUPPORTED)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            when {
                isFailedOrCancelled || isUnsupportedRoute -> semantic.error.copy(alpha = 0.45f)
                inProgress -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                else -> semantic.borderSubtle
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("draft_attachment_${attachment.id}"),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !inProgress && !isFailedOrCancelled, onClick = onPreview),
                ) {
                    if (thumbBmp != null) {
                        Image(
                            bitmap = thumbBmp.asImageBitmap(),
                            contentDescription = "Preview of ${attachment.displayName}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp),
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = fileTypeIcon(attachment.detectedType),
                                contentDescription = attachment.detectedType.displayName,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = attachment.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            append(attachment.formattedSize)
                            append(" · ")
                            append(attachment.detectedType.displayName)
                            if (attachment.totalPages > 0) {
                                append(" · ")
                                append(attachment.selectedPageRange?.toString() ?: "${attachment.pagesProcessed}/${attachment.totalPages}p")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val (stateText, stateColor, stateBg) = when (attachment.state) {
                            AttachmentState.SELECTED,
                            AttachmentState.READING,
                            AttachmentState.PROCESSING,
                            AttachmentState.UPLOADING,
                            AttachmentState.ANALYZING,
                            -> Triple(attachment.state.label, semantic.warning, semantic.warningContainer)
                            AttachmentState.READY,
                            AttachmentState.ATTACHED_TO_DRAFT,
                            AttachmentState.COMPLETED,
                            -> Triple(attachment.state.label, semantic.success, semantic.successContainer)
                            AttachmentState.FAILED,
                            AttachmentState.CANCELLED,
                            -> Triple(attachment.state.label, semantic.error, semantic.errorContainer)
                        }
                        SmallMetaPill(text = stateText, textColor = stateColor, bgColor = stateBg)

                        if (!inProgress && !isFailedOrCancelled && routePlan != null) {
                            SmallMetaPill(
                                text = routePlan.route.label,
                                textColor = if (isUnsupportedRoute) semantic.error else MaterialTheme.colorScheme.primary,
                                bgColor = if (isUnsupportedRoute) semantic.errorContainer else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            )
                        }
                        if (attachment.ocrUsed) {
                            SmallMetaPill(
                                text = "OCR",
                                textColor = semantic.warning,
                                bgColor = semantic.warningContainer,
                            )
                        }
                        if (attachment.exifStripped) {
                            SmallMetaPill(
                                text = "EXIF stripped",
                                textColor = semantic.textSecondary,
                                bgColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            )
                        }
                    }
                }

                // Trailing actions (>= 48dp touch targets)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!inProgress && !isFailedOrCancelled) {
                        IconButton(
                            onClick = onPreview,
                            modifier = Modifier.testTag("preview_attachment_${attachment.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Visibility,
                                contentDescription = stringResource(R.string.cd_preview_attachment),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (isFailedOrCancelled) {
                        IconButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("retry_attachment_${attachment.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.cd_retry_attachment),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = if (inProgress) onCancel else onRemove,
                        modifier = Modifier.testTag(
                            if (inProgress) "cancel_attachment_${attachment.id}" else "remove_attachment_${attachment.id}",
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(
                                if (inProgress) R.string.cd_cancel_attachment else R.string.cd_remove_attachment,
                            ),
                            tint = semantic.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            if (inProgress) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }

            if (!inProgress && !isFailedOrCancelled && attachment.detectedType == SupportedFileType.PDF && attachment.totalPages > 1) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Extracted ${attachment.pagesProcessed} of ${attachment.totalPages} pages",
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.textSecondary,
                    )
                    TextButton(
                        onClick = onChangePdfRange,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("pdf_range_button_${attachment.id}"),
                    ) {
                        Text("Page range", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            val messageLine = when {
                !attachment.errorMessage.isNullOrBlank() -> attachment.errorMessage
                isUnsupportedRoute && routePlan != null -> routePlan.reason
                attachment.warnings.isNotEmpty() -> attachment.warnings.first()
                attachment.ocrWarnings.isNotEmpty() -> attachment.ocrWarnings.first()
                else -> null
            }

            if (!messageLine.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = if (isFailedOrCancelled || isUnsupportedRoute) Icons.Outlined.ErrorOutline else Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = if (isFailedOrCancelled || isUnsupportedRoute) semantic.error else semantic.warning,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = messageLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isFailedOrCancelled || isUnsupportedRoute) semantic.error else semantic.warning,
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallMetaPill(
    text: String,
    textColor: androidx.compose.ui.graphics.Color,
    bgColor: androidx.compose.ui.graphics.Color,
) {
    Surface(shape = RoundedCornerShape(6.dp), color = bgColor) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun MessageAttachmentSection(
    attachments: List<AttachmentEntity>,
    onPreviewEntity: (AttachmentEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return
    val context = LocalContext.current
    val semantic = VivaThemeDefaults.semantic

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        attachments.forEach { entity ->
            val fileType = SupportedFileType.fromId(entity.fileTypeId)
            val thumbBmp = rememberDecodedThumbnail(entity.thumbnailPath, maxDim = 200)
            val attState = runCatching { AttachmentState.valueOf(entity.state) }
                .getOrDefault(AttachmentState.COMPLETED)

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (attState == AttachmentState.FAILED) semantic.error.copy(alpha = 0.45f) else semantic.borderSubtle,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("msg_attachment_${entity.id}"),
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onPreviewEntity(entity) },
                        ) {
                            if (thumbBmp != null) {
                                Image(
                                    bitmap = thumbBmp.asImageBitmap(),
                                    contentDescription = "Thumbnail of ${entity.displayName}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp),
                                )
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = fileTypeIcon(fileType),
                                        contentDescription = entity.mimeType,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entity.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    append(formatFileSize(entity.sizeBytes))
                                    append(" · ")
                                    append(fileType?.displayName ?: entity.extension.uppercase())
                                    if (entity.totalPages > 0) {
                                        append(" · ${entity.pagesProcessed}/${entity.totalPages}p")
                                    }
                                    if (entity.ocrUsed) append(" · OCR")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (attState != AttachmentState.COMPLETED) {
                                Text(
                                    text = attState.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (attState == AttachmentState.FAILED) semantic.error else semantic.warning,
                                )
                            }
                        }

                        IconButton(
                            onClick = { openExternalFileViewer(context, entity) },
                            modifier = Modifier.testTag("open_attachment_${entity.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.OpenInNew,
                                contentDescription = stringResource(R.string.cd_open_attached_file),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    val note = entity.errorMessage ?: entity.truncationNote
                    if (!note.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (!entity.errorMessage.isNullOrBlank()) semantic.error else semantic.warning,
                        )
                    }
                }
            }
        }
    }
}

private fun openExternalFileViewer(context: Context, entity: AttachmentEntity) {
    val uri = runCatching { Uri.parse(entity.uriString) }.getOrNull()
    if (uri == null) {
        Toast.makeText(context, "Original file reference is unavailable.", Toast.LENGTH_SHORT).show()
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, entity.mimeType.ifBlank { "*/*" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val opened = runCatching {
        context.startActivity(Intent.createChooser(intent, entity.displayName))
        true
    }.getOrDefault(false)
    if (!opened) {
        Toast.makeText(
            context,
            "No viewer app or permission remaining for ${entity.displayName}.",
            Toast.LENGTH_SHORT,
        ).show()
    }
}

@Composable
fun AttachmentPreviewDialog(
    title: String,
    subtitle: String,
    provenanceLabel: String,
    imagePath: String?,
    extractedText: String?,
    warnings: List<String>,
    onDismiss: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    val previewBmp = rememberDecodedThumbnail(imagePath, maxDim = 1024)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textSecondary,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                ) {
                    Text(
                        text = provenanceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                if (previewBmp != null) {
                    Image(
                        bitmap = previewBmp.asImageBitmap(),
                        contentDescription = "Preview image of $title",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                    )
                }

                if (warnings.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = semantic.warningContainer.copy(alpha = 0.65f),
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            warnings.forEach { w ->
                                Text(
                                    text = "• $w",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantic.warning,
                                )
                            }
                        }
                    }
                }

                if (!extractedText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, semantic.borderSubtle),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SelectionContainer {
                            Text(
                                text = extractedText.take(8_000) + if (extractedText.length > 8_000) "\n\n[Preview truncated at 8,000 chars]" else "",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                } else if (previewBmp == null) {
                    Text(
                        text = "No extracted text preview is stored for this file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
fun PdfPageRangeDialog(
    attachment: DraftAttachment,
    maxPagesPerTurn: Int,
    onConfirmRange: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val total = attachment.totalPages.coerceAtLeast(1)
    val initialStart = attachment.selectedPageRange?.startPage ?: 1
    val initialEnd = attachment.selectedPageRange?.endPage ?: minOf(total, maxPagesPerTurn)
    var startText by remember(attachment.id) { mutableStateOf(initialStart.toString()) }
    var endText by remember(attachment.id) { mutableStateOf(initialEnd.toString()) }
    val semantic = VivaThemeDefaults.semantic

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Select PDF pages") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${attachment.displayName} has $total pages. Choose up to $maxPagesPerTurn pages to extract.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = startText,
                        onValueChange = { startText = it.filter(Char::isDigit).take(4) },
                        label = { Text("From page") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pdf_start_page_input"),
                    )
                    OutlinedTextField(
                        value = endText,
                        onValueChange = { endText = it.filter(Char::isDigit).take(4) },
                        label = { Text("To page") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pdf_end_page_input"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val s = (startText.toIntOrNull() ?: 1).coerceIn(1, total)
                    val e = (endText.toIntOrNull() ?: s).coerceIn(s, total)
                    onConfirmRange(s, e)
                    onDismiss()
                },
                modifier = Modifier.testTag("confirm_pdf_range_button"),
            ) {
                Text("Extract")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
    )
}

@Composable
fun FilePickerSourceDialog(
    onPickPhotos: () -> Unit,
    onPickDocuments: () -> Unit,
    onDismiss: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Attach file or image") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Files stay on this device for inspection and preview until you tap Send. Supported: JPEG, PNG, WebP, PDF, TXT, Markdown, CSV, JSON.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.textSecondary,
                )
                FilledPickerOptionButton(
                    icon = Icons.Outlined.Image,
                    title = "Photos (Android Photo Picker)",
                    subtitle = "JPEG, PNG, WebP · Zero storage permissions",
                    onClick = onPickPhotos,
                    testTag = "pick_photos_option",
                )
                FilledPickerOptionButton(
                    icon = Icons.Outlined.Description,
                    title = "Documents & Files (System Picker)",
                    subtitle = "PDF, TXT, Markdown, CSV, JSON, or images",
                    onClick = onPickDocuments,
                    testTag = "pick_documents_option",
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
    )
}

@Composable
private fun FilledPickerOptionButton(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
) {
    val semantic = VivaThemeDefaults.semantic
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, semantic.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textSecondary,
                )
            }
        }
    }
}

@Composable
fun FilePrivacyDisclosureDialog(
    prompt: PendingFilePrivacyPrompt,
    onAllowAndSend: () -> Unit,
    onCancel: () -> Unit,
) {
    val semantic = VivaThemeDefaults.semantic
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Send attached file data?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (prompt.needsFileDisclosure) {
                    Text(
                        text = "${prompt.filesCount} attached file(s) (extracted text and/or EXIF-stripped visual images) will be sent to ${prompt.targetProviderLabel} for this message.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary,
                    )
                }
                if (prompt.needsVisionProviderDisclosure && prompt.visionProviderLabel != null) {
                    Text(
                        text = "Because the active chat model is text-only, visual payloads will first be sent to your separate Vision provider (${prompt.visionProviderLabel}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.textSecondary,
                    )
                }
                Text(
                    text = "Only files you explicitly attach are uploaded. Embedded EXIF GPS/device tags are stripped from images before upload.",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantic.textTertiary,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onAllowAndSend,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier.testTag("confirm_file_privacy_send_button"),
            ) {
                Text("Allow & Send")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_file_privacy_button"),
            ) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
    )
}
