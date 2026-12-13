package com.amresalehin.emregallery.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.amresalehin.emregallery.data.HiddenMediaScanner
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private object ViewOptionsHiddenFolderCache {
    private const val PREFS_NAME = "view_options_hidden_folder_cache"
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

@Composable
fun ViewOptionsScreen(
    folderPaths: List<String>,
    hiddenFolders: Set<String>,
    visibleHiddenFolders: Set<String>,
    onFolderVisibilityChange: (String, Boolean) -> Unit,
    onHiddenFolderVisibilityChange: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    media: List<MediaItem> = emptyList(),
    folderSortOrder: String = "name_asc",
    groupBy: String = "none",
    gridColumns: Int = 2,
    gridStyle: String = "square",
    listViewSelected: Boolean = true,
    onOpenViewOptions: () -> Unit = {},
    onOpenFolder: (String) -> Unit = {},
    scanHiddenFoldersNonce: Int = 0
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var allFilesGranted by remember { mutableStateOf(hasAllFilesAccess()) }
    var isScanningHiddenFolders by remember { mutableStateOf(false) }
    var isUserRefreshing by remember { mutableStateOf(false) }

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
            if (allFilesGranted) ViewOptionsHiddenFolderCache.getCached(context) else emptyList()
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
                isUserRefreshing = true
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
                ViewOptionsHiddenFolderCache.hasScannedThisSession = true
                val changed = !ViewOptionsHiddenFolderCache.isSameFolderSet(discoveredHiddenMedia, scanned)
                ViewOptionsHiddenFolderCache.update(appCtx, scanned, persist = true)
                if (changed) {
                    discoveredHiddenMedia = scanned
                }
            } finally {
                isScanningHiddenFolders = false
                isUserRefreshing = false
            }
        }
    }

    LaunchedEffect(scanHiddenFoldersNonce) {
        if (scanHiddenFoldersNonce > 0) {
            triggerHiddenFolderScan(userInitiated = true)
        }
    }

    LaunchedEffect(allFilesGranted) {
        if (allFilesGranted) {
            val cached = ViewOptionsHiddenFolderCache.getCached(context)
            if (discoveredHiddenMedia.isEmpty() && cached.isNotEmpty()) {
                discoveredHiddenMedia = cached
            }
            // Do not automatically trigger a pull-to-refresh scan every time View Options is opened.
            // Only populate silently once when no cached hidden folders exist yet in this session;
            // explicit refreshes happen via pull-to-refresh or "List Hidden Folders".
            if (cached.isEmpty() && !ViewOptionsHiddenFolderCache.hasScannedThisSession) {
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

    DeviceFoldersScreen(
        media = combinedMedia,
        isRefreshing = isUserRefreshing,
        onRefresh = { triggerHiddenFolderScan(userInitiated = true) },
        onBack = onBack,
        onOpenFolder = onOpenFolder,
        folderSortOrder = folderSortOrder,
        groupBy = groupBy,
        gridColumns = gridColumns,
        gridStyle = gridStyle,
        listViewSelected = listViewSelected,
        onOpenViewOptions = onOpenViewOptions,
        extraFolderPaths = extraFolderPaths,
        visibilityMode = true,
        hiddenSectionFolderKeys = hiddenOnlyFolderKeys,
        isFolderVisible = { path ->
            val normalized = normalizeDeviceFolderPath(path)
            val key = normalized.lowercase(Locale.ROOT)
            if (key in hiddenOnlyFolderKeys) {
                key in visibleHiddenKeys
            } else {
                !isGalleryFolderHidden(normalized, hiddenFolders)
            }
        },
        onToggleFolderVisibility = { path, visible ->
            val normalized = normalizeDeviceFolderPath(path)
            val key = normalized.lowercase(Locale.ROOT)
            if (key in hiddenOnlyFolderKeys) {
                onHiddenFolderVisibilityChange(normalized, visible)
            } else {
                onFolderVisibilityChange(normalized, visible)
            }
        }
    )
}
