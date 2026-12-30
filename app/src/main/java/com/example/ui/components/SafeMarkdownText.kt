package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.VivaThemeDefaults

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletItem(val marker: String, val text: String) : MarkdownBlock
    data class BlockQuote(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
}

/**
 * Pure Jetpack Compose Markdown renderer.
 * Never evaluates HTML, JavaScript, or non-http(s) URLs.
 * External links require an explicit tap AND confirmation dialog before opening.
 */
@Composable
fun SafeMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val semantic = VivaThemeDefaults.semantic
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    val primaryColor = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onBackground
    val inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHighest

    SelectionContainer {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }
                        Text(
                            text = buildSafeInlineAnnotatedString(
                                raw = block.text,
                                linkColor = primaryColor,
                                codeBgColor = inlineCodeBg,
                                onLinkClick = { pendingExternalUrl = it },
                            ),
                            style = style,
                            color = textColor,
                        )
                    }
                    is MarkdownBlock.Paragraph -> {
                        Text(
                            text = buildSafeInlineAnnotatedString(
                                raw = block.text,
                                linkColor = primaryColor,
                                codeBgColor = inlineCodeBg,
                                onLinkClick = { pendingExternalUrl = it },
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = textColor,
                        )
                    }
                    is MarkdownBlock.BulletItem -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = block.marker,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = primaryColor,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Text(
                                text = buildSafeInlineAnnotatedString(
                                    raw = block.text,
                                    linkColor = primaryColor,
                                    codeBgColor = inlineCodeBg,
                                    onLinkClick = { pendingExternalUrl = it },
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = textColor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MarkdownBlock.BlockQuote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(18.dp)
                                    .background(primaryColor, RoundedCornerShape(2.dp)),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = buildSafeInlineAnnotatedString(
                                    raw = block.text,
                                    linkColor = primaryColor,
                                    codeBgColor = inlineCodeBg,
                                    onLinkClick = { pendingExternalUrl = it },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = semantic.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is MarkdownBlock.CodeBlock -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
                                        .padding(start = 12.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = block.language?.takeIf { it.isNotBlank() } ?: "code",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = semantic.textSecondary,
                                    )
                                    IconButton(
                                        onClick = { copyCodeToClipboard(context, block.code) },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = stringResource(R.string.cd_copy_code),
                                            tint = semantic.textSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = block.code,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                    ),
                                    color = textColor,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingExternalUrl?.let { targetUrl ->
        AlertDialog(
            onDismissRequest = { pendingExternalUrl = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = {
                Icon(
                    imageVector = Icons.Outlined.OpenInNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text(stringResource(R.string.external_link_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.external_link_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.textSecondary,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    ) {
                        Text(
                            text = targetUrl,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        openExternalHttpUrl(context, targetUrl)
                        pendingExternalUrl = null
                    },
                ) {
                    Text(stringResource(R.string.external_link_open))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalUrl = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
}

private fun openExternalHttpUrl(context: Context, url: String) {
    val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return
    val scheme = parsed.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, parsed))
    }.onFailure {
        Toast.makeText(context, "No browser available to open link", Toast.LENGTH_SHORT).show()
    }
}

private fun copyCodeToClipboard(context: Context, code: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("viva code", code))
    Toast.makeText(context, context.getString(R.string.copied_to_clipboard), Toast.LENGTH_SHORT).show()
}

internal fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    if (raw.isBlank()) return emptyList()
    val lines = raw.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphLines = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphLines.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paragraphLines.joinToString("\n")))
            paragraphLines.clear()
        }
    }

    var idx = 0
    while (idx < lines.size) {
        val line = lines[idx]
        val trimmed = line.trim()

        if (trimmed.startsWith("```")) {
            flushParagraph()
            val lang = trimmed.removePrefix("```").trim().takeIf { it.isNotEmpty() }
            val codeLines = mutableListOf<String>()
            idx++
            while (idx < lines.size) {
                val inner = lines[idx]
                if (inner.trim().startsWith("```")) {
                    break
                }
                codeLines.add(inner)
                idx++
            }
            blocks.add(MarkdownBlock.CodeBlock(language = lang, code = codeLines.joinToString("\n")))
            idx++
            continue
        }

        if (trimmed.isEmpty()) {
            flushParagraph()
            idx++
            continue
        }

        val headingMatch = Regex("^(#{1,3})\\s+(.+)$").matchEntire(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    text = headingMatch.groupValues[2],
                ),
            )
            idx++
            continue
        }

        val bulletMatch = Regex("^[-*]\\s+(.+)$").matchEntire(trimmed)
        if (bulletMatch != null) {
            flushParagraph()
            blocks.add(MarkdownBlock.BulletItem(marker = "•", text = bulletMatch.groupValues[1]))
            idx++
            continue
        }

        val numberedMatch = Regex("^(\\d+\\.)\\s+(.+)$").matchEntire(trimmed)
        if (numberedMatch != null) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.BulletItem(
                    marker = numberedMatch.groupValues[1],
                    text = numberedMatch.groupValues[2],
                ),
            )
            idx++
            continue
        }

        if (trimmed.startsWith(">")) {
            flushParagraph()
            blocks.add(MarkdownBlock.BlockQuote(trimmed.removePrefix(">").trimStart()))
            idx++
            continue
        }

        paragraphLines.add(line)
        idx++
    }
    flushParagraph()
    return blocks
}

private fun buildSafeInlineAnnotatedString(
    raw: String,
    linkColor: Color,
    codeBgColor: Color,
    onLinkClick: (String) -> Unit,
): AnnotatedString {
    val tokenRegex = Regex(
        """(\[[^\]]+]\(https?://[^)\s]+\))|(https?://[^\s<>()]+)|(`[^`\n]+`)|(\*\*[^*\n]+\*\*)|(\*[^*\n]+\*)""",
    )
    return buildAnnotatedString {
        var cursor = 0
        for (match in tokenRegex.findAll(raw)) {
            if (match.range.first > cursor) {
                append(raw.substring(cursor, match.range.first))
            }
            val token = match.value
            when {
                match.groups[1] != null -> {
                    val closeBracket = token.indexOf("](")
                    val label = token.substring(1, closeBracket)
                    val url = token.substring(closeBracket + 2, token.length - 1)
                    val start = length
                    append(label)
                    addSafeUrlLink(url, start, length, linkColor, onLinkClick)
                }
                match.groups[2] != null -> {
                    val cleanUrl = token.trimEnd('.', ',', ';', '!', '?')
                    val trailing = token.removePrefix(cleanUrl)
                    val start = length
                    append(cleanUrl)
                    addSafeUrlLink(cleanUrl, start, length, linkColor, onLinkClick)
                    if (trailing.isNotEmpty()) append(trailing)
                }
                match.groups[3] != null -> {
                    val inner = token.substring(1, token.length - 1)
                    val start = length
                    append(inner)
                    addStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            background = codeBgColor,
                        ),
                        start,
                        length,
                    )
                }
                match.groups[4] != null -> {
                    val inner = token.substring(2, token.length - 2)
                    val start = length
                    append(inner)
                    addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, length)
                }
                match.groups[5] != null -> {
                    val inner = token.substring(1, token.length - 1)
                    val start = length
                    append(inner)
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                }
                else -> append(token)
            }
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) {
            append(raw.substring(cursor))
        }
    }
}

private fun AnnotatedString.Builder.addSafeUrlLink(
    url: String,
    start: Int,
    end: Int,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
) {
    val parsed = runCatching { Uri.parse(url) }.getOrNull()
    val scheme = parsed?.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return

    addLink(
        clickable = LinkAnnotation.Clickable(
            tag = "external_url",
            styles = TextLinkStyles(
                style = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                ),
            ),
            linkInteractionListener = { onLinkClick(url) },
        ),
        start = start,
        end = end,
    )
}
