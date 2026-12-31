package com.amresalehin.emre.files.telegram

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import kotlinx.coroutines.launch
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.files.telegram.TelegramChatKind
import com.amresalehin.emre.files.telegram.TelegramDriveFileUtils
import com.amresalehin.emre.files.telegram.TelegramDriveItem
import com.amresalehin.emre.files.telegram.TelegramFileCategory
import com.amresalehin.emre.files.telegram.TelegramLinkableChat
import com.amresalehin.emre.gallery.albums.CollectionTile
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar

/**
 * Emre File Explorer Home-style landing dashboard for Telegram Drive.
 * Uses Emre's native monochrome storage cards and [CollectionTile] grids—zero pill-row clutter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramDriveHomeDashboard(
    homeSummary: TelegramHomeSummary,
    allFoldersCount: Int,
    telegramChats: List<TelegramLinkableChat>,
    isVaultUnlocked: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenSavedMessages: () -> Unit,
    onOpenPrivateVault: () -> Unit,
    onLockVault: () -> Unit,
    onOpenChatKind: (TelegramChatKind) -> Unit,
    onOpenChat: (TelegramLinkableChat) -> Unit,
    onOpenCategory: (TelegramFileFilter) -> Unit,
    onBackupPhone: () -> Unit,
    onOpenFreeUpSpace: () -> Unit,
    recentFiles: List<TelegramRecentFile> = emptyList(),
    onOpenRecentFile: (TelegramRecentFile) -> Unit = {},
    onAutoOrganize: () -> Unit = {},
    smartFilters: List<TelegramSmartFilter> = emptyList(),
    smartFilterCounts: Map<String, Int> = emptyMap(),
    onOpenSmartFilter: (TelegramSmartFilter) -> Unit = {},
    onAddSmartFilter: () -> Unit = {},
    onDeleteSmartFilter: (String) -> Unit = {},
    onOpenUnifiedAccounts: () -> Unit = {},
    trashCount: Int = 0,
    onOpenTrash: () -> Unit = {},
    onOpenUrlFetch: () -> Unit = {},
    onOpenNewNote: () -> Unit = {},
    onOpenVoiceMemo: () -> Unit = {},
    onSaveClipboard: () -> Unit = {},
    onOpenRclonePull: () -> Unit = {},
    onOpenWatchedFolders: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier
) {
    val totalFiles = homeSummary.totalFiles
    val totalBytes = homeSummary.totalBytes
    val visibleChats = remember(telegramChats) { telegramChats.filterNot { it.isHidden } }
    val dmCount = remember(visibleChats) { visibleChats.count { it.kind == TelegramChatKind.DM } }
    val groupCount = remember(visibleChats) { visibleChats.count { it.kind == TelegramChatKind.GROUP } }
    val channelCount = remember(visibleChats) { visibleChats.count { it.kind == TelegramChatKind.CHANNEL } }
    val pinnedChats = remember(visibleChats) { visibleChats.filter { it.isPinned } }

    fun formatTileCount(cat: TelegramFileCategory): String {
        val stats = homeSummary.categoryCounts[cat]
        return if (stats != null && stats.itemCount > 0) {
            "${stats.itemCount} · ${TelegramDriveFileUtils.formatSize(stats.totalBytes)}"
        } else {
            "0 items"
        }
    }

    val flingBehavior = rememberGalleryFlingBehavior()
    val coroutineScope = rememberCoroutineScope()
    val showBackToTop by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 1 }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        indicator = {},
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. Storage Section (matching FilesRootDashboard)
            item(key = "tg_home_storage_hdr") {
                SectionLabel("Storage")
            }
            item(key = "tg_home_saved_messages") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    tonalElevation = 2.dp,
                    shadowElevation = 3.5.dp,
                    onClick = onOpenSavedMessages,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = TelegramDriveIcons.TelegramLogo,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Saved Messages",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                text = "$totalFiles file${if (totalFiles == 1) "" else "s"} · ${TelegramDriveFileUtils.formatSize(totalBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                        Icon(
                            imageVector = Icons.Outlined.KeyboardArrowRight,
                            contentDescription = "Open Saved Messages",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            item(key = "tg_home_vault") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    onClick = onOpenPrivateVault,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isVaultUnlocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Private Vault",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = if (isVaultUnlocked) "Unlocked" else "Locked",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        if (isVaultUnlocked) {
                            TextButton(onClick = onLockVault) {
                                Text("Lock")
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.KeyboardArrowRight,
                                contentDescription = "Open Private Vault",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // 1b. Compact Recent Files & Playback Resume Strip
            if (recentFiles.isNotEmpty()) {
                item(key = "tg_home_recent_hdr") {
                    SectionLabel("Recent")
                }
                item(key = "tg_home_recent_strip") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(recentFiles, key = { "recent_${it.parentChatId}_${it.fileId}" }) { recent ->
                            val resumeLabel = when {
                                recent.resumePositionMs > 1_000L ->
                                    "Resume ${TelegramDriveFileUtils.formatDurationCompact(recent.resumePositionMs)}"
                                recent.resumePage > 0 ->
                                    if (recent.totalPages > 0) "Page ${recent.resumePage + 1}/${recent.totalPages}" else "Page ${recent.resumePage + 1}"
                                else -> TelegramDriveFileUtils.formatSize(recent.size)
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                onClick = { onOpenRecentFile(recent) },
                                modifier = Modifier.width(152.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.History,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = recent.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Text(
                                            text = resumeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            }

            // 1c. Smart Virtual Folders Strip (always accessible with + New)
            item(key = "tg_home_smart_filters_hdr") {
                SectionLabel("Smart Folders")
            }
            item(key = "tg_home_smart_filters_strip") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item(key = "sf_add_new") {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            onClick = onAddSmartFilter
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Add,
                                    contentDescription = "New Smart Folder",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "New",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    items(smartFilters.filter { it.pinnedToHome }, key = { "sf_${it.id}" }) { sf ->
                        val count = smartFilterCounts[sf.id]
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            onClick = { onOpenSmartFilter(sf) }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (count != null) "${sf.name} · $count" else sf.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                                IconButton(
                                    onClick = { onDeleteSmartFilter(sf.id) },
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Remove",
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Pinned Chats Section (when user pins specific chats/channels to Home)
            if (pinnedChats.isNotEmpty()) {
                item(key = "tg_home_pinned_hdr") {
                    SectionLabel("Pinned")
                }
                item(key = "tg_home_pinned_grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        pinnedChats.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { chat ->
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                        onClick = { onOpenChat(chat) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            TelegramAccountAvatar(
                                                photoPath = chat.photoPath,
                                                label = chat.title,
                                                size = 36.dp,
                                                fallbackIcon = iconForChatKind(chat.kind)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = chat.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                                Text(
                                                    text = chat.typeLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                                if (pair.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // 3. Telegram Sources Section (Chats, Groups, Channels, Folders)
            item(key = "tg_home_sources_hdr") {
                SectionLabel("Telegram")
            }
            item(key = "tg_home_sources_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Chats",
                            count = if (dmCount > 0) "$dmCount chat${if (dmCount == 1) "" else "s"}" else "Direct messages",
                            icon = Icons.Outlined.Person,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenChatKind(TelegramChatKind.DM) },
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Groups",
                            count = if (groupCount > 0) "$groupCount group${if (groupCount == 1) "" else "s"}" else "Group chats",
                            icon = Icons.Outlined.FolderOpen,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenChatKind(TelegramChatKind.GROUP) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Channels",
                            count = if (channelCount > 0) "$channelCount channel${if (channelCount == 1) "" else "s"}" else "Channels",
                            icon = Icons.Outlined.Layers,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenChatKind(TelegramChatKind.CHANNEL) },
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Folders",
                            count = if (allFoldersCount > 0) "$allFoldersCount folder${if (allFoldersCount == 1) "" else "s"}" else "My folders",
                            icon = Icons.Outlined.Folder,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenSavedMessages,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 4. Categories Section (matching File Explorer Home tiles)
            item(key = "tg_home_categories_hdr") {
                SectionLabel("Categories")
            }
            item(key = "tg_home_categories_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Photos",
                            count = formatTileCount(TelegramFileCategory.PHOTOS),
                            icon = Icons.Outlined.Image,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.PHOTOS) },
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Videos",
                            count = formatTileCount(TelegramFileCategory.VIDEOS),
                            icon = Icons.Outlined.Videocam,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.VIDEOS) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Audio",
                            count = formatTileCount(TelegramFileCategory.AUDIO),
                            icon = Icons.Outlined.Audiotrack,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.AUDIO) },
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Documents",
                            count = formatTileCount(TelegramFileCategory.DOCUMENTS),
                            icon = Icons.Outlined.Description,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.DOCUMENTS) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "APKs",
                            count = formatTileCount(TelegramFileCategory.APKS),
                            icon = Icons.Outlined.Apps,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.APKS) },
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Archives",
                            count = formatTileCount(TelegramFileCategory.ARCHIVES),
                            icon = Icons.Outlined.Archive,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.ARCHIVES) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val offlineLabel = if (homeSummary.offlinePinnedCount > 0) {
                            "${homeSummary.offlinePinnedCount} · ${TelegramDriveFileUtils.formatSize(homeSummary.offlinePinnedBytes)}"
                        } else {
                            "0 items"
                        }
                        CollectionTile(
                            title = "Offline",
                            count = offlineLabel,
                            icon = Icons.Outlined.CheckCircle,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.OFFLINE) },
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Vault",
                            count = "Encrypted",
                            icon = Icons.Outlined.Lock,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onOpenCategory(TelegramFileFilter.ENCRYPTED) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 5. Tools Section
            item(key = "tg_home_tools_hdr") {
                SectionLabel("Tools")
            }
            item(key = "tg_home_tools_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Backup Phone",
                            count = "One-tap sync",
                            icon = Icons.Outlined.Refresh,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onBackupPhone,
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Free Up Space",
                            count = "Storage manager",
                            icon = Icons.Outlined.CleaningServices,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenFreeUpSpace,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Auto-Organize",
                            count = "Virtual sort",
                            icon = Icons.Outlined.AutoAwesome,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onAutoOrganize,
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Trash",
                            count = if (trashCount > 0) "$trashCount" else "Empty",
                            icon = Icons.Outlined.Delete,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenTrash,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Fetch URL",
                            count = "Direct to cloud",
                            icon = Icons.Outlined.Share,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenUrlFetch,
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "New Note",
                            count = "Markdown / Text",
                            icon = Icons.Outlined.Edit,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenNewNote,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Voice Memo",
                            count = "Record to cloud",
                            icon = Icons.Outlined.Audiotrack,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenVoiceMemo,
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Clipboard Save",
                            count = "Text or URL",
                            icon = Icons.Outlined.ContentCopy,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onSaveClipboard,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "Pull Rclone",
                            count = "Remote → Cloud",
                            icon = Icons.Outlined.KeyboardArrowDown,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenRclonePull,
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Watched Folders",
                            count = "Two-Way",
                            icon = Icons.Outlined.Refresh,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenWatchedFolders,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CollectionTile(
                            title = "All Accounts",
                            count = "Unified",
                            icon = Icons.Outlined.Person,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onOpenUnifiedAccounts,
                            modifier = Modifier.weight(1f)
                        )
                        CollectionTile(
                            title = "Clipboard Drop",
                            count = "One-tap",
                            icon = Icons.Outlined.Description,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = onSaveClipboard,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
        CollectionBackToTopButton(
            visible = showBackToTop,
            onClick = { coroutineScope.launch { listState.scrollToItem(0) } },
            bottomPadding = 96.dp
        )
    }
}

/**
 * Folder-style list screen for Chats, Groups, or Channels.
 * Every Telegram chat appears as a folder by default; Hide/Unlink and Pin to Home are 1-tap menu choices.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramChatFolderListView(
    kind: TelegramChatKind,
    chats: List<TelegramLinkableChat>,
    searchQuery: String,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenChat: (TelegramLinkableChat) -> Unit,
    onTogglePin: (TelegramLinkableChat) -> Unit,
    onHideChat: (TelegramLinkableChat) -> Unit,
    onUnhideChat: (TelegramLinkableChat) -> Unit,
    chatSyncModeFor: (Long) -> TelegramChatSyncMode = { TelegramChatSyncMode.ALL },
    onCycleSyncMode: ((TelegramLinkableChat) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showHidden by remember(kind) { mutableStateOf(false) }

    val matchingKind = remember(chats, kind) { chats.filter { it.kind == kind } }
    val hiddenCount = remember(matchingKind) { matchingKind.count { it.isHidden } }
    val visibleList = remember(matchingKind, showHidden, searchQuery) {
        val q = searchQuery.trim().lowercase()
        matchingKind
            .filter { showHidden || !it.isHidden }
            .filter { q.isEmpty() || it.title.lowercase().contains(q) }
    }

    val listState = remember(kind) { LazyListState() }
    val flingBehavior = rememberGalleryFlingBehavior()
    val sections = remember(visibleList) {
        val result = ArrayList<FastScrollSection>()
        var last: String? = null
        visibleList.forEachIndexed { idx, chat ->
            val ch = chat.title.trim().firstOrNull()?.uppercaseChar() ?: '#'
            val label = if (ch.isLetter()) ch.toString() else "#"
            if (label != last) {
                result += FastScrollSection(itemIndex = idx, label = label)
                last = label
            }
        }
        result
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        indicator = {},
        modifier = modifier.fillMaxSize()
    ) {
        if (visibleList.isEmpty()) {
            if (isRefreshing && searchQuery.isBlank() && hiddenCount == 0) {
                Box(modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank()) {
                                "No matching ${kind.label.lowercase()}"
                            } else {
                                "No ${kind.label.lowercase()} found"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (hiddenCount > 0 && !showHidden) {
                            TextButton(onClick = { showHidden = true }) {
                                Text("Show $hiddenCount hidden")
                            }
                        }
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    flingBehavior = flingBehavior,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (hiddenCount > 0) {
                        item(key = "hidden_toggle") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${visibleList.size} ${kind.label.lowercase()}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (showHidden) "Hide unlinked" else "Show $hiddenCount hidden",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { showHidden = !showHidden }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    items(visibleList, key = { "chat_${it.chatId}" }) { chat ->
                        var menuOpen by remember { mutableStateOf(false) }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            onClick = { onOpenChat(chat) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TelegramAccountAvatar(
                                    photoPath = if (chat.isHidden) null else chat.photoPath,
                                    label = chat.title,
                                    size = 40.dp,
                                    fallbackIcon = if (chat.isHidden) Icons.Outlined.VisibilityOff else iconForChatKind(chat.kind)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = chat.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        if (chat.isPinned) {
                                            Icon(
                                                imageVector = Icons.Outlined.Star,
                                                contentDescription = "Pinned",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    val syncMode = chatSyncModeFor(chat.chatId)
                                    Text(
                                        text = buildString {
                                            append(chat.typeLabel)
                                            if (chat.isHidden) append(" · Hidden")
                                            else if (chat.isPinned) append(" · Pinned to Home")
                                            if (syncMode != TelegramChatSyncMode.ALL) append(" · ${syncMode.label}")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                                Box {
                                    IconButton(
                                        onClick = { menuOpen = true },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.MoreVert,
                                            contentDescription = "Chat options",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = menuOpen,
                                        onDismissRequest = { menuOpen = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(if (chat.isPinned) "Unpin from Home" else "Pin to Home") },
                                            onClick = {
                                                menuOpen = false
                                                onTogglePin(chat)
                                            }
                                        )
                                        if (onCycleSyncMode != null) {
                                            val curMode = chatSyncModeFor(chat.chatId)
                                            DropdownMenuItem(
                                                text = { Text("Sync: ${curMode.label} → ${curMode.next().label}") },
                                                onClick = {
                                                    menuOpen = false
                                                    onCycleSyncMode(chat)
                                                }
                                            )
                                        }
                                        if (chat.isHidden) {
                                            DropdownMenuItem(
                                                text = { Text("Restore / Show") },
                                                onClick = {
                                                    menuOpen = false
                                                    onUnhideChat(chat)
                                                }
                                            )
                                        } else {
                                            DropdownMenuItem(
                                                text = { Text("Hide / Unlink") },
                                                onClick = {
                                                    menuOpen = false
                                                    onHideChat(chat)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HomeFastScrollbar(
                    listState = listState,
                    topContentPadding = 6.dp,
                    bottomContentPadding = 112.dp,
                    thumbColor = MaterialTheme.colorScheme.primary,
                    sections = sections,
                    previewSections = sections
                )
                val chatScope = rememberCoroutineScope()
                val showChatBackToTop by remember(listState) {
                    derivedStateOf { listState.firstVisibleItemIndex > 2 }
                }
                CollectionBackToTopButton(
                    visible = showChatBackToTop,
                    onClick = { chatScope.launch { listState.scrollToItem(0) } },
                    bottomPadding = 96.dp
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 2.dp)
    )
}

private fun iconForChatKind(kind: TelegramChatKind): ImageVector = when (kind) {
    TelegramChatKind.DM -> Icons.Outlined.Person
    TelegramChatKind.GROUP -> Icons.Outlined.FolderOpen
    TelegramChatKind.CHANNEL -> Icons.Outlined.Layers
}
