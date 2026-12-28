package com.amresalehin.emregallery.gallery.home

import android.content.Context
import com.amresalehin.emregallery.core.catalog.HiddenMediaScanner
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.albums.normalizeDeviceFolderPath
import com.amresalehin.emregallery.navigation.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * On-demand scanner and scoped cache for hidden-folder media.
 * Contents stay scoped to folder collections and never enter the Home media catalogue.
 */
internal class EmreHiddenFolderStore(
    private val appContext: Context,
    private val scope: CoroutineScope
) {
    private val _hiddenFolderMediaByPath = MutableStateFlow<Map<String, List<MediaItem>>>(emptyMap())
    val mediaByPath: StateFlow<Map<String, List<MediaItem>>> = _hiddenFolderMediaByPath.asStateFlow()

    private val hiddenFolderScanJobs = mutableMapOf<String, Job>()

    fun cacheKey(folderPath: String): String =
        normalizeDeviceFolderPath(folderPath).lowercase(java.util.Locale.ROOT)

    fun ensureLoaded(folderPath: String) {
        val key = cacheKey(folderPath)
        if (key.isBlank() ||
            _hiddenFolderMediaByPath.value.containsKey(key) ||
            hiddenFolderScanJobs[key]?.isActive == true
        ) {
            return
        }
        hiddenFolderScanJobs[key] = scope.launch {
            try {
                val scanned = HiddenMediaScanner.scanHiddenMediaInFolder(
                    context = appContext,
                    folderRelativePath = folderPath,
                    // Keep a folder-specific copy even when this folder is currently enabled in
                    // Home; its Home visibility may be turned off again after this scan.
                    existingMedia = emptyList()
                )
                _hiddenFolderMediaByPath.update { cached ->
                    if (cached.containsKey(key)) cached
                    else cached + (key to scanned)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w(
                    "EmreViewModel",
                    "Could not load hidden folder contents for $folderPath",
                    error
                )
                // Finish the loading state even when storage traversal fails; regular MediaStore
                // entries in the selected folder can still be displayed.
                _hiddenFolderMediaByPath.update { cached ->
                    if (cached.containsKey(key)) cached else cached + (key to emptyList())
                }
            } finally {
                hiddenFolderScanJobs.remove(key)
            }
        }
    }

    fun attachHiddenFolderMedia(
        inputs: VisibleFilterInputs,
        cachedHiddenMedia: Map<String, List<MediaItem>>
    ): VisibleFilterInputs {
        val folderPath = inputs.albumFilter
        if (!inputs.isDeviceFolderCollection ||
            inputs.albumFilterReturnDestination != Destination.HIDDEN_FOLDERS ||
            folderPath == null
        ) {
            return inputs.copy(hiddenFolderMediaReady = true)
        }

        val key = cacheKey(folderPath)
        val folderMedia = cachedHiddenMedia[key] ?: return inputs.copy(hiddenFolderMediaReady = false)
        if (folderMedia.isEmpty()) return inputs.copy(hiddenFolderMediaReady = true)

        val seenUris = HashSet<String>(inputs.media.size + folderMedia.size)
        val merged = ArrayList<MediaItem>(inputs.media.size + folderMedia.size)
        inputs.media.forEach { item ->
            if (seenUris.add(item.uri)) merged += item
        }
        folderMedia.forEach { item ->
            if (seenUris.add(item.uri)) merged += item
        }
        return inputs.copy(media = merged, hiddenFolderMediaReady = true)
    }
}
