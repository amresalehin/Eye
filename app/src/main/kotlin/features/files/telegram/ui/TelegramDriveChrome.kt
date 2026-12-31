package com.amresalehin.emre.files.telegram

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import androidx.compose.runtime.collectAsState
import coil.compose.AsyncImage
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import com.amresalehin.emre.files.explorer.FileExplorerThumbnailFetcher
import com.amresalehin.emre.files.explorer.FilePreviewRequest
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import java.io.File
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.ui.unit.sp

internal enum class TelegramViewMode(val label: String) {
    LIST("List"),
    COMPACT("Compact"),
    GRID("Grid")
}

internal enum class TelegramSortOrder(val label: String) {
    DATE_DESC("Newest"),
    DATE_ASC("Oldest"),
    NAME_ASC("Name A-Z"),
    NAME_DESC("Name Z-A"),
    SIZE_DESC("Largest"),
    SIZE_ASC("Smallest")
}

internal enum class TelegramFileFilter(val label: String) {
    ALL("All"),
    FOLDERS("Folders"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    AUDIO("Audio"),
    DOCUMENTS("Docs"),
    APKS("APKs"),
    ARCHIVES("Archives"),
    RECENT("Recent"),
    OFFLINE("Offline"),
    ENCRYPTED("Vault")
}

internal fun applyTelegramViewOptions(
    items: List<TelegramDriveItem>,
    sortOrder: TelegramSortOrder,
    filter: TelegramFileFilter
): List<TelegramDriveItem> {
    val filtered = when (filter) {
        TelegramFileFilter.ALL -> items
        TelegramFileFilter.FOLDERS -> items.filterIsInstance<TelegramDriveItem.Folder>()
        TelegramFileFilter.PHOTOS -> items.filter {
            it is TelegramDriveItem.File &&
                TelegramDriveFileUtils.classifyFileCategory(it.name, it.mimeType) == TelegramFileCategory.PHOTOS
        }
        TelegramFileFilter.VIDEOS -> items.filter {
            it is TelegramDriveItem.File &&
                TelegramDriveFileUtils.classifyFileCategory(it.name, it.mimeType) == TelegramFileCategory.VIDEOS
        }
        TelegramFileFilter.AUDIO -> items.filter {
            it is TelegramDriveItem.File &&
                TelegramDriveFileUtils.classifyFileCategory(it.name, it.mimeType) == TelegramFileCategory.AUDIO
        }
        TelegramFileFilter.DOCUMENTS -> items.filter {
            it is TelegramDriveItem.File &&
                TelegramDriveFileUtils.classifyFileCategory(it.name, it.mimeType) == TelegramFileCategory.DOCUMENTS
        }
        TelegramFileFilter.APKS -> items.filter {
            it is TelegramDriveItem.File &&
                TelegramDriveFileUtils.classifyFileCategory(it.name, it.mimeType) == TelegramFileCategory.APKS
        }
        TelegramFileFilter.ARCHIVES -> items.filter {
            it is TelegramDriveItem.File &&
                TelegramDriveFileUtils.classifyFileCategory(it.name, it.mimeType) == TelegramFileCategory.ARCHIVES
        }
        TelegramFileFilter.RECENT -> {
            val cutoff = System.currentTimeMillis() - 14L * 24L * 60L * 60L * 1000L
            items.filter { it is TelegramDriveItem.File && it.createdAt >= cutoff }
        }
        TelegramFileFilter.OFFLINE -> items.filter {
            (it is TelegramDriveItem.File && it.isPinnedOffline) ||
                (it is TelegramDriveItem.Folder && it.isPinnedOffline)
        }
        TelegramFileFilter.ENCRYPTED -> items.filter {
            (it is TelegramDriveItem.File && it.isEncrypted) ||
                (it is TelegramDriveItem.Folder && it.isSecure)
        }
    }
    val folders = filtered.filterIsInstance<TelegramDriveItem.Folder>()
    val files = filtered.filterIsInstance<TelegramDriveItem.File>()
    val sortedFolders = when (sortOrder) {
        TelegramSortOrder.NAME_DESC -> folders.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
        TelegramSortOrder.DATE_ASC -> folders.sortedBy { it.createdAt }
        TelegramSortOrder.DATE_DESC -> folders.sortedByDescending { it.createdAt }
        else -> folders.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
    val sortedFiles = when (sortOrder) {
        TelegramSortOrder.DATE_DESC -> files.sortedByDescending { it.createdAt }
        TelegramSortOrder.DATE_ASC -> files.sortedBy { it.createdAt }
        TelegramSortOrder.NAME_ASC -> files.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        TelegramSortOrder.NAME_DESC -> files.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
        TelegramSortOrder.SIZE_DESC -> files.sortedByDescending { it.size }
        TelegramSortOrder.SIZE_ASC -> files.sortedBy { it.size }
    }
    return sortedFolders + sortedFiles
}

internal fun iconForTelegramFile(file: TelegramDriveItem.File): ImageVector {
    return when (TelegramDriveFileUtils.classifyFileCategory(file.name, file.mimeType)) {
        TelegramFileCategory.PHOTOS -> Icons.Outlined.Image
        TelegramFileCategory.VIDEOS -> Icons.Outlined.Videocam
        TelegramFileCategory.AUDIO -> Icons.Outlined.Audiotrack
        TelegramFileCategory.APKS -> Icons.Outlined.Apps
        TelegramFileCategory.ARCHIVES -> Icons.Outlined.Archive
        TelegramFileCategory.DOCUMENTS -> if (file.mimeType.equals("application/pdf", ignoreCase = true) ||
            file.name.endsWith(".pdf", ignoreCase = true)
        ) {
            Icons.Outlined.PictureAsPdf
        } else {
            Icons.Outlined.Description
        }
        TelegramFileCategory.OTHER -> Icons.Outlined.Description
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TelegramFloatingTopBar(
    title: String,
    isReady: Boolean,
    activeTab: TelegramDriveTab,
    selectedCount: Int,
    allSelected: Boolean = false,
    searchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onNavigateBack: () -> Unit,
    onSelectAll: () -> Unit,
    onOpenViewOptions: () -> Unit,
    onSync: () -> Unit,
    isLoading: Boolean = false,
    loadingBadgeText: String? = null,
    onBadgeClick: (() -> Unit)? = null,
    explorerTabCount: Int? = null,
    onOpenExplorerTabs: (() -> Unit)? = null,
    accountCount: Int = 1,
    activeAccountProfile: TelegramAccountProfile? = null,
    onOpenAccountSwitcher: (() -> Unit)? = null,
    pasteCount: Int = 0,
    pasteDescription: String = "Paste",
    onPasteClick: (() -> Unit)? = null,
    onPasteLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (searchExpanded && isReady && selectedCount == 0 && activeTab == TelegramDriveTab.DRIVE) {
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search Telegram Drive",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    )
                } else {
                    Text(
                        text = if (selectedCount > 0) "$selectedCount selected" else title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }

                if (isReady) {
                    if (selectedCount > 0) {
                        IconButton(onClick = onSelectAll) {
                            Icon(
                                imageVector = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                                contentDescription = if (allSelected) "Deselect all" else "Select all"
                            )
                        }
                    } else {
                        if (activeTab == TelegramDriveTab.DRIVE) {
                            IconButton(onClick = onToggleSearch) {
                                Icon(
                                    imageVector = if (searchExpanded) Icons.Outlined.Close else Icons.Outlined.Search,
                                    contentDescription = "Search"
                                )
                            }
                        }
                        if (activeTab == TelegramDriveTab.DRIVE && pasteCount > 0 && onPasteClick != null) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .combinedClickable(
                                        onClick = onPasteClick,
                                        onLongClick = onPasteLongClick
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ContentPaste,
                                    contentDescription = pasteDescription,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.inverseSurface,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 3.dp, end = 3.dp)
                                ) {
                                    Text(
                                        text = if (pasteCount > 99) "99+" else pasteCount.toString(),
                                        color = MaterialTheme.colorScheme.inverseOnSurface,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        modifier = Modifier.padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                                    )
                                }
                            }
                        }
                        if (activeTab == TelegramDriveTab.DRIVE || activeTab == TelegramDriveTab.MEDIA || activeTab == TelegramDriveTab.STARRED) {
                            IconButton(onClick = onOpenViewOptions) {
                                Icon(Icons.Outlined.Tune, contentDescription = "View options")
                            }
                        }
                        if (activeTab == TelegramDriveTab.DRIVE) {
                            val spinAngle = if (isLoading) {
                                val infiniteTransition = rememberInfiniteTransition(label = "tg_refresh_spin")
                                val angle by infiniteTransition.animateFloat(
                                    initialValue = 0f,
                                    targetValue = 360f,
                                    animationSpec = infiniteRepeatable(
                                        animation = tween(durationMillis = 850, easing = LinearEasing),
                                        repeatMode = RepeatMode.Restart
                                    ),
                                    label = "tg_refresh_angle"
                                )
                                angle
                            } else {
                                0f
                            }
                            if (!loadingBadgeText.isNullOrBlank()) {
                                Surface(
                                    onClick = onBadgeClick ?: onSync,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .padding(end = 2.dp)
                                        .height(34.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Refresh,
                                            contentDescription = "Sync",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .size(16.dp)
                                                .graphicsLayer { rotationZ = spinAngle }
                                        )
                                        Text(
                                            text = loadingBadgeText,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1
                                        )
                                    }
                                }
                            } else {
                                IconButton(onClick = onSync) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Sync",
                                        modifier = Modifier.graphicsLayer { rotationZ = spinAngle }
                                    )
                                }
                            }
                        }
                    }
                }

                if (selectedCount == 0 && !searchExpanded && onOpenAccountSwitcher != null) {
                    if (accountCount > 1) {
                        Surface(
                            onClick = onOpenAccountSwitcher,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .height(34.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 5.dp, end = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                TelegramAccountAvatar(
                                    photoPath = activeAccountProfile?.profilePhotoPath,
                                    label = activeAccountProfile?.label ?: "",
                                    size = 24.dp
                                )
                                Text(
                                    text = accountCount.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    } else {
                        IconButton(onClick = onOpenAccountSwitcher) {
                            TelegramAccountAvatar(
                                photoPath = activeAccountProfile?.profilePhotoPath,
                                label = activeAccountProfile?.label ?: "",
                                size = 26.dp
                            )
                        }
                    }
                }

                if (selectedCount == 0 && explorerTabCount != null && onOpenExplorerTabs != null) {
                    Surface(
                        onClick = onOpenExplorerTabs,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .height(34.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Layers,
                                contentDescription = "Tabs",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = explorerTabCount.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TelegramFloatingNavigationBar(
    activeTab: TelegramDriveTab,
    activeTransfersCount: Int,
    onSelectTab: (TelegramDriveTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelegramDriveTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val icon: ImageVector = when (tab) {
                        TelegramDriveTab.DRIVE -> Icons.Outlined.Folder
                        TelegramDriveTab.MEDIA -> Icons.Outlined.PhotoLibrary
                        TelegramDriveTab.STARRED -> Icons.Outlined.Star
                        TelegramDriveTab.STORAGE -> Icons.Outlined.Storage
                        TelegramDriveTab.SETTINGS -> Icons.Outlined.Settings
                    }
                    val interactionSource = remember { MutableInteractionSource() }
                    val pressed by interactionSource.collectIsPressedAsState()
                    val scale by animateFloatAsState(
                        targetValue = if (pressed) 0.94f else 1f,
                        animationSpec = spring(stiffness = 700f),
                        label = "tgNavScale"
                    )

                    Surface(
                        onClick = { onSelectTab(tab) },
                        interactionSource = interactionSource,
                        shape = CircleShape,
                        color = Color.Transparent,
                        modifier = Modifier
                            .height(52.dp)
                            .weight(1f)
                            .padding(horizontal = 2.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                                modifier = Modifier.size(width = 52.dp, height = 30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = tab.label,
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                    if (tab == TelegramDriveTab.STORAGE && activeTransfersCount > 0) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.inverseSurface,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(top = 3.dp, end = 8.dp)
                                                .size(7.dp)
                                        ) {}
                                    }
                                }
                            }
                            Spacer(Modifier.height(2.dp))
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
}

internal val EmptyLiveThumbnailPathsFlow: StateFlow<Map<Int, String>> =
    MutableStateFlow(emptyMap())

internal val EmptyLiveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>> =
    MutableStateFlow(emptyMap())

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TelegramFileThumbnail(
    item: TelegramDriveItem.File,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>> = EmptyLiveThumbnailPathsFlow,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>> = EmptyLiveFileProgressFlow,
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit = {},
    decodeSizePx: Int = 224,
    iconSize: Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    // Per-cell StateFlow observation: ONLY this single item recomposes when its thumbnail completes
    val initialLiveHit = remember(liveThumbnailPathsFlow, item.thumbnailFileId, item.telegramFileId) {
        val map = liveThumbnailPathsFlow.value
        (item.thumbnailFileId?.let { map[it] } ?: map[item.telegramFileId])
            ?.takeIf { it.isNotEmpty() }
    }
    val liveHit by remember(liveThumbnailPathsFlow, item.thumbnailFileId, item.telegramFileId) {
        liveThumbnailPathsFlow
            .map { map ->
                (item.thumbnailFileId?.let { map[it] } ?: map[item.telegramFileId])
                    ?.takeIf { it.isNotEmpty() }
            }
            .distinctUntilChanged()
    }.collectAsState(initial = initialLiveHit)

    val existingThumb = liveHit ?: item.thumbnailPath?.takeIf { it.isNotEmpty() }
    val isMiniThumb = existingThumb != null && existingThumb.substringAfterLast('/').startsWith("mini_")
    val existingLocal = item.localPath?.takeIf { it.isNotEmpty() }
    val ext = remember(item.name) {
        item.name.substringAfterLast('.', "").lowercase()
    }
    val needsAlpha = ext == "png" || ext == "webp" || ext == "gif" || ext == "apk"

    val initialProgress = remember(liveFileProgressFlow, item.thumbnailFileId, item.telegramFileId) {
        val map = liveFileProgressFlow.value
        map[item.telegramFileId] ?: item.thumbnailFileId?.let { map[it] }
    }
    val liveProgress by remember(liveFileProgressFlow, item.thumbnailFileId, item.telegramFileId) {
        liveFileProgressFlow
            .map { map -> map[item.telegramFileId] ?: item.thumbnailFileId?.let { map[it] } }
            .distinctUntilChanged()
    }.collectAsState(initial = initialProgress)

    LaunchedEffect(item.id, existingThumb, isMiniThumb, existingLocal, item.thumbnailFileId) {
        if ((existingThumb == null || isMiniThumb) && existingLocal == null) {
            onRequestThumbnail(item)
        }
    }
    DisposableEffect(item.id, item.thumbnailFileId, item.telegramFileId) {
        onDispose { onCancelThumbnail(item) }
    }

    val activeKey = remember(existingThumb, existingLocal, decodeSizePx, isDarkTheme) {
        when {
            existingThumb != null -> "tg_t:${existingThumb}:$decodeSizePx"
            existingLocal != null -> "tg_l:${existingLocal}:$decodeSizePx:$isDarkTheme"
            else -> null
        }
    }
    val inMemoryCache = remember(activeKey) {
        activeKey != null && context.imageLoader.memoryCache?.get(MemoryCache.Key(activeKey)) != null
    }

    // Track last loaded Coil memory key so mini -> crisp upgrades & background reloads swap with zero flash
    var lastLoadedKey by remember(item.id) {
        mutableStateOf<MemoryCache.Key?>(if (inMemoryCache && activeKey != null) MemoryCache.Key(activeKey) else null)
    }
    var hasLoadedAny by remember(item.id) { mutableStateOf(inMemoryCache) }

    val needsDocPreview = existingThumb == null && existingLocal != null && !item.isImage && !item.isVideo && FileExplorerThumbnailFetcher.isSupportedExtension(ext)
    val docPreviewStamp = if (needsDocPreview) item.createdAt else 0L
    val docPreviewSize = if (needsDocPreview) item.size else 0L

    val model: Any? = remember(existingThumb, existingLocal, ext, docPreviewStamp, docPreviewSize, decodeSizePx, isDarkTheme, activeKey, needsAlpha) {
        val prevKey = lastLoadedKey ?: if (inMemoryCache && activeKey != null) MemoryCache.Key(activeKey) else null
        val crossfadeMs = if (prevKey != null || inMemoryCache) 0 else 80
        val bitmapCfg = if (needsAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        when {
            existingThumb != null -> ImageRequest.Builder(context)
                .data(File(existingThumb))
                .size(decodeSizePx)
                .precision(Precision.INEXACT)
                .bitmapConfig(bitmapCfg)
                .memoryCacheKey(activeKey)
                .diskCacheKey(activeKey)
                .apply { if (prevKey != null) placeholderMemoryCacheKey(prevKey) }
                .crossfade(crossfadeMs)
                .build()
            existingLocal != null && (item.isImage || item.isVideo) -> ImageRequest.Builder(context)
                .data(File(existingLocal))
                .size(decodeSizePx)
                .precision(Precision.INEXACT)
                .bitmapConfig(bitmapCfg)
                .memoryCacheKey(activeKey)
                .diskCacheKey(activeKey)
                .apply { if (prevKey != null) placeholderMemoryCacheKey(prevKey) }
                .crossfade(crossfadeMs)
                .build()
            needsDocPreview -> ImageRequest.Builder(context)
                .data(
                    FilePreviewRequest(
                        path = existingLocal!!,
                        extension = ext,
                        lastModifiedMillis = docPreviewStamp,
                        sizeBytes = docPreviewSize,
                        isDarkTheme = isDarkTheme
                    )
                )
                .size(decodeSizePx)
                .precision(Precision.INEXACT)
                .memoryCacheKey(activeKey)
                .diskCacheKey(activeKey)
                .apply { if (prevKey != null) placeholderMemoryCacheKey(prevKey) }
                .crossfade(crossfadeMs)
                .build()
            else -> null
        }
    }

    val isApk = ext == "apk"

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (!hasLoadedAny) {
            Icon(
                imageVector = iconForTelegramFile(item),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(iconSize)
            )
        }
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = item.name,
                contentScale = if (isApk) ContentScale.Fit else ContentScale.Crop,
                onSuccess = { state ->
                    hasLoadedAny = true
                    lastLoadedKey = state.result.memoryCacheKey
                },
                onError = {
                    if (!hasLoadedAny) {
                        onRequestThumbnail(item)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (item.isVideo && hasLoadedAny) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.62f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(if (decodeSizePx >= 220) 28.dp else 18.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (decodeSizePx >= 220) 16.dp else 12.dp)
                    )
                }
            }
        }
        val activeProgress = liveProgress
        if (activeProgress != null) {
            val isFullFile = activeProgress.fileId == item.telegramFileId &&
                (item.thumbnailFileId == null || item.thumbnailFileId != item.telegramFileId)
            val realLabel = when {
                activeProgress.totalBytes > 0L && activeProgress.downloadedBytes > 0L -> "${activeProgress.percent}%"
                activeProgress.downloadedBytes > 0L -> TelegramDriveFileUtils.formatSize(activeProgress.downloadedBytes)
                else -> null
            }
            if (decodeSizePx >= 200) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.68f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(5.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = if (realLabel != null) 6.dp else 4.dp,
                            vertical = 3.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.5.dp,
                            color = Color.White
                        )
                        if (realLabel != null) {
                            Text(
                                text = realLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            } else if (!hasLoadedAny || isFullFile) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.68f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(2.dp)
                        .size(14.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(9.dp),
                            strokeWidth = 1.3.dp,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TelegramDriveGridCard(
    item: TelegramDriveItem,
    isSelected: Boolean,
    folderStats: TelegramFolderStats? = null,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>> = EmptyLiveThumbnailPathsFlow,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>> = EmptyLiveFileProgressFlow,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                when (item) {
                    is TelegramDriveItem.Folder -> {
                        val colorAccent = item.colorKey?.let { TelegramFolderColor.fromKey(it) }
                            ?.takeIf { it != TelegramFolderColor.DEFAULT }
                        Icon(
                            imageVector = if (item.isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = colorAccent?.let { Color(it.argb) } ?: MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    is TelegramDriveItem.File -> {
                        TelegramFileThumbnail(
                            item = item,
                            onRequestThumbnail = onRequestThumbnail,
                            liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                            liveFileProgressFlow = liveFileProgressFlow,
                            onCancelThumbnail = onCancelThumbnail,
                            decodeSizePx = 240,
                            iconSize = 32.dp,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                if (isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(22.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
                if (item.isStarred && !isSelected) {
                    Icon(
                        imageVector = Icons.Outlined.Star,
                        contentDescription = "Starred",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(15.dp)
                    )
                }
                if (item is TelegramDriveItem.File && item.isPinnedOffline && !isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.62f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .size(18.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = "Pinned offline",
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
            val subtitle = when (item) {
                is TelegramDriveItem.Folder -> when {
                    folderStats != null && folderStats.itemCount > 0 ->
                        "${folderStats.itemCount} · ${TelegramDriveFileUtils.formatSize(folderStats.totalBytes)}"
                    item.isSecure -> "Vault"
                    item.isVirtual -> "Folder"
                    else -> "Channel"
                }
                is TelegramDriveItem.File -> TelegramDriveFileUtils.formatSize(item.size)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}


@Composable
internal fun TelegramAccountAvatar(
    photoPath: String?,
    label: String,
    size: androidx.compose.ui.unit.Dp,
    fallbackIcon: ImageVector = Icons.Outlined.AccountCircle,
    inverted: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val resolvedFile = remember(photoPath) {
        photoPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }
    val bgColor = if (inverted) {
        MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fgColor = if (inverted) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        if (resolvedFile != null) {
            AsyncImage(
                model = remember(resolvedFile.absolutePath) {
                    ImageRequest.Builder(context)
                        .data(resolvedFile)
                        .crossfade(false)
                        .build()
                },
                contentDescription = label.ifBlank { null },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val initial = label.trim().firstOrNull()?.uppercaseChar()
            if (initial != null && initial.isLetterOrDigit()) {
                Text(
                    text = initial.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fgColor,
                    maxLines = 1
                )
            } else {
                Icon(
                    imageVector = fallbackIcon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(size * 0.62f)
                )
            }
        }
    }
}
