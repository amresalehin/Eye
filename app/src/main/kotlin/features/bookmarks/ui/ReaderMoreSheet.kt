package com.amresalehin.emre.bookmarks

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * Clean, floating Emre-Style bottom action bar for Reader View (5 core actions),
 * replacing the old 14-pill horizontal scroll ribbon.
 */
@Composable
internal fun ReaderBottomActionBar(
    clip: WebClipRecord,
    palette: ReaderPalette,
    onToggleRead: () -> Unit,
    onTogglePin: () -> Unit,
    onHighlight: () -> Unit,
    onEditTags: () -> Unit,
    onPrimaryExternal: () -> Unit,
    primaryExternalLabel: String,
    primaryExternalIcon: ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = palette.surface,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, palette.divider),
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ReaderBottomBarButton(
                label = if (clip.isRead) "Read" else "Unread",
                icon = Icons.Outlined.CheckCircle,
                active = clip.isRead,
                palette = palette,
                onClick = onToggleRead,
                modifier = Modifier.weight(1f)
            )
            ReaderBottomBarButton(
                label = if (clip.isPinned) "Pinned" else "Pin",
                icon = Icons.Filled.PushPin,
                active = clip.isPinned,
                palette = palette,
                onClick = onTogglePin,
                modifier = Modifier.weight(1f)
            )
            ReaderBottomBarButton(
                label = "Highlight",
                icon = Icons.Outlined.Edit,
                active = false,
                palette = palette,
                onClick = onHighlight,
                modifier = Modifier.weight(1f)
            )
            ReaderBottomBarButton(
                label = "Tags",
                icon = Icons.Filled.LocalOffer,
                active = clip.tags.isNotEmpty(),
                palette = palette,
                onClick = onEditTags,
                modifier = Modifier.weight(1f)
            )
            ReaderBottomBarButton(
                label = primaryExternalLabel,
                icon = primaryExternalIcon,
                active = false,
                palette = palette,
                onClick = onPrimaryExternal,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ReaderBottomBarButton(
    label: String,
    icon: ImageVector,
    active: Boolean,
    palette: ReaderPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .height(26.dp)
                .width(if (active) 44.dp else 32.dp)
                .clip(CircleShape)
                .background(if (active) palette.onBackground else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) palette.background else palette.onBackground,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) palette.onBackground else palette.secondaryText,
            maxLines = 1
        )
    }
}

/**
 * Grouped Emre-Style More bottom sheet inside Reader View holding secondary AI, archive,
 * organization, and maintenance tools without cluttering the reading surface.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderMoreSheet(
    clip: WebClipRecord,
    isTrashed: Boolean,
    hasLists: Boolean,
    hasVisualMedia: Boolean,
    isGitHubRepo: Boolean,
    isEnrichingAi: Boolean,
    isRefreshing: Boolean,
    isCapturingScreenshot: Boolean,
    isCheckingWayback: Boolean,
    isEnrichingGitHub: Boolean,
    onDismiss: () -> Unit,
    onAskEmre: () -> Unit,
    onAiEnrich: () -> Unit,
    onNote: () -> Unit,
    onEditLists: () -> Unit,
    onEditTags: () -> Unit,
    onToggleArchive: () -> Unit,
    onRefresh: () -> Unit,
    onScreenshot: () -> Unit,
    onOpenVisualStack: (() -> Unit)?,
    onOpenOriginal: (String) -> Unit,
    onOpenOfflineArchive: (String) -> Unit,
    onCheckWayback: (String) -> Unit,
    onEnrichGitHub: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Card 1: AI & Reading Tools
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BookmarkSheetActionRow(
                        label = "Ask Emre",
                        icon = Icons.Outlined.AutoAwesome,
                        onClick = { onDismiss(); onAskEmre() }
                    )
                    if (!isTrashed) {
                        SheetDivider()
                        BookmarkSheetActionRow(
                            label = if (isEnrichingAi) "Enriching with AI…" else "AI enrich",
                            icon = Icons.Outlined.AutoAwesome,
                            enabled = !isEnrichingAi,
                            onClick = { onDismiss(); onAiEnrich() }
                        )
                    }
                    if (hasVisualMedia && onOpenVisualStack != null) {
                        SheetDivider()
                        BookmarkSheetActionRow(
                            label = "Visual media stack",
                            icon = Icons.Outlined.PhotoLibrary,
                            onClick = { onDismiss(); onOpenVisualStack() }
                        )
                    }
                }
            }

            // Card 2: Organize
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BookmarkSheetActionRow(
                        label = "Personal note",
                        icon = Icons.Filled.Notes,
                        onClick = { onDismiss(); onNote() }
                    )
                    SheetDivider()
                    BookmarkSheetActionRow(
                        label = "Edit tags",
                        icon = Icons.Filled.LocalOffer,
                        trailingText = if (clip.tags.isNotEmpty()) "${clip.tags.size}" else null,
                        onClick = { onDismiss(); onEditTags() }
                    )
                    if (hasLists) {
                        SheetDivider()
                        BookmarkSheetActionRow(
                            label = "Assign to list",
                            icon = Icons.Outlined.Folder,
                            trailingText = if (clip.listIds.isNotEmpty()) "${clip.listIds.size}" else null,
                            onClick = { onDismiss(); onEditLists() }
                        )
                    }
                    if (!isTrashed) {
                        SheetDivider()
                        BookmarkSheetActionRow(
                            label = if (clip.isArchived) "Unarchive" else "Archive",
                            icon = if (clip.isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                            onClick = { onDismiss(); onToggleArchive() }
                        )
                    }
                }
            }

            // Card 3: Source & Archive
            val clipUrl = clip.url
            val offlinePath = clip.archivePath?.takeIf { File(it).exists() }
            if (!clipUrl.isNullOrBlank() || offlinePath != null) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        var needsDivider = false
                        if (!clipUrl.isNullOrBlank()) {
                            BookmarkSheetActionRow(
                                label = "Open in browser",
                                icon = Icons.AutoMirrored.Filled.OpenInNew,
                                onClick = { onDismiss(); onOpenOriginal(clipUrl) }
                            )
                            SheetDivider()
                            BookmarkSheetActionRow(
                                label = "Share link",
                                icon = Icons.Outlined.Share,
                                onClick = {
                                    onDismiss()
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, clip.title)
                                        putExtra(Intent.EXTRA_TEXT, "${clip.title}\n$clipUrl")
                                    }
                                    runCatching {
                                        context.startActivity(Intent.createChooser(shareIntent, "Share bookmark"))
                                    }
                                }
                            )
                            SheetDivider()
                            BookmarkSheetActionRow(
                                label = if (isRefreshing) "Refreshing…" else "Refresh article",
                                icon = Icons.Outlined.Refresh,
                                enabled = !isRefreshing,
                                onClick = { onDismiss(); onRefresh() }
                            )
                            SheetDivider()
                            BookmarkSheetActionRow(
                                label = if (isCapturingScreenshot) "Capturing screenshot…" else "Capture screenshot",
                                icon = Icons.Filled.CameraAlt,
                                enabled = !isCapturingScreenshot,
                                onClick = { onDismiss(); onScreenshot() }
                            )
                            SheetDivider()
                            BookmarkSheetActionRow(
                                label = if (isCheckingWayback) "Checking Wayback…" else "Wayback Machine",
                                icon = Icons.Outlined.History,
                                enabled = !isCheckingWayback,
                                onClick = { onDismiss(); onCheckWayback(clipUrl) }
                            )
                            if (isGitHubRepo) {
                                SheetDivider()
                                BookmarkSheetActionRow(
                                    label = if (isEnrichingGitHub) "Fetching GitHub…" else "GitHub repo info",
                                    icon = Icons.Filled.Code,
                                    enabled = !isEnrichingGitHub,
                                    onClick = { onDismiss(); onEnrichGitHub() }
                                )
                            }
                            needsDivider = true
                        }
                        if (offlinePath != null) {
                            if (needsDivider) SheetDivider()
                            BookmarkSheetActionRow(
                                label = "Open offline archive",
                                icon = Icons.Outlined.Language,
                                onClick = { onDismiss(); onOpenOfflineArchive(offlinePath) }
                            )
                        }
                    }
                }
            }

            // Card 4: Destructive / Bin
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (isTrashed) {
                        BookmarkSheetActionRow(
                            label = "Restore from bin",
                            icon = Icons.Outlined.Restore,
                            onClick = { onDismiss(); onRestore() }
                        )
                        SheetDivider()
                        BookmarkSheetActionRow(
                            label = "Delete forever",
                            icon = Icons.Outlined.DeleteForever,
                            tint = MaterialTheme.colorScheme.error,
                            onClick = { onDismiss(); onDeleteForever() }
                        )
                    } else {
                        BookmarkSheetActionRow(
                            label = "Move to bin",
                            icon = Icons.Outlined.Delete,
                            tint = MaterialTheme.colorScheme.error,
                            onClick = { onDismiss(); onMoveToTrash() }
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}
