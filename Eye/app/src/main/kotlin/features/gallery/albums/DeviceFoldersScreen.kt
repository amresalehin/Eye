package com.amresalehin.emregallery.gallery.albums

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import coil.compose.AsyncImage
import com.amresalehin.emregallery.search.FuzzySearchMatcher
import com.amresalehin.emregallery.core.catalog.HiddenMediaScanner
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.core.catalog.isGalleryFolderHidden
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.core.media.hasAllFilesAccess
import com.amresalehin.emregallery.core.media.requestAllFilesAccess
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.gallery.home.FastScrollSection
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.buildGroupedFastScrollSections
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.navigation.Destination

private object DeviceHiddenFolderCache {
    private const val PREFS_NAME = "device_folders_hidden_folder_cache"
    private const val KEY_FOLDERS_JSON = "discovered_folder_covers_v1"

    @Volatile
    private var loadedFromDisk = false

    @Volatile
    var hasScannedThisSession: Boolean = false

    @Volatile
    var discoveredMedia: List<MediaItem> = emptyList()

    fun isSameFolderSet(a: List<MediaItem>, b: List<MediaItem>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            if (x.uri != y.uri ||
                x.relativePath != y.relativePath ||
                x.dateTakenMillis != y.dateTakenMillis ||
                x.sizeBytes != y.sizeBytes
            ) {
                return false
            }
        }
        return true
    }

    fun getCached(context: Context): List<MediaItem> {
        if (!loadedFromDisk) {
            synchronized(this) {
                if (!loadedFromDisk) {
                    discoveredMedia = loadFromPrefs(context.applicationContext)
                    loadedFromDisk = true
                }
            }
        }
        return discoveredMedia
    }

    fun update(context: Context, items: List<MediaItem>, persist: Boolean) {
        val changed = !isSameFolderSet(discoveredMedia, items)
        discoveredMedia = items
        loadedFromDisk = true
        if (persist && changed) {
            saveToPrefs(context.applicationContext, items)
        }
    }

    private fun loadFromPrefs(context: Context): List<MediaItem> = runCatching {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FOLDERS_JSON, null)
            ?: return emptyList()
        val arr = JSONArray(raw)
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val uri = obj.optString("uri")
                val relPath = obj.optString("relativePath")
                if (uri.isBlank() || relPath.isBlank()) continue
                val lastMod = obj.optLong("dateTakenMillis", 0L)
                val lastModSec = lastMod / 1000L
                add(
                    MediaItem(
                        id = obj.optLong("id", -1L - i),
                        uri = uri,
                        name = obj.optString("name", ""),
                        mimeType = obj.optString("mimeType", "image/jpeg"),
                        dateAddedSeconds = lastModSec,
                        dateTakenMillis = lastMod,
                        sizeBytes = obj.optLong("sizeBytes", 1L),
                        width = 0,
                        height = 0,
                        relativePath = relPath,
                        isVideo = obj.optBoolean("isVideo", false),
                        durationMillis = 0L,
                        isTrashed = false,
                        orientationDegrees = 0,
                        dateModifiedSeconds = lastModSec,
                        mediaStoreDateTakenMillis = lastMod
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun saveToPrefs(context: Context, items: List<MediaItem>) {
        runCatching {
            val arr = JSONArray()
            for (item in items) {
                arr.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("uri", item.uri)
                        .put("name", item.name)
                        .put("mimeType", item.mimeType)
                        .put("dateTakenMillis", item.dateTakenMillis)
                        .put("sizeBytes", item.sizeBytes)
                        .put("relativePath", item.relativePath)
                        .put("isVideo", item.isVideo)
                )
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_FOLDERS_JSON, arr.toString())
                .apply()
        }
    }
}

private data class DeviceFolderEntry(
    val path: String,
    val items: List<MediaItem>,
    val creationTimestampMillis: Long
) {
    val name: String
        get() = path.substringAfterLast('/').ifBlank { "Internal storage" }

    val parentPath: String
        get() = path.substringBeforeLast('/', "")

    val parentName: String
        get() = parentPath.substringAfterLast('/').ifBlank { "Device root" }

    val latestTimestampMillis: Long
        get() = items.maxOfOrNull {
            if (it.dateTakenMillis > 0L) it.dateTakenMillis else it.dateAddedSeconds * 1_000L
        } ?: 0L
}

private data class DeviceFolderSection(
    val key: String,
    val title: String?,
    val folders: List<DeviceFolderEntry>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceFoldersScreen(
    media: List<MediaItem>,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onBack: () -> Unit,
    onOpenFolder: (String) -> Unit,
    folderSortOrder: String = "name_asc",
    groupBy: String = "initial",
    gridColumns: Int = 3,
    gridStyle: String = "square",
    listViewSelected: Boolean = true,
    onOpenViewOptions: () -> Unit,
    folderPaths: List<String> = emptyList(),
    hiddenFolders: Set<String> = emptySet(),
    visibleHiddenFolders: Set<String> = emptySet(),
    onFolderVisibilityChange: (String, Boolean) -> Unit = { _, _ -> },
    onHiddenFolderVisibilityChange: (String, Boolean) -> Unit = { _, _ -> },
    showHiddenFoldersOnly: Boolean = false,
    onSelectFolderDestination: (Destination) -> Unit = {}
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val prefsRepo = remember(context) { PreferencesRepository.getInstance(context.applicationContext) }
    val pinnedFolders by prefsRepo.pinnedFolders.collectAsStateWithLifecycle(initialValue = emptySet())
    var selectedFolderPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    val selectionMode = selectedFolderPaths.isNotEmpty()
    var allFilesGranted by remember { mutableStateOf(hasAllFilesAccess()) }
    var isScanningHiddenFolders by remember { mutableStateOf(false) }
    var isUserRefreshingHidden by remember { mutableStateOf(false) }

    LaunchedEffect(showHiddenFoldersOnly) {
        selectedFolderPaths = emptySet()
    }

    // Re-check All Files Access when returning from system settings.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                allFilesGranted = hasAllFilesAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Show persisted hidden folder covers immediately on frame 1 (even after cold restart),
    // then refresh progressively on Dispatchers.IO without competing with background indexers.
    var discoveredHiddenMedia by remember {
        mutableStateOf(
            if (allFilesGranted) DeviceHiddenFolderCache.getCached(context) else emptyList()
        )
    }

    fun triggerHiddenFolderScan(userInitiated: Boolean) {
        val granted = hasAllFilesAccess()
        allFilesGranted = granted
        if (!granted) {
            if (userInitiated) {
                requestAllFilesAccess(context)
            }
            return
        }
        if (isScanningHiddenFolders) return
        scope.launch {
            isScanningHiddenFolders = true
            if (userInitiated) {
                isUserRefreshingHidden = true
            }
            try {
                val appCtx = context.applicationContext
                val hadCached = discoveredHiddenMedia.isNotEmpty()
                val scanned = runCatching {
                    HiddenMediaScanner.scanHiddenFolderCovers(appCtx) { partial ->
                        // On cold start with no cache or manual rescan, stream folders into the list as they are found.
                        if (!hadCached || userInitiated) {
                            discoveredHiddenMedia = partial
                        }
                    }
                }.getOrDefault(discoveredHiddenMedia)
                DeviceHiddenFolderCache.hasScannedThisSession = true
                val changed = !DeviceHiddenFolderCache.isSameFolderSet(discoveredHiddenMedia, scanned)
                DeviceHiddenFolderCache.update(appCtx, scanned, persist = true)
                if (changed) {
                    discoveredHiddenMedia = scanned
                }
            } finally {
                isScanningHiddenFolders = false
                isUserRefreshingHidden = false
            }
        }
    }

    LaunchedEffect(allFilesGranted, showHiddenFoldersOnly) {
        if (allFilesGranted && showHiddenFoldersOnly) {
            val cached = DeviceHiddenFolderCache.getCached(context)
            if (discoveredHiddenMedia.isEmpty() && cached.isNotEmpty()) {
                discoveredHiddenMedia = cached
            }
            // Discovery is scoped to the dedicated Hidden screen. The ordinary Device Folders
            // screen never launches a hidden-file scan merely because it was opened.
            if (cached.isEmpty() && !DeviceHiddenFolderCache.hasScannedThisSession) {
                triggerHiddenFolderScan(userInitiated = false)
            }
        } else {
            discoveredHiddenMedia = emptyList()
        }
    }

    val visibleHiddenKeys = remember(visibleHiddenFolders) {
        visibleHiddenFolders.map { normalizeDeviceFolderPath(it).lowercase(Locale.ROOT) }.toSet()
    }
    val regularFolderKeys = remember(folderPaths, visibleHiddenKeys) {
        folderPaths
            .map { normalizeDeviceFolderPath(it).lowercase(Locale.ROOT) }
            .filter { it !in visibleHiddenKeys }
            .toSet()
    }
    val hiddenOnlyFolderKeys = remember(discoveredHiddenMedia, regularFolderKeys, visibleHiddenKeys) {
        val discoveredKeys = discoveredHiddenMedia.asSequence()
            .map { normalizeDeviceFolderPath(it.relativePath).lowercase(Locale.ROOT) }
            .filter { it !in regularFolderKeys }
            .toSet()
        discoveredKeys + visibleHiddenKeys
    }
    val combinedMedia = remember(media, discoveredHiddenMedia) {
        if (discoveredHiddenMedia.isEmpty()) {
            media
        } else {
            val existingUris = media.mapTo(HashSet(media.size)) { it.uri }
            media + discoveredHiddenMedia.filter { it.uri !in existingUris }
        }
    }
    val extraFolderPaths = remember(folderPaths, hiddenFolders, visibleHiddenFolders) {
        (folderPaths + hiddenFolders + visibleHiddenFolders)
            .map(::normalizeDeviceFolderPath)
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    fun isFolderVisible(path: String): Boolean {
        val normalized = normalizeDeviceFolderPath(path)
        val key = normalized.lowercase(Locale.ROOT)
        return if (key in hiddenOnlyFolderKeys) {
            key in visibleHiddenKeys
        } else {
            !isGalleryFolderHidden(normalized, hiddenFolders)
        }
    }

    fun onToggleFolderVisibility(path: String, visible: Boolean) {
        val normalized = normalizeDeviceFolderPath(path)
        val key = normalized.lowercase(Locale.ROOT)
        if (key in hiddenOnlyFolderKeys) {
            onHiddenFolderVisibilityChange(normalized, visible)
        } else {
            onFolderVisibilityChange(normalized, visible)
        }
    }

    val folderMediaGroups = remember(combinedMedia, extraFolderPaths) {
        val grouped = combinedMedia.groupBy { item ->
            item.relativePath.trim().trim('/').ifBlank { "Internal storage" }
        }.toMutableMap()
        val existingLower = grouped.keys.map { it.lowercase(Locale.ROOT) }.toHashSet()
        extraFolderPaths.forEach { rawPath ->
            val normalized = rawPath.trim().trim('/').ifBlank { "Internal storage" }
            if (existingLower.add(normalized.lowercase(Locale.ROOT))) {
                grouped[normalized] = emptyList()
            }
        }
        grouped
    }
    var folderCreationTimestamps by remember {
        mutableStateOf<Map<String, Long>>(DeviceFolderTimestampCache.snapshot())
    }

    LaunchedEffect(folderMediaGroups, context) {
        val missingFolders = folderMediaGroups.filterKeys { folder ->
            !DeviceFolderTimestampCache.contains(folder)
        }
        if (missingFolders.isNotEmpty()) {
            val resolved = withContext(Dispatchers.IO) {
                missingFolders.mapValues { (_, items) ->
                    resolveDeviceFolderCreationTimestamp(context, items)
                }
            }
            DeviceFolderTimestampCache.putAll(resolved)
            folderCreationTimestamps = DeviceFolderTimestampCache.snapshot()
        }
    }

    val folders = remember(folderMediaGroups, folderCreationTimestamps) {
        folderMediaGroups.map { (path, items) ->
            DeviceFolderEntry(
                path = path,
                items = items,
                creationTimestampMillis = folderCreationTimestamps[path] ?: 0L
            )
        }
    }
    val sortedFolders = remember(folders, folderSortOrder) {
        when (folderSortOrder) {
            "name_desc" -> folders.sortedByDescending { it.name.lowercase(Locale.getDefault()) }
            "newest" -> folders.sortedByDescending { it.latestTimestampMillis }
            "oldest" -> folders.sortedBy { it.latestTimestampMillis }
            "most_items" -> folders.sortedByDescending { it.items.size }
            "fewest_items" -> folders.sortedBy { it.items.size }
            "random" -> com.amresalehin.emregallery.core.catalog.RandomSortOrder.sortByKey(folders) { it.path }
            else -> folders.sortedBy { it.name.lowercase(Locale.getDefault()) }
        }
    }
    val pageFolders = remember(
        sortedFolders,
        hiddenOnlyFolderKeys,
        hiddenFolders,
        visibleHiddenKeys,
        showHiddenFoldersOnly
    ) {
        sortedFolders.filter { folder ->
            val key = normalizeDeviceFolderPath(folder.path).lowercase(Locale.ROOT)
            val hidden = key in hiddenOnlyFolderKeys || !isFolderVisible(folder.path)
            hidden == showHiddenFoldersOnly
        }
    }
    val filteredFolders = remember(pageFolders, searchQuery) {
        val query = searchQuery.trim()
        if (query.isBlank()) pageFolders
        else pageFolders.filter { folder ->
            FuzzySearchMatcher.matchesAny(query, folder.name, folder.path, folder.parentName)
        }
    }
    val columns = gridColumns.coerceIn(1, 6)
    val sections = remember(filteredFolders, groupBy, hiddenOnlyFolderKeys, hiddenFolders, visibleHiddenKeys) {
        if (filteredFolders.isEmpty()) {
            listOf(DeviceFolderSection(key = "all", title = null, folders = filteredFolders))
        } else {
            val (hiddenList, visibleList) = filteredFolders.partition { folder ->
                val key = normalizeDeviceFolderPath(folder.path).lowercase(Locale.ROOT)
                key in hiddenOnlyFolderKeys || !isFolderVisible(folder.path)
            }
            buildList {
                if (visibleList.isNotEmpty()) {
                    if (groupBy == "none") {
                        add(
                            DeviceFolderSection(
                                key = "visible_folders",
                                title = if (hiddenList.isNotEmpty()) "Folders (${visibleList.size})" else null,
                                folders = visibleList
                            )
                        )
                    } else {
                        val grouped = visibleList.groupBy { folder ->
                            when (groupBy) {
                                "folder" -> folder.parentPath.ifBlank { "Device root" }
                                "initial" -> folder.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
                                "day" -> formatDeviceFolderDate(folder.creationTimestampMillis, "yyyy-MM-dd")
                                "month" -> formatDeviceFolderDate(folder.creationTimestampMillis, "yyyy-MM")
                                "year" -> formatDeviceFolderDate(folder.creationTimestampMillis, "yyyy")
                                else -> ""
                            }
                        }
                        val sortPositionByFolderPath = visibleList.withIndex()
                            .associate { (index, folder) -> folder.path to index }

                        grouped.entries
                            .sortedBy { (_, entries) ->
                                entries.minOfOrNull { folder ->
                                    sortPositionByFolderPath[folder.path] ?: Int.MAX_VALUE
                                } ?: Int.MAX_VALUE
                            }
                            .forEach { (key, entries) ->
                                val label = when (groupBy) {
                                    "day" -> formatDeviceFolderDate(entries.firstOrNull()?.creationTimestampMillis ?: 0L, "EEE, d MMM yyyy")
                                    "month" -> formatDeviceFolderDate(entries.firstOrNull()?.creationTimestampMillis ?: 0L, "MMMM yyyy")
                                    "year" -> key
                                    "initial" -> key
                                    "folder" -> key.substringAfterLast('/').ifBlank { "Device root" }
                                    else -> key
                                }
                                add(DeviceFolderSection(key = key, title = label, folders = entries))
                            }
                    }
                }
                if (hiddenList.isNotEmpty()) {
                    add(
                        DeviceFolderSection(
                            key = "hidden_folders",
                            title = "Hidden folders (${hiddenList.size})",
                            folders = hiddenList
                        )
                    )
                }
            }
        }
    }

    val scrollbarSections = remember(sections, listViewSelected, columns) {
        buildGroupedFastScrollSections(
            sections.map { section ->
                section.title to if (listViewSelected) {
                    section.folders.size
                } else {
                    (section.folders.size + columns - 1) / columns
                }
            }
        )
    }
    val scrollbarPreviewSections = remember(sections, listViewSelected, columns, folderSortOrder) {
        val result = ArrayList<FastScrollSection>()
        var itemIndex = 0
        sections.forEach { section ->
            if (section.title != null) itemIndex += 1 // Full-span group header.
            val rows = if (listViewSelected) {
                section.folders.map { listOf(it) }
            } else {
                section.folders.chunked(columns)
            }
            rows.forEach { row ->
                val folder = row.firstOrNull()
                if (folder != null) {
                    val label = when (folderSortOrder) {
                        "newest", "oldest" -> formatDeviceFolderDate(
                            folder.latestTimestampMillis,
                            "d MMM yyyy"
                        )
                        "most_items", "fewest_items" ->
                            folder.items.size.toString() +
                                if (folder.items.size == 1) " item" else " items"
                        else -> folder.name.ifBlank { "Internal storage" }
                    }
                    result += FastScrollSection(itemIndex = itemIndex, label = label)
                }
                itemIndex += 1 // Each visible folder or grid row is one LazyColumn item.
            }
        }
        result
    }

    val hapticFeedback = LocalHapticFeedback.current
    val catalogueListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val showBackToTop by remember(catalogueListState) {
        derivedStateOf {
            catalogueListState.firstVisibleItemIndex > 4 ||
                catalogueListState.firstVisibleItemScrollOffset > 1200
        }
    }

    LaunchedEffect(catalogueListState) {
        snapshotFlow { catalogueListState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { UiResponsivenessCoordinator.setUiBusy("device_folders_scroll", it) }
    }
    DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("device_folders_scroll", false) }
    }

    LaunchedEffect(pageFolders) {
        if (selectedFolderPaths.isNotEmpty()) {
            val validPaths = pageFolders.mapTo(HashSet(pageFolders.size)) { it.path }
            val pruned = selectedFolderPaths.filterTo(LinkedHashSet()) { it in validPaths }
            if (pruned.size != selectedFolderPaths.size) {
                selectedFolderPaths = pruned
            }
        }
    }

    BackHandler(enabled = selectionMode || searchQuery.isNotEmpty()) {
        if (selectionMode) {
            selectedFolderPaths = emptySet()
        } else {
            searchQuery = ""
        }
    }

    val visibleFolderPaths = remember(filteredFolders) { filteredFolders.mapTo(LinkedHashSet()) { it.path } }
    val allVisibleFoldersSelected = visibleFolderPaths.isNotEmpty() && visibleFolderPaths.all { it in selectedFolderPaths }
    val selectedFolders = remember(filteredFolders, selectedFolderPaths) {
        filteredFolders.filter { it.path in selectedFolderPaths }
    }
    val combinedRefreshing = isRefreshing || isUserRefreshingHidden

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.statusBarsPadding())
        if (selectionMode) {
            CollectionSelectionTopBar(
                selectedCount = selectedFolderPaths.size,
                allSelected = allVisibleFoldersSelected,
                onClose = { selectedFolderPaths = emptySet() },
                onToggleSelectAll = {
                    selectedFolderPaths = if (allVisibleFoldersSelected) {
                        selectedFolderPaths - visibleFolderPaths
                    } else {
                        selectedFolderPaths + visibleFolderPaths
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        } else {
            CollectionBrowserSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = if (showHiddenFoldersOnly) "Search hidden folders…" else "Search folders…",
                onBack = {
                    if (searchQuery.isNotEmpty()) {
                        searchQuery = ""
                    } else {
                        onBack()
                    }
                },
                onOpenViewOptions = onOpenViewOptions,
                focusRequester = searchFocusRequester,
                optionsIcon = Icons.Outlined.MoreVert,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("device_folder_catalogue_search_bar")
            )
        }
        val pullRefreshState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = combinedRefreshing,
            onRefresh = {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                onRefresh?.invoke()
                if (showHiddenFoldersOnly && allFilesGranted) {
                    triggerHiddenFolderScan(userInitiated = true)
                }
            },
            modifier = Modifier.fillMaxSize().weight(1f),
            state = pullRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullRefreshState,
                    isRefreshing = combinedRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            val contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp)
            if (filteredFolders.isEmpty()) {
                LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 24.dp,
                        end = 24.dp,
                        top = contentPadding.calculateTopPadding() + 24.dp,
                        bottom = contentPadding.calculateBottomPadding() + 24.dp
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    item(contentType = "empty") {
                        Icon(
                            Icons.Default.FolderOff,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            when {
                                showHiddenFoldersOnly && pageFolders.isEmpty() -> "No hidden folders found"
                                pageFolders.isEmpty() -> "No device folders found"
                                else -> "No matching folders"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                showHiddenFoldersOnly && pageFolders.isEmpty() -> "Hidden folders discovered on your device appear here."
                                pageFolders.isEmpty() -> "Folders appear here when accessible photos or videos are found on your device."
                                else -> "Try another folder name or path."
                            },
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = catalogueListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("device_folder_catalogue_list"),
                        contentPadding = contentPadding,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        sections.forEachIndexed { sectionIndex, section ->
                            if (section.title != null) {
                                item(
                                    key = "folder_section_${sectionIndex}_${section.key}",
                                    contentType = "section_header"
                                ) {
                                    Text(
                                        section.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 12.dp, bottom = 4.dp).basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                            if (listViewSelected) {
                                items(
                                    items = section.folders,
                                    key = { folder -> "folder_${folder.path}" },
                                    contentType = { "folder_list_row" }
                                ) { folder ->
                                    val visible = isFolderVisible(folder.path)
                                    val isSelected = folder.path in selectedFolderPaths
                                    val isPinned = normalizeDeviceFolderPath(folder.path) in pinnedFolders || folder.path in pinnedFolders
                                    DeviceFolderListCard(
                                        folder = folder,
                                        isVisible = visible,
                                        isPinned = isPinned,
                                        selected = isSelected,
                                        selectionMode = selectionMode,
                                        onClick = {
                                            if (selectionMode) {
                                                selectedFolderPaths = if (isSelected) selectedFolderPaths - folder.path else selectedFolderPaths + folder.path
                                            } else {
                                                onOpenFolder(folder.path)
                                            }
                                        },
                                        onLongClick = {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                            selectedFolderPaths = if (isSelected) selectedFolderPaths - folder.path else selectedFolderPaths + folder.path
                                        },
                                        onToggle = { next -> onToggleFolderVisibility(folder.path, next) }
                                    )
                                }
                            } else {
                                items(
                                    items = section.folders.chunked(columns),
                                    key = { row -> "folder_grid_${row.firstOrNull()?.path.orEmpty()}" },
                                    contentType = { "folder_grid_row" }
                                ) { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        row.forEach { folder ->
                                            Box(Modifier.weight(1f)) {
                                                val visible = isFolderVisible(folder.path)
                                                val isSelected = folder.path in selectedFolderPaths
                                                val isPinned = normalizeDeviceFolderPath(folder.path) in pinnedFolders || folder.path in pinnedFolders
                                                DeviceFolderGridCard(
                                                    folder = folder,
                                                    isVisible = visible,
                                                    masonry = gridStyle == "masonry",
                                                    isPinned = isPinned,
                                                    selected = isSelected,
                                                    selectionMode = selectionMode,
                                                    onClick = {
                                                        if (selectionMode) {
                                                            selectedFolderPaths = if (isSelected) selectedFolderPaths - folder.path else selectedFolderPaths + folder.path
                                                        } else {
                                                            onOpenFolder(folder.path)
                                                        }
                                                    },
                                                    onLongClick = {
                                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        selectedFolderPaths = if (isSelected) selectedFolderPaths - folder.path else selectedFolderPaths + folder.path
                                                    },
                                                    onToggle = { onToggleFolderVisibility(folder.path, !visible) }
                                                )
                                            }
                                        }
                                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                    HomeFastScrollbar(
                        listState = catalogueListState,
                        topContentPadding = 0.dp,
                        bottomContentPadding = 0.dp,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = scrollbarSections,
                        previewSections = scrollbarPreviewSections
                    )
                    CollectionBackToTopButton(
                        visible = showBackToTop,
                        onClick = { scope.launch { catalogueListState.scrollToItem(0) } },
                        bottomPadding = 16.dp
                    )
                }
            }
        }
        }
        if (selectionMode && selectedFolders.isNotEmpty()) {
            val singleFolder = selectedFolders.singleOrNull()
            val anyVisible = selectedFolders.any { isFolderVisible(it.path) }
            val allPinned = selectedFolders.all {
                normalizeDeviceFolderPath(it.path) in pinnedFolders || it.path in pinnedFolders
            }
            val folderSelectionActions = buildList {
                if (singleFolder != null) {
                    add(
                        CatalogueSelectionAction(
                            label = "Open",
                            icon = Icons.Outlined.FolderOpen,
                            testTag = "folder_selection_open",
                            onClick = {
                                selectedFolderPaths = emptySet()
                                onOpenFolder(singleFolder.path)
                            }
                        )
                    )
                }
                if (!showHiddenFoldersOnly) {
                    add(
                        CatalogueSelectionAction(
                            label = if (allPinned) "Unpin" else "Pin",
                            icon = Icons.Default.PushPin,
                            testTag = "folder_selection_pin",
                            onClick = {
                                val targets = selectedFolders.map { normalizeDeviceFolderPath(it.path) }
                                val shouldPin = !allPinned
                                scope.launch {
                                    targets.forEach { normalizedPath ->
                                        val currentlyPinned = normalizedPath in pinnedFolders
                                        if (currentlyPinned != shouldPin) {
                                            prefsRepo.togglePinnedFolder(normalizedPath)
                                        }
                                    }
                                }
                                selectedFolderPaths = emptySet()
                            }
                        )
                    )
                }
                add(
                    CatalogueSelectionAction(
                        label = if (anyVisible) "Hide" else "Show",
                        icon = if (anyVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        testTag = "folder_selection_visibility",
                        onClick = {
                            val nextVisible = !anyVisible
                            selectedFolders.forEach { folder ->
                                onToggleFolderVisibility(folder.path, nextVisible)
                            }
                            selectedFolderPaths = emptySet()
                        }
                    )
                )
                if (singleFolder != null) {
                    add(
                        CatalogueSelectionAction(
                            label = "Copy path",
                            icon = Icons.Outlined.ContentCopy,
                            testTag = "folder_selection_copy_path",
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Folder path", singleFolder.path))
                                Toast.makeText(context, "Copied folder path", Toast.LENGTH_SHORT).show()
                                selectedFolderPaths = emptySet()
                            }
                        )
                    )
                }
            }
            CollectionSelectionActionBar(
                actions = folderSelectionActions,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        } else {
            DeviceFoldersFloatingNavigationBar(
                hiddenSelected = showHiddenFoldersOnly,
                onSelect = onSelectFolderDestination,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }
}

@Composable
private fun DeviceFoldersFloatingNavigationBar(
    hiddenSelected: Boolean,
    onSelect: (Destination) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("device_folders_floating_navigation")
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DeviceFoldersNavigationItem(
                label = "Folders",
                icon = Icons.Outlined.Folder,
                selected = !hiddenSelected,
                testTag = "device_folders_nav_folders",
                modifier = Modifier.weight(1f),
                onClick = { onSelect(Destination.DEVICE_FOLDERS) }
            )
            DeviceFoldersNavigationItem(
                label = "Hidden",
                icon = Icons.Default.FolderOff,
                selected = hiddenSelected,
                testTag = "device_folders_nav_hidden",
                modifier = Modifier.weight(1f),
                onClick = { onSelect(Destination.HIDDEN_FOLDERS) }
            )
        }
    }
}

@Composable
private fun DeviceFoldersNavigationItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 4.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceFolderListCard(
    folder: DeviceFolderEntry,
    isVisible: Boolean,
    isPinned: Boolean = false,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onToggle: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("device_folder_row_${folder.path.hashCode()}"),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DeviceFolderCover(
                folder = folder,
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .alpha(if (isVisible) 1f else 0.45f)
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = "Pinned",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                Text(
                    if (folder.path.contains('/')) folder.path else "In ${folder.parentName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (folder.items.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${folder.items.size} ${if (folder.items.size == 1) "item" else "items"} · ${folder.items.count { it.isVideo }} videos",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (selectionMode) {
                CatalogueSelectionBadge(selected = selected)
            } else {
                Switch(
                    checked = isVisible,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("folder_visibility_switch_${folder.path.hashCode()}")
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceFolderGridCard(
    folder: DeviceFolderEntry,
    isVisible: Boolean,
    masonry: Boolean,
    isPinned: Boolean = false,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onToggle: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("device_folder_grid_${folder.path.hashCode()}"),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (masonry) 0.88f else 1f)
                    .clip(RoundedCornerShape(10.dp))
            ) {
                DeviceFolderCover(
                    folder = folder,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(if (isVisible) 1f else 0.45f)
                )
                if (selectionMode) {
                    CatalogueSelectionBadge(
                        selected = selected,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    )
                } else {
                    Surface(
                        shape = CircleShape,
                        color = if (isVisible) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onToggle)
                            .testTag("folder_visibility_switch_${folder.path.hashCode()}")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isVisible) Icons.Outlined.Visibility else Icons.Default.VisibilityOff,
                                contentDescription = if (isVisible) "Folder visible" else "Folder hidden",
                                tint = if (isVisible) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (isPinned) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = "Pinned",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                }
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .weight(1f)
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            Text(
                if (folder.items.isNotEmpty()) "${folder.items.size} items" else folder.path,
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
private fun DeviceFolderCover(
    folder: DeviceFolderEntry,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cover = remember(folder.items) { folder.items.firstOrNull() }
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (cover != null) {
            AsyncImage(
                model = remember(cover.uri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, cover.uri, 240, 240)
                },
                contentDescription = "Folder preview",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(28.dp))
        }
    }
}

private fun resolveDeviceFolderCreationTimestamp(
    context: Context,
    items: List<MediaItem>
): Long {
    val firstItem = items.firstOrNull() ?: return 0L
    val volumeName = Uri.parse(firstItem.uri).pathSegments.firstOrNull()
    val storageRoot = resolveDeviceStorageRoot(context, volumeName)
    val relativePath = firstItem.relativePath.trim().trim('/')
    val directory = if (relativePath.isBlank()) storageRoot else File(storageRoot, relativePath)

    val filesystemCreationTime = runCatching {
        if (!directory.isDirectory) return@runCatching 0L
        Files.readAttributes(directory.toPath(), BasicFileAttributes::class.java)
            .creationTime()
            .toMillis()
    }.getOrDefault(0L)

    if (filesystemCreationTime > 0L) return filesystemCreationTime

    // MediaStore does not expose a directory DATE_ADDED value. Use the earliest
    // contained media DATE_ADDED value when filesystem creation metadata is unavailable.
    return items.asSequence()
        .map { it.dateAddedSeconds }
        .filter { it > 0L }
        .minOrNull()
        ?.times(1_000L)
        ?: 0L
}

private fun resolveDeviceStorageRoot(context: Context, volumeName: String?): File {
    if (volumeName.isNullOrBlank() ||
        volumeName == "external" ||
        volumeName == "external_primary"
    ) {
        return Environment.getExternalStorageDirectory()
    }

    val volumeFilesDirectory = context.getExternalFilesDirs(null)
        .filterNotNull()
        .firstOrNull { directory ->
            directory.absolutePath.split(File.separator)
                .any { segment -> segment.equals(volumeName, ignoreCase = true) }
        }

    if (volumeFilesDirectory != null) {
        val marker = "${File.separator}Android${File.separator}data${File.separator}"
        val markerIndex = volumeFilesDirectory.absolutePath.indexOf(marker)
        if (markerIndex > 0) {
            return File(volumeFilesDirectory.absolutePath.substring(0, markerIndex))
        }
    }

    return File("/storage", volumeName)
}

private fun formatDeviceFolderDate(timestampMillis: Long, pattern: String): String {
    if (timestampMillis <= 0L) return "Unknown date"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
}

private object DeviceFolderTimestampCache {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun contains(folderPath: String): Boolean = cache.containsKey(folderPath)

    fun putAll(entries: Map<String, Long>) {
        cache.putAll(entries)
    }

    fun snapshot(): Map<String, Long> = HashMap(cache)
}
