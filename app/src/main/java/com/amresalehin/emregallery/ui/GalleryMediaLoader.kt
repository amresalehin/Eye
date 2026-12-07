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
import com.amresalehin.emregallery.data.MediaCatalogCache
import com.amresalehin.emregallery.data.MediaCaptureDateResolver
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaStoreCatalogRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
 * Owns the complete metadata catalogue and its cold-start cache.
 *
 * A single MediaStore metadata scan reconciles the catalogue; unchanged entries retain their
 * previously resolved capture timestamps. The complete result is published atomically so
 * Home can sort and group the same full data set from the first frame, rather than appending
 * provider-date pages that later move when EXIF/Takeout dates or a different sort are applied.
 * Thumbnail decoding remains lazy and is scheduled separately by Coil.
 */
class GalleryMediaLoader(
    private val appContext: Context,
    private val lockedVaultManager: LockedVaultManager,
    private val scope: CoroutineScope,
    private val hasPermissionProvider: () -> Boolean = { hasMediaPermission(appContext) }
) {
    private val catalogRepository = MediaStoreCatalogRepository(appContext)
    private val catalogSyncMutex = Mutex()

    private val _state = MutableStateFlow(
        MediaLibraryState(loading = hasPermissionProvider())
    )
    val state: StateFlow<MediaLibraryState> = _state.asStateFlow()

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

            val cachedCatalog = withContext(Dispatchers.IO) {
                MediaCatalogCache.read(appContext)
            }
            if (cachedCatalog != null) {
                _state.update { current ->
                    current.copy(
                        media = cachedCatalog,
                        loading = false,
                        mediaLoadError = false,
                        hasMoreMedia = false,
                        isLoadingMoreMedia = false,
                        isHydratingMediaOutline = false
                    )
                }
                prewarmFirstVisibleThumbnails(cachedCatalog)
            } else {
                _state.update { it.copy(loading = true, mediaLoadError = false) }
            }

            val successful = synchronizeAndPublishCatalog()
            if (!successful) {
                _state.update { current ->
                    current.copy(
                        loading = false,
                        mediaLoadError = current.media.isEmpty(),
                        hasMoreMedia = false,
                        isLoadingMoreMedia = false,
                        isHydratingMediaOutline = false
                    )
                }
            }
        }
    }

    /**
     * Reconcile on MediaStore notifications and pull-to-refresh. The current catalogue remains
     * visible while the metadata-only scan runs, so a refresh never collapses the grid to a
     * partial page. Failed/incomplete provider scans never delete cached rows.
     */
    fun refreshMedia(userInitiated: Boolean = false) {
        scope.launch {
            val startTime = System.currentTimeMillis()
            _state.update { current ->
                current.copy(
                    isRefreshing = if (userInitiated) true else current.isRefreshing,
                    loading = current.media.isEmpty() && hasPermissionProvider(),
                    mediaLoadError = false,
                    hasMoreMedia = false,
                    isLoadingMoreMedia = false,
                    isHydratingMediaOutline = false,
                    autoLoadBlockedDestination = null
                )
            }

            val successful = if (hasPermissionProvider()) {
                synchronizeAndPublishCatalog()
            } else {
                false
            }

            if (userInitiated) {
                val elapsed = System.currentTimeMillis() - startTime
                if (elapsed < MIN_REFRESH_INDICATOR_MS) {
                    delay(MIN_REFRESH_INDICATOR_MS - elapsed)
                }
            }
            _state.update { current ->
                current.copy(
                    loading = false,
                    isRefreshing = false,
                    mediaLoadError = !successful && current.media.isEmpty(),
                    hasMoreMedia = false,
                    isLoadingMoreMedia = false,
                    isHydratingMediaOutline = false
                )
            }
        }
    }

    /**
     * Serializes scans and publishes only a complete, successful catalogue. MediaStore is read
     * once per refresh; files are opened only for rows whose indexed metadata changed or whose
     * capture date still needs recovery.
     */
    private suspend fun synchronizeAndPublishCatalog(): Boolean = catalogSyncMutex.withLock {
        if (!hasPermissionProvider()) return@withLock false

        val previous = _state.value.media
        val result = try {
            withContext(Dispatchers.IO) {
                catalogRepository.synchronize(previous)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock false
        }
        if (!result.successful) return@withLock false

        _state.update { current ->
            current.copy(
                media = result.items,
                loading = false,
                mediaLoadError = false,
                hasMoreMedia = false,
                isLoadingMoreMedia = false,
                isHydratingMediaOutline = false,
                autoLoadBlockedDestination = null
            )
        }

        withContext(Dispatchers.IO) {
            MediaCatalogCache.write(appContext, result.items)
            MediaCaptureDateResolver.flushCache(appContext)
        }
        prewarmFirstVisibleThumbnails(result.items)
        true
    }

    private fun prewarmFirstVisibleThumbnails(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val firstVisibleUris = items.asSequence()
            .map { it.uri }
            .filter(String::isNotBlank)
            .take(12)
            .toList()
        scope.launch(Dispatchers.Default) {
            ThumbnailUtils.prefetchStartupThumbnails(appContext, firstVisibleUris)
        }
    }

    // The catalogue is complete before it is exposed. These callbacks remain for existing
    // screen contracts, but there is no scroll-pagination boundary to advance or hydrate.
    fun loadMoreMedia(currentDestination: Destination) = Unit

    fun loadAllMedia(currentDestination: Destination) = Unit

    private companion object {
        const val MIN_REFRESH_INDICATOR_MS = 400L
    }
}

/**
 * Watches MediaStore image and video content changes with a short debounce, then reconciles
 * the catalogue. The observer never performs a query or image decode on the main thread.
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
