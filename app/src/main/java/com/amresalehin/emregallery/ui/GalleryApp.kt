package com.amresalehin.emregallery.ui

import android.content.Intent
import android.content.Context
import android.content.ContextWrapper
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.IntentSenderRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.BrowserTabOpenRequest
import com.amresalehin.emregallery.LaunchState
import com.amresalehin.emregallery.MainActivity
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.LockedVaultManager
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaPageCursor
import com.amresalehin.emregallery.data.MediaRepository
import com.amresalehin.emregallery.data.appendUniqueMediaItems
import com.amresalehin.emregallery.data.isMediaPageCursorAfter
import com.amresalehin.emregallery.data.mergeMediaItemsByUri
import com.amresalehin.emregallery.data.MediaSnapshotCache
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.SearchFilterState
import com.amresalehin.emregallery.data.SuggestionType
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceEngineRegistry
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.data.StoryGroup

data class NavBackStackEntry(
    val destination: Destination,
    val selectedMedia: MediaItem? = null,
    val viewerMediaList: List<MediaItem> = emptyList(),
    val viewerStoryTitle: String? = null,
    val viewerStories: List<StoryGroup> = emptyList(),
    val currentStoryIndex: Int = 0,
    val mapFocusItem: MediaItem? = null,
    val albumFilter: String? = null,
    val albumFilterReturnDestination: Destination = Destination.ALBUMS,
    val inboxInitialViewMode: DownloaderViewMode = DownloaderViewMode.SEARCH_PAGE,
    val inboxInitialStack: com.amresalehin.emregallery.data.MediaInboxStack? = null,
    val isDeviceFolderCollection: Boolean = false
)

private data class PreparedFolderCollection(
    val folderPath: String,
    val returnDestination: Destination,
    val sourceMedia: List<MediaItem>,
    val sourceHidden: Set<String>,
    val sourceInBin: Set<String>,
    val sourceArchive: Set<String>,
    val filteredMedia: List<MediaItem>,
    val scannedItems: Int,
    val totalItems: Int,
    val isComplete: Boolean
)

private const val INITIAL_MEDIA_PAGE_SIZE = 90
private const val MEDIA_INDEX_PAGE_SIZE = 400

val LocalViewerCoordinatedProgress = compositionLocalOf<() -> Float> { { 0f } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryApp(
    externalBrowserOpenRequest: BrowserTabOpenRequest? = null,
    onExternalBrowserOpenRequestConsumed: ((Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val mainActivity = remember(context) { context.findMainActivity() }
    val isInPipMode = mainActivity?.isInPipMode == true
    val scope = rememberCoroutineScope()
    val prefs = remember { PreferencesRepository(context.applicationContext) }
    val mediaRepository = remember { MediaRepository(context.contentResolver, context.applicationContext) }
    val lockedVaultManager = remember { LockedVaultManager(context.applicationContext) }
    var destination by remember { mutableStateOf(Destination.HOME) }
    var previousDestination by remember { mutableStateOf(Destination.HOME) }
    var albumFilterReturnDestination by remember { mutableStateOf(Destination.ALBUMS) }
    var media by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var mediaPageCursor by remember { mutableStateOf<MediaPageCursor?>(null) }
    var hasMoreMedia by remember { mutableStateOf(false) }
    var isLoadingMoreMedia by remember { mutableStateOf(false) }
    var isHydratingMediaOutline by remember { mutableStateOf(false) }
    var mediaPaginationGeneration by remember { mutableIntStateOf(0) }
    var lockedVaultItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(hasMediaPermission(context)) }
    var selectedMedia by remember { mutableStateOf<MediaItem?>(null) }
    var viewerMediaList by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var viewerStoryTitle by remember { mutableStateOf<String?>(null) }
    var viewerStories by remember { mutableStateOf<List<StoryGroup>>(emptyList()) }
    var currentStoryIndex by remember { mutableIntStateOf(0) }
    var mapFocusItem by remember { mutableStateOf<MediaItem?>(null) }
    val backStack = remember { mutableStateListOf<NavBackStackEntry>() }
    val viewerTransitionProgress = remember { Animatable(0f) }
    val viewerSaveableStateHolder = rememberSaveableStateHolder()
    var showViewerControls by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var searchStage by remember { mutableStateOf(SearchStage.DISCOVERY) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingSearchFilter by remember { mutableStateOf<SearchFilterState?>(null) }
    var returnToViewerOnSearchFilterBack by remember { mutableStateOf(false) }
    var albumFilter by remember { mutableStateOf<String?>(null) }
    val favourites by prefs.favourites.collectAsStateWithLifecycle(initialValue = emptySet())
    val hidden by prefs.hidden.collectAsStateWithLifecycle(initialValue = emptySet())
    val inBin by prefs.bin.collectAsStateWithLifecycle(initialValue = emptySet())
    val archive by prefs.archive.collectAsStateWithLifecycle(initialValue = emptySet())
    val recentSearches by prefs.recentSearches.collectAsStateWithLifecycle(initialValue = emptyList())
    val themePref by prefs.theme.collectAsStateWithLifecycle(initialValue = "system")
    val customAlbums by prefs.customAlbums.collectAsStateWithLifecycle(initialValue = emptyList())
    val sortOrderPref by prefs.sortOrder.collectAsStateWithLifecycle(initialValue = "date_desc")
    val groupByPref by prefs.groupBy.collectAsStateWithLifecycle(initialValue = "day")
    val folderSortOrderPref by prefs.folderSortOrder.collectAsStateWithLifecycle(initialValue = "name_asc")
    val gridColumnsPref by prefs.gridColumns.collectAsStateWithLifecycle(initialValue = 3)
    val persistedGridStylePref by prefs.gridStyle.collectAsStateWithLifecycle(initialValue = "square")
    val gridStylePref = normalizeHomeGridStyle(persistedGridStylePref)
    val deviceFoldersCatalogueSortOrderPref by prefs.deviceFoldersCatalogueSortOrder.collectAsStateWithLifecycle(initialValue = "name_asc")
    val deviceFoldersCatalogueGroupByPref by prefs.deviceFoldersCatalogueGroupBy.collectAsStateWithLifecycle(initialValue = "initial")
    val albumCatalogueGroupByPref by prefs.albumCatalogueGroupBy.collectAsStateWithLifecycle(initialValue = "initial")
    val albumCatalogueSortOrderPref by prefs.albumCatalogueSortOrder.collectAsStateWithLifecycle(initialValue = "name_asc")
    val deviceFoldersCatalogueGridColumnsPref by prefs.deviceFoldersCatalogueGridColumns.collectAsStateWithLifecycle(initialValue = 3)
    val deviceFoldersCatalogueGridStylePref by prefs.deviceFoldersCatalogueGridStyle.collectAsStateWithLifecycle(initialValue = "square")
    val deviceFoldersCatalogueListViewPref by prefs.deviceFoldersCatalogueListView.collectAsStateWithLifecycle(initialValue = true)
    val searchSortOrderPref by prefs.searchSortOrder.collectAsStateWithLifecycle(initialValue = "date_desc")
    val searchGroupByPref by prefs.searchGroupBy.collectAsStateWithLifecycle(initialValue = "day")
    val searchGridColumnsPref by prefs.searchGridColumns.collectAsStateWithLifecycle(initialValue = 3)
    val searchGridStylePref by prefs.searchGridStyle.collectAsStateWithLifecycle(initialValue = "masonry")
    val searchListViewPref by prefs.searchListView.collectAsStateWithLifecycle(initialValue = false)
    val albumContentSortOrderPref by prefs.albumContentSortOrder.collectAsStateWithLifecycle(initialValue = "date_desc")
    val albumContentGroupByPref by prefs.albumContentGroupBy.collectAsStateWithLifecycle(initialValue = "day")
    val albumContentGridColumnsPref by prefs.albumContentGridColumns.collectAsStateWithLifecycle(initialValue = 3)
    val albumContentGridStylePref by prefs.albumContentGridStyle.collectAsStateWithLifecycle(initialValue = "masonry")
    val albumContentListViewPref by prefs.albumContentListView.collectAsStateWithLifecycle(initialValue = false)
    val folderContentSortOrderPref by prefs.folderContentSortOrder.collectAsStateWithLifecycle(initialValue = "date_desc")
    val folderContentGroupByPref by prefs.folderContentGroupBy.collectAsStateWithLifecycle(initialValue = "day")
    val folderContentGridColumnsPref by prefs.folderContentGridColumns.collectAsStateWithLifecycle(initialValue = 3)
    val folderContentGridStylePref by prefs.folderContentGridStyle.collectAsStateWithLifecycle(initialValue = "masonry")
    val folderContentListViewPref by prefs.folderContentListView.collectAsStateWithLifecycle(initialValue = false)
    val binSortOrderPref by prefs.binSortOrder.collectAsStateWithLifecycle(initialValue = "date_taken_desc")
    val binGroupByPref by prefs.binGroupBy.collectAsStateWithLifecycle(initialValue = "none")
    val binGridColumnsPref by prefs.binGridColumns.collectAsStateWithLifecycle(initialValue = 2)
    val binGridStylePref by prefs.binGridStyle.collectAsStateWithLifecycle(initialValue = "square")
    val binListViewPref by prefs.binListView.collectAsStateWithLifecycle(initialValue = false)
    val lockedFolderSortOrderPref by prefs.lockedFolderSortOrder.collectAsStateWithLifecycle(initialValue = "date_taken_desc")
    val lockedFolderGroupByPref by prefs.lockedFolderGroupBy.collectAsStateWithLifecycle(initialValue = "none")
    val lockedFolderGridColumnsPref by prefs.lockedFolderGridColumns.collectAsStateWithLifecycle(initialValue = 2)
    val lockedFolderGridStylePref by prefs.lockedFolderGridStyle.collectAsStateWithLifecycle(initialValue = "square")
    val lockedFolderListViewPref by prefs.lockedFolderListView.collectAsStateWithLifecycle(initialValue = false)
    val archiveSortOrderPref by prefs.archiveSortOrder.collectAsStateWithLifecycle(initialValue = "date_taken_desc")
    val archiveGroupByPref by prefs.archiveGroupBy.collectAsStateWithLifecycle(initialValue = "none")
    val archiveGridColumnsPref by prefs.archiveGridColumns.collectAsStateWithLifecycle(initialValue = 2)
    val archiveGridStylePref by prefs.archiveGridStyle.collectAsStateWithLifecycle(initialValue = "square")
    val archiveListViewPref by prefs.archiveListView.collectAsStateWithLifecycle(initialValue = false)
    val favouritesSortOrderPref by prefs.favouritesSortOrder.collectAsStateWithLifecycle(initialValue = "date_taken_desc")
    val favouritesGroupByPref by prefs.favouritesGroupBy.collectAsStateWithLifecycle(initialValue = "none")
    val favouritesGridColumnsPref by prefs.favouritesGridColumns.collectAsStateWithLifecycle(initialValue = 2)
    val favouritesGridStylePref by prefs.favouritesGridStyle.collectAsStateWithLifecycle(initialValue = "square")
    val favouritesListViewPref by prefs.favouritesListView.collectAsStateWithLifecycle(initialValue = false)
    val ocrLanguagesPref by prefs.ocrLanguages.collectAsStateWithLifecycle(initialValue = setOf("eng"))
    val mlKitLanguagesPref by prefs.mlKitLanguages.collectAsStateWithLifecycle(initialValue = setOf("latin"))
    val ocrModelPref by prefs.ocrModel.collectAsStateWithLifecycle(initialValue = "fast")
    val ocrEnginePref by prefs.ocrEngine.collectAsStateWithLifecycle(initialValue = "tesseract")
    val customTagsMap by prefs.customTagsMap.collectAsStateWithLifecycle(initialValue = emptyMap())
    val customPeopleMap by prefs.customPeopleMap.collectAsStateWithLifecycle(initialValue = emptyMap())
    // Keep Home's position independent from folder and album browsing. The collection
    // state is keyed by the selected collection so each newly opened collection starts
    // at the top, while returning from the viewer preserves that collection's position.
    // Do not restore a previous process' scroll offset on a fresh launch. Keep this
    // state in composition so navigating away and back within the same process still
    // preserves Home's position, while process/activity saved-state restoration cannot
    // reopen Home partway down the gallery.
    val homeListState = remember { androidx.compose.foundation.lazy.LazyListState() }
    // HomeScreen's prepared rows are separate from LazyListState. Keep each dataset's
    // prepared rows alive outside the changing keyed HomeScreen composition as well.
    val homeGridState = remember { HomeScreenGridState() }
    var collectionOpenGeneration by remember { mutableIntStateOf(0) }
    var folderOpenGeneration by remember { mutableIntStateOf(0) }
    var folderOpenRequestId by remember { mutableIntStateOf(0) }
    var preparedFolderCollection by remember { mutableStateOf<PreparedFolderCollection?>(null) }
    var isDeviceFolderCollection by remember { mutableStateOf(false) }
    val albumCollectionListState = key(albumFilter, albumFilterReturnDestination, collectionOpenGeneration) {
        androidx.compose.foundation.lazy.rememberLazyListState()
    }
    val albumCollectionGridState = key(albumFilter, albumFilterReturnDestination, collectionOpenGeneration) {
        remember { HomeScreenGridState() }
    }
    // A newly opened device folder always receives a brand-new scroll state at the top.
    // Keep both its list position and prepared rows separate from Home.
    val folderListState = key(albumFilter, folderOpenGeneration) {
        androidx.compose.foundation.lazy.rememberLazyListState(
            initialFirstVisibleItemIndex = 0,
            initialFirstVisibleItemScrollOffset = 0
        )
    }
    val folderGridState = key(albumFilter, folderOpenGeneration) {
        remember { HomeScreenGridState() }
    }
    var showHomeViewOptionsSheet by remember { mutableStateOf(false) }
    var albumCatalogListView by remember { mutableStateOf(true) }
    var showSidePanel by remember { mutableStateOf(false) }
    val lockedFolderPinHash by prefs.lockedFolderPinHash.collectAsStateWithLifecycle(initialValue = null)
    var isLockedFolderUnlocked by remember { mutableStateOf(false) }
    var pendingPermanentDeleteUris by remember { mutableStateOf<List<String>>(emptyList()) }
    // SharedPreferences may still be loading its XML file on a cold process start.
    // Never perform this synchronous read during composition on the UI thread.
    val isWelcomeCompletedInit by produceState<Boolean?>(initialValue = null, prefs) {
        value = withContext(Dispatchers.IO) {
            prefs.isWelcomeCompletedSync()
        }
    }
    val hasCompletedWelcomeFlow by prefs.hasCompletedWelcome.collectAsStateWithLifecycle(initialValue = LaunchState.welcomeCompleted)
    val hasCompletedWelcome = hasCompletedWelcomeFlow || isWelcomeCompletedInit == true || LaunchState.welcomeCompleted
    var homeSelectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    val snackbarHostState = remember { SnackbarHostState() }
    var showLockedFolderSetupPrompt by remember { mutableStateOf(false) }
    var activePersonId by remember { mutableStateOf<String?>(null) }
    var hasOpenedPeopleScreen by remember { mutableStateOf(false) }
    var hasOpenedAlbumsScreen by remember { mutableStateOf(false) }
    var inboxInitialViewMode by remember { mutableStateOf(DownloaderViewMode.SEARCH_PAGE) }
    var inboxInitialStack by remember { mutableStateOf<com.amresalehin.emregallery.data.MediaInboxStack?>(null) }
    var showInboxGlobalNavigation by remember { mutableStateOf(true) }
    var hasOpenedAlbumBrowser by remember { mutableStateOf(false) }
    var isAlbumBrowserVisible by remember { mutableStateOf(false) }
    var albumBrowserInitialUrl by remember { mutableStateOf("") }
    var albumBrowserNavigationRequestId by remember { mutableStateOf(0) }

    LaunchedEffect(externalBrowserOpenRequest?.requestId) {
        val request = externalBrowserOpenRequest ?: return@LaunchedEffect
        albumBrowserInitialUrl = request.url
        albumBrowserNavigationRequestId += 1
        hasOpenedAlbumBrowser = true
        isAlbumBrowserVisible = true
        onExternalBrowserOpenRequestConsumed?.invoke(request.requestId)
    }

    var isRefreshing by remember { mutableStateOf(false) }
    var mediaLoadError by remember { mutableStateOf(false) }
    var mediaPaginationAutoLoadBlockedDestination by remember { mutableStateOf<Destination?>(null) }
    var lastMediaPaginationDestination by remember { mutableStateOf(destination) }
    LaunchedEffect(destination) {
        if (lastMediaPaginationDestination != destination) {
            lastMediaPaginationDestination = destination
            mediaPaginationAutoLoadBlockedDestination = null
        }
    }

    fun hydrateRemainingMediaOutline(
        requestGeneration: Int,
        initialItems: List<MediaItem>,
        initialCursor: MediaPageCursor?,
        initialHasMore: Boolean
    ) {
        if (!initialHasMore || initialCursor == null) return
        isHydratingMediaOutline = true
        scope.launch {
            val loadedItems = ArrayList<MediaItem>(initialItems.size + MEDIA_INDEX_PAGE_SIZE)
            val seenUris = HashSet<String>(initialItems.size + MEDIA_INDEX_PAGE_SIZE)
            appendUniqueMediaItems(loadedItems, seenUris, initialItems)
            var cursor: MediaPageCursor? = initialCursor
            var hasMore = initialHasMore
            var nextPublishThreshold = 450
            try {
                while (hasMore && requestGeneration == mediaPaginationGeneration) {
                    val page = mediaRepository.loadMediaPage(
                        pageSize = MEDIA_INDEX_PAGE_SIZE,
                        after = cursor
                    )
                    if (requestGeneration != mediaPaginationGeneration) return@launch
                    if (!page.successful) {
                        // A failed query is not an end-of-library marker. Keep the last
                        // successful cursor; once hydration ends, the Home near-end observer
                        // can retry this page through loadMoreMedia().
                        hasMore = true
                        break
                    }
                    val nextCursor = page.nextCursor
                    val cursorAdvanced = nextCursor != null &&
                        cursor != null && isMediaPageCursorAfter(nextCursor, cursor)
                    appendUniqueMediaItems(loadedItems, seenUris, page.items)
                    if (page.hasMore && !cursorAdvanced) {
                        hasMore = false
                        break
                    }
                    cursor = nextCursor ?: cursor
                    hasMore = page.hasMore

                    // Publish outline metadata at spaced checkpoints so the entire library
                    // becomes immediately scrollable without triggering redundant re-sorts.
                    if (!hasMore || loadedItems.size >= nextPublishThreshold) {
                        media = loadedItems.toList()
                        mediaPageCursor = cursor
                        hasMoreMedia = hasMore
                        nextPublishThreshold = when {
                            nextPublishThreshold < 1_500 -> 1_500
                            nextPublishThreshold < 5_000 -> 5_000
                            else -> nextPublishThreshold + 5_000
                        }
                    }
                    if (hasMore) delay(16L)
                }
                if (requestGeneration == mediaPaginationGeneration) {
                    media = loadedItems.toList()
                    mediaPageCursor = cursor
                    hasMoreMedia = hasMore
                    val snapshotSource = loadedItems.take(180)
                    scope.launch(Dispatchers.IO) {
                        MediaSnapshotCache.writeRecent(context.applicationContext, snapshotSource)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requestGeneration == mediaPaginationGeneration) {
                    media = loadedItems.toList()
                    mediaPageCursor = cursor
                    hasMoreMedia = hasMore
                }
            } finally {
                if (requestGeneration == mediaPaginationGeneration) {
                    isHydratingMediaOutline = false
                }
            }
        }
    }

    suspend fun loadMediaWindow(
        targetItemCount: Int,
        hydrateRemainder: Boolean = true
    ): Boolean {
        val requestGeneration = mediaPaginationGeneration
        val firstPageSize = targetItemCount.coerceIn(INITIAL_MEDIA_PAGE_SIZE, MEDIA_INDEX_PAGE_SIZE)
        val firstPage = mediaRepository.loadMediaPage(pageSize = firstPageSize, after = null)
        if (!firstPage.successful) return false

        if (requestGeneration != mediaPaginationGeneration) return false
        val loadedItems = ArrayList<MediaItem>(maxOf(targetItemCount, firstPage.items.size))
        val seenUris = HashSet<String>(maxOf(targetItemCount, firstPage.items.size))
        appendUniqueMediaItems(loadedItems, seenUris, firstPage.items)
        var cursor = firstPage.nextCursor
        var hasMore = firstPage.hasMore && cursor != null

        while (hasMore && loadedItems.size < targetItemCount) {
            val page = mediaRepository.loadMediaPage(pageSize = MEDIA_INDEX_PAGE_SIZE, after = cursor)
            if (requestGeneration != mediaPaginationGeneration) return false
            if (!page.successful) {
                // Keep the first usable window and resume from its last successful page.
                hasMore = true
                break
            }
            val nextCursor = page.nextCursor
            val cursorAdvanced = nextCursor != null &&
                cursor != null && isMediaPageCursorAfter(nextCursor, cursor)
            appendUniqueMediaItems(loadedItems, seenUris, page.items)
            if (page.hasMore && !cursorAdvanced) {
                hasMore = false
                break
            }
            cursor = nextCursor ?: cursor
            hasMore = page.hasMore
        }

        val initialSnapshot = loadedItems.toList()
        media = initialSnapshot
        mediaPageCursor = cursor
        hasMoreMedia = hasMore
        if (initialSnapshot.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                MediaSnapshotCache.writeRecent(context.applicationContext, initialSnapshot)
            }
        }
        if (hydrateRemainder && hasMore) {
            hydrateRemainingMediaOutline(
                requestGeneration = requestGeneration,
                initialItems = initialSnapshot,
                initialCursor = cursor,
                initialHasMore = true
            )
        }
        return true
    }

    fun loadMoreMedia() {
        if (!hasMoreMedia || isLoadingMoreMedia || isHydratingMediaOutline ||
            mediaPaginationAutoLoadBlockedDestination == destination
        ) return
        val requestCursor = mediaPageCursor ?: return
        val requestGeneration = mediaPaginationGeneration
        isLoadingMoreMedia = true
        scope.launch {
            try {
                val page = mediaRepository.loadMediaPage(
                    pageSize = MEDIA_INDEX_PAGE_SIZE,
                    after = requestCursor
                )
                if (requestGeneration != mediaPaginationGeneration) return@launch
                if (!page.successful) {
                    // Keep the same cursor and wait for a user retry gesture.
                    hasMoreMedia = true
                    mediaPaginationAutoLoadBlockedDestination = destination
                    return@launch
                }
                if (page.items.isNotEmpty()) media = mergeMediaItemsByUri(media, page.items)
                val nextCursor = page.nextCursor
                val cursorAdvanced = nextCursor != null && isMediaPageCursorAfter(nextCursor, requestCursor)
                mediaPageCursor = nextCursor ?: requestCursor
                hasMoreMedia = page.hasMore && cursorAdvanced
                mediaPaginationAutoLoadBlockedDestination = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Retain the current cursor and wait for a user retry gesture.
                hasMoreMedia = true
                mediaPaginationAutoLoadBlockedDestination = destination
            } finally {
                if (requestGeneration == mediaPaginationGeneration) {
                    isLoadingMoreMedia = false
                }
            }
        }
    }

    fun loadAllMedia() {
        if (!hasMoreMedia || isLoadingMoreMedia || isHydratingMediaOutline ||
            mediaPaginationAutoLoadBlockedDestination == destination
        ) return
        mediaPaginationGeneration++
        isHydratingMediaOutline = false
        val requestGeneration = mediaPaginationGeneration
        isLoadingMoreMedia = true
        scope.launch {
            val loadedItems = ArrayList<MediaItem>(media.size + MEDIA_INDEX_PAGE_SIZE)
            val seenUris = HashSet<String>(media.size + MEDIA_INDEX_PAGE_SIZE)
            appendUniqueMediaItems(loadedItems, seenUris, media)
            var cursor = mediaPageCursor
            var hasMore = hasMoreMedia && cursor != null
            try {
                while (hasMore) {
                    val currentCursor = cursor ?: break
                    val page = mediaRepository.loadMediaPage(
                        pageSize = MEDIA_INDEX_PAGE_SIZE,
                        after = currentCursor
                    )
                    if (requestGeneration != mediaPaginationGeneration) return@launch
                    if (!page.successful) {
                        // Keep already loaded media; the failed page remains pending.
                        hasMore = true
                        mediaPaginationAutoLoadBlockedDestination = destination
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
                if (requestGeneration == mediaPaginationGeneration) {
                    media = loadedItems
                    mediaPageCursor = cursor
                    hasMoreMedia = hasMore
                    if (!hasMore) mediaPaginationAutoLoadBlockedDestination = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the already loaded window and cursor; avoid an automatic retry loop.
                hasMoreMedia = hasMore
                mediaPaginationAutoLoadBlockedDestination = destination
            } finally {
                if (requestGeneration == mediaPaginationGeneration) {
                    isLoadingMoreMedia = false
                }
            }
        }
    }

    fun refreshMedia(userInitiated: Boolean = false) {
        scope.launch {
            mediaPaginationAutoLoadBlockedDestination = null
            mediaPaginationGeneration++
            isLoadingMoreMedia = false
            isHydratingMediaOutline = false
            val previousLoadedCount = media.size
            if (userInitiated) {
                isRefreshing = true
                mediaLoadError = false
            } else {
                if (media.isEmpty()) loading = true
                mediaLoadError = false
            }
            val startTime = System.currentTimeMillis()
            scope.launch {
                lockedVaultItems = withContext(Dispatchers.IO) {
                    runCatching { lockedVaultManager.getVaultItems() }.getOrDefault(emptyList())
                }
            }

            if (hasMediaPermission(context)) {
                try {
                    val loaded = loadMediaWindow(maxOf(previousLoadedCount, MEDIA_INDEX_PAGE_SIZE))
                    if (loaded) {
                        loading = false
                        mediaLoadError = false
                    } else {
                        mediaLoadError = media.isEmpty()
                        if (media.isNotEmpty()) loading = false
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    mediaLoadError = media.isEmpty()
                    if (media.isNotEmpty()) loading = false
                }
            }
            if (userInitiated) {
                val elapsed = System.currentTimeMillis() - startTime
                if (elapsed < 400L) delay(400L - elapsed)
                isRefreshing = false
            } else {
                loading = false
            }
        }
    }
    // Keep the persistent index fresh while the app is open. The observer is debounced
    // because MediaStore can emit several notifications for one multi-file operation; the
    // repository then fetches only the new generation delta rather than rescanning the library.
    DisposableEffect(context, mediaRepository) {
        val handler = Handler(Looper.getMainLooper())
        var pendingRefresh: Runnable? = null
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                pendingRefresh?.let(handler::removeCallbacks)
                val task = Runnable {
                    pendingRefresh = null
                    refreshMedia()
                }
                pendingRefresh = task
                handler.postDelayed(task, 450L)
            }
        }
        val resolver = context.contentResolver
        resolver.registerContentObserver(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            observer
        )
        resolver.registerContentObserver(
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            true,
            observer
        )
        onDispose {
            pendingRefresh?.let(handler::removeCallbacks)
            resolver.unregisterContentObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        scope.launch(Dispatchers.IO) {
            lockedVaultItems = runCatching { lockedVaultManager.getVaultItems() }.getOrDefault(emptyList())
        }
        if (hasMediaPermission(context)) {
            // Paint the cached recent outline immediately on cold start while MediaStore
            // loads the authoritative first page and hydrates the rest in the background.
            val cachedSnapshot = withContext(Dispatchers.IO) {
                MediaSnapshotCache.read(context.applicationContext)?.distinctBy { it.uri }
            }
            if (!cachedSnapshot.isNullOrEmpty() && media.isEmpty()) {
                media = cachedSnapshot
                loading = false
                val cachedUris = cachedSnapshot.map { it.uri }
                scope.launch(Dispatchers.Default) {
                    ThumbnailUtils.prefetchStartupThumbnails(context.applicationContext, cachedUris)
                }
            }

            // Load a small, fast first page immediately, then stream the remaining metadata
            // outline in the background so the entire gallery is immediately scrollable.
            val initialTarget = maxOf(INITIAL_MEDIA_PAGE_SIZE, cachedSnapshot?.size ?: 0)
            val loaded = loadMediaWindow(initialTarget, hydrateRemainder = true)
            loading = false
            mediaLoadError = !loaded && media.isEmpty()
            if (loaded && media.isNotEmpty()) {
                val startupUris = media.map { it.uri }
                scope.launch(Dispatchers.Default) {
                    ThumbnailUtils.prefetchStartupThumbnails(context.applicationContext, startupUris)
                }
            }
        }
    }
    LaunchedEffect(destination, hasMoreMedia, isLoadingMoreMedia, isHydratingMediaOutline) {
        val destinationNeedsCompleteMedia = destination in setOf(
            Destination.ALBUMS,
            Destination.FAVOURITES,
            Destination.BIN,
            Destination.ARCHIVE,
            Destination.MAP,
            Destination.PEOPLE,
            Destination.DEVICE_FOLDERS,
            Destination.ALBUM_CATALOG,
            Destination.LIBRARY_OVERVIEW,
            Destination.INDEXING_STATUS,
            Destination.SEARCH
        )
        if (destinationNeedsCompleteMedia && hasMoreMedia && !isLoadingMoreMedia &&
            !isHydratingMediaOutline && mediaPaginationAutoLoadBlockedDestination != destination
        ) {
            // These legacy destinations still calculate their contents from the shared
            // in-memory list. Hydrate them only when opened; Home itself remains paged.
            loadAllMedia()
        }
    }

    val permanentDeleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val deletedUris = pendingPermanentDeleteUris
        pendingPermanentDeleteUris = emptyList()
        if (result.resultCode == android.app.Activity.RESULT_OK && deletedUris.isNotEmpty()) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    FaceClusterStore(context).deleteMediaCompletely(deletedUris)
                }
                prefs.removePermanently(deletedUris)
                refreshMedia()
                snackbarHostState.showSnackbar(
                    message = "${deletedUris.size} ${if (deletedUris.size == 1) "item" else "items"} permanently deleted",
                    duration = SnackbarDuration.Short
                )
            }
        } else if (result.resultCode != android.app.Activity.RESULT_OK) {
            scope.launch {
                snackbarHostState.showSnackbar("Deletion cancelled")
            }
        }
    }

    fun permanentlyDelete(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val itemUris = items.map { it.uri }.distinct()
        if (hasAllFilesAccess()) {
            scope.launch {
                val deleted = withContext(Dispatchers.IO) {
                    itemUris.filter { uri ->
                        runCatching { context.contentResolver.delete(Uri.parse(uri), null, null) > 0 }.getOrDefault(false)
                    }
                }
                if (deleted.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        FaceClusterStore(context).deleteMediaCompletely(deleted)
                    }
                    prefs.removePermanently(deleted)
                    refreshMedia()
                    snackbarHostState.showSnackbar(
                        message = "${deleted.size} ${if (deleted.size == 1) "item" else "items"} permanently deleted",
                        duration = SnackbarDuration.Short
                    )
                } else {
                    snackbarHostState.showSnackbar("Permission denied: could not delete files")
                }
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val requestLaunched = runCatching {
                val request = android.provider.MediaStore.createDeleteRequest(
                    context.contentResolver,
                    itemUris.map { Uri.parse(it) }
                )
                pendingPermanentDeleteUris = itemUris
                permanentDeleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                true
            }.getOrDefault(false)

            if (!requestLaunched) {
                scope.launch {
                    snackbarHostState.showSnackbar("Permission denied: could not request deletion")
                }
            }
        } else {
            scope.launch {
                val deleted = withContext(Dispatchers.IO) {
                    itemUris.filter { uri ->
                        runCatching { context.contentResolver.delete(Uri.parse(uri), null, null) > 0 }.getOrDefault(false)
                    }
                }
                if (deleted.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        FaceClusterStore(context).deleteMediaCompletely(deleted)
                    }
                    prefs.removePermanently(deleted)
                    refreshMedia()
                    snackbarHostState.showSnackbar(
                        message = "${deleted.size} ${if (deleted.size == 1) "item" else "items"} deleted",
                        duration = SnackbarDuration.Short
                    )
                } else {
                    snackbarHostState.showSnackbar("Permission denied: could not delete file")
                }
            }
        }
    }

    var pendingRestoreUris by remember { mutableStateOf<List<String>>(emptyList()) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingRestoreUris
        pendingRestoreUris = emptyList()
        if (result.resultCode == android.app.Activity.RESULT_OK && uris.isNotEmpty()) {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), false)
                refreshMedia()
                snackbarHostState.showSnackbar("Restored to gallery", duration = SnackbarDuration.Short)
            }
        }
    }

    fun restoreFromDeviceTrash(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val uris = items.map { it.uri }.distinct()
        if (hasAllFilesAccess()) {
            scope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val cv = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.IS_TRASHED, 0)
                    }
                    withContext(Dispatchers.IO) {
                        uris.forEach { u ->
                            runCatching { context.contentResolver.update(Uri.parse(u), cv, null, null) }
                        }
                    }
                }
                prefs.setInBinBatch(uris.toSet(), false)
                refreshMedia()
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val requestLaunched = runCatching {
                val request = android.provider.MediaStore.createTrashRequest(
                    context.contentResolver,
                    uris.map { Uri.parse(it) },
                    false
                )
                pendingRestoreUris = uris
                restoreLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                true
            }.getOrDefault(false)

            if (!requestLaunched) {
                scope.launch {
                    prefs.setInBinBatch(uris.toSet(), false)
                    refreshMedia()
                }
            }
        } else {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), false)
                refreshMedia()
            }
        }
    }

    var pendingTrashUris by remember { mutableStateOf<List<String>>(emptyList()) }
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingTrashUris
        pendingTrashUris = emptyList()
        if (result.resultCode == android.app.Activity.RESULT_OK && uris.isNotEmpty()) {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), true)
                prefs.setHiddenBatch(uris.toSet(), false)
                refreshMedia()
                val res = snackbarHostState.showSnackbar(
                    message = if (uris.size == 1) "Moved to Bin" else "${uris.size} items moved to Bin",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    restoreFromDeviceTrash(media.filter { it.uri in uris })
                }
            }
        }
    }

    fun moveToDeviceTrash(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val uris = items.map { it.uri }.distinct()
        if (hasAllFilesAccess()) {
            scope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val cv = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.IS_TRASHED, 1)
                    }
                    withContext(Dispatchers.IO) {
                        uris.forEach { u ->
                            runCatching { context.contentResolver.update(Uri.parse(u), cv, null, null) }
                        }
                    }
                }
                prefs.setInBinBatch(uris.toSet(), true)
                prefs.setHiddenBatch(uris.toSet(), false)
                refreshMedia()
                val res = snackbarHostState.showSnackbar(
                    message = if (uris.size == 1) "Moved to Bin" else "${uris.size} items moved to Bin",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    restoreFromDeviceTrash(items)
                }
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val requestLaunched = runCatching {
                val request = android.provider.MediaStore.createTrashRequest(
                    context.contentResolver,
                    uris.map { Uri.parse(it) },
                    true
                )
                pendingTrashUris = uris
                trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                true
            }.getOrDefault(false)

            if (!requestLaunched) {
                scope.launch {
                    snackbarHostState.showSnackbar("Cannot move to Bin: permission required")
                }
            }
        } else {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), true)
                prefs.setHiddenBatch(uris.toSet(), false)
                refreshMedia()
                val res = snackbarHostState.showSnackbar(
                    message = if (uris.size == 1) "Moved to Bin" else "${uris.size} items moved to Bin",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    restoreFromDeviceTrash(items)
                }
            }
        }
    }

    fun moveItemsToLocked(uris: Set<String>) {
        if (uris.isEmpty()) return
        if (lockedFolderPinHash.isNullOrBlank()) {
            showLockedFolderSetupPrompt = true
        } else {
            scope.launch {
                val itemsToLock = media.filter { it.uri in uris }
                if (itemsToLock.isNotEmpty()) {
                    val lockedList = withContext(Dispatchers.IO) { lockedVaultManager.lockItems(itemsToLock) }
                    lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                    prefs.setHiddenBatch(uris, true)
                    refreshMedia()
                    val res = snackbarHostState.showSnackbar(
                        message = if (uris.size == 1) "Moved to Locked folder" else "${uris.size} items moved to Locked folder",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Short
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(lockedList) }
                        lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                        prefs.setHiddenBatch(uris, false)
                        refreshMedia()
                    }
                }
            }
        }
    }

    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var createAlbumPresetParent by remember { mutableStateOf("") }
    var showAddToAlbumSheet by remember { mutableStateOf(false) }
    var mediaForAddToAlbum by remember { mutableStateOf<MediaItem?>(null) }
    var showAddPhotosPickerForAlbum by remember { mutableStateOf<CustomAlbum?>(null) }

    var isPredictiveBackActive by remember { mutableStateOf(false) }
    var predictiveBackProgress by remember { mutableFloatStateOf(0f) }
    var predictiveBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    fun navigateTo(
        dest: Destination,
        rememberPrevious: Boolean = true,
        newSelectedMedia: MediaItem? = selectedMedia,
        newMapFocusItem: MediaItem? = mapFocusItem,
        newViewerMediaList: List<MediaItem> = viewerMediaList,
        newViewerStoryTitle: String? = if (dest == Destination.VIEWER) viewerStoryTitle else null,
        newViewerStories: List<StoryGroup> = if (dest == Destination.VIEWER) viewerStories else emptyList(),
        newCurrentStoryIndex: Int = if (dest == Destination.VIEWER) currentStoryIndex else 0,
        newInboxInitialViewMode: DownloaderViewMode = DownloaderViewMode.SEARCH_PAGE,
        newInboxInitialStack: com.amresalehin.emregallery.data.MediaInboxStack? = null
    ) {
        if (dest == Destination.PEOPLE) {
            hasOpenedPeopleScreen = true
        }
        if (dest == Destination.ALBUMS) {
            hasOpenedAlbumsScreen = true
        }
        if (dest == Destination.MEDIA_INBOX) {
            showInboxGlobalNavigation = true
        }
        if (dest != Destination.LOCKED_FOLDER && dest != Destination.VIEWER) {
            isLockedFolderUnlocked = false
        }
        homeSelectedUris = emptySet()
        if (rememberPrevious && destination != dest) {
            backStack.add(
                NavBackStackEntry(
                    destination = destination,
                    selectedMedia = selectedMedia,
                    viewerMediaList = viewerMediaList,
                    viewerStoryTitle = viewerStoryTitle,
                    viewerStories = viewerStories,
                    currentStoryIndex = currentStoryIndex,
                    mapFocusItem = mapFocusItem,
                    albumFilter = albumFilter,
                    albumFilterReturnDestination = albumFilterReturnDestination,
                    inboxInitialViewMode = inboxInitialViewMode,
                    inboxInitialStack = inboxInitialStack,
                    isDeviceFolderCollection = isDeviceFolderCollection
                )
            )
            previousDestination = destination
        }
        // Preserve the hydrated media outline when returning to Home so the user can
        // keep scrolling across their full library without truncating or clamping scroll.
        destination = dest
        selectedMedia = newSelectedMedia
        mapFocusItem = newMapFocusItem
        viewerMediaList = newViewerMediaList
        viewerStoryTitle = newViewerStoryTitle
        viewerStories = newViewerStories
        currentStoryIndex = newCurrentStoryIndex
        inboxInitialViewMode = newInboxInitialViewMode
        inboxInitialStack = newInboxInitialStack
    }

    // Capture the current screen/filter before opening a custom album.
    // Each newly opened album gets its own independent collection scroll state.
    fun openCollection(filter: String, returnDestination: Destination) {
        // Cancel an unfinished folder preparation before opening another collection.
        folderOpenRequestId += 1
        preparedFolderCollection = null
        collectionOpenGeneration += 1
        navigateTo(Destination.HOME)
        albumFilterReturnDestination = returnDestination
        albumFilter = filter
        isDeviceFolderCollection = false
    }

    // Enter the correctly scoped folder immediately, then stream matching media
    // into its independent grid while the background scan continues.
    fun openDeviceFolder(folderPath: String, returnDestination: Destination) {
        folderOpenRequestId += 1
        val requestId = folderOpenRequestId
        val requestedPath = normalizeDeviceFolderPath(folderPath)

        var sourceMedia = media
        var sourceHidden = hidden
        var sourceInBin = inBin
        var sourceArchive = archive

        folderOpenGeneration += 1
        preparedFolderCollection = PreparedFolderCollection(
            folderPath = requestedPath,
            returnDestination = returnDestination,
            sourceMedia = sourceMedia,
            sourceHidden = sourceHidden,
            sourceInBin = sourceInBin,
            sourceArchive = sourceArchive,
            filteredMedia = emptyList(),
            scannedItems = 0,
            totalItems = sourceMedia.size,
            isComplete = false
        )
        navigateTo(Destination.HOME)
        albumFilterReturnDestination = returnDestination
        albumFilter = requestedPath
        isDeviceFolderCollection = true

        scope.launch {
            while (requestId == folderOpenRequestId &&
                isDeviceFolderCollection &&
                albumFilter.equals(requestedPath, ignoreCase = true)
            ) {
                var sourceChangedDuringScan = false
                filterDeviceFolderMediaProgressively(
                    media = sourceMedia,
                    hidden = sourceHidden,
                    inBin = sourceInBin,
                    archive = sourceArchive,
                    folderPath = requestedPath
                ).takeWhile {
                    val folderRequestStillActive =
                        requestId == folderOpenRequestId &&
                            isDeviceFolderCollection &&
                            albumFilter.equals(requestedPath, ignoreCase = true)
                    if (!folderRequestStillActive) {
                        false
                    } else {
                        // Stop scanning as soon as the underlying media/visibility
                        // snapshot changes; restart against the newest snapshot below.
                        val sourceStillCurrent =
                            media === sourceMedia &&
                                hidden === sourceHidden &&
                                inBin === sourceInBin &&
                                archive === sourceArchive
                        if (!sourceStillCurrent) sourceChangedDuringScan = true
                        sourceStillCurrent
                    }
                }.collect { progress ->
                    preparedFolderCollection = PreparedFolderCollection(
                        folderPath = requestedPath,
                        returnDestination = returnDestination,
                        sourceMedia = sourceMedia,
                        sourceHidden = sourceHidden,
                        sourceInBin = sourceInBin,
                        sourceArchive = sourceArchive,
                        filteredMedia = progress.items,
                        scannedItems = progress.scannedItems,
                        totalItems = progress.totalItems,
                        isComplete = progress.isComplete
                    )
                    // Let Compose publish this snapshot before the next checkpoint.
                    if (!progress.isComplete) delay(16L)
                }

                if (requestId != folderOpenRequestId ||
                    !isDeviceFolderCollection ||
                    !albumFilter.equals(requestedPath, ignoreCase = true)
                ) {
                    return@launch
                }

                val latestMedia = media
                val latestHidden = hidden
                val latestInBin = inBin
                val latestArchive = archive
                if (!sourceChangedDuringScan &&
                    sourceMedia === latestMedia &&
                    sourceHidden === latestHidden &&
                    sourceInBin === latestInBin &&
                    sourceArchive === latestArchive
                ) {
                    return@launch
                }

                sourceMedia = latestMedia
                sourceHidden = latestHidden
                sourceInBin = latestInBin
                sourceArchive = latestArchive
                preparedFolderCollection = PreparedFolderCollection(
                    folderPath = requestedPath,
                    returnDestination = returnDestination,
                    sourceMedia = sourceMedia,
                    sourceHidden = sourceHidden,
                    sourceInBin = sourceInBin,
                    sourceArchive = sourceArchive,
                    filteredMedia = emptyList(),
                    scannedItems = 0,
                    totalItems = sourceMedia.size,
                    isComplete = false
                )
            }
        }
    }

    fun openMediaInViewer(item: MediaItem, list: List<MediaItem>) {
        val safeList = if (list.any { it.uri == item.uri }) list else listOf(item)
        selectedMedia = item
        viewerMediaList = safeList
        viewerStoryTitle = null
        viewerStories = emptyList()
        currentStoryIndex = 0
        showViewerControls = false
        showDetails = false
        scope.launch { viewerTransitionProgress.snapTo(0f) }
        navigateTo(
            dest = Destination.VIEWER,
            rememberPrevious = true,
            newSelectedMedia = item,
            newViewerMediaList = safeList,
            newViewerStoryTitle = null,
            newViewerStories = emptyList(),
            newCurrentStoryIndex = 0
        )
    }

    fun performBackNavigation() {
        if (homeSelectedUris.isNotEmpty()) {
            homeSelectedUris = emptySet()
            return
        }
        scope.launch { viewerTransitionProgress.snapTo(0f) }
        if (destination == Destination.LOCKED_FOLDER) {
            isLockedFolderUnlocked = false
            showHomeViewOptionsSheet = false
        }
        when {
            showSidePanel -> {
                showSidePanel = false
            }
            destination == Destination.VIEWER && showDetails -> {
                showDetails = false
            }
            backStack.isNotEmpty() -> {
                val entry = backStack.removeAt(backStack.size - 1)
                destination = entry.destination
                selectedMedia = entry.selectedMedia
                viewerMediaList = entry.viewerMediaList
                viewerStoryTitle = entry.viewerStoryTitle
                viewerStories = entry.viewerStories
                currentStoryIndex = entry.currentStoryIndex
                mapFocusItem = entry.mapFocusItem
                albumFilter = entry.albumFilter
                albumFilterReturnDestination = entry.albumFilterReturnDestination
                inboxInitialViewMode = entry.inboxInitialViewMode
                inboxInitialStack = entry.inboxInitialStack
                if (isDeviceFolderCollection && !entry.isDeviceFolderCollection) {
                    // Returning to the originating Albums/Device folders screen
                    // invalidates the background folder scan and releases its snapshots.
                    folderOpenRequestId += 1
                    preparedFolderCollection = null
                }
                isDeviceFolderCollection = entry.isDeviceFolderCollection
                previousDestination = backStack.lastOrNull()?.destination ?: Destination.HOME
            }
            albumFilter != null -> {
                albumFilter = null
                isDeviceFolderCollection = false
                preparedFolderCollection = null
                destination = albumFilterReturnDestination
                viewerStoryTitle = null
            }
            destination in listOf(
                Destination.DEVICE_FOLDERS,
                Destination.ALBUM_CATALOG,
                Destination.FAVOURITES,
                Destination.BIN,
                Destination.VIDEOS,
                Destination.RECENTLY_ADDED,
                Destination.LOCKED_FOLDER,
                Destination.ARCHIVE,
                Destination.PEOPLE,
                Destination.MAP
            ) -> {
                destination = Destination.ALBUMS
                mapFocusItem = null
                viewerStoryTitle = null
            }
            destination in listOf(
                Destination.LIBRARY_OVERVIEW,
                Destination.INDEXING_STATUS,
                Destination.OCR_SETTINGS,
                Destination.AI_SETTINGS,
                Destination.ABOUT
            ) -> {
                destination = Destination.SETTINGS
                viewerStoryTitle = null
            }
            destination == Destination.MEDIA_INBOX -> {
                destination = Destination.HOME
                mapFocusItem = null
                selectedMedia = null
                viewerStoryTitle = null
            }
            destination == Destination.VIEWER -> {
                val targetDest = previousDestination.takeIf { it != Destination.VIEWER } ?: Destination.HOME
                destination = targetDest
                selectedMedia = null
                viewerMediaList = emptyList()
                viewerStoryTitle = null
            }
            else -> {
                destination = Destination.HOME
                mapFocusItem = null
                selectedMedia = null
                viewerStoryTitle = null
            }
        }
    }

    val canGoBack = homeSelectedUris.isNotEmpty() || backStack.isNotEmpty() || destination != Destination.HOME || albumFilter != null || showSidePanel || (destination == Destination.VIEWER && showDetails)

    PredictiveBackHandler(enabled = canGoBack && !isAlbumBrowserVisible) { progress: Flow<BackEventCompat> ->
        try {
            isPredictiveBackActive = true
            progress.collect { backEvent ->
                predictiveBackProgress = backEvent.progress
                predictiveBackEdge = backEvent.swipeEdge
            }
            performBackNavigation()
        } catch (e: CancellationException) {
            predictiveBackProgress = 0f
            throw e
        } finally {
            isPredictiveBackActive = false
            predictiveBackProgress = 0f
        }
    }

    val activeCustomAlbum = remember(albumFilter, customAlbums) {
        customAlbums.firstOrNull { it.id == albumFilter || it.fullPath == albumFilter || it.name == albumFilter }
    }
    val activeCollectionMediaType = remember(
        albumFilter,
        albumFilterReturnDestination,
        activeCustomAlbum,
        isDeviceFolderCollection
    ) {
        when {
            isDeviceFolderCollection && albumFilter != null -> "folder"
            albumFilter != null && albumFilterReturnDestination == Destination.DEVICE_FOLDERS -> "folder"
            activeCustomAlbum != null -> "album"
            else -> null
        }
    }
    val activeAlbumTitle = remember(
        albumFilter,
        activeCustomAlbum,
        albumFilterReturnDestination,
        isDeviceFolderCollection
    ) {
        if (isDeviceFolderCollection || albumFilterReturnDestination == Destination.DEVICE_FOLDERS) {
            albumFilter
        } else activeCustomAlbum?.fullPath ?: when (albumFilter) {
            "Hidden" -> "Locked folder"
            "Bin" -> "Bin"
            "Archive" -> "Archive"
            "Favourites" -> "Favourites"
            "Videos" -> "Videos"
            "Recently added" -> "Recently added"
            "People" -> "People & pets"
            "Places", "Map" -> "Map & Places"
            "Albums" -> "Albums"
            "Folders" -> "Device folders"
            else -> albumFilter
        }
    }

    fun filterVisibleMedia(): List<MediaItem> {
        val nowCutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        return media.filter { item ->
            val isItemBinned = item.isTrashed || item.uri in inBin
            val inScope = when (albumFilter) {
                "Hidden" -> item.uri in hidden && !isItemBinned
                "Bin" -> isItemBinned
                "Archive" -> item.uri in archive && !isItemBinned
                else -> item.uri !in hidden && !isItemBinned && item.uri !in archive
            }
            val matchesCategory = when (albumFilter) {
                null, "Hidden", "Bin", "Archive", "People", "Places", "Map", "Albums", "Folders" -> true
                "Favourites" -> item.uri in favourites
                "Videos" -> item.isVideo
                "Recently added" -> item.dateAddedSeconds * 1000L > nowCutoff
                else -> {
                    if (isDeviceFolderCollection || albumFilterReturnDestination == Destination.DEVICE_FOLDERS) {
                        matchesDeviceFolderPath(item.relativePath, albumFilter.orEmpty())
                    } else {
                        val albumMatch = customAlbums.firstOrNull {
                            it.id == albumFilter || it.fullPath == albumFilter || it.name == albumFilter
                        }
                        if (albumMatch != null) {
                            item.uri in albumMatch.mediaUris
                        } else {
                            item.relativePath.contains(albumFilter.orEmpty(), true)
                        }
                    }
                }
            }
            inScope && matchesCategory
        }
    }

    val visibleMediaFilterKey = remember(
        media, hidden, inBin, archive, favourites, albumFilter,
        albumFilterReturnDestination, customAlbums, isDeviceFolderCollection
    ) {
        Any()
    }
    // Track collection identity separately from media refreshes. A different collection
    // must not briefly show the previous collection's rows, but refreshing the same
    // collection can keep its already-rendered media visible until the new batch is ready.
    val activeMediaFilterIdentity = remember(
        albumFilter, albumFilterReturnDestination, isDeviceFolderCollection
    ) { Any() }
    var visibleMedia by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var completedVisibleMediaFilterKey by remember { mutableStateOf<Any?>(null) }
    var completedMediaFilterIdentity by remember { mutableStateOf<Any?>(null) }
    val preparedFolderForCurrentFilter = albumFilter?.let { currentAlbumFilter ->
        preparedFolderCollection?.takeIf { prepared ->
            isDeviceFolderCollection &&
                prepared.folderPath.equals(normalizeDeviceFolderPath(currentAlbumFilter), ignoreCase = true) &&
                prepared.returnDestination == albumFilterReturnDestination &&
                prepared.sourceMedia === media &&
                prepared.sourceHidden === hidden &&
                prepared.sourceInBin === inBin &&
                prepared.sourceArchive === archive
        }
    }
    LaunchedEffect(visibleMediaFilterKey) {
        if (isDeviceFolderCollection) return@LaunchedEffect
        val filtered = if (media.size <= 150) {
            filterVisibleMedia()
        } else {
            withContext(Dispatchers.Default) { filterVisibleMedia() }
        }
        visibleMedia = filtered
        completedVisibleMediaFilterKey = visibleMediaFilterKey
        completedMediaFilterIdentity = activeMediaFilterIdentity
    }
    val visibleMediaForCurrentFilter = if (isDeviceFolderCollection) {
        preparedFolderForCurrentFilter?.filteredMedia.orEmpty()
    } else if (completedMediaFilterIdentity === activeMediaFilterIdentity) {
        visibleMedia
    } else {
        emptyList()
    }
    val visibleMediaLoading = if (isDeviceFolderCollection) {
        false // Progressive folder data is rendered as it arrives, not gated as a load.
    } else {
        completedVisibleMediaFilterKey !== visibleMediaFilterKey
    }
    val folderCollectionLoading = isDeviceFolderCollection &&
        preparedFolderForCurrentFilter?.isComplete != true

    var peopleMedia by remember {
        mutableStateOf(
            if (media.size <= 150) {
                media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive }
            } else emptyList()
        )
    }
    LaunchedEffect(hasOpenedPeopleScreen, media, hidden, inBin, archive) {
        if (!hasOpenedPeopleScreen) {
            peopleMedia = emptyList()
            return@LaunchedEffect
        }
        peopleMedia = if (media.size <= 150) {
            media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive }
        } else {
            withContext(Dispatchers.Default) {
                media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive }
            }
        }
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topContentPadding = statusBarTop + 68.dp
    val bottomContentPadding = navBarBottom + 88.dp

    // Avoid briefly showing the welcome flow for returning users while the legacy
    // onboarding preference is loaded on IO. The activity remains responsive meanwhile.
    if (isWelcomeCompletedInit == null && !hasCompletedWelcomeFlow) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }
        return
    }

    val hasMediaPerm = hasMediaPermission(context)
    val hasNotifPerm = hasNotificationPermission(context)
    val hasAllFilesPerm = hasAllFilesAccess()
    val allRequiredPermissions = hasMediaPerm && (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasNotifPerm) && hasAllFilesPerm
    if (!hasCompletedWelcome || !allRequiredPermissions) {
        WelcomeScreen(
            initialStep = if (hasCompletedWelcome) 2 else 0,
            onComplete = {
                scope.launch {
                    prefs.setCompletedWelcome(true)
                    refreshMedia()
                }
            }
        )
        return
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isPredictiveBackActive) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                )
            }

            val baseDestination = if (destination == Destination.VIEWER) previousDestination else destination

            CompositionLocalProvider(LocalViewerCoordinatedProgress provides { if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f }) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (isPredictiveBackActive && predictiveBackProgress > 0f) {
                                val p = predictiveBackProgress
                                val scale = 1f - (p * 0.12f)
                                scaleX = scale
                                scaleY = scale
                                val maxShift = 48.dp.toPx()
                                translationX = if (predictiveBackEdge == BackEventCompat.EDGE_LEFT) {
                                    p * maxShift
                                } else {
                                    -p * maxShift
                                }
                                shape = RoundedCornerShape((p * 28).dp)
                                clip = true
                                shadowElevation = (p * 20).dp.toPx()
                            }
                        }
                ) {
                    // Keep the album screen mounted while other destinations are active.
                    // Moving the inactive host off-screen preserves its scroll position and
                    // remembered UI state instead of recreating the screen on every visit.
                    if (hasOpenedAlbumsScreen || baseDestination == Destination.ALBUMS) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val albumsVisible = baseDestination == Destination.ALBUMS
                                alpha = if (albumsVisible) 1f else 0f
                                translationX = if (albumsVisible) 0f else size.width * 2f
                            }
                            .zIndex(if (baseDestination == Destination.ALBUMS) 1f else -1f)
                    ) {
                        AlbumsScreen(
                        media = media,
                        favourites = favourites,
                        hidden = hidden,
                        inBin = inBin,
                        archive = archive,
                        customAlbums = customAlbums,
                        topContentPadding = topContentPadding,
                        bottomContentPadding = bottomContentPadding,
                        isRefreshing = isRefreshing,
                        onRefresh = { refreshMedia(userInitiated = true) },
                        onFilter = { when (it) { "Map" -> {
                            navigateTo(Destination.MAP, rememberPrevious = true, newMapFocusItem = null)
                        }; "Folders" -> navigateTo(Destination.DEVICE_FOLDERS); "Albums" -> navigateTo(Destination.ALBUM_CATALOG); "Favourites" -> { albumFilter = null; navigateTo(Destination.FAVOURITES) }; "Bin" -> { albumFilter = null; navigateTo(Destination.BIN) }; "Videos" -> { albumFilter = null; navigateTo(Destination.VIDEOS) }; "Recently added" -> { albumFilter = null; navigateTo(Destination.RECENTLY_ADDED) }; "Hidden", "Locked folder" -> { albumFilter = null; navigateTo(Destination.LOCKED_FOLDER) }; "Archive" -> { albumFilter = null; navigateTo(Destination.ARCHIVE) }; "People" -> { albumFilter = null; activePersonId = null; navigateTo(Destination.PEOPLE) }; "Saved", "Saved Media Library", "Saved Library" -> { albumFilter = null; navigateTo(dest = Destination.MEDIA_INBOX, rememberPrevious = true, newInboxInitialViewMode = DownloaderViewMode.SAVED_LIBRARY) }; "Media Downloader", "Media Inbox", "Inbox" -> { albumFilter = null; navigateTo(dest = Destination.MEDIA_INBOX, rememberPrevious = true, newInboxInitialViewMode = DownloaderViewMode.SEARCH_PAGE) }; else -> {
                            openCollection(it, Destination.ALBUMS)
                        } } },
                        onOpenFolder = { folderPath -> openDeviceFolder(folderPath, Destination.ALBUMS) },
                        onOpen = { openMediaInViewer(it, visibleMediaForCurrentFilter) },
                        onOpenPerson = { personId ->
                            activePersonId = personId
                            navigateTo(Destination.PEOPLE)
                        },
                        onOpenBrowser = {
                            hasOpenedAlbumBrowser = true
                            isAlbumBrowserVisible = true
                        },
                        isVisible = baseDestination == Destination.ALBUMS,
                        onCreateAlbumClick = { parentPreset ->
                            createAlbumPresetParent = parentPreset
                            showCreateAlbumDialog = true
                        },
                        onDeleteAlbum = { id -> scope.launch { prefs.deleteCustomAlbum(id) } },
                        onRenameAlbum = { id, newName -> scope.launch { prefs.renameCustomAlbum(id, newName) } }
                    )
                    }
                    }

                    // Retain face-index and People UI state after the first visit.
                    // The BackHandler inside PeopleScreen is gated by isVisible below.
                    if (hasOpenedPeopleScreen) {
                        val peopleVisible = baseDestination == Destination.PEOPLE
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = if (peopleVisible) 1f else 0f
                                    translationX = if (peopleVisible) 0f else size.width * 2f
                                }
                                .zIndex(if (peopleVisible) 1f else -1f)
                        ) {
                            PeopleScreen(
                                media = peopleMedia,
                                initialPersonId = activePersonId,
                                isVisible = peopleVisible,
                                onBack = {
                                    activePersonId = null
                                    performBackNavigation()
                                },
                                onOpenMedia = { item -> openMediaInViewer(item, peopleMedia) },
                                onOpenIndexStatus = { navigateTo(Destination.INDEXING_STATUS) }
                            )
                        }
                    }

                    // Keep the main gallery mounted so navigation away and back does not
                    // recreate its grid, scroll effects, or remembered UI state.
                    val homeVisible = baseDestination == Destination.HOME
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = if (homeVisible) 1f else 0f
                                translationX = if (homeVisible) 0f else size.width * 2f
                            }
                            .zIndex(if (homeVisible) 1f else -1f)
                    ) {
                        // Home and collection browsing share the same gallery implementation,
                        // but must not share one HomeScreen composition. Keeping their
                        // LazyListStates separate is not sufficient if the same screen subtree
                        // is reused while its dataset changes: its internal remembered grid state
                        // can be rebound to the other dataset and clamp the previously saved row.
                        key(
                            when (activeCollectionMediaType) {
                                "folder" -> "folder-grid"
                                "album" -> "album-grid"
                                else -> "home-grid"
                            },
                            if (activeCollectionMediaType == "folder") albumFilter else null,
                            if (activeCollectionMediaType == "folder") folderOpenGeneration else collectionOpenGeneration
                        ) {
                        HomeScreen(
                            isVisible = homeVisible,
                        listState = when (activeCollectionMediaType) {
                            "folder" -> folderListState
                            "album" -> albumCollectionListState
                            else -> homeListState
                        },
                        gridState = when (activeCollectionMediaType) {
                            "folder" -> folderGridState
                            "album" -> albumCollectionGridState
                            else -> homeGridState
                        },
                        media = visibleMediaForCurrentFilter,
                        loading = !isDeviceFolderCollection && (loading || visibleMediaLoading),
                        collectionLoading = folderCollectionLoading,
                        mediaLoadError = mediaLoadError,
                        hasMoreMedia = hasMoreMedia,
                        isLoadingMoreMedia = isLoadingMoreMedia,
                        isHydratingMediaOutline = isHydratingMediaOutline,
                        onLoadMoreMedia = { loadMoreMedia() },
                        onMediaPageRetryReset = {
                            if (mediaPaginationAutoLoadBlockedDestination == destination) {
                                mediaPaginationAutoLoadBlockedDestination = null
                            }
                        },
                            onLoadAllMedia = { loadAllMedia() },
                        isRefreshing = isRefreshing,
                        onRefresh = { refreshMedia(userInitiated = true) },
                        onPermissionGranted = { refreshMedia() },
                        albumTitle = activeAlbumTitle,
                        sortOrder = when (activeCollectionMediaType) {
                            "album" -> albumContentSortOrderPref
                            "folder" -> folderContentSortOrderPref
                            else -> sortOrderPref
                        },
                        folderSortOrder = folderSortOrderPref,
                        groupBy = when (activeCollectionMediaType) {
                            "album" -> albumContentGroupByPref
                            "folder" -> folderContentGroupByPref
                            else -> groupByPref
                        },
                        gridColumns = when (activeCollectionMediaType) {
                            "album" -> albumContentGridColumnsPref
                            "folder" -> folderContentGridColumnsPref
                            else -> gridColumnsPref
                        },
                        gridStyle = when (activeCollectionMediaType) {
                            "album" -> albumContentGridStylePref
                            "folder" -> folderContentGridStylePref
                            else -> gridStylePref
                        },
                        collectionMediaType = activeCollectionMediaType,
                        collectionListView = when (activeCollectionMediaType) {
                            "album" -> albumContentListViewPref
                            "folder" -> folderContentListViewPref
                            else -> false
                        },
                        onCollectionListViewChange = { enabled ->
                            scope.launch {
                                when (activeCollectionMediaType) {
                                    "album" -> prefs.setAlbumContentListView(enabled)
                                    "folder" -> prefs.setFolderContentListView(enabled)
                                }
                            }
                        },
                        onCollectionSortOrderChange = { value ->
                            scope.launch {
                                when (activeCollectionMediaType) {
                                    "album" -> prefs.setAlbumContentSortOrder(value)
                                    "folder" -> prefs.setFolderContentSortOrder(value)
                                }
                            }
                        },
                        onCollectionFolderSortOrderChange = { value -> scope.launch { prefs.setFolderSortOrder(value) } },
                        onCollectionGroupByChange = { value ->
                            scope.launch {
                                when (activeCollectionMediaType) {
                                    "album" -> prefs.setAlbumContentGroupBy(value)
                                    "folder" -> prefs.setFolderContentGroupBy(value)
                                }
                            }
                        },
                        onCollectionGridColumnsChange = { value ->
                            scope.launch {
                                when (activeCollectionMediaType) {
                                    "album" -> prefs.setAlbumContentGridColumns(value)
                                    "folder" -> prefs.setFolderContentGridColumns(value)
                                }
                            }
                        },
                        onCollectionGridStyleChange = { value ->
                            scope.launch {
                                when (activeCollectionMediaType) {
                                    "album" -> prefs.setAlbumContentGridStyle(value)
                                    "folder" -> prefs.setFolderContentGridStyle(value)
                                }
                            }
                        },
                        topContentPadding = topContentPadding,
                        bottomContentPadding = bottomContentPadding,
                        onClearAlbumFilter = { performBackNavigation() },
                        onAddPhotosToAlbum = if (activeCustomAlbum != null && activeCollectionMediaType == "album") {
                            { showAddPhotosPickerForAlbum = activeCustomAlbum }
                        } else null,
                        onMoveToBin = { uris ->
                            val itemsToBin = media.filter { it.uri in uris }
                            moveToDeviceTrash(itemsToBin)
                        },
                        onMoveToLocked = { uris -> moveItemsToLocked(uris) },
                        onShareItems = { uris ->
                            val itemsToShare = media.filter { it.uri in uris }
                            shareMultipleMediaItems(context, itemsToShare)
                        },
                        onAddToAlbum = { uris ->
                            val first = media.firstOrNull { it.uri in uris }
                            if (first != null) {
                                mediaForAddToAlbum = first
                                showAddToAlbumSheet = true
                            }
                        },
                        selectedUris = homeSelectedUris,
                        onSelectionChange = { homeSelectedUris = it },
                        enableSlideSelection = baseDestination == Destination.HOME && activeCollectionMediaType == null,
                        onOpen = { item, orderedItems -> openMediaInViewer(item, orderedItems) }
                        )
                        }
                    }

                    when (baseDestination) {
                    Destination.HOME -> Unit
                    Destination.ALBUMS -> Unit
                    Destination.VIEWER -> Unit
                    Destination.FAVOURITES -> {
                        val favouriteItems = remember(media, favourites, hidden, inBin, archive) {
                            media.filter { it.uri in favourites && it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive }
                        }
                        FavouritesScreen(
                            items = favouriteItems,
                            isRefreshing = isRefreshing,
                            onRefresh = { refreshMedia(userInitiated = true) },
                            onBack = { performBackNavigation() },
                            onOpen = { openMediaInViewer(it, favouriteItems) },
                            onRemoveFavourite = { item -> scope.launch { prefs.toggleFavourite(item.uri) } },
                            sortOrder = favouritesSortOrderPref,
                            groupBy = favouritesGroupByPref,
                            gridColumns = favouritesGridColumnsPref,
                            gridStyle = favouritesGridStylePref,
                            listViewSelected = favouritesListViewPref,
                            onOpenViewOptions = { showHomeViewOptionsSheet = true }
                        )
                    }
                    Destination.BIN -> {
                        val binItems = remember(media, inBin) {
                            media.filter { it.isTrashed || it.uri in inBin }
                        }
                        BinScreen(
                            items = binItems,
                            isRefreshing = isRefreshing,
                            onRefresh = { refreshMedia(userInitiated = true) },
                            onBack = { performBackNavigation() },
                            onOpen = { openMediaInViewer(it, binItems) },
                            onRestore = { item -> restoreFromDeviceTrash(listOf(item)) },
                            onRestoreBatch = { uris -> restoreFromDeviceTrash(media.filter { it.uri in uris }) },
                            onDeletePermanently = { item -> permanentlyDelete(listOf(item)) },
                            onDeletePermanentlyBatch = { items -> permanentlyDelete(items) },
                            onEmptyBin = { items -> permanentlyDelete(items) },
                            sortOrder = binSortOrderPref,
                            groupBy = binGroupByPref,
                            gridColumns = binGridColumnsPref,
                            gridStyle = binGridStylePref,
                            listViewSelected = binListViewPref,
                            onOpenViewOptions = { showHomeViewOptionsSheet = true }
                        )
                    }
                    Destination.VIDEOS -> {
                        val videoItems = remember(media, hidden, inBin, archive) {
                            media.filter { it.isVideo && it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive }
                        }
                        HomeScreen(
                            media = videoItems,
                            loading = loading,
                            mediaLoadError = mediaLoadError,
                            hasMoreMedia = hasMoreMedia,
                            isLoadingMoreMedia = isLoadingMoreMedia,
                            onLoadMoreMedia = { loadMoreMedia() },
                            onLoadAllMedia = { loadAllMedia() },
                            isRefreshing = isRefreshing,
                            onRefresh = { refreshMedia(userInitiated = true) },
                            onPermissionGranted = { refreshMedia() },
                            albumTitle = "Videos",
                            sortOrder = sortOrderPref,
                            groupBy = groupByPref,
                            gridColumns = gridColumnsPref,
                            gridStyle = gridStylePref,
                            topContentPadding = topContentPadding,
                            bottomContentPadding = bottomContentPadding,
                            onClearAlbumFilter = { performBackNavigation() },
                            onAddPhotosToAlbum = null,
                            onMoveToBin = { uris -> moveToDeviceTrash(media.filter { it.uri in uris }) },
                            onMoveToLocked = { uris -> moveItemsToLocked(uris) },
                            onShareItems = { uris -> shareMultipleMediaItems(context, media.filter { it.uri in uris }) },
                            onAddToAlbum = null,
                            onOpen = { item, orderedItems -> openMediaInViewer(item, orderedItems) }
                        )
                    }
                    Destination.RECENTLY_ADDED -> {
                        val recentItems = remember(media, hidden, inBin, archive) {
                            media.filter { item ->
                                item.uri !in hidden && !item.isTrashed && item.uri !in inBin && item.uri !in archive &&
                                    item.dateAddedSeconds * 1000L > System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
                            }
                        }
                        HomeScreen(
                            media = recentItems,
                            loading = loading,
                            mediaLoadError = mediaLoadError,
                            hasMoreMedia = hasMoreMedia,
                            isLoadingMoreMedia = isLoadingMoreMedia,
                            onLoadMoreMedia = { loadMoreMedia() },
                            onLoadAllMedia = { loadAllMedia() },
                            isRefreshing = isRefreshing,
                            onRefresh = { refreshMedia(userInitiated = true) },
                            onPermissionGranted = { refreshMedia() },
                            albumTitle = "Recently added",
                            sortOrder = sortOrderPref,
                            groupBy = groupByPref,
                            gridColumns = gridColumnsPref,
                            gridStyle = gridStylePref,
                            topContentPadding = topContentPadding,
                            bottomContentPadding = bottomContentPadding,
                            onClearAlbumFilter = { performBackNavigation() },
                            onAddPhotosToAlbum = null,
                            onMoveToBin = { uris -> moveToDeviceTrash(media.filter { it.uri in uris }) },
                            onMoveToLocked = { uris -> moveItemsToLocked(uris) },
                            onShareItems = { uris -> shareMultipleMediaItems(context, media.filter { it.uri in uris }) },
                            onAddToAlbum = null,
                            onOpen = { item, orderedItems -> openMediaInViewer(item, orderedItems) }
                        )
                    }
                    Destination.LOCKED_FOLDER -> {
                        val legacyLocked = remember(media, hidden, inBin) {
                            media.filter { it.uri in hidden && !it.isTrashed && it.uri !in inBin }
                        }
                        val allLockedItems = remember(lockedVaultItems, legacyLocked) {
                            (lockedVaultItems + legacyLocked).distinctBy { it.id }
                        }
                        LockedFolderScreen(
                            items = allLockedItems,
                            availableGalleryMedia = media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive },
                            isUnlocked = isLockedFolderUnlocked,
                            hasPinSet = !lockedFolderPinHash.isNullOrBlank(),
                            onBack = {
                                isLockedFolderUnlocked = false
                                performBackNavigation()
                            },
                            onOpen = { openMediaInViewer(it, allLockedItems) },
                            onUnlockItem = { item ->
                                scope.launch {
                                    withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(listOf(item)) }
                                    prefs.setHidden(item.uri, false)
                                    lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                                    refreshMedia()
                                    snackbarHostState.showSnackbar("Restored to gallery", duration = SnackbarDuration.Short)
                                }
                            },
                            onUnlockBatch = { uris ->
                                scope.launch {
                                    val targets = allLockedItems.filter { it.uri in uris }
                                    withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(targets) }
                                    prefs.setHiddenBatch(uris, false)
                                    lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                                    refreshMedia()
                                    snackbarHostState.showSnackbar("${uris.size} items restored to gallery", duration = SnackbarDuration.Short)
                                }
                            },
                            onDeleteBatchToBin = { uris ->
                                scope.launch {
                                    val targets = allLockedItems.filter { it.uri in uris }
                                    withContext(Dispatchers.IO) { lockedVaultManager.deletePermanently(targets) }
                                    prefs.removePermanently(uris)
                                    lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                                    refreshMedia()
                                    snackbarHostState.showSnackbar("${uris.size} items deleted permanently", duration = SnackbarDuration.Short)
                                }
                            },
                            onAddItemsToLocked = { uris ->
                                moveItemsToLocked(uris)
                            },
                            onSetPin = { newPin -> scope.launch { prefs.setLockedFolderPin(newPin) } },
                            onVerifyPin = { pin -> prefs.verifyLockedFolderPin(pin) },
                            onUnlockSuccess = { isLockedFolderUnlocked = true },
                            onLockAgain = {
                                isLockedFolderUnlocked = false
                                showHomeViewOptionsSheet = false
                            },
                            sortOrder = lockedFolderSortOrderPref,
                            groupBy = lockedFolderGroupByPref,
                            gridColumns = lockedFolderGridColumnsPref,
                            gridStyle = lockedFolderGridStylePref,
                            listViewSelected = lockedFolderListViewPref,
                            onOpenViewOptions = { showHomeViewOptionsSheet = true }
                        )
                    }
                    Destination.ARCHIVE -> {
                        val archiveItems = remember(media, archive, inBin, hidden) {
                            media.filter { it.uri in archive && !it.isTrashed && it.uri !in inBin && it.uri !in hidden }
                        }
                        ArchiveScreen(
                            items = archiveItems,
                            isRefreshing = isRefreshing,
                            onRefresh = { refreshMedia(userInitiated = true) },
                            onBack = { performBackNavigation() },
                            onOpen = { openMediaInViewer(it, archiveItems) },
                            onUnarchive = { item -> scope.launch { prefs.setArchived(item.uri, false) } },
                            sortOrder = archiveSortOrderPref,
                            groupBy = archiveGroupByPref,
                            gridColumns = archiveGridColumnsPref,
                            gridStyle = archiveGridStylePref,
                            listViewSelected = archiveListViewPref,
                            onOpenViewOptions = { showHomeViewOptionsSheet = true }
                        )
                    }
                    Destination.PEOPLE -> Unit
                    Destination.MAP -> {
                        val mapMedia = remember(media, hidden, inBin, archive) {
                            media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive }
                        }
                        PhotoMapScreen(
                            media = mapMedia,
                            focusItem = mapFocusItem,
                            onBack = { performBackNavigation() },
                            onOpen = { photo ->
                                openMediaInViewer(photo, mapMedia)
                            }
                        )
                    }
                    Destination.DEVICE_FOLDERS -> DeviceFoldersScreen(
                        media = media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive },
                        isRefreshing = isRefreshing,
                        onRefresh = { refreshMedia(userInitiated = true) },
                        onBack = { performBackNavigation() },
                        onOpenFolder = { folderPath -> openDeviceFolder(folderPath, Destination.DEVICE_FOLDERS) },
                        folderSortOrder = deviceFoldersCatalogueSortOrderPref,
                        groupBy = deviceFoldersCatalogueGroupByPref,
                        gridColumns = deviceFoldersCatalogueGridColumnsPref,
                        gridStyle = deviceFoldersCatalogueGridStylePref,
                        listViewSelected = deviceFoldersCatalogueListViewPref,
                        onOpenViewOptions = { showHomeViewOptionsSheet = true }
                    )
                    Destination.ALBUM_CATALOG -> AlbumCatalogScreen(
                        albums = customAlbums,
                        media = media,
                        hidden = hidden,
                        inBin = inBin,
                        archive = archive,
                        isRefreshing = isRefreshing,
                        onRefresh = { refreshMedia(userInitiated = true) },
                        onBack = { performBackNavigation() },
                        onCreateAlbum = { parentPath ->
                            createAlbumPresetParent = parentPath
                            showCreateAlbumDialog = true
                        },
                        onOpenAlbum = { album ->
                            openCollection(album.id, Destination.ALBUM_CATALOG)
                        },
                        folderSortOrder = albumCatalogueSortOrderPref,
                        groupBy = albumCatalogueGroupByPref,
                        gridColumns = gridColumnsPref,
                        gridStyle = gridStylePref,
                        listViewSelected = albumCatalogListView,
                        onOpenViewOptions = { showHomeViewOptionsSheet = true }
                    )
                    Destination.SETTINGS -> SettingsScreen(
                        total = media.size,
                        onMenuClick = { showSidePanel = true },
                        theme = themePref,
                        topContentPadding = statusBarTop + 14.dp,
                        bottomContentPadding = bottomContentPadding,
                        onTheme = { scope.launch { prefs.setTheme(it) } },
                        onRefresh = { refreshMedia() },
                        onSettings = { label ->
                            when (label) {
                                "AI & API Key" -> navigateTo(Destination.AI_SETTINGS)
                                "Indexing Status" -> navigateTo(Destination.INDEXING_STATUS)
                                "About" -> navigateTo(Destination.ABOUT)
                                "Inbox" -> navigateTo(Destination.MEDIA_INBOX)
                            }
                        },
                        onPermissionSettings = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
                    )
                    Destination.LIBRARY_OVERVIEW -> LibraryOverviewScreen(
                        media = media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive },
                        loading = loading,
                        isRefreshing = isRefreshing,
                        onBack = { performBackNavigation() },
                        onRefresh = { refreshMedia(userInitiated = true) }
                    )
                    Destination.INDEXING_STATUS -> IndexingStatusScreen(
                        media = media.filter { it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive },
                        ocrLanguages = ocrLanguagesPref,
                        ocrModel = ocrModelPref,
                        ocrEngine = ocrEnginePref,
                        mlKitLanguages = mlKitLanguagesPref,
                        onModelChange = { newModel -> scope.launch { prefs.setOcrModel(newModel) } },
                        onEngineChange = { newEngine -> scope.launch { prefs.setOcrEngine(newEngine) } },
                        onToggleLanguage = { code ->
                            val updated = ocrLanguagesPref.toMutableSet()
                            if (code in updated) {
                                if (updated.size > 1) updated.remove(code)
                            } else {
                                updated.add(code)
                            }
                            scope.launch { prefs.setOcrLanguages(updated) }
                        },
                        onToggleMlKitLanguage = { code ->
                            val updated = mlKitLanguagesPref.toMutableSet()
                            when (code) {
                                "all" -> updated.addAll(com.amresalehin.emregallery.ocr.MlKitLanguage.ALL_CODES)
                                "latin_only" -> {
                                    updated.clear()
                                    updated.add("latin")
                                }
                                else -> {
                                    if (code in updated) {
                                        if (updated.size > 1) updated.remove(code)
                                    } else {
                                        updated.add(code)
                                    }
                                }
                            }
                            scope.launch { prefs.setMlKitLanguages(updated) }
                        },
                        onOpenMap = {
                            navigateTo(Destination.MAP)
                        },
                        onOpenAiSettings = {
                            navigateTo(Destination.AI_SETTINGS)
                        },
                        onBack = { performBackNavigation() }
                    )
                    Destination.OCR_SETTINGS -> OcrSettingsScreen(
                        currentEngine = ocrEnginePref,
                        currentModel = ocrModelPref,
                        ocrLanguages = ocrLanguagesPref,
                        mlKitLanguages = mlKitLanguagesPref,
                        onSelectEngine = { newEngine -> scope.launch { prefs.setOcrEngine(newEngine) } },
                        onSelectModel = { newModel -> scope.launch { prefs.setOcrModel(newModel) } },
                        onToggleLanguage = { code ->
                            val updated = ocrLanguagesPref.toMutableSet()
                            if (code in updated) {
                                if (updated.size > 1) updated.remove(code)
                            } else {
                                updated.add(code)
                            }
                            scope.launch { prefs.setOcrLanguages(updated) }
                        },
                        onToggleMlKitLanguage = { code ->
                            val updated = mlKitLanguagesPref.toMutableSet()
                            when (code) {
                                "all" -> updated.addAll(com.amresalehin.emregallery.ocr.MlKitLanguage.ALL_CODES)
                                "latin_only" -> {
                                    updated.clear()
                                    updated.add("latin")
                                }
                                else -> {
                                    if (code in updated) {
                                        if (updated.size > 1) updated.remove(code)
                                    } else {
                                        updated.add(code)
                                    }
                                }
                            }
                            scope.launch { prefs.setMlKitLanguages(updated) }
                        },
                        onBack = { performBackNavigation() }
                    )
                    Destination.AI_SETTINGS -> AiSettingsScreen(
                        onBack = { performBackNavigation() }
                    )
                    Destination.ABOUT -> AboutScreen(
                        onBack = { performBackNavigation() }
                    )
                    Destination.MEDIA_INBOX -> MediaInboxScreen(
                        initialViewMode = inboxInitialViewMode,
                        initialStackForDetail = inboxInitialStack,
                        onOpenMenu = { showSidePanel = true },
                        onGlobalNavigationVisibilityChanged = { visible ->
                            showInboxGlobalNavigation = visible
                        },
                        onOpenBrowser = { url ->
                            albumBrowserInitialUrl = url
                            albumBrowserNavigationRequestId += 1
                            hasOpenedAlbumBrowser = true
                            isAlbumBrowserVisible = true
                        },
                        onBack = { performBackNavigation() },
                        onOpenMediaItem = { uri ->
                            val file = java.io.File(uri.removePrefix("file://"))
                            val fallbackName = if (file.exists()) file.name else uri.substringAfterLast('/').ifBlank { "media_item" }
                            val classified = com.amresalehin.emregallery.data.MediaClassifier.resolveLocalMediaMimeType(fallbackName.ifBlank { uri })
                            val match = media.firstOrNull { it.uri == uri || (it.name.isNotBlank() && uri.contains(it.name)) }
                            val targetItem = if (match != null) {
                                if (classified.isAudio && (match.mimeType.isNullOrBlank() || match.mimeType.startsWith("image/"))) {
                                    match.copy(mimeType = classified.mimeType)
                                } else {
                                    match
                                }
                            } else {
                                MediaItem(
                                    id = uri.hashCode().toLong(),
                                    uri = uri,
                                    name = fallbackName,
                                    mimeType = classified.mimeType,
                                    dateAddedSeconds = System.currentTimeMillis() / 1000,
                                    dateTakenMillis = System.currentTimeMillis(),
                                    sizeBytes = if (file.exists()) file.length() else 0L,
                                    width = 0,
                                    height = 0,
                                    relativePath = "",
                                    isVideo = classified.isVideo
                                )
                            }
                            openMediaInViewer(targetItem, listOf(targetItem))
                        },
                        onOpenMediaWithList = { uri, allUris ->
                            val safeUris = if (allUris.contains(uri)) allUris else (listOf(uri) + allUris)
                            val viewerItems = safeUris.map { u ->
                                val file = java.io.File(u.removePrefix("file://"))
                                val fallbackName = if (file.exists()) file.name else u.substringAfterLast('/').ifBlank { "media_item" }
                                val classified = com.amresalehin.emregallery.data.MediaClassifier.resolveLocalMediaMimeType(fallbackName.ifBlank { u })
                                val match = media.firstOrNull { it.uri == u || (it.name.isNotBlank() && u.contains(it.name)) }
                                if (match != null) {
                                    if (classified.isAudio && (match.mimeType.isNullOrBlank() || match.mimeType.startsWith("image/"))) {
                                        match.copy(mimeType = classified.mimeType)
                                    } else {
                                        match
                                    }
                                } else {
                                    MediaItem(
                                        id = u.hashCode().toLong(),
                                        uri = u,
                                        name = fallbackName,
                                        mimeType = classified.mimeType,
                                        dateAddedSeconds = System.currentTimeMillis() / 1000,
                                        dateTakenMillis = System.currentTimeMillis(),
                                        sizeBytes = if (file.exists()) file.length() else 0L,
                                        width = 0,
                                        height = 0,
                                        relativePath = "",
                                        isVideo = classified.isVideo
                                    )
                                }
                            }
                            val target = viewerItems.firstOrNull { it.uri == uri } ?: viewerItems.first()
                            openMediaInViewer(target, viewerItems)
                        }
                    )
                    Destination.SEARCH -> {
                        val searchScopeMedia = remember(media, hidden, inBin, archive) {
                            media.filter {
                                it.uri !in hidden && !it.isTrashed && it.uri !in inBin && it.uri !in archive
                            }
                        }
                        SearchScreen(
                            query = searchQuery,
                            sortOrder = searchSortOrderPref,
                            groupBy = searchGroupByPref,
                            folderSortOrder = folderSortOrderPref,
                            gridColumns = searchGridColumnsPref,
                            gridStyle = searchGridStylePref,
                            listView = searchListViewPref,
                            onSortOrderChange = { scope.launch { prefs.setSearchSortOrder(it) } },
                            onGroupByChange = { scope.launch { prefs.setSearchGroupBy(it) } },
                            onFolderSortOrderChange = { scope.launch { prefs.setFolderSortOrder(it) } },
                            onGridColumnsChange = { scope.launch { prefs.setSearchGridColumns(it) } },
                            onGridStyleChange = { scope.launch { prefs.setSearchGridStyle(it) } },
                            onListViewChange = { scope.launch { prefs.setSearchListView(it) } },
                            stage = searchStage,
                            allMedia = searchScopeMedia,
                            recentSearches = recentSearches,
                            customAlbums = customAlbums,
                            customTagsMap = customTagsMap,
                            customPeopleMap = customPeopleMap,
                            favourites = favourites,
                            themePref = themePref,
                            onQueryChange = { newQuery ->
                                searchQuery = newQuery
                                searchStage = if (newQuery.isBlank()) SearchStage.DISCOVERY else SearchStage.TYPING
                            },
                            onSubmitSearch = { submitted ->
                                val clean = submitted.trim()
                                searchQuery = clean
                                searchStage = SearchStage.RESULTS
                                if (clean.isNotBlank()) {
                                    scope.launch { prefs.addRecentSearch(clean) }
                                }
                            },
                            onClearRecent = { scope.launch { prefs.clearRecentSearches() } },
                            onBack = {
                                returnToViewerOnSearchFilterBack = false
                                searchQuery = ""
                                searchStage = SearchStage.DISCOVERY
                                performBackNavigation()
                            },
                            onOpenMedia = { item, currentList ->
                                openMediaInViewer(item, currentList)
                            },
                            onOpenSuggestion = { suggestion ->
                                when (suggestion.type) {
                                    SuggestionType.PERSON -> {
                                        val personId = suggestion.targetFilter?.selectedPersonId
                                        if (!personId.isNullOrBlank() && !personId.startsWith("name:")) {
                                            activePersonId = personId
                                            searchQuery = ""
                                            searchStage = SearchStage.DISCOVERY
                                            navigateTo(Destination.PEOPLE)
                                        }
                                    }
                                    SuggestionType.ALBUM -> {
                                        val albumId = suggestion.targetFilter?.selectedAlbumId
                                        if (!albumId.isNullOrBlank()) {
                                            openCollection(albumId, Destination.SEARCH)
                                            searchQuery = ""
                                            searchStage = SearchStage.DISCOVERY
                                        }
                                    }
                                    else -> Unit
                                }
                            },
                            onShareSelected = { selectedItems ->
                                shareMultipleMediaItems(context, selectedItems)
                            },
                            onMoveSelectedToLocked = { selectedItems ->
                                moveItemsToLocked(selectedItems.map { it.uri }.toSet())
                            },
                            onMoveSelectedToBin = { selectedItems ->
                                moveToDeviceTrash(selectedItems)
                            },
                            onAddSelectedToAlbum = { selectedItems ->
                                selectedItems.firstOrNull()?.let { first ->
                                    mediaForAddToAlbum = first
                                    showAddToAlbumSheet = true
                                }
                            },
                            initialFilter = pendingSearchFilter,
                            returnToOriginOnActiveFilterBack = returnToViewerOnSearchFilterBack,
                            onConsumeInitialFilter = { pendingSearchFilter = null }
                        )
                    }
                }
            }
        }

        val activeViewerMedia = selectedMedia
        if (destination == Destination.VIEWER && activeViewerMedia != null) {
            val currentItem = activeViewerMedia
            val isItemBinned = currentItem.isTrashed || currentItem.uri in inBin
            val itemsForViewer = remember(viewerMediaList, currentItem) {
                if (viewerMediaList.any { it.uri == currentItem.uri }) viewerMediaList else listOf(currentItem)
            }
            viewerSaveableStateHolder.SaveableStateProvider(key = "viewer:${currentItem.uri}") {
                ViewerScreen(
                item = currentItem,
                items = itemsForViewer,
                storyTitle = viewerStoryTitle,
                storyGroups = viewerStories,
                initialStoryIndex = currentStoryIndex,
                defaultOcrLanguages = ocrLanguagesPref,
                defaultOcrModel = ocrModelPref,
                defaultMlKitLanguages = mlKitLanguagesPref,
                favourite = currentItem.uri in favourites,
                isHidden = currentItem.uri in hidden,
                isBin = isItemBinned,
                isArchived = currentItem.uri in archive,
                showControls = showViewerControls,
                showDetails = showDetails,
                customAlbums = customAlbums,
                customTags = customTagsMap[currentItem.uri] ?: emptySet(),
                customPeople = customPeopleMap[currentItem.uri] ?: emptySet(),
                onAddTag = { tag -> scope.launch { prefs.addTagForMedia(currentItem.uri, tag) } },
                onAddTags = { tags -> scope.launch { prefs.addTagsForMedia(currentItem.uri, tags) } },
                onOpenTag = { tag ->
                    returnToViewerOnSearchFilterBack = true
                    searchQuery = ""
                    searchStage = SearchStage.DISCOVERY
                    pendingSearchFilter = SearchFilterState(selectedTag = tag)
                    navigateTo(
                        Destination.SEARCH,
                        rememberPrevious = true,
                        newSelectedMedia = null
                    )
                },
                onOpenAlbum = { albumId ->
                    openCollection(albumId, Destination.VIEWER)
                },
                onAddToNamedAlbum = { albumNames ->
                    scope.launch {
                        val cleanNames = albumNames.map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
                        prefs.ensureAlbumsAndAddMedia(cleanNames, currentItem.uri)
                        if (cleanNames.isNotEmpty()) {
                            val message = if (cleanNames.size == 1) {
                                "Added to ${cleanNames.first()}"
                            } else {
                                "Added to ${cleanNames.size} collections"
                            }
                            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
                        }
                    }
                },
                onOpenAiSettings = {
                    showDetails = false
                    navigateTo(Destination.AI_SETTINGS, rememberPrevious = true, newSelectedMedia = null)
                },
                onAddPerson = { person -> scope.launch { prefs.addPersonForMedia(currentItem.uri, person) } },
                onToggleControls = { showViewerControls = !showViewerControls },
                onToggleDetails = { showDetails = !showDetails; showViewerControls = true },
                onBack = { performBackNavigation() },
                onFavourite = { scope.launch { prefs.toggleFavourite(currentItem.uri) } },
                onToggleHide = {
                    val isAlreadyLocked = currentItem.relativePath == "Locked" || currentItem.uri in lockedVaultItems.map { it.uri }
                    if (!isAlreadyLocked && lockedFolderPinHash.isNullOrBlank()) {
                        showLockedFolderSetupPrompt = true
                    } else {
                        scope.launch {
                            if (!isAlreadyLocked) {
                                val lockedList = withContext(Dispatchers.IO) { lockedVaultManager.lockItems(listOf(currentItem)) }
                                lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                                prefs.setHidden(currentItem.uri, true)
                                refreshMedia()
                                val res = snackbarHostState.showSnackbar(
                                    message = "Moved to Locked folder",
                                    actionLabel = "Undo",
                                    duration = SnackbarDuration.Short
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(lockedList) }
                                    lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                                    prefs.setHidden(currentItem.uri, false)
                                    refreshMedia()
                                }
                            } else {
                                withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(listOf(currentItem)) }
                                lockedVaultItems = withContext(Dispatchers.IO) { lockedVaultManager.getVaultItems() }
                                prefs.setHidden(currentItem.uri, false)
                                refreshMedia()
                                snackbarHostState.showSnackbar("Restored to gallery", duration = SnackbarDuration.Short)
                            }
                        }
                        performBackNavigation()
                    }
                },
                onToggleBin = {
                    if (isItemBinned) {
                        restoreFromDeviceTrash(listOf(currentItem))
                    } else {
                        moveToDeviceTrash(listOf(currentItem))
                    }
                    performBackNavigation()
                },
                onDeletePermanently = if (isItemBinned) {
                    {
                        permanentlyDelete(listOf(currentItem))
                        performBackNavigation()
                    }
                } else null,
                onToggleArchive = {
                    val willArchive = currentItem.uri !in archive
                    scope.launch {
                        prefs.setArchived(currentItem.uri, willArchive)
                        val msg = if (willArchive) "Archived" else "Unarchived"
                        val res = snackbarHostState.showSnackbar(
                            message = msg,
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Short
                        )
                        if (res == SnackbarResult.ActionPerformed) {
                            prefs.setArchived(currentItem.uri, !willArchive)
                        }
                    }
                    performBackNavigation()
                },
                onAddTo = { mediaForAddToAlbum = currentItem; showAddToAlbumSheet = true },
                onOpenNeighbor = { selectedMedia = it; showDetails = false },
                onOpenMap = {
                    showDetails = false
                    navigateTo(Destination.MAP, rememberPrevious = true, newMapFocusItem = currentItem)
                },
                onOpenPerson = { personId, engineId ->
                    showDetails = false
                    if (engineId.isNotBlank()) {
                        FaceRecognitionSettings.setActiveEngine(context, engineId)
                        FaceEngineRegistry.setActiveEngine(engineId)
                    }
                    activePersonId = personId
                    navigateTo(Destination.PEOPLE)
                },
                transitionProgress = viewerTransitionProgress
                )
            }
        }

        val showEdgeBlurs by remember(destination) {
            derivedStateOf { (destination != Destination.VIEWER) || viewerTransitionProgress.value < 0.99f }
        }
        if (showEdgeBlurs && !isInPipMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.045f)
                    .graphicsLayer {
                        val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                        alpha = (1f - cp).coerceIn(0f, 1f)
                    }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.background.copy(alpha = 0.95f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                                Color.Transparent
                            )
                        )
                    )
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.045f)
                    .graphicsLayer {
                        val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                        alpha = (1f - cp).coerceIn(0f, 1f)
                    }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
                                MaterialTheme.colorScheme.background.copy(alpha = 0.95f)
                            )
                        )
                    )
            )
        }

        val showSearchBar = baseDestination in listOf(Destination.HOME, Destination.ALBUMS) && destination != Destination.VIEWER && activeCollectionMediaType == null
        if (showSearchBar) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .clipToBounds()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .graphicsLayer {
                            val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                            translationY = -(size.height + 60.dp.toPx()) * cp
                            alpha = (1f - cp * 1.15f).coerceIn(0f, 1f)
                        }
                ) {
                    FloatingSearchPill(
                        label = when (baseDestination) {
                            Destination.ALBUMS -> "Search folders, albums…"
                            else -> "Search photos, people, places…"
                        },
                        showMoreOptions = baseDestination == Destination.HOME,
                        onMenuClick = { showSidePanel = true },
                        onOptionsClick = { showHomeViewOptionsSheet = true },
                        onClick = {
                            returnToViewerOnSearchFilterBack = false
                            navigateTo(Destination.SEARCH)
                            searchStage = SearchStage.DISCOVERY
                            searchQuery = ""
                        }
                    )
                }
            }
        }

        val supportsMainNavigation = baseDestination in listOf(
            Destination.HOME, Destination.ALBUMS, Destination.SETTINGS, Destination.MEDIA_INBOX
        )
        val shouldShowMainNavigation = supportsMainNavigation &&
            (baseDestination != Destination.MEDIA_INBOX || showInboxGlobalNavigation)
        val showBottomBarContainer = ((shouldShowMainNavigation && albumFilter == null) || homeSelectedUris.isNotEmpty()) && destination != Destination.VIEWER
        if (showBottomBarContainer) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clipToBounds()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                        .graphicsLayer {
                            val cp = if (destination == Destination.VIEWER) viewerTransitionProgress.value else 0f
                            translationY = (size.height + 60.dp.toPx()) * cp
                            alpha = (1f - cp * 1.15f).coerceIn(0f, 1f)
                        }
                ) {
                    if (albumFilter == null && shouldShowMainNavigation) {
                        FloatingNavigationBar(
                            current = baseDestination,
                            onSelect = { dest ->
                                if (dest == destination) {
                                    if (dest == Destination.HOME) {
                                        scope.launch {
                                            homeListState.scrollToItem(0)
                                        }
                                    }
                                } else {
                                    backStack.clear()
                                    albumFilter = null
                                    homeSelectedUris = emptySet()
                                    if (dest == Destination.MEDIA_INBOX) {
                                        inboxInitialViewMode = DownloaderViewMode.SEARCH_PAGE
                                        inboxInitialStack = null
                                    }
                                    navigateTo(dest, rememberPrevious = false, newSelectedMedia = null, newMapFocusItem = null)
                                }
                            }
                        )
                    }

                    AnimatedVisibility(
                        visible = homeSelectedUris.isNotEmpty(),
                        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
                        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 }
                    ) {
                        HomeSelectionToolbar(
                            selectedUris = homeSelectedUris,
                            totalCount = visibleMediaForCurrentFilter.size,
                            onClose = { homeSelectedUris = emptySet() },
                            onSelectAllToggle = {
                                homeSelectedUris = if (homeSelectedUris.size == visibleMediaForCurrentFilter.size) {
                                    emptySet()
                                } else {
                                    visibleMediaForCurrentFilter.map { it.uri }.toSet()
                                }
                            },
                            onShare = {
                                shareMultipleMediaItems(context, visibleMediaForCurrentFilter.filter { it.uri in homeSelectedUris })
                            },
                            onMoveToLocked = {
                                val targets = homeSelectedUris
                                homeSelectedUris = emptySet()
                                moveItemsToLocked(targets)
                            },
                            onMoveToBin = {
                                val targets = homeSelectedUris
                                homeSelectedUris = emptySet()
                                moveToDeviceTrash(visibleMediaForCurrentFilter.filter { it.uri in targets })
                            },
                            onAddToAlbum = {
                                val targets = homeSelectedUris
                                homeSelectedUris = emptySet()
                                val first = visibleMediaForCurrentFilter.firstOrNull { it.uri in targets }
                                if (first != null) {
                                    mediaForAddToAlbum = first
                                    showAddToAlbumSheet = true
                                }
                            }
                        )
                    }
                }
            }
        }

        if (!isInPipMode) SideNavigationDrawer(
            visible = showSidePanel,
            destination = destination,
            albumFilter = albumFilter,
            onNavigate = { dest ->
                // When the drawer is opened above the browser, selecting an app destination
                // should reveal that destination rather than leave the browser covering it.
                isAlbumBrowserVisible = false
                if (dest in listOf(Destination.HOME, Destination.ALBUMS, Destination.SETTINGS)) {
                    backStack.clear()
                    albumFilter = null
                    navigateTo(dest, rememberPrevious = false, newSelectedMedia = null, newMapFocusItem = null)
                } else {
                    albumFilter = null
                    navigateTo(dest, rememberPrevious = true, newMapFocusItem = if (dest == Destination.MAP) null else mapFocusItem)
                }
                showSidePanel = false
            },
            onOpenBrowser = {
                hasOpenedAlbumBrowser = true
                isAlbumBrowserVisible = true
                showSidePanel = false
            },
            onClose = { showSidePanel = false }
        )

        if (hasOpenedAlbumBrowser && !isInPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (isAlbumBrowserVisible) 100f else -1f)
                    .graphicsLayer {
                        alpha = if (isAlbumBrowserVisible) 1f else 0f
                        translationX = if (isAlbumBrowserVisible) 0f else size.width * 2f
                    }
            ) {
                FullScreenBrowserView(
                    initialUrl = albumBrowserInitialUrl,
                    navigationRequestId = albumBrowserNavigationRequestId,
                    isActive = isAlbumBrowserVisible,
                    onClose = { isAlbumBrowserVisible = false },
                    onDownloadComplete = { count ->
                        scope.launch {
                            snackbarHostState.showSnackbar("Downloaded $count media items to Inbox")
                        }
                    },
                    onOpenSidePanel = { showSidePanel = true },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (!isInPipMode) {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomContentPadding)
            )
        }
    }
}

    if (showLockedFolderSetupPrompt && !isInPipMode) {
        AlertDialog(
            onDismissRequest = { showLockedFolderSetupPrompt = false },
            icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = {
                Text(
                    "Locked folder not configured",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    "Create a 4-digit PIN first so you can safely access and protect your locked photos.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLockedFolderSetupPrompt = false
                        navigateTo(Destination.LOCKED_FOLDER)
                    }
                ) {
                    Text("Set up PIN")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLockedFolderSetupPrompt = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showCreateAlbumDialog && !isInPipMode) {
        CreateAlbumDialog(
            presetParent = createAlbumPresetParent,
            existingAlbums = customAlbums,
            onDismiss = { showCreateAlbumDialog = false },
            onConfirm = { name, parentPath ->
                scope.launch {
                    val newAlbum = prefs.createCustomAlbum(name, parentPath)
                    mediaForAddToAlbum?.let { addedItem ->
                        prefs.addMediaToCustomAlbum(newAlbum.id, addedItem.uri)
                    }
                }
                showCreateAlbumDialog = false
            }
        )
    }

    val activeMediaForAlbum = mediaForAddToAlbum
    if (showAddToAlbumSheet && activeMediaForAlbum != null && !isInPipMode) {
        AddToAlbumBottomSheet(
            item = activeMediaForAlbum,
            customAlbums = customAlbums,
            onDismiss = { showAddToAlbumSheet = false },
            onToggleAlbum = { album ->
                scope.launch {
                    val mediaItem = mediaForAddToAlbum ?: activeMediaForAlbum
                    if (mediaItem.uri in album.mediaUris) {
                        prefs.removeMediaFromCustomAlbum(album.id, mediaItem.uri)
                        snackbarHostState.showSnackbar("Removed from ${album.name}", duration = SnackbarDuration.Short)
                    } else {
                        prefs.addMediaToCustomAlbum(album.id, mediaItem.uri)
                        snackbarHostState.showSnackbar("Added to ${album.name}", duration = SnackbarDuration.Short)
                    }
                }
            },
            onCreateNewAlbum = {
                showAddToAlbumSheet = false
                createAlbumPresetParent = ""
                showCreateAlbumDialog = true
            }
        )
    }

    val activeAlbumForPicker = showAddPhotosPickerForAlbum
    if (activeAlbumForPicker != null && !isInPipMode) {
        AddPhotosToAlbumDialog(
            album = activeAlbumForPicker,
            allMedia = media.filter { it.uri !in hidden && it.uri !in inBin },
            onDismiss = { showAddPhotosPickerForAlbum = null },
            onAddSelected = { uris ->
                val target = showAddPhotosPickerForAlbum ?: activeAlbumForPicker
                scope.launch {
                    uris.forEach { uri -> prefs.addMediaToCustomAlbum(target.id, uri) }
                }
                showAddPhotosPickerForAlbum = null
            }
        )
    }

    if (showHomeViewOptionsSheet && !isInPipMode &&
        (destination != Destination.LOCKED_FOLDER || isLockedFolderUnlocked)
    ) {
        val isDeviceFoldersCatalogue = destination == Destination.DEVICE_FOLDERS
        val isAlbumCatalogue = destination == Destination.ALBUM_CATALOG
        val isBinScreen = destination == Destination.BIN
        val isFavouritesScreen = destination == Destination.FAVOURITES
        val isLockedFolderScreen = destination == Destination.LOCKED_FOLDER
        val isArchiveScreen = destination == Destination.ARCHIVE
        HomeViewOptionsBottomSheet(
            sortOrder = when {
                isBinScreen -> binSortOrderPref
                isFavouritesScreen -> favouritesSortOrderPref
                isLockedFolderScreen -> lockedFolderSortOrderPref
                isArchiveScreen -> archiveSortOrderPref
                else -> sortOrderPref
            },
            groupBy = when {
                isDeviceFoldersCatalogue -> deviceFoldersCatalogueGroupByPref
                isAlbumCatalogue -> albumCatalogueGroupByPref
                isBinScreen -> binGroupByPref
                isFavouritesScreen -> favouritesGroupByPref
                isLockedFolderScreen -> lockedFolderGroupByPref
                isArchiveScreen -> archiveGroupByPref
                else -> groupByPref
            },
            folderSortOrder = when {
                isDeviceFoldersCatalogue -> deviceFoldersCatalogueSortOrderPref
                isAlbumCatalogue -> albumCatalogueSortOrderPref
                else -> folderSortOrderPref
            },
            gridColumns = when {
                isDeviceFoldersCatalogue -> deviceFoldersCatalogueGridColumnsPref
                isBinScreen -> binGridColumnsPref
                isFavouritesScreen -> favouritesGridColumnsPref
                isLockedFolderScreen -> lockedFolderGridColumnsPref
                isArchiveScreen -> archiveGridColumnsPref
                else -> gridColumnsPref
            },
            gridStyle = when {
                isDeviceFoldersCatalogue -> deviceFoldersCatalogueGridStylePref
                isBinScreen -> binGridStylePref
                isFavouritesScreen -> favouritesGridStylePref
                isLockedFolderScreen -> lockedFolderGridStylePref
                isArchiveScreen -> archiveGridStylePref
                else -> gridStylePref
            },
            onSortOrderChange = {
                scope.launch {
                    when {
                        isBinScreen -> prefs.setBinSortOrder(it)
                        isFavouritesScreen -> prefs.setFavouritesSortOrder(it)
                        isLockedFolderScreen -> prefs.setLockedFolderSortOrder(it)
                        isArchiveScreen -> prefs.setArchiveSortOrder(it)
                        else -> prefs.setSortOrder(it)
                    }
                }
            },
            onGroupByChange = { value ->
                scope.launch {
                    when {
                        isDeviceFoldersCatalogue -> prefs.setDeviceFoldersCatalogueGroupBy(value)
                        isAlbumCatalogue -> prefs.setAlbumCatalogueGroupBy(value)
                        isBinScreen -> prefs.setBinGroupBy(value)
                        isFavouritesScreen -> prefs.setFavouritesGroupBy(value)
                        isLockedFolderScreen -> prefs.setLockedFolderGroupBy(value)
                        isArchiveScreen -> prefs.setArchiveGroupBy(value)
                        else -> prefs.setGroupBy(value)
                    }
                }
            },
            onFolderSortOrderChange = { value ->
                scope.launch {
                    when {
                        isDeviceFoldersCatalogue -> prefs.setDeviceFoldersCatalogueSortOrder(value)
                        isAlbumCatalogue -> prefs.setAlbumCatalogueSortOrder(value)
                        else -> prefs.setFolderSortOrder(value)
                    }
                }
            },
            onGridColumnsChange = { value ->
                scope.launch {
                    when {
                        isDeviceFoldersCatalogue -> prefs.setDeviceFoldersCatalogueGridColumns(value)
                        isBinScreen -> prefs.setBinGridColumns(value)
                        isFavouritesScreen -> prefs.setFavouritesGridColumns(value)
                        isLockedFolderScreen -> prefs.setLockedFolderGridColumns(value)
                        isArchiveScreen -> prefs.setArchiveGridColumns(value)
                        else -> prefs.setGridColumns(value)
                    }
                }
            },
            onGridStyleChange = { value ->
                scope.launch {
                    when {
                        isDeviceFoldersCatalogue -> prefs.setDeviceFoldersCatalogueGridStyle(value)
                        isBinScreen -> prefs.setBinGridStyle(value)
                        isFavouritesScreen -> prefs.setFavouritesGridStyle(value)
                        isLockedFolderScreen -> prefs.setLockedFolderGridStyle(value)
                        isArchiveScreen -> prefs.setArchiveGridStyle(value)
                        else -> prefs.setGridStyle(value)
                    }
                }
            },
            onDismiss = { showHomeViewOptionsSheet = false },
            showListOption = destination in setOf(Destination.DEVICE_FOLDERS, Destination.ALBUM_CATALOG, Destination.BIN, Destination.FAVOURITES, Destination.LOCKED_FOLDER, Destination.ARCHIVE),
            listViewSelected = when {
                isDeviceFoldersCatalogue -> deviceFoldersCatalogueListViewPref
                isAlbumCatalogue -> albumCatalogListView
                isBinScreen -> binListViewPref
                isFavouritesScreen -> favouritesListViewPref
                isLockedFolderScreen -> lockedFolderListViewPref
                isArchiveScreen -> archiveListViewPref
                else -> false
            },
            onListViewSelected = {
                when {
                    isDeviceFoldersCatalogue -> scope.launch { prefs.setDeviceFoldersCatalogueListView(it) }
                    isAlbumCatalogue -> albumCatalogListView = it
                    isBinScreen -> scope.launch { prefs.setBinListView(it) }
                    isFavouritesScreen -> scope.launch { prefs.setFavouritesListView(it) }
                    isLockedFolderScreen -> scope.launch { prefs.setLockedFolderListView(it) }
                    isArchiveScreen -> scope.launch { prefs.setArchiveListView(it) }
                }
            },
            folderCatalogueMode = destination in setOf(Destination.DEVICE_FOLDERS, Destination.ALBUM_CATALOG),
            catalogueSortLabel = if (destination == Destination.ALBUM_CATALOG) "Album" else "Folder",
            hideDayAndYearGroupOptions = destination == Destination.DEVICE_FOLDERS,
            hideDayMonthYearAndFolderGroupOptions = destination == Destination.ALBUM_CATALOG,
            sortSectionTitle = when {
                isBinScreen -> "Sort Bin"
                isFavouritesScreen -> "Sort Favourites"
                isLockedFolderScreen -> "Sort Locked Folder"
                isArchiveScreen -> "Sort Archive"
                else -> "Sort Media"
            },
            hideFolderSortSection = isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen,
            resetGridColumns = if (isBinScreen || isFavouritesScreen || isLockedFolderScreen || isArchiveScreen) 2 else 3
        )
    }
}

private fun shareMultipleMediaItems(context: android.content.Context, items: List<MediaItem>) {
    if (items.isEmpty()) return
    runCatching {
        if (items.size == 1) {
            val item = items.first()
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = item.mimeType ?: com.amresalehin.emregallery.data.MediaClassifier.resolveLocalMediaMimeType(item.name.ifBlank { item.uri }).mimeType
                        putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uri))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Share media"
                )
            )
        } else {
            val uris = ArrayList(items.map { Uri.parse(it.uri) })
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "*/*"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Share media"
                )
            )
        }
    }
}


private fun Context.findMainActivity(): MainActivity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is MainActivity) return current
        current = current.baseContext
    }
    return current as? MainActivity
}
