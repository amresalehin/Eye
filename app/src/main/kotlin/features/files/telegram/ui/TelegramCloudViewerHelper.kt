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

internal object TelegramCloudViewerHelper {

    fun buildViewerMediaItem(f: TelegramDriveItem.File, uri: String): MediaItem = MediaItem(
        id = f.id,
        uri = uri,
        name = f.name,
        mimeType = f.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(f.name) },
        dateAddedSeconds = (f.createdAt / 1000L).coerceAtLeast(0L),
        dateTakenMillis = f.createdAt.coerceAtLeast(0L),
        sizeBytes = f.size,
        width = 0,
        height = 0,
        relativePath = "Telegram Drive",
        isVideo = f.isVideo,
        dateModifiedSeconds = (f.createdAt / 1000L).coerceAtLeast(0L)
    )

    fun buildSwipeablePlaylist(
        repository: TelegramDriveRepository,
        tappedFile: TelegramDriveItem.File,
        tappedMediaItem: MediaItem,
        siblingMedia: List<TelegramDriveItem.File>
    ): List<MediaItem> {
        val candidates = siblingMedia.filter {
            !it.isEncrypted && !it.isSplit && (it.isImage || it.isVideo || it.isAudio)
        }
        if (candidates.size <= 1) return listOf(tappedMediaItem)
        val tappedIdx = candidates.indexOfFirst { it.id == tappedFile.id && it.parentChatId == tappedFile.parentChatId }
        val window = if (candidates.size > 400 && tappedIdx >= 0) {
            val start = (tappedIdx - 200).coerceAtLeast(0)
            val end = (start + 400).coerceAtMost(candidates.size)
            candidates.subList(start, end)
        } else {
            candidates
        }
        val playlist = ArrayList<MediaItem>(window.size)
        var includedTapped = false
        window.forEach { sibling ->
            if (sibling.id == tappedFile.id && sibling.parentChatId == tappedFile.parentChatId) {
                playlist.add(tappedMediaItem)
                includedTapped = true
            } else {
                val url = repository.registerLazyStreamUrl(sibling)
                if (url != null) {
                    playlist.add(buildViewerMediaItem(sibling, url))
                }
            }
        }
        if (!includedTapped) playlist.add(0, tappedMediaItem)
        return playlist
    }

    fun openCloudFileInEmre(
        context: Context,
        repository: TelegramDriveRepository,
        scope: CoroutineScope,
        file: TelegramDriveItem.File,
        siblingMedia: List<TelegramDriveItem.File>,
        fallbackItems: List<TelegramDriveItem>,
        isVaultUnlocked: Boolean,
        onRequireVaultUnlock: () -> Unit,
        onRequestShare: (TelegramDriveItem.File) -> Unit,
        onRequestDelete: (List<TelegramDriveItem>) -> Unit,
        onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
        onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
        onMessage: (String) -> Unit
    ) {
        if (file.isEncrypted && !isVaultUnlocked) {
            onRequireVaultUnlock()
            onMessage("Unlock Private Vault to open encrypted files")
            return
        }
        val canStream = !file.isEncrypted &&
            (file.isImage || file.isVideo || file.isAudio)
        repository.recordFileOpened(file)
        val cloudFilesMap = LinkedHashMap<Long, TelegramDriveItem.File>(siblingMedia.size + 1)
        siblingMedia.forEach { cloudFilesMap[it.id] = it }
        cloudFilesMap[file.id] = file
        TelegramViewerCloudBridge.currentActions = TelegramViewerCloudBridge.Actions(
            filesById = cloudFilesMap,
            onSaveToDownloads = { target ->
                repository.saveFileToDownloads(target) { res ->
                    scope.launch(Dispatchers.Main) {
                        onMessage(res.fold({ "Saved ${target.name}" }, { it.message ?: "Save failed" }))
                    }
                }
            },
            onToggleOfflinePin = { target ->
                repository.togglePinnedOffline(target) { msg ->
                    scope.launch(Dispatchers.Main) { onMessage(msg) }
                }
            },
            onToggleStar = { target ->
                repository.toggleStarred(target)
                onMessage(if (target.isStarred) "Unstarred ${target.name}" else "Starred ${target.name}")
            },
            onShare = onRequestShare,
            onDelete = { target -> onRequestDelete(listOf(target)) },
            getResumePositionMs = { targetId ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.getResumeState(target.id, target.parentChatId)?.resumePositionMs ?: 0L else 0L
            },
            onSavePlaybackPosition = { targetId, posMs, durMs ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.savePlaybackPosition(target.id, target.parentChatId, posMs, durMs)
            },
            getResumePdfPage = { targetId ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.getResumeState(target.id, target.parentChatId)?.resumePage ?: 0 else 0
            },
            onSavePdfPage = { targetId, page, total ->
                val target = cloudFilesMap[targetId]
                if (target != null) repository.savePdfPage(target.id, target.parentChatId, page, total)
            },
            resolveThumbnailPath = { targetId ->
                val target = cloudFilesMap[targetId]
                if (target == null) null
                else {
                    val liveMap = repository.liveThumbnailPaths.value
                    liveMap[target.telegramFileId]?.takeIf { it.isNotEmpty() }
                        ?: target.thumbnailFileId?.let { liveMap[it] }?.takeIf { it.isNotEmpty() }
                        ?: target.thumbnailPath?.takeIf { it.isNotEmpty() }
                        ?: target.localPath?.takeIf { it.isNotEmpty() }
                }
            },
            resolveMiniThumbnailBytes = { null },
            onPrefetchNeighbors = { targetId ->
                val target = cloudFilesMap[targetId]
                if (target != null && siblingMedia.size > 1) {
                    repository.prefetchNeighborMedia(target, siblingMedia)
                }
            }
        )

        fun scheduleDeferredSubtitleIfVideo() {
            if (!file.isVideo) return
            val subCandidates = if (siblingMedia.isNotEmpty()) siblingMedia else fallbackItems.filterIsInstance<TelegramDriveItem.File>()
            val matchedSub = TelegramDrivePowerTools.findMatchingSubtitle(file, subCandidates) ?: return
            scope.launch(Dispatchers.IO) {
                // Delay briefly so subtitle download never competes with video first-frame buffering
                kotlinx.coroutines.delay(900L)
                repository.downloadFile(matchedSub, startForegroundService = false) { subFile ->
                    scope.launch(Dispatchers.Main) {
                        onMessage("Subtitle ready: ${subFile.name}")
                    }
                }
            }
        }

        val fastRamPath = repository.getFastCompletedLocalPath(file)
        val dbLocalPath = file.localPath?.takeIf { it.isNotEmpty() }
        val cachedLocalFile = fastRamPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            ?: dbLocalPath?.let(::File)?.takeIf { f ->
                f.exists() && f.length() > 0L && (file.size <= 0L || f.length() >= (file.size * 90L) / 100L)
            }
        if (cachedLocalFile != null && !file.isEncrypted && !file.isSplit) {
            if (canStream && siblingMedia.size > 1) {
                val localUrl = repository.registerLazyStreamUrl(file)
                if (localUrl != null) {
                    val tappedItem = buildViewerMediaItem(file, localUrl)
                    val playlist = buildSwipeablePlaylist(repository, file, tappedItem, siblingMedia)
                    onOpenMediaInViewer(tappedItem, playlist)
                    scheduleDeferredSubtitleIfVideo()
                    return
                }
            }
            openLocalFileInEmreViewer(
                context = context,
                localFile = cachedLocalFile,
                displayName = file.name,
                mimeType = file.mimeType,
                onOpenMediaInViewer = onOpenMediaInViewer,
                onOpenFileInViewer = onOpenFileInViewer,
                onMessage = onMessage
            )
            scheduleDeferredSubtitleIfVideo()
            return
        }

        if (canStream) {
            val mainLooper = android.os.Looper.getMainLooper()
            repository.prepareStreamUrl(
                file = file,
                onError = { err -> scope.launch(Dispatchers.Main) { onMessage(err) } },
                onReady = { streamUrl ->
                    val launchViewer = {
                        val streamItem = buildViewerMediaItem(file, streamUrl)
                        val playlist = buildSwipeablePlaylist(repository, file, streamItem, siblingMedia)
                        onOpenMediaInViewer(streamItem, playlist)
                        scheduleDeferredSubtitleIfVideo()
                    }
                    if (android.os.Looper.myLooper() === mainLooper) {
                        launchViewer()
                    } else {
                        scope.launch(Dispatchers.Main) { launchViewer() }
                    }
                }
            )
            return
        }

        // Non-media (PDF, DOCX, TXT, ZIP, APK, etc.) & encrypted/split files:
        // Open FileViewerScreen IMMEDIATELY on tap (0ms) with live download progress and
        // seamlessly swap to the real viewer in-place the moment the download completes.
        val effectiveMime = file.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(file.name) }
        val ext = if (file.name.contains('.')) file.name.substringAfterLast('.') else ""
        val pendingPath = "${TelegramPendingFileBridge.PENDING_PREFIX}${repository.accountId}/${file.parentChatId}/${file.id}/${file.name}"
        val pendingEntry = FileEntry(
            path = pendingPath,
            name = file.name,
            isDirectory = false,
            sizeBytes = file.size,
            lastModifiedMillis = file.createdAt,
            extension = ext,
            mimeType = effectiveMime
        )
        val strategy = FileExplorerHardening.resolveOpenStrategy(pendingEntry)
        val targetMode = when (strategy) {
            FileOpenStrategy.PDF_VIEWER, FileOpenStrategy.DOCUMENT_VIEWER -> FileViewerMode.DOCUMENT
            FileOpenStrategy.AUDIO_PLAYER -> FileViewerMode.AUDIO
            FileOpenStrategy.ZIP_BROWSER -> FileViewerMode.ZIP
            FileOpenStrategy.APK_INSPECTOR -> FileViewerMode.APK
            FileOpenStrategy.TEXT_EDITOR -> FileViewerMode.TEXT
            FileOpenStrategy.GALLERY_VIEWER, FileOpenStrategy.HEX_OR_EXTERNAL -> FileViewerMode.HEX
        }
        val existingSession = TelegramPendingFileBridge.get(pendingPath)
        if (existingSession != null && existingSession.state.value !is TelegramPendingFileBridge.PendingState.Error) {
            onOpenFileInViewer(pendingEntry, targetMode)
            return
        }

        val pendingState = kotlinx.coroutines.flow.MutableStateFlow<TelegramPendingFileBridge.PendingState>(
            TelegramPendingFileBridge.PendingState.Downloading(
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = file.size,
                statusText = if (file.isEncrypted) "Downloading & decrypting…" else "Opening from Telegram…"
            )
        )
        var progressJob: kotlinx.coroutines.Job? = null

        fun startPendingDownload() {
            progressJob?.cancel()
            pendingState.value = TelegramPendingFileBridge.PendingState.Downloading(
                progress = 0f,
                downloadedBytes = 0L,
                totalBytes = file.size,
                statusText = if (file.isEncrypted) "Downloading & decrypting…" else "Opening from Telegram…"
            )
            if (file.telegramFileId > 0) {
                progressJob = scope.launch {
                    repository.liveFileProgress.collect { progressMap ->
                        val p = progressMap[file.telegramFileId] ?: return@collect
                        if (pendingState.value is TelegramPendingFileBridge.PendingState.Downloading) {
                            val frac = p.fraction.coerceIn(0f, 1f)
                            pendingState.value = TelegramPendingFileBridge.PendingState.Downloading(
                                progress = frac,
                                downloadedBytes = p.downloadedBytes,
                                totalBytes = p.totalBytes.takeIf { it > 0L } ?: file.size,
                                statusText = if (file.isEncrypted) "Downloading & decrypting…" else "Downloading from Telegram…"
                            )
                        }
                    }
                }
            }
            val needsForegroundService = file.size > 10L * 1024L * 1024L || file.isSplit
            repository.downloadFile(
                file = file,
                startForegroundService = needsForegroundService,
                onError = { err ->
                    progressJob?.cancel()
                    pendingState.value = TelegramPendingFileBridge.PendingState.Error(err)
                },
                onReady = { localFile ->
                    progressJob?.cancel()
                    pendingState.value = TelegramPendingFileBridge.PendingState.Ready(localFile)
                }
            )
        }

        TelegramPendingFileBridge.register(
            TelegramPendingFileBridge.PendingSession(
                pendingPath = pendingPath,
                displayName = file.name,
                mimeType = effectiveMime,
                sizeBytes = file.size,
                state = pendingState,
                onRetry = { startPendingDownload() },
                onCancel = {
                    progressJob?.cancel()
                    TelegramPendingFileBridge.remove(pendingPath)
                }
            )
        )
        startPendingDownload()
        onOpenFileInViewer(pendingEntry, targetMode)
    }
}
