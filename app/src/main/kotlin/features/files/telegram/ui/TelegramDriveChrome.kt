package com.amresalehin.emre.files.telegram

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File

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
    SIZE_DESC("Largest")
}

internal enum class TelegramFileFilter(val label: String) {
    ALL("All"),
    FOLDERS("Folders"),
    MEDIA("Media"),
    DOCUMENTS("Docs"),
    ENCRYPTED("Encrypted")
}

internal fun applyTelegramViewOptions(
    items: List<TelegramDriveItem>,
    sortOrder: TelegramSortOrder,
    filter: TelegramFileFilter
): List<TelegramDriveItem> {
    val filtered = when (filter) {
        TelegramFileFilter.ALL -> items
        TelegramFileFilter.FOLDERS -> items.filterIsInstance<TelegramDriveItem.Folder>()
        TelegramFileFilter.MEDIA -> items.filter { it is TelegramDriveItem.File && it.isMedia }
        TelegramFileFilter.DOCUMENTS -> items.filter { it is TelegramDriveItem.File && !it.isMedia }
        TelegramFileFilter.ENCRYPTED -> items.filter {
            (it is TelegramDriveItem.File && it.isEncrypted) ||
                (it is TelegramDriveItem.Folder && it.isSecure)
        }
    }
    val folders = filtered.filterIsInstance<TelegramDriveItem.Folder>()
    val files = filtered.filterIsInstance<TelegramDriveItem.File>()
    val sortedFolders = when (sortOrder) {
        TelegramSortOrder.NAME_DESC -> folders.sortedByDescending { it.name.lowercase() }
        TelegramSortOrder.DATE_ASC -> folders.sortedBy { it.createdAt }
        TelegramSortOrder.DATE_DESC -> folders.sortedByDescending { it.createdAt }
        else -> folders.sortedBy { it.name.lowercase() }
    }
    val sortedFiles = when (sortOrder) {
        TelegramSortOrder.DATE_DESC -> files.sortedByDescending { it.createdAt }
        TelegramSortOrder.DATE_ASC -> files.sortedBy { it.createdAt }
        TelegramSortOrder.NAME_ASC -> files.sortedBy { it.name.lowercase() }
        TelegramSortOrder.NAME_DESC -> files.sortedByDescending { it.name.lowercase() }
        TelegramSortOrder.SIZE_DESC -> files.sortedByDescending { it.size }
    }
    return sortedFolders + sortedFiles
}

@Composable
internal fun TelegramFloatingTopBar(
    title: String,
    isReady: Boolean,
    activeTab: TelegramDriveTab,
    selectedCount: Int,
    canMoveSelected: Boolean,
    searchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onNavigateBack: () -> Unit,
    onMoveSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onOpenViewOptions: () -> Unit,
    onSync: () -> Unit,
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
                            .basicMarquee()
                    )
                }

                if (isReady) {
                    if (selectedCount > 0) {
                        if (canMoveSelected) {
                            IconButton(onClick = onMoveSelected) {
                                Icon(Icons.Outlined.DriveFileMove, contentDescription = "Move selected")
                            }
                        }
                        IconButton(onClick = onDeleteSelected) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete selected")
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
                        if (activeTab == TelegramDriveTab.DRIVE || activeTab == TelegramDriveTab.MEDIA || activeTab == TelegramDriveTab.STARRED) {
                            IconButton(onClick = onOpenViewOptions) {
                                Icon(Icons.Outlined.Tune, contentDescription = "View options")
                            }
                        }
                        if (activeTab == TelegramDriveTab.DRIVE) {
                            IconButton(onClick = onSync) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Sync")
                            }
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
                        TelegramDriveTab.TRANSFERS -> Icons.Outlined.SwapVert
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
                        color = if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0f)
                        },
                        modifier = Modifier
                            .height(52.dp)
                            .weight(1f)
                            .padding(horizontal = 2.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Box {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = tab.label,
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(21.dp)
                                    )
                                    if (tab == TelegramDriveTab.TRANSFERS && activeTransfersCount > 0) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.inverseSurface,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(8.dp)
                                        ) {}
                                    }
                                }
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TelegramViewOptionsBottomSheet(
    viewMode: TelegramViewMode,
    gridColumns: Int,
    sortOrder: TelegramSortOrder,
    filter: TelegramFileFilter,
    onSelectViewMode: (TelegramViewMode) -> Unit,
    onSelectGridColumns: (Int) -> Unit,
    onSelectSortOrder: (TelegramSortOrder) -> Unit,
    onSelectFilter: (TelegramFileFilter) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "View options",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Layout",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelegramViewMode.entries.forEach { mode ->
                        ViewOptionPill(
                            label = mode.label,
                            selected = viewMode == mode,
                            onClick = { onSelectViewMode(mode) }
                        )
                    }
                }
            }

            if (viewMode == TelegramViewMode.GRID) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Grid columns",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(2, 3, 4).forEach { cols ->
                            ViewOptionPill(
                                label = "$cols columns",
                                selected = gridColumns == cols,
                                onClick = { onSelectGridColumns(cols) }
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Sort by",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelegramSortOrder.entries.forEach { order ->
                        ViewOptionPill(
                            label = order.label,
                            selected = sortOrder == order,
                            onClick = { onSelectSortOrder(order) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Filter",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelegramFileFilter.entries.forEach { f ->
                        ViewOptionPill(
                            label = f.label,
                            selected = filter == f,
                            onClick = { onSelectFilter(f) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            1.dp,
            if (selected) {
                MaterialTheme.colorScheme.inverseSurface
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            }
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.inverseOnSurface
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DriveGridCard(
    item: TelegramDriveItem,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.15f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                val thumbPath = (item as? TelegramDriveItem.File)?.thumbnailPath
                if (!thumbPath.isNullOrEmpty()) {
                    val req = remember(thumbPath) {
                        ImageRequest.Builder(context)
                            .data(File(thumbPath))
                            .size(256)
                            .crossfade(120)
                            .build()
                    }
                    AsyncImage(
                        model = req,
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val icon = when (item) {
                        is TelegramDriveItem.Folder -> if (item.isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder
                        is TelegramDriveItem.File -> when {
                            item.isImage -> Icons.Outlined.Image
                            item.isVideo -> Icons.Outlined.Videocam
                            item.isAudio -> Icons.Outlined.Audiotrack
                            item.mimeType == "application/pdf" -> Icons.Outlined.PictureAsPdf
                            else -> Icons.Outlined.Description
                        }
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(30.dp)
                    )
                }

                if (selected) {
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
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = when (item) {
                    is TelegramDriveItem.Folder -> if (item.isVirtual) "Folder" else "Channel"
                    is TelegramDriveItem.File -> TelegramDriveFileUtils.formatSize(item.size)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}
