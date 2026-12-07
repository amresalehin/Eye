package com.amresalehin.emregallery.ui

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import com.amresalehin.emregallery.data.LockedVaultManager
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaPageCursor
import com.amresalehin.emregallery.data.MediaRepository
import com.amresalehin.emregallery.data.MediaSnapshotCache
import com.amresalehin.emregallery.data.MediaCaptureDateResolver
import com.amresalehin.emregallery.data.appendUniqueMediaItems
import com.amresalehin.emregallery.data.isMediaPageCursorAfter
import com.amresalehin.emregallery.data.mergeMediaItemsByUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val INITIAL_MEDIA_PAGE_SIZE = 90
private const val MEDIA_INDEX_PAGE_SIZE = 400

@Immutable
data class MediaLibraryState(
    val media: List<MediaItem> = emptyList(),
    val lockedVaultItems: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    val isRefreshing: Boolean = false,
    val mediaLoadError: Boolean = false,
    val hasMoreMedia: Boolean = false,
    val isLoadingMoreMedia: Boolean = false,
    val isHydratingMediaOutline: Boolean = false,
    val autoLoadBlockedDestination: Destination? = null
)

/**
 * Coordinates MediaStore pagination, cold-start snapshot hydration, background outline loading,
 * vault item loading, and refresh generations.
 */
class GalleryMediaLoader(
    private val appContext: Context,
    private val mediaRepository: MediaRepository,
    private val lockedVaultManager: LockedVaultManager,
    private val scope: CoroutineScope,
    private val hasPermissionProvider: () -> Boolean = { hasMediaPermission(appContext) }
) {
    private val _state = MutableStateFlow(
        MediaLibraryState(loading = hasPermissionProvider())
    )
    val state: StateFlow<MediaLibraryState> = _state.asStateFlow()

    private var mediaPageCursor: MediaPageCursor? = null
    private var mediaPaginationGeneration: Int = 0
    private val captureDateEnrichmentMutex = Mutex()
    private var lastPaginationDestination: Destination = Destination.HOME

    fun onDestinationChanged(destination: Destination) {
        if (lastPaginationDestination != destination) {
            lastPaginationDestination = destination
            _state.update { it.copy(autoLoadBlockedDestination = null) }
        }
    }

    fun clearAutoLoadBlockFor(destination: Destination) {
        if (_state.value.autoLoadBlockedDestination == destination) {
            _state.update { it.copy(autoLoadBlockedDestination = null) }
        }
    }

    suspend fun refreshVaultItems() {
        val vaultItems = withContext(Dispatchers.IO) {
            runCatching { lockedVaultManager.getVaultItems() }.getOrDefault(emptyList())
        }
        _state.update { it.copy(lockedVaultItems = vaultItems) }
    }

    fun startInitialLoad() {
        scope.launch {
            launch { refreshVaultItems() }
            if (!hasPermissionProvider()) return@launch

            val cachedSnapshot = withContext(Dispatchers.IO) {
                val cached = MediaSnapshotCache.read(appContext)?.distinctBy { it.uri }
                    ?: return@withContext null
                MediaCaptureDateResolver.resolveCaptureDates(appContext, cached)
            }
            if (!cachedSnapshot.isNullOrEmpty() && _state.value.media.isEmpty()) {
                _state.update { it.copy(media = cachedSnapshot, loading = false) }
                val cachedUris = cachedSnapshot.map { it.uri }
                launch(Dispatchers.Default) {
                    ThumbnailUtils.prefetchStartupThumbnails(appContext, cachedUris)
                }
            }

            val initialTarget = maxOf(INITIAL_MEDIA_PAGE_SIZE, cachedSnapshot?.size ?: 0)
            val loaded = loadMediaWindow(initialTarget)
            _state.update { s ->
                s.copy(
                    loading = false,
                    mediaLoadError = !loaded && s.media.isEmpty()
                )
            }
            val currentMedia = _state.value.media
            if (loaded && currentMedia.isNotEmpty()) {
                val startupUris = currentMedia.map { it.uri }
                launch(Dispatchers.Default) {
                    ThumbnailUtils.prefetchStartupThumbnails(appContext, startupUris)
                }
            }
        }
    }

    fun refreshMedia(userInitiated: Boolean = false) {
        scope.launch {
            mediaPaginationGeneration++
            val previousLoadedCount = _state.value.media.size
            _state.update { s ->
                s.copy(
                    autoLoadBlockedDestination = null,
                    isLoadingMoreMedia = false,
                    isHydratingMediaOutline = false,
                    isRefreshing = if (userInitiated) true else s.isRefreshing,
                    loading = if (!userInitiated && s.media.isEmpty()) true else s.loading,
                    mediaLoadError = false
                )
            }
            val startTime = System.currentTimeMillis()
            launch { refreshVaultItems() }

            if (hasPermissionProvider()) {
                try {
                    val loaded = loadMediaWindow(maxOf(previousLoadedCount, MEDIA_INDEX_PAGE_SIZE))
                    _state.update { s ->
                        if (loaded) {
                            s.copy(loading = false, mediaLoadError = false)
                        } else {
                            s.copy(
                                mediaLoadError = s.media.isEmpty(),
                                loading = if (s.media.isNotEmpty()) false else s.loading
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    _state.update { s ->
                        s.copy(
                            mediaLoadError = s.media.isEmpty(),
                            loading = if (s.media.isNotEmpty()) false else s.loading
                        )
                    }
                }
            }
            if (userInitiated) {
                val elapsed = System.currentTimeMillis() - startTime
                if (elapsed < 400L) delay(400L - elapsed)
                _state.update { it.copy(isRefreshing = false) }
            } else {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun loadMoreMedia(currentDestination: Destination) {
        val currentState = _state.value
        if (!currentState.hasMoreMedia ||
            currentState.isLoadingMoreMedia ||
            currentState.isHydratingMediaOutline ||
            currentState.autoLoadBlockedDestination == currentDestination
        ) return
        val requestCursor = mediaPageCursor ?: return
        val requestGeneration = mediaPaginationGeneration
        _state.update { it.copy(isLoadingMoreMedia = true) }

        scope.launch {
            try {
                val page = mediaRepository.loadMediaPage(
                    pageSize = MEDIA_INDEX_PAGE_SIZE,
                    after = requestCursor,
                    resolveCaptureDates = false
                )
                if (requestGeneration != mediaPaginationGeneration) return@launch
                if (!page.successful) {
                    _state.update {
                        it.copy(
                            hasMoreMedia = true,
                            autoLoadBlockedDestination = currentDestination
                        )
                    }
                    return@launch
                }
                val nextCursor = page.nextCursor
                val cursorAdvanced = nextCursor != null && isMediaPageCursorAfter(nextCursor, requestCursor)
                mediaPageCursor = nextCursor ?: requestCursor
                _state.update { s ->
                    val updatedMedia = if (page.items.isNotEmpty()) {
                        mergeMediaItemsByUri(s.media, page.items)
                    } else {
                        s.media
                    }
                    s.copy(
                        media = updatedMedia,
                        hasMoreMedia = page.hasMore && cursorAdvanced,
                        autoLoadBlockedDestination = null
                    )
                }
                enrichCaptureDatesInBackground(page.items)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        hasMoreMedia = true,
                        autoLoadBlockedDestination = currentDestination
                    )
                }
            } finally {
                if (requestGeneration == mediaPaginationGeneration) {
                    _state.update { it.copy(isLoadingMoreMedia = false) }
                }
            }
        }
    }

    /**
     * Completes the catalogue only for destinations that require every media row.
     * Successful pages are published progressively so consumers never wait for the
     * entire device library before seeing additional results.
     */
    fun loadAllMedia(currentDestination: Destination) {
        val currentState = _state.value
        if (!currentState.hasMoreMedia ||
            currentState.isLoadingMoreMedia ||
            currentState.isHydratingMediaOutline ||
            currentState.autoLoadBlockedDestination == currentDestination
        ) return

        mediaPaginationGeneration++
        val requestGeneration = mediaPaginationGeneration
        _state.update { it.copy(isHydratingMediaOutline = false, isLoadingMoreMedia = true) }

        scope.launch {
            val existingMedia = _state.value.media
            val loadedItems = ArrayList<MediaItem>(existingMedia.size + MEDIA_INDEX_PAGE_SIZE)
            val seenUris = HashSet<String>(existingMedia.size + MEDIA_INDEX_PAGE_SIZE)
            appendUniqueMediaItems(loadedItems, seenUris, existingMedia)
            var cursor = mediaPageCursor
            var hasMore = _state.value.hasMoreMedia && cursor != null
            var blockedDest: Destination? = null
            try {
                while (hasMore) {
                    val currentCursor = cursor ?: break
                    val page = mediaRepository.loadMediaPage(
                        pageSize = MEDIA_INDEX_PAGE_SIZE,
                        after = currentCursor,
                        resolveCaptureDates = false
                    )
                    if (requestGeneration != mediaPaginationGeneration) return@launch
                    if (!page.successful) {
                        blockedDest = currentDestination
                        break
                    }

                    val nextCursor = page.nextCursor
                    val cursorAdvanced = nextCursor != null &&
                        isMediaPageCursorAfter(nextCursor, currentCursor)
                    appendUniqueMediaItems(loadedItems, seenUris, page.items)
                    if (page.hasMore && !cursorAdvanced) {
                        hasMore = false
                    } else {
                        cursor = nextCursor ?: currentCursor
                        hasMore = page.hasMore
                    }

                    mediaPageCursor = cursor
                    // Keep the all-library scan visible as it advances. Publishing each
                    // page also lets search/people consumers begin processing new rows.
                    _state.update { state ->
                        state.copy(
                            media = loadedItems.toList(),
                            hasMoreMedia = hasMore,
                            autoLoadBlockedDestination = null
                        )
                    }
                    enrichCaptureDatesInBackground(page.items)
                    if (hasMore) delay(16L)
                }

                if (requestGeneration == mediaPaginationGeneration) {
                    mediaPageCursor = cursor
                    _state.update { state ->
                        state.copy(
                            media = loadedItems.toList(),
                            hasMoreMedia = hasMore,
                            autoLoadBlockedDestination = if (!hasMore) null else blockedDest ?: state.autoLoadBlockedDestination
                        )
                    }
                    scope.launch(Dispatchers.IO) {
                        MediaSnapshotCache.writeRecent(appContext, loadedItems)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration == mediaPaginationGeneration) {
                    _state.update { state ->
                        state.copy(
                            media = loadedItems.toList(),
                            hasMoreMedia = hasMore,
                            autoLoadBlockedDestination = currentDestination
                        )
                    }
                }
            } finally {
                if (requestGeneration == mediaPaginationGeneration) {
                    _state.update { it.copy(isLoadingMoreMedia = false) }
                }
            }
        }
    }

    /**
     * Loads a bounded first window and publishes each page as it arrives.
     * The remaining library is fetched only when the active screen actually needs it
     * or the user scrolls to the loaded boundary.
     */
    private suspend fun loadMediaWindow(targetItemCount: Int): Boolean {
        val requestGeneration = mediaPaginationGeneration
        val firstPageSize = targetItemCount.coerceIn(INITIAL_MEDIA_PAGE_SIZE, MEDIA_INDEX_PAGE_SIZE)
        val firstPage = mediaRepository.loadMediaPage(
            pageSize = firstPageSize,
            after = null,
            resolveCaptureDates = false
        )
        if (!firstPage.successful) return false
        if (requestGeneration != mediaPaginationGeneration) return false

        val loadedItems = ArrayList<MediaItem>(maxOf(targetItemCount, firstPage.items.size))
        val seenUris = HashSet<String>(maxOf(targetItemCount, firstPage.items.size))
        appendUniqueMediaItems(loadedItems, seenUris, firstPage.items)
        var cursor = firstPage.nextCursor
        var hasMore = firstPage.hasMore && cursor != null

        mediaPageCursor = cursor
        _state.update { it.copy(media = loadedItems.toList(), hasMoreMedia = hasMore) }
        enrichCaptureDatesInBackground(firstPage.items)

        if (loadedItems.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                MediaSnapshotCache.writeRecent(appContext, loadedItems)
            }
        }

        while (hasMore && loadedItems.size < targetItemCount) {
            val currentCursor = cursor ?: break
            val page = mediaRepository.loadMediaPage(
                pageSize = MEDIA_INDEX_PAGE_SIZE,
                after = currentCursor,
                resolveCaptureDates = false
            )
            if (requestGeneration != mediaPaginationGeneration) return false
            if (!page.successful) {
                hasMore = true
                break
            }

            val nextCursor = page.nextCursor
            val cursorAdvanced = nextCursor != null &&
                isMediaPageCursorAfter(nextCursor, currentCursor)
            appendUniqueMediaItems(loadedItems, seenUris, page.items)
            if (page.hasMore && !cursorAdvanced) {
                hasMore = false
            } else {
                cursor = nextCursor ?: currentCursor
                hasMore = page.hasMore
            }

            mediaPageCursor = cursor
            _state.update { it.copy(media = loadedItems.toList(), hasMoreMedia = hasMore) }
            enrichCaptureDatesInBackground(page.items)
        }

        if (requestGeneration == mediaPaginationGeneration) {
            mediaPageCursor = cursor
            _state.update { it.copy(media = loadedItems.toList(), hasMoreMedia = hasMore) }
            scope.launch(Dispatchers.IO) {
                MediaSnapshotCache.writeRecent(appContext, loadedItems)
            }
        }
        return true
    }

    /**
     * EXIF/XMP, video metadata, and Takeout sidecars can require additional file I/O.
     * Resolve them after publishing the fast MediaStore page, on one bounded worker.
     */
    private fun enrichCaptureDatesInBackground(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val requestedItems = items.toList()
        scope.launch(Dispatchers.IO) {
            captureDateEnrichmentMutex.withLock {
                val resolved = runCatching {
                    MediaCaptureDateResolver.resolveCaptureDates(appContext, requestedItems)
                }.getOrNull() ?: return@withLock
                if (resolved.isEmpty()) return@withLock

                val resolvedByUri = resolved.associateBy { it.uri }
                _state.update { state ->
                    if (state.media.isEmpty()) return@update state
                    var changed = false
                    val updatedMedia = state.media.map { current ->
                        val enriched = resolvedByUri[current.uri] ?: return@map current
                        val sameMediaVersion = current.id == enriched.id &&
                            current.name == enriched.name &&
                            current.sizeBytes == enriched.sizeBytes &&
                            current.dateAddedSeconds == enriched.dateAddedSeconds &&
                            current.dateModifiedSeconds == enriched.dateModifiedSeconds
                        if (sameMediaVersion && enriched.dateTakenMillis > 0L &&
                            enriched.dateTakenMillis != current.dateTakenMillis
                        ) {
                            changed = true
                            enriched
                        } else {
                            current
                        }
                    }
                    if (changed) state.copy(media = updatedMedia) else state
                }
            }
        }
    }

}

/**
 * Watches MediaStore image and video content changes with a 450ms debounce to keep the
 * paged index fresh without scanning redundantly during batch file operations.
 */
@Composable
fun MediaStoreObserverEffect(
    context: Context,
    onMediaStoreChanged: () -> Unit
) {
    DisposableEffect(context) {
        val handler = Handler(Looper.getMainLooper())
        var pendingRefresh: Runnable? = null
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                pendingRefresh?.let(handler::removeCallbacks)
                val task = Runnable {
                    pendingRefresh = null
                    onMediaStoreChanged()
                }
                pendingRefresh = task
                handler.postDelayed(task, 450L)
            }
        }
        val resolver = context.contentResolver
        resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        onDispose {
            pendingRefresh?.let(handler::removeCallbacks)
            resolver.unregisterContentObserver(observer)
        }
    }
}

}

/**
 * Watches MediaStore image and video content changes with a 450ms debounce to keep the
 * paged index fresh without scanning redundantly during batch file operations.
 */
@Composable
fun MediaStoreObserverEffect(
    context: Context,
    onMediaStoreChanged: () -> Unit
) {
    DisposableEffect(context) {
        val handler = Handler(Looper.getMainLooper())
        var pendingRefresh: Runnable? = null
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                pendingRefresh?.let(handler::removeCallbacks)
                val task = Runnable {
                    pendingRefresh = null
                    onMediaStoreChanged()
                }
                pendingRefresh = task
                handler.postDelayed(task, 450L)
            }
        }
        val resolver = context.contentResolver
        resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        onDispose {
            pendingRefresh?.let(handler::removeCallbacks)
            resolver.unregisterContentObserver(observer)
        }
    }
}
