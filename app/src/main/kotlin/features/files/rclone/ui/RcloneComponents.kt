package com.amresalehin.emre.files.rclone

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import com.amresalehin.emre.core.media.formatBytes
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.files.explorer.fastScrollInitialLabel
import com.amresalehin.emre.files.explorer.resolveFileTypeIcon
import com.amresalehin.emre.gallery.home.FastScrollSection
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.CircularProgressIndicator

private const val MAX_PREVIEW_IMAGE_BYTES = 25L * 1024L * 1024L
private const val MAX_PREVIEW_VIDEO_BYTES = 512L * 1024L * 1024L

internal fun providerIconFor(type: String): ImageVector = RcloneIcons.forProvider(type)

internal fun displayNameForRemoteType(type: String): String =
    RcloneProviderPresets.ALL.firstOrNull { it.type.equals(type, ignoreCase = true) }?.displayName
        ?: type.uppercase(Locale.ROOT)

internal fun entryIconFor(entry: RcloneEntry): ImageVector = resolveFileTypeIcon(
    name = entry.name,
    mimeType = entry.mimeType,
    isDir = entry.isDir,
    isImage = entry.isImage,
    isVideo = entry.isVideo,
    isAudio = entry.isAudio
)

internal fun canLoadRemotePreview(entry: RcloneEntry, serveInstance: RcloneServeInstance?): Boolean {
    if (serveInstance == null || entry.isDir) return false
    return when {
        entry.isImage -> entry.size <= 0L || entry.size <= MAX_PREVIEW_IMAGE_BYTES
        entry.isVideo -> entry.size <= 0L || entry.size <= MAX_PREVIEW_VIDEO_BYTES
        else -> false
    }
}

internal fun isValidRcloneEntryName(rawName: String, unchangedName: String? = null): Boolean {
    val clean = rawName.trim()
    return clean.isNotEmpty() &&
        clean != "." &&
        clean != ".." &&
        !clean.contains('/') &&
        !clean.contains('\\') &&
        (unchangedName == null || clean != unchangedName)
}

internal fun filterAndSortRcloneEntries(
    entries: List<RcloneEntry>,
    searchQuery: String,
    sortOrder: RcloneSortOrder
): List<RcloneEntry> {
    val q = searchQuery.trim()
    if (q.isEmpty() && sortOrder == RcloneSortOrder.NAME_ASC) {
        return entries
    }
    val base = if (q.isEmpty()) entries else entries.filter { it.name.contains(q, ignoreCase = true) }
    val comparator = when (sortOrder) {
        RcloneSortOrder.NAME_ASC -> compareByDescending<RcloneEntry> { it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        RcloneSortOrder.NAME_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending(String.CASE_INSENSITIVE_ORDER) { it.name }
        RcloneSortOrder.SIZE_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending { it.size }
        RcloneSortOrder.MODIFIED_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending { it.modTime }
    }
    return base.sortedWith(comparator)
}

internal fun buildRcloneFastScrollSections(
    entries: List<RcloneEntry>,
    sortOrder: RcloneSortOrder
): List<FastScrollSection> {
    if (sortOrder != RcloneSortOrder.NAME_ASC && sortOrder != RcloneSortOrder.NAME_DESC) {
        return emptyList()
    }
    val result = ArrayList<FastScrollSection>()
    var lastLabel: String? = null
    entries.forEachIndexed { idx, entry ->
        val label = fastScrollInitialLabel(entry.name)
        if (label != lastLabel) {
            result += FastScrollSection(itemIndex = idx, label = label)
            lastLabel = label
        }
    }
    return result
}

@Composable
internal fun RcloneTopBar(
    state: RcloneScreenState,
    currentRemoteServer: RcloneServeInstance?,
    onBack: () -> Unit,
    transferProgressLabel: String? = null,
    onCancelTransfer: (() -> Unit)? = null
) {
    val activeRemote = state.activeRemote
    val currentRemotePath = state.currentRemotePath
    val inSelectionMode = state.inSelectionMode

    val topTitle = when {
        inSelectionMode -> "${state.selectedEntryPaths.size} selected"
        activeRemote != null -> {
            val sub = currentRemotePath.substringAfterLast('/')
            if (sub.isNotBlank()) sub else activeRemote.name
        }
        state.activeTab == RcloneTab.REMOTES -> "Rclone"
        else -> state.activeTab.label
    }
    val topSubtitle = when {
        inSelectionMode -> activeRemote?.name
        activeRemote != null && currentRemoteServer != null ->
            "${activeRemote.name}:/$currentRemotePath · Streaming"
        activeRemote != null -> "${activeRemote.name}:/$currentRemotePath"
        state.activeTab == RcloneTab.REMOTES && state.versionInfo != null ->
            "${state.remotes.size} remotes · ${state.versionInfo!!.version}"
        state.activeTab == RcloneTab.TRANSFERS -> "${state.savedTasks.size} saved tasks"
        !state.isAvailable -> "Runtime not built"
        else -> null
    }

    val showSearch = !inSelectionMode && (activeRemote != null || state.activeTab == RcloneTab.REMOTES)

    FileToolFloatingTopBar(
        title = topTitle,
        subtitle = topSubtitle,
        onBack = {
            if (inSelectionMode) {
                state.selectedEntryPaths = emptySet()
            } else if (activeRemote != null) {
                state.navigateUpFromBrowser()
            } else {
                onBack()
            }
        },
        searchQuery = if (showSearch) state.searchQuery else null,
        onSearchQueryChange = if (showSearch) { q -> state.searchQuery = q } else null,
        searchPlaceholder = if (activeRemote != null) "Search files…" else "Search remotes…",
        actions = {
            when {
                inSelectionMode && activeRemote != null -> {
                    val allSelected = state.entries.isNotEmpty() && state.selectedEntryPaths.size >= state.entries.size
                    IconButton(onClick = { state.toggleSelectAll() }) {
                        Icon(
                            imageVector = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                            contentDescription = if (allSelected) "Deselect all" else "Select all",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                activeRemote != null -> {
                    if (currentRemoteServer != null) {
                        IconButton(onClick = {
                            state.stopRemoteServe(activeRemote.name, "Stopped local stream for ${activeRemote.name}")
                        }) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop local stream", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Box {
                        IconButton(onClick = { state.showSortMenu = true }) {
                            Icon(Icons.Default.SortByAlpha, contentDescription = "Sort", tint = MaterialTheme.colorScheme.onSurface)
                        }
                        DropdownMenu(expanded = state.showSortMenu, onDismissRequest = { state.showSortMenu = false }) {
                            RcloneSortOrder.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = { Text(order.label) },
                                    trailingIcon = if (state.sortOrder == order) {
                                        { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    onClick = { state.selectSortOrder(order) }
                                )
                            }
                        }
                    }
                    IconButton(onClick = { state.isGridView = !state.isGridView }) {
                        Icon(
                            imageVector = if (state.isGridView) Icons.Default.ViewAgenda else Icons.Default.GridView,
                            contentDescription = if (state.isGridView) "List view" else "Grid view",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = { state.loadRemoteDirectory(activeRemote, currentRemotePath, forceRefresh = true) }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurface)
                    }
                }

                else -> {
                    IconButton(onClick = { state.loadRemotes() }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            if (!transferProgressLabel.isNullOrBlank() && onCancelTransfer != null) {
                Surface(
                    onClick = onCancelTransfer,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .height(30.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.6.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = transferProgressLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum"
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    )
}

@Composable
internal fun RcloneSheetActionRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

/**
 * Floating capsule bottom navigation bar matching Emre's monochrome [TreeBottomNavigationBar] design.
 */
@Composable
internal fun RcloneBottomNavigationBar(
    activeTab: RcloneTab,
    onSelectTab: (RcloneTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("rclone_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RcloneTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
                    label = "rclone_nav_item_press"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelectTab(tab) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("rclone_nav_${tab.label.lowercase(Locale.ROOT)}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (selected) 52.dp else 36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        androidx.compose.foundation.layout.Spacer(Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun RcloneActiveTransferBanner(
    transfer: RcloneActiveTransfer,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = transfer.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    val detail = buildString {
                        if (transfer.totalBytes > 0L) {
                            append(formatBytes(transfer.bytes))
                            append(" / ")
                            append(formatBytes(transfer.totalBytes))
                        } else if (transfer.totalTransfers > 0) {
                            append("${transfer.transfers}/${transfer.totalTransfers} files")
                        } else {
                            append("Preparing…")
                        }
                        if (transfer.speedBytesPerSec > 1.0) {
                            append(" · ")
                            append(formatBytes(transfer.speedBytesPerSec.toLong()))
                            append("/s")
                        }
                    }
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = "Cancel transfer", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
            }
            if (transfer.totalBytes > 0L || transfer.totalTransfers > 0) {
                LinearProgressIndicator(
                    progress = { transfer.fraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                )
            }
        }
    }
}

@Composable
internal fun RcloneUnavailableBanner(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "libemre_rclone.so unavailable",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Run scripts/build_rclone_android.sh before assembling to bundle Rclone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
