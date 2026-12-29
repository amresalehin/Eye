package com.amresalehin.emre.bookmarks

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
internal fun ReaderActionStrip(
    clip: WebClipRecord,
    isTrashed: Boolean,
    hasLists: Boolean,
    isGitHubRepo: Boolean,
    isEnrichingAi: Boolean,
    isRefreshing: Boolean,
    isCapturingScreenshot: Boolean,
    isCheckingWayback: Boolean,
    isEnrichingGitHub: Boolean,
    palette: ReaderPalette,
    onAskEmre: () -> Unit,
    onAiEnrich: () -> Unit,
    onHighlight: () -> Unit,
    onNote: () -> Unit,
    onTogglePin: () -> Unit,
    onEditTags: () -> Unit,
    onEditLists: () -> Unit,
    onRefresh: () -> Unit,
    onScreenshot: () -> Unit,
    onOpenOriginal: (String) -> Unit,
    onOpenOfflineArchive: (String) -> Unit,
    onCheckWayback: (String) -> Unit,
    onEnrichGitHub: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
    onToggleArchive: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ReaderPill(
            label = "Ask Emre",
            icon = Icons.Outlined.AutoAwesome,
            emphasized = true,
            palette = palette,
            onClick = onAskEmre
        )
        if (!isTrashed) {
            ReaderPill(
                label = if (isEnrichingAi) "Enriching…" else "AI Enrich",
                icon = Icons.Outlined.AutoAwesome,
                palette = palette,
                onClick = onAiEnrich
            )
        }
        ReaderPill(
            label = "Highlight",
            icon = Icons.Outlined.Edit,
            palette = palette,
            onClick = onHighlight
        )
        ReaderPill(
            label = "Note",
            icon = Icons.Filled.Notes,
            palette = palette,
            onClick = onNote
        )
        ReaderPill(
            label = if (clip.isPinned) "Pinned" else "Pin",
            icon = Icons.Filled.PushPin,
            palette = palette,
            onClick = onTogglePin
        )
        ReaderPill(
            label = "Tags",
            icon = Icons.Outlined.Tune,
            palette = palette,
            onClick = onEditTags
        )
        if (hasLists) {
            ReaderPill(
                label = if (clip.listIds.isNotEmpty()) "Lists (${clip.listIds.size})" else "Lists",
                icon = Icons.Filled.Notes,
                palette = palette,
                onClick = onEditLists
            )
        }
        if (!clip.url.isNullOrBlank()) {
            ReaderPill(
                label = if (isRefreshing) "Refreshing…" else "Refresh",
                icon = Icons.Outlined.Refresh,
                palette = palette,
                onClick = onRefresh
            )
            ReaderPill(
                label = if (isCapturingScreenshot) "Capturing…" else "Screenshot",
                icon = Icons.Filled.CameraAlt,
                palette = palette,
                onClick = onScreenshot
            )
            ReaderPill(
                label = if (clip.isVideo) "Watch" else "Open",
                icon = if (clip.isVideo) Icons.Outlined.PlayArrow else Icons.AutoMirrored.Filled.OpenInNew,
                palette = palette,
                onClick = { onOpenOriginal(clip.url) }
            )
        }
        clip.archivePath?.let { archivePath ->
            ReaderPill(
                label = "Offline MHT",
                icon = Icons.Outlined.Archive,
                palette = palette,
                onClick = { onOpenOfflineArchive(archivePath) }
            )
        }
        if (!clip.url.isNullOrBlank()) {
            ReaderPill(
                label = if (isCheckingWayback) "Checking…" else "Wayback",
                icon = Icons.Outlined.Language,
                palette = palette,
                onClick = { onCheckWayback(clip.url) }
            )
        }
        if (isGitHubRepo && !isTrashed) {
            ReaderPill(
                label = if (isEnrichingGitHub) "Fetching…" else "GitHub",
                icon = Icons.Filled.Code,
                palette = palette,
                onClick = onEnrichGitHub
            )
        }
        if (isTrashed) {
            ReaderPill(
                label = "Restore",
                icon = Icons.Outlined.Refresh,
                palette = palette,
                onClick = onRestore
            )
            ReaderPill(
                label = "Delete",
                icon = Icons.Outlined.Delete,
                palette = palette,
                onClick = onDeleteForever
            )
        } else {
            ReaderPill(
                label = if (clip.isArchived) "Unarchive" else "Archive",
                icon = Icons.Outlined.Archive,
                palette = palette,
                onClick = onToggleArchive
            )
            ReaderPill(
                label = "Trash",
                icon = Icons.Outlined.Delete,
                palette = palette,
                onClick = onMoveToTrash
            )
        }
    }
}

@Composable
internal fun ReaderMarkdownBody(
    blocks: List<MdBlock>,
    clipUrl: String?,
    palette: ReaderPalette,
    fontSizeSp: Float,
    bodyFontFamily: FontFamily,
    bodyFontSize: TextUnit,
    bodyLineHeight: TextUnit,
    hasMediaViewer: Boolean,
    onOpenUrl: (String) -> Unit,
    onOpenImage: (source: String, fallbackLink: String?) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MdBlock.Heading -> {
                        val hSize = when (block.level) {
                            1 -> (fontSizeSp + 6f).sp
                            2 -> (fontSizeSp + 4f).sp
                            3 -> (fontSizeSp + 2f).sp
                            else -> (fontSizeSp + 1f).sp
                        }
                        Text(
                            text = buildInlineMarkdown(
                                raw = block.text,
                                palette = palette,
                                onOpenUrl = onOpenUrl
                            ),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = bodyFontFamily,
                                fontSize = hSize,
                                fontWeight = FontWeight.Bold,
                                lineHeight = (hSize.value * 1.3f).sp
                            ),
                            color = palette.onBackground,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    is MdBlock.Paragraph -> {
                        Text(
                            text = buildInlineMarkdown(
                                raw = block.text,
                                palette = palette,
                                onOpenUrl = onOpenUrl
                            ),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = bodyFontFamily,
                                fontSize = bodyFontSize,
                                lineHeight = bodyLineHeight
                            ),
                            color = palette.onBackground
                        )
                    }
                    is MdBlock.Bullet -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (block.indent * 14).dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = block.marker,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = bodyFontFamily,
                                    fontSize = bodyFontSize,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = bodyLineHeight
                                ),
                                color = palette.secondaryText
                            )
                            Text(
                                text = buildInlineMarkdown(
                                    raw = block.text,
                                    palette = palette,
                                    onOpenUrl = onOpenUrl
                                ),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = bodyFontFamily,
                                    fontSize = bodyFontSize,
                                    lineHeight = bodyLineHeight
                                ),
                                color = palette.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    is MdBlock.Quote -> {
                        val barAlpha = highlightBarAlpha(block.highlightColor)
                        val bgColor = if (block.highlightColor != null) {
                            palette.onBackground.copy(alpha = highlightFillAlpha(block.highlightColor))
                        } else {
                            palette.surface
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = bgColor,
                            border = if (block.highlightColor.equals("pink", ignoreCase = true)) {
                                BorderStroke(1.dp, palette.divider)
                            } else {
                                null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .fillMaxHeight()
                                        .background(palette.onBackground.copy(alpha = barAlpha))
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = buildInlineMarkdown(
                                            raw = block.text,
                                            palette = palette,
                                            onOpenUrl = onOpenUrl
                                        ),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = bodyFontFamily,
                                            fontSize = bodyFontSize,
                                            lineHeight = bodyLineHeight,
                                            fontStyle = if (block.highlightColor == null) FontStyle.Italic else FontStyle.Normal
                                        ),
                                        color = palette.onBackground
                                    )
                                    if (!block.note.isNullOrBlank()) {
                                        Text(
                                            text = block.note,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.secondaryText
                                        )
                                    }
                                }
                            }
                        }
                    }
                    is MdBlock.Code -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.codeBg,
                            border = BorderStroke(1.dp, palette.divider),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = block.language.ifBlank { "code" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.secondaryText
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(block.code))
                                            Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = "Copy code",
                                            tint = palette.secondaryText,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                ) {
                                    Text(
                                        text = block.code,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = (fontSizeSp - 2.5f).coerceAtLeast(11.5f).sp,
                                            lineHeight = 19.sp
                                        ),
                                        color = palette.onBackground
                                    )
                                }
                            }
                        }
                    }
                    is MdBlock.Image -> {
                        var imgLoadFailed by remember(block.source) { mutableStateOf(false) }
                        val clickTarget = block.linkUrl
                            ?: block.source.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
                            ?: clipUrl
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!imgLoadFailed) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(palette.surface)
                                        .clickable { onOpenImage(block.source, clickTarget) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = buildReaderImageRequest(context, block.source, clipUrl),
                                        contentDescription = block.alt,
                                        contentScale = ContentScale.Fit,
                                        onError = { imgLoadFailed = true },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 64.dp, max = 520.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.surface,
                                    border = BorderStroke(1.dp, palette.divider),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (!clickTarget.isNullOrBlank()) {
                                                Modifier.clickable { onOpenUrl(clickTarget) }
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Language,
                                            contentDescription = null,
                                            tint = palette.secondaryText,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = block.alt.takeIf { it.isNotBlank() && !it.equals("image", true) }
                                                ?.let { "Image unavailable: $it" }
                                                ?: "Image unavailable — tap to open",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.secondaryText,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            val hasCaption = block.alt.isNotBlank() && !block.alt.equals("image", ignoreCase = true)
                            val hasLinkedTarget = !block.linkUrl.isNullOrBlank() && hasMediaViewer
                            if (hasCaption || hasLinkedTarget) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (hasCaption) {
                                        Text(
                                            text = block.alt,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontStyle = FontStyle.Italic,
                                            color = palette.secondaryText,
                                            modifier = Modifier.weight(1f)
                                        )
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }
                                    val targetLink = block.linkUrl
                                    if (hasLinkedTarget && targetLink != null) {
                                        Text(
                                            text = "Open link ↗",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.onBackground,
                                            textDecoration = TextDecoration.Underline,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { onOpenUrl(targetLink) }
                                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    is MdBlock.Table -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.surface,
                            border = BorderStroke(1.dp, palette.divider),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    block.headers.forEach { header ->
                                        Text(
                                            text = header,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.onBackground,
                                            modifier = Modifier.width(120.dp)
                                        )
                                    }
                                }
                                HorizontalDivider(color = palette.divider)
                                block.rows.forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        row.forEach { cell ->
                                            Text(
                                                text = cell,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.onBackground,
                                                modifier = Modifier.width(120.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    MdBlock.Divider -> HorizontalDivider(color = palette.divider)
                }
            }
        }
    }
}

@Composable
internal fun ReaderPill(
    label: String,
    icon: ImageVector,
    palette: ReaderPalette,
    emphasized: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (emphasized) palette.onBackground else palette.surface,
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) palette.background else palette.onBackground,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                color = if (emphasized) palette.background else palette.onBackground
            )
        }
    }
}
