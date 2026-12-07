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
import kotlinx.coroutines.yield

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
                // Keep older snapshot formats accurate. The resolver now trusts valid indexed
                // dates and only opens media files for rows that genuinely need date recovery.
                cached?.let { MediaCaptureDateResolver.resolveCaptureDates(appContext, it) }
            }
            if (!cachedSnapshot.isNullOrEmpty() && _state.value.media.isEmpty()) {
                // Snapshot rows already contain their resolved capture timestamps. Publish
                // them without an extra metadata/cache pass so the gallery paints immediately.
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
                    // Pull-to-refresh is available at the top of the gallery: refresh a
                    // bounded recent window immediately instead of re-querying every page the
                    // user happened to load in earlier browsing sessions. Background MediaStore
                    // notifications still reconcile the full loaded window when needed.
                    val refreshTarget = if (userInitiated) {
                        MEDIA_INDEX_PAGE_SIZE
                    } else {
                        maxOf(previousLoadedCount, MEDIA_INDEX_PAGE_SIZE)
                    }
                    val loaded = loadMediaWindow(
                        targetItemCount = refreshTarget,
                        preserveExistingItems = userInitiated && previousLoadedCount > 0
                    )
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
                    after = requestCursor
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
            var cursor = mediaPageCursor
            var hasMore = _state.value.hasMoreMedia && cursor != null
            var blockedDest: Destination? = null
            var hasPublishedProgress = false
            val pendingItems = ArrayList<MediaItem>(MEDIA_PROGRESS_PUBLISH_THRESHOLD)
            val seenUris = _state.value.media.mapTo(HashSet()) { it.uri }

            fun publishPending() {
                if (pendingItems.isEmpty()) return
                val batch = pendingItems.toList()
                pendingItems.clear()
                _state.update { state ->
                    state.copy(
                        // Pages have been fully date-resolved by MediaRepository. Publish the
                        // first batch promptly, then batch background updates to avoid repeatedly
                        // rebuilding search indexes, filters and large grid layouts per page.
                        media = mergeMediaItemsByUri(state.media, batch),
                        hasMoreMedia = hasMore,
                        autoLoadBlockedDestination = null
                    )
                }
                hasPublishedProgress = true
            }

            try {
                while (hasMore) {
                    val currentCursor = cursor ?: break
                    val page = mediaRepository.loadMediaPage(
                        pageSize = MEDIA_INDEX_PAGE_SIZE,
                        after = currentCursor
                    )
                    if (requestGeneration != mediaPaginationGeneration) return@launch
                    if (!page.successful) {
                        blockedDest = currentDestination
                        break
                    }

                    val nextCursor = page.nextCursor
                    val cursorAdvanced = nextCursor != null &&
                        isMediaPageCursorAfter(nextCursor, currentCursor)
                    if (page.hasMore && !cursorAdvanced) {
                        hasMore = false
                    } else {
                        cursor = nextCursor ?: currentCursor
                        hasMore = page.hasMore
                    }

                    mediaPageCursor = cursor
                    appendUniqueMediaItems(pendingItems, seenUris, page.items)
                    if (shouldPublishMediaProgress(
                            hasPublishedProgress = hasPublishedProgress,
                            pendingItemCount = pendingItems.size,
                            isAtLoadedEnd = false,
                            isScrollingNearLoadedEnd = false
                        ) || !hasMore
                    ) {
                        publishPending()
                        if (hasMore) yield()
                    }
                }

                if (requestGeneration == mediaPaginationGeneration) {
                    // Preserve any rows fetched before a retryable MediaStore failure.
                    publishPending()
                    mediaPageCursor = cursor
                    _state.update { state ->
                        state.copy(
                            hasMoreMedia = hasMore,
                            autoLoadBlockedDestination = if (!hasMore) null else blockedDest ?: state.autoLoadBlockedDestination
                        )
                    }
                    val snapshot = _state.value.media.toList()
                    scope.launch(Dispatchers.IO) {
                        MediaSnapshotCache.writeRecent(appContext, snapshot)
                        MediaCaptureDateResolver.flushCache(appContext)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration == mediaPaginationGeneration) {
                    publishPending()
                    _state.update { state ->
                        state.copy(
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
     * Loads a bounded first window atomically so refresh cannot race with scroll paging.
     * The remaining library is fetched only when the active screen actually needs it
     * or the user scrolls to the loaded boundary.
     */
    private suspend fun loadMediaWindow(
        targetItemCount: Int,
        preserveExistingItems: Boolean = false
    ): Boolean {
        val requestGeneration = mediaPaginationGeneration
        val firstPageSize = targetItemCount.coerceIn(INITIAL_MEDIA_PAGE_SIZE, MEDIA_INDEX_PAGE_SIZE)
        val firstPage = mediaRepository.loadMediaPage(
            pageSize = firstPageSize,
            after = null
        )
        if (!firstPage.successful) return false
        if (requestGeneration != mediaPaginationGeneration) return false

        val loadedItems = ArrayList<MediaItem>(maxOf(targetItemCount, firstPage.items.size))
        val seenUris = HashSet<String>(maxOf(targetItemCount, firstPage.items.size))
        appendUniqueMediaItems(loadedItems, seenUris, firstPage.items)
        var cursor = firstPage.nextCursor
        var hasMore = firstPage.hasMore && cursor != null

        while (hasMore && loadedItems.size < targetItemCount) {
            val currentCursor = cursor ?: break
            val page = mediaRepository.loadMediaPage(
                pageSize = MEDIA_INDEX_PAGE_SIZE,
                after = currentCursor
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
                break
            }
            cursor = nextCursor ?: currentCursor
            hasMore = page.hasMore
        }

        val refreshedSnapshot = loadedItems.toList()
        mediaPageCursor = cursor
        _state.update { state ->
            val publishedMedia = if (preserveExistingItems) {
                // Pull-to-refresh queries only the newest window. Keep the previously loaded
                // tail mounted so a fast refresh never collapses a large gallery back to 400.
                mergeMediaItemsByUri(refreshedSnapshot, state.media)
            } else {
                refreshedSnapshot
            }
            state.copy(media = publishedMedia, hasMoreMedia = hasMore)
        }
        scope.launch(Dispatchers.IO) {
            MediaCaptureDateResolver.flushCache(appContext)
        }
        if (refreshedSnapshot.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                MediaSnapshotCache.writeRecent(appContext, refreshedSnapshot)
            }
        }
        return true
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

