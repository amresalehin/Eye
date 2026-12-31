package com.amresalehin.emre.files.telegram
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.ClipboardOperation
import com.amresalehin.emre.files.explorer.FileClipboard
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileExplorerEngine
import com.amresalehin.emre.files.explorer.FileExplorerHardening
import com.amresalehin.emre.files.explorer.FileOpenStrategy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.amresalehin.emre.files.explorer.FileGroupBy
import com.amresalehin.emre.files.explorer.FileSortAndViewSheet
import com.amresalehin.emre.files.explorer.FileSortField
import com.amresalehin.emre.files.explorer.FileSortOrder
import com.amresalehin.emre.files.explorer.FileViewMode
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.files.explorer.FileViewerMode
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import androidx.compose.material.icons.outlined.DeleteOutline
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import com.amresalehin.emre.gallery.home.GroupSelectAllCheckbox
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import com.amresalehin.emre.core.catalog.RandomSortOrder
import com.amresalehin.emre.gallery.home.HomeViewOptionsBottomSheet

@Composable
internal fun MoveToFolderDialog(
    title: String,
    savedChatId: Long,
    folders: List<TelegramDriveItem.Folder>,
    onDismiss: () -> Unit,
    onSelectDestination: (targetChatId: Long, targetVirtualId: String) -> Unit
) {
    val channelFolders = remember(folders) { folders.filter { !it.isVirtual } }
    val virtualFolders = remember(folders) { folders.filter { it.isVirtual && !it.virtualId.isNullOrBlank() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(title) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "dest_saved_root") {
                    MoveDestinationRow(
                        title = "Saved Messages",
                        subtitle = "Root drive",
                        isSecure = false,
                        onClick = { onSelectDestination(savedChatId, "0") }
                    )
                }
                if (channelFolders.isNotEmpty()) {
                    item(key = "hdr_channels") {
                        Text(
                            text = "Channel Folders",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }
                    items(channelFolders, key = { "ch_${it.telegramChatId}" }) { folder ->
                        MoveDestinationRow(
                            title = folder.name,
                            subtitle = if (folder.isSecure) "Secure channel" else "Channel folder",
                            isSecure = folder.isSecure,
                            onClick = { onSelectDestination(folder.telegramChatId, "0") }
                        )
                    }
                }
                if (virtualFolders.isNotEmpty()) {
                    item(key = "hdr_virtual") {
                        Text(
                            text = "Virtual Folders",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }
                    items(virtualFolders, key = { "vf_${it.virtualId}" }) { folder ->
                        MoveDestinationRow(
                            title = folder.name,
                            subtitle = if (folder.isSecure) "Encrypted virtual folder" else "Virtual folder",
                            isSecure = folder.isSecure,
                            onClick = {
                                onSelectDestination(
                                    folder.parentChatId.takeIf { it != 0L } ?: savedChatId,
                                    folder.virtualId ?: "0"
                                )
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun MoveDestinationRow(
    title: String,
    subtitle: String,
    isSecure: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DriveItemRow(
    item: TelegramDriveItem,
    folderStats: TelegramFolderStats? = null,
    selected: Boolean,
    compact: Boolean = false,
    liveThumbnailPathsFlow: StateFlow<Map<Int, String>> = EmptyLiveThumbnailPathsFlow,
    liveFileProgressFlow: StateFlow<Map<Int, TelegramLiveFileProgress>> = EmptyLiveFileProgressFlow,
    onRequestThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onCancelThumbnail: (TelegramDriveItem.File) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onToggleStar: () -> Unit,
    onCopyClipboard: (() -> Unit)? = null,
    onCutClipboard: (() -> Unit)? = null,
    onCopyToFolder: (() -> Unit)? = null,
    onMove: (() -> Unit)? = null,
    onFolderColor: (() -> Unit)? = null,
    onInspectZip: (() -> Unit)? = null,
    onProperties: (() -> Unit)? = null,
    onTogglePinnedOffline: (() -> Unit)? = null,
    onToggleFolderEncrypt: (() -> Unit)? = null,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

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
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(Icons.Outlined.Check, contentDescription = null)
                } else if (item is TelegramDriveItem.File) {
                    TelegramFileThumbnail(
                        item = item,
                        onRequestThumbnail = onRequestThumbnail,
                        liveThumbnailPathsFlow = liveThumbnailPathsFlow,
                        liveFileProgressFlow = liveFileProgressFlow,
                        onCancelThumbnail = onCancelThumbnail,
                        decodeSizePx = 128,
                        iconSize = 22.dp,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val folder = item as TelegramDriveItem.Folder
                    val icon = if (folder.isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder
                    val tint = if (folder.colorKey != "default") {
                        val c = TelegramFolderColor.fromKey(folder.colorKey)
                        if (c.argb != 0L) Color(c.argb) else MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Icon(icon, contentDescription = null, tint = tint)
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                val subtitle = when (item) {
                    is TelegramDriveItem.Folder -> buildString {
                        if (folderStats != null && folderStats.itemCount > 0) {
                            append("${folderStats.itemCount} item${if (folderStats.itemCount == 1) "" else "s"}")
                            append(" · ${TelegramDriveFileUtils.formatSize(folderStats.totalBytes)}")
                        } else {
                            append(if (item.isVirtual) "Virtual folder" else "Channel folder")
                        }
                        if (item.isSecure) append(" · Encrypted")
                        else if (item.encryptOnUpload) append(" · Encrypt uploads")
                        if (item.isPinnedOffline) append(" · Offline")
                    }
                    is TelegramDriveItem.File -> buildString {
                        append(TelegramDriveFileUtils.formatSize(item.size))
                        if (item.isSplit) append(" · ${item.totalParts} parts")
                        if (item.isEncrypted) append(" · Encrypted")
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            val isItemPinnedOffline = when (item) {
                is TelegramDriveItem.File -> item.isPinnedOffline
                is TelegramDriveItem.Folder -> item.isPinnedOffline
            }
            if (isItemPinnedOffline) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = "Pinned offline",
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(15.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.isStarred) {
                Icon(
                    imageVector = Icons.Outlined.Star,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "More")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    if (onInspectZip != null) {
                        DropdownMenuItem(
                            text = { Text("Inspect archive") },
                            leadingIcon = { Icon(Icons.Outlined.Archive, contentDescription = null) },
                            onClick = { menuExpanded = false; onInspectZip() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Save to Downloads") },
                        onClick = { menuExpanded = false; onDownload() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.isStarred) "Unstar" else "Star") },
                        onClick = { menuExpanded = false; onToggleStar() }
                    )
                    if (onTogglePinnedOffline != null) {
                        DropdownMenuItem(
                            text = { Text(if (isItemPinnedOffline) "Remove offline pin" else "Keep offline") },
                            leadingIcon = { Icon(Icons.Outlined.CheckCircle, contentDescription = null) },
                            onClick = { menuExpanded = false; onTogglePinnedOffline() }
                        )
                    }
                    if (onToggleFolderEncrypt != null && item is TelegramDriveItem.Folder) {
                        DropdownMenuItem(
                            text = { Text(if (item.encryptOnUpload) "Disable folder encryption" else "Encrypt on upload") },
                            leadingIcon = { Icon(if (item.encryptOnUpload) Icons.Outlined.LockOpen else Icons.Outlined.Lock, contentDescription = null) },
                            onClick = { menuExpanded = false; onToggleFolderEncrypt() }
                        )
                    }
                    if (onCopyClipboard != null) {
                        DropdownMenuItem(
                            text = { Text("Copy") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                            onClick = { menuExpanded = false; onCopyClipboard() }
                        )
                    }
                    if (onCutClipboard != null) {
                        DropdownMenuItem(
                            text = { Text("Cut") },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onCutClipboard() }
                        )
                    }
                    if (onCopyToFolder != null) {
                        DropdownMenuItem(
                            text = { Text("Copy to folder…") },
                            leadingIcon = { Icon(Icons.Outlined.FolderCopy, contentDescription = null) },
                            onClick = { menuExpanded = false; onCopyToFolder() }
                        )
                    }
                    if (onMove != null) {
                        DropdownMenuItem(
                            text = { Text("Move to…") },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onMove() }
                        )
                    }
                    if (onFolderColor != null) {
                        DropdownMenuItem(
                            text = { Text("Folder color") },
                            onClick = { menuExpanded = false; onFolderColor() }
                        )
                    }
                    if (onProperties != null) {
                        DropdownMenuItem(
                            text = { Text("Properties") },
                            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                            onClick = { menuExpanded = false; onProperties() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item is TelegramDriveItem.Folder) "Copy invite link" else "Forward via Telegram") },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        onClick = { menuExpanded = false; onShare() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
internal fun EmptyCenterNotice(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

internal fun openLocalFileInEmreViewer(
    context: Context,
    localFile: File,
    displayName: String,
    mimeType: String,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onMessage: (String) -> Unit
) {
    val fileEntry = FileExplorerEngine.toFileEntry(localFile)
    val strategy = FileExplorerHardening.resolveOpenStrategy(fileEntry)
    when (strategy) {
        FileOpenStrategy.GALLERY_VIEWER -> {
            val isVideo = mimeType.startsWith("video/", ignoreCase = true)
            val item = MediaItem(
                id = localFile.absolutePath.hashCode().toLong(),
                uri = Uri.fromFile(localFile).toString(),
                name = displayName,
                mimeType = fileEntry.mimeType.ifBlank { mimeType.ifBlank { "image/*" } },
                dateAddedSeconds = (localFile.lastModified() / 1000L).coerceAtLeast(0L),
                dateTakenMillis = localFile.lastModified().coerceAtLeast(0L),
                sizeBytes = localFile.length(),
                width = 0,
                height = 0,
                relativePath = "Telegram Drive",
                isVideo = isVideo,
                dateModifiedSeconds = (localFile.lastModified() / 1000L).coerceAtLeast(0L)
            )
            onOpenMediaInViewer(item, listOf(item))
        }
        FileOpenStrategy.PDF_VIEWER,
        FileOpenStrategy.DOCUMENT_VIEWER -> onOpenFileInViewer(fileEntry, FileViewerMode.DOCUMENT)
        FileOpenStrategy.AUDIO_PLAYER -> onOpenFileInViewer(fileEntry, FileViewerMode.AUDIO)
        FileOpenStrategy.ZIP_BROWSER -> onOpenFileInViewer(fileEntry, FileViewerMode.ZIP)
        FileOpenStrategy.APK_INSPECTOR -> onOpenFileInViewer(fileEntry, FileViewerMode.APK)
        FileOpenStrategy.TEXT_EDITOR -> onOpenFileInViewer(fileEntry, FileViewerMode.TEXT)
        FileOpenStrategy.HEX_OR_EXTERNAL -> {
            if (!FileExplorerEngine.openWithSystemApp(context, fileEntry)) {
                onOpenFileInViewer(fileEntry, FileViewerMode.HEX)
            }
        }
    }
}

internal fun copyUriToScopedCache(context: Context, uri: Uri): Pair<File, String>? {
    return runCatching {
        var displayName = "upload_${System.currentTimeMillis()}"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { displayName = it }
            }
        }
        val dest = File(
            TelegramDriveFileUtils.scopedStagingDir(context),
            "stage_${System.nanoTime()}_${displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_")}"
        )
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { out -> input.copyTo(out) }
        } ?: return null
        dest to displayName
    }.getOrNull()
}

internal fun resolveTreeUriToPath(treeUri: Uri): String? {
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
    val parts = docId.split(":", limit = 2)
    val volume = parts.getOrNull(0).orEmpty()
    val relative = parts.getOrNull(1).orEmpty()
    return if (volume.equals("primary", ignoreCase = true)) {
        val base = FileExplorerEngine.primaryStorageRootPath().trimEnd('/')
        if (relative.isEmpty()) base else "$base/$relative"
    } else {
        null
    }
}

internal fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Telegram Drive Link", text))
}


private val TG_MONTH_SHORT = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
)

internal fun buildTelegramFastScrollSections(
    items: List<TelegramDriveItem>,
    sortOrder: TelegramSortOrder
): List<FastScrollSection> {
    if (items.isEmpty()) return emptyList()
    val sections = ArrayList<FastScrollSection>()
    var lastLabel: String? = null
    val cal = if (sortOrder == TelegramSortOrder.DATE_DESC || sortOrder == TelegramSortOrder.DATE_ASC) {
        java.util.Calendar.getInstance()
    } else null
    var lastYearMonth = Int.MIN_VALUE
    items.forEachIndexed { idx, item ->
        val label = when (sortOrder) {
            TelegramSortOrder.NAME_ASC, TelegramSortOrder.NAME_DESC -> {
                val ch = item.name.trim().firstOrNull()?.uppercaseChar() ?: '#'
                if (ch.isLetter()) ch.toString() else "#"
            }
            TelegramSortOrder.DATE_DESC, TelegramSortOrder.DATE_ASC -> {
                val ts = item.createdAt
                if (ts > 0L && cal != null) {
                    cal.timeInMillis = ts
                    val y = cal.get(java.util.Calendar.YEAR)
                    val m = cal.get(java.util.Calendar.MONTH)
                    val ym = y * 12 + m
                    if (ym == lastYearMonth && lastLabel != null) {
                        lastLabel!!
                    } else {
                        lastYearMonth = ym
                        "${TG_MONTH_SHORT[m.coerceIn(0, 11)]} $y"
                    }
                } else {
                    "Earlier"
                }
            }
            TelegramSortOrder.SIZE_DESC, TelegramSortOrder.SIZE_ASC -> {
                val bytes = (item as? TelegramDriveItem.File)?.size ?: 0L
                when {
                    item is TelegramDriveItem.Folder -> "Folders"
                    bytes >= 100L * 1024L * 1024L -> "100+ MB"
                    bytes >= 10L * 1024L * 1024L -> "10+ MB"
                    bytes >= 1024L * 1024L -> "1+ MB"
                    else -> "< 1 MB"
                }
            }
        }
        if (label != lastLabel) {
            sections += FastScrollSection(itemIndex = idx, label = label)
            lastLabel = label
        }
    }
    return sections
}

internal val TelegramDriveBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)


internal fun buildTelegramDriveGroups(
    items: List<TelegramDriveItem>,
    groupByKey: String
): List<Pair<String, List<TelegramDriveItem>>> {
    val key = groupByKey.trim().lowercase()
    if (key.isBlank() || key == "none" || items.isEmpty()) return emptyList()
    val dayFmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    val monthFmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
    val yearFmt = SimpleDateFormat("yyyy", Locale.getDefault())
    val map = linkedMapOf<String, MutableList<TelegramDriveItem>>()
    items.forEach { item ->
        val label = when (key) {
            "day" -> if (item.createdAt > 0L) dayFmt.format(Date(item.createdAt)) else "Earlier"
            "year" -> if (item.createdAt > 0L) yearFmt.format(Date(item.createdAt)) else "Earlier"
            "initial" -> {
                val first = item.name.trim().firstOrNull()?.uppercaseChar()
                if (first != null && first.isLetter()) first.toString() else "#"
            }
            "folder" -> when (item) {
                is TelegramDriveItem.Folder -> "Folders"
                is TelegramDriveItem.File -> TelegramDriveFileUtils.classifyFileCategory(item.name, item.mimeType).label
            }
            else -> if (item.createdAt > 0L) monthFmt.format(Date(item.createdAt)) else "Earlier"
        }
        map.getOrPut(label) { mutableListOf() }.add(item)
    }
    return map.entries.map { it.key to it.value }
}

@Composable
internal fun TelegramDriveGroupHeader(
    label: String,
    count: Int,
    allSelected: Boolean,
    onToggleSelectGroup: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GroupSelectAllCheckbox(
            allSelected = allSelected,
            contentDescription = if (allSelected) "Deselect all in $label" else "Select all in $label",
            onClick = onToggleSelectGroup
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .weight(1f)
                .basicMarquee(iterations = Int.MAX_VALUE)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
