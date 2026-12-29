package com.amresalehin.emre.bookmarks

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Emre-Style quick-action bottom sheet for a bookmark card/row on the Library feed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookmarkQuickActionSheet(
    clip: WebClipRecord,
    hasLists: Boolean,
    onDismiss: () -> Unit,
    onToggleRead: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onEditTags: () -> Unit,
    onAssignLists: () -> Unit,
    onOpenBrowser: ((String) -> Unit)?,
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
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${clip.domain} • ${clip.readingMinutes} min",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }

            // Card 1: Triage actions
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BookmarkSheetActionRow(
                        label = if (clip.isRead) "Mark as unread" else "Mark as read",
                        icon = Icons.Outlined.CheckCircle,
                        onClick = { onToggleRead(); onDismiss() }
                    )
                    SheetDivider()
                    BookmarkSheetActionRow(
                        label = if (clip.isPinned) "Unpin" else "Pin to top",
                        icon = Icons.Filled.PushPin,
                        onClick = { onTogglePin(); onDismiss() }
                    )
                    SheetDivider()
                    BookmarkSheetActionRow(
                        label = if (clip.isArchived) "Unarchive" else "Archive",
                        icon = if (clip.isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                        onClick = { onToggleArchive(); onDismiss() }
                    )
                }
            }

            // Card 2: Organize & Share
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BookmarkSheetActionRow(
                        label = "Edit tags",
                        icon = Icons.Filled.LocalOffer,
                        onClick = { onDismiss(); onEditTags() }
                    )
                    if (hasLists) {
                        SheetDivider()
                        BookmarkSheetActionRow(
                            label = "Assign to list",
                            icon = Icons.Outlined.Folder,
                            onClick = { onDismiss(); onAssignLists() }
                        )
                    }
                    if (!clip.url.isNullOrBlank()) {
                        SheetDivider()
                        BookmarkSheetActionRow(
                            label = "Open original",
                            icon = Icons.AutoMirrored.Filled.OpenInNew,
                            onClick = {
                                onDismiss()
                                val url = clip.url
                                if (onOpenBrowser != null) {
                                    onOpenBrowser(url)
                                } else {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                            }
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
                                    putExtra(Intent.EXTRA_TEXT, "${clip.title}\n${clip.url}")
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share bookmark"))
                                }
                            }
                        )
                    }
                }
            }

            // Card 3: Destructive
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                BookmarkSheetActionRow(
                    label = "Move to bin",
                    icon = Icons.Outlined.Delete,
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { onDismiss(); onMoveToTrash() }
                )
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
internal fun BookmarkSheetActionRow(
    label: String,
    icon: ImageVector,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    trailingText: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = 0.45f),
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (enabled) tint else tint.copy(alpha = 0.45f),
            modifier = Modifier.weight(1f)
        )
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun SheetDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 14.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    )
}
