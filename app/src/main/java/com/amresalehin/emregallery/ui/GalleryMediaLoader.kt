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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.amresalehin.emregallery.data.HiddenMediaScanner
import com.amresalehin.emregallery.data.LockedVaultManager
import com.amresalehin.emregallery.data.MediaCatalogCache
import com.amresalehin.emregallery.data.MediaCatalogDatabase
import com.amresalehin.emregallery.data.MediaCaptureDateResolver
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaStoreCatalogRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

@Immutable
data class MediaLibraryState(
    val media: List<MediaItem> = emptyList(),
    val lockedVaultItems: List<MediaItem> = emptyList(),
    val loading: Boolean = false,
    /** True only after the complete cached catalogue or a successful live sync is published. */
    val isCatalogReady: Boolean = false,
    val isRefreshing: Boolean = false,
    val mediaLoadError: Boolean = false,
    val hasMoreMedia: Boolean = false,
    val isLoadingMoreMedia: Boolean = false,
    val isHydratingMediaOutline: Boolean = false,
    val autoLoadBlockedDestination: Destination? = null
)

/**
 * Loads known catalogue rows immediately, then reconciles only changed MediaStore records.
 *
 * Unlike page-oriented loading, the complete known collection is available before the background
 * sync begins, so the existing Home sort/group implementation always sees a complete source set.
 * The SQLite catalogue survives process death; generation checkpoints make subsequent refreshes
 * incremental instead of rereading and rewriting every item.
 */
class GalleryMediaLoader(
    private val appContext: Context,
    private val lockedVaultManager: LockedVaultManager,
    private val scope: CoroutineScope,
    private val hasPermissionProvider: () -> Boolean = { hasMediaPermission(appContext) }
) {
    private val catalogDatabase = MediaCatalogDatabase(appContext)
    private val catalogRepository = MediaStoreCatalogRepository(appContext, catalogDatabase)
    private val catalogSyncMutex = Mutex()

    private val _state = MutableStateFlow(
        MediaLibraryState(loading = hasPermissionProvider())
    )
    val state: StateFlow<MediaLibraryState> = _state.asStateFlow()

    private var lastPaginationDestination: Destination = Destination.HOME
    @Volatile
    private var visibleHiddenFoldersLower: Set<String> = emptySet()
    @Volatile
    private var mediaStoreItems: List<MediaItem> = emptyList()
    @Volatile
    private var hiddenItems: List<MediaItem> = emptyList()
    @Volatile
    private var hasCompletedLiveSync: Boolean = false
    private val activeUserRefreshCount = AtomicInteger(0)
    private var hiddenScanJob: Job? = null

    private fun combinedMedia(): List<MediaItem> {
        val base = mediaStoreItems
        val allowed = visibleHiddenFoldersLower
        val hidden = hiddenItems
        if (allowed.isEmpty() || hidden.isEmpty()) return base
        val visibleHidden = hidden.filter { item ->
            normalizeDeviceFolderPath(item.relativePath).lowercase(java.util.Locale.ROOT) in allowed
        }
        return if (visibleHidden.isNotEmpty()) base + visibleHidden else base
    }

    fun setVisibleHiddenFolders(folders: Set<String>) {
        val normalized = folders
            .map { normalizeDeviceFolderPath(it).lowercase(java.util.Locale.ROOT) }
            .filter { it.isNotBlank() }
            .toSet()
        if (visibleHiddenFoldersLower == normalized && (normalized.isEmpty() || hiddenItems.isNotEmpty())) return
        visibleHiddenFoldersLower = normalized
        hiddenScanJob?.cancel()
        if (normalized.isEmpty()) {
            hiddenItems = emptyList()
            if (mediaStoreItems.isNotEmpty()) {
                _state.update { it.copy(media = mediaStoreItems) }
            }
            return
        }
        if (hiddenItems.isNotEmpty()) {
            _state.update { it.copy(media = combinedMedia()) }
        }
        triggerHiddenFilesScan()
    }

    fun triggerHiddenFilesScan() {
        if (visibleHiddenFoldersLower.isEmpty()) return
        hiddenScanJob?.cancel()
        hiddenScanJob = scope.launch {
            val scanned = try {
                HiddenMediaScanner.scanHiddenMedia(appContext, mediaStoreItems)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyList()
            }
            ensureActive()
            if (visibleHiddenFoldersLower.isEmpty()) return@launch
            hiddenItems = scanned
            val combined = combinedMedia()
            _state.update { current ->
                current.copy(
                    media = combined,
                    loading = current.loading && combined.isEmpty()
                )
            }
        }
    }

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
            if (hasPermissionProvider()) {
                // Phase 1: load only the newest 90 items so the first viewport sorts, groups,
                // and starts decoding visible thumbnails immediately without waiting for the
                // entire SQLite catalogue or MediaStore sync.
                val fastSlice = withContext(Dispatchers.IO) {
                    runCatching { catalogDatabase.loadRecent(INITIAL_FAST_LOAD_LIMIT) }.getOrDefault(emptyList())
                }
                if (fastSlice.isNotEmpty() && _state.value.media.isEmpty()) {
                    mediaStoreItems = fastSlice
                    ThumbnailUtils.prefetchStartupThumbnails(
                        context = appContext,
                        uris = fastSlice.map { it.uri },
                        maxItems = 18
                    )
                    _state.update {
                        it.copy(
                            media = combinedMedia(),
                            loading = false,
                            mediaLoadError = false
                        )
                    }
                }
            }

            launch { refreshVaultItems() }
            if (!hasPermissionProvider()) return@launch

            // Phase 2: load the complete cached SQLite catalogue in the background.
            val cachedCatalog = withContext(Dispatchers.IO) {
                val saved = runCatching { catalogDatabase.loadAll() }.getOrDefault(emptyList())
                if (saved.isNotEmpty()) return@withContext saved

                // One-time migration from the previous binary catalogue implementation. The
                // SQLite catalogue becomes authoritative after this seed; no binary rewrite occurs.
                val legacy = MediaCatalogCache.read(appContext).orEmpty()
                if (legacy.isNotEmpty()) {
                    catalogDatabase.seedLegacyCatalogIfEmpty(legacy)
                }
                legacy
            }

            if (!hasCompletedLiveSync && cachedCatalog.isNotEmpty()) {
                if (cachedCatalog.size > mediaStoreItems.size) {
                    mediaStoreItems = cachedCatalog
                }
                // The fast recent slice is only a first-frame preview. People filtering may
                // discard valid identities until the full persisted catalogue is available.
                _state.update {
                    it.copy(
                        media = combinedMedia(),
                        loading = false,
                        mediaLoadError = false,
                        isCatalogReady = true
                    )
                }
            }

            // Phase 3: incremental MediaStore delta sync.
            val successful = synchronizeAndPublishCatalog()
            _state.update { current ->
                current.copy(
                    loading = false,
                    mediaLoadError = !successful && current.media.isEmpty(),
                    hasMoreMedia = false,
                    isLoadingMoreMedia = false,
                    isHydratingMediaOutline = false
                )
            }
        }
    }

    /**
     * Keep the current catalogue mounted during refresh. The SQLite rows and their generation
     * checkpoint are updated off the main thread; only the final changed collection is published.
     */
    fun refreshMedia(userInitiated: Boolean = false) {
        scope.launch {
            if (userInitiated) {
                activeUserRefreshCount.incrementAndGet()
            }
            var decremented = false
            try {
                val startTime = System.currentTimeMillis()
                _state.update { current ->
                    current.copy(
                        isRefreshing = activeUserRefreshCount.get() > 0,
                        loading = current.media.isEmpty() && hasPermissionProvider(),
                        mediaLoadError = false,
                        hasMoreMedia = false,
                        isLoadingMoreMedia = false,
                        isHydratingMediaOutline = false,
                        autoLoadBlockedDestination = null
                    )
                }

                val successful = if (hasPermissionProvider()) synchronizeAndPublishCatalog() else false

                if (userInitiated) {
                    val elapsed = System.currentTimeMillis() - startTime
                    if (elapsed < MIN_REFRESH_INDICATOR_MS) {
                        delay(MIN_REFRESH_INDICATOR_MS - elapsed)
                    }
                }
                val remainingUserRefreshes = if (userInitiated) {
                    decremented = true
                    activeUserRefreshCount.decrementAndGet().coerceAtLeast(0)
                } else {
                    activeUserRefreshCount.get()
                }
                _state.update { current ->
                    current.copy(
                        loading = false,
                        isRefreshing = remainingUserRefreshes > 0,
                        mediaLoadError = !successful && current.media.isEmpty(),
                        hasMoreMedia = false,
                        isLoadingMoreMedia = false,
                        isHydratingMediaOutline = false
                    )
                }
            } finally {
                if (userInitiated && !decremented) {
                    val remaining = activeUserRefreshCount.decrementAndGet().coerceAtLeast(0)
                    _state.update { current ->
                        current.copy(isRefreshing = remaining > 0)
                    }
                }
            }
        }
    }

    private suspend fun synchronizeAndPublishCatalog(): Boolean = catalogSyncMutex.withLock {
        if (!hasPermissionProvider()) return@withLock false
        val previous = mediaStoreItems
        val result = try {
            withContext(Dispatchers.IO) {
                catalogRepository.synchronize(
                    previousItems = previous,
                    onFastSnapshotReady = { fastItems ->
                        if (mediaStoreItems.isEmpty() && fastItems.isNotEmpty()) {
                            mediaStoreItems = fastItems
                            _state.update { current ->
                                if (current.media.isNotEmpty()) current else current.copy(
                                    media = combinedMedia(),
                                    loading = false,
                                    mediaLoadError = false
                                )
                            }
                        }
                    }
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("GalleryMediaLoader", "Suppressed exception: ${e.message}", e) }
            return@withLock false
        }

        if (!result.successful) return@withLock false

        mediaStoreItems = result.items
        hasCompletedLiveSync = true
        if (visibleHiddenFoldersLower.isNotEmpty()) {
            hiddenItems = runCatching {
                HiddenMediaScanner.scanHiddenMedia(appContext, mediaStoreItems)
            }.getOrDefault(hiddenItems)
        }
        _state.update { current ->
            current.copy(
                media = combinedMedia(),
                loading = false,
                mediaLoadError = false,
                hasMoreMedia = false,
                isLoadingMoreMedia = false,
                isHydratingMediaOutline = false,
                autoLoadBlockedDestination = null,
                isCatalogReady = true
            )
        }
        true
    }

    // The full known catalogue is published as one source set. Keep these callbacks for existing
    // screen contracts, but there is no partial-page boundary or background outline to advance.
    fun loadMoreMedia(currentDestination: Destination) = Unit

    fun loadAllMedia(currentDestination: Destination) = Unit

    private companion object {
        const val MIN_REFRESH_INDICATOR_MS = 220L
        const val INITIAL_FAST_LOAD_LIMIT = 90
    }
}

/**
 * Debounced MediaStore observer. Notifications are handled as incremental generation changes by
 * MediaStoreCatalogRepository; the observer itself never queries the provider on the main thread.
 */
@Composable
fun MediaStoreObserverEffect(
    context: Context,
    onMediaStoreChanged: () -> Unit
) {
    val latestOnMediaStoreChanged by rememberUpdatedState(onMediaStoreChanged)
    DisposableEffect(context) {
        val handler = Handler(Looper.getMainLooper())
        var pendingRefresh: Runnable? = null
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                pendingRefresh?.let(handler::removeCallbacks)
                val task = Runnable {
                    pendingRefresh = null
                    latestOnMediaStoreChanged()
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
