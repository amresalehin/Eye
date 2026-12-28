package com.amresalehin.emregallery.core.preferences

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.ai.ocr.MlKitLanguage
import com.amresalehin.emregallery.ai.ocr.PpOcrV5ScriptPack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import com.amresalehin.emregallery.navigation.Destination
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first

/**
 * Handles presentation option updates and OCR language toggles against [PreferencesRepository].
 */
class EmrePreferencesCoordinator(
    private val prefs: PreferencesRepository,
    private val scope: CoroutineScope,
    private val onSetAlbumCatalogListView: (Boolean) -> Unit
) {
    fun toggleOcrLanguage(current: Set<String>, code: String) {
        val updated = current.toMutableSet()
        if (code in updated) {
            if (updated.size > 1) updated.remove(code)
        } else {
            updated.add(code)
        }
        scope.launch { prefs.setOcrLanguages(updated) }
    }

    fun toggleMlKitLanguage(current: Set<String>, code: String) {
        val updated = current.toMutableSet()
        when (code) {
            "all" -> updated.addAll(MlKitLanguage.ALL_CODES)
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
    }

    fun togglePpOcrScriptPack(current: Set<String>, code: String) {
        val updated = current.toMutableSet()
        when (code) {
            "all" -> updated.addAll(PpOcrV5ScriptPack.ALL_CODES)
            "latin_only", "english_only" -> {
                updated.clear()
                updated.addAll(PpOcrV5ScriptPack.DEFAULT_SELECTION)
            }
            else -> {
                if (code in updated) {
                    if (updated.size > 1) updated.remove(code)
                } else {
                    updated.add(code)
                }
            }
        }
        scope.launch { prefs.setPpOcrScriptPacks(updated) }
    }

    fun setCollectionListView(collectionMediaType: String?, enabled: Boolean) {
        scope.launch {
            when (collectionMediaType) {
                "album", "tag" -> prefs.setAlbumContentListView(enabled)
                "folder" -> prefs.setFolderContentListView(enabled)
            }
        }
    }

    fun setCollectionSortOrder(collectionMediaType: String?, value: String) {
        scope.launch {
            when (collectionMediaType) {
                "album", "tag" -> prefs.setAlbumContentSortOrder(value)
                "folder" -> prefs.setFolderContentSortOrder(value)
            }
        }
    }

    fun setCollectionGroupBy(collectionMediaType: String?, value: String) {
        scope.launch {
            when (collectionMediaType) {
                "album", "tag" -> prefs.setAlbumContentGroupBy(value)
                "folder" -> prefs.setFolderContentGroupBy(value)
            }
        }
    }

    fun setCollectionGridColumns(collectionMediaType: String?, value: Int) {
        scope.launch {
            when (collectionMediaType) {
                "album", "tag" -> prefs.setAlbumContentGridColumns(value)
                "folder" -> prefs.setFolderContentGridColumns(value)
            }
        }
    }

    fun setCollectionGridStyle(collectionMediaType: String?, value: String) {
        scope.launch {
            when (collectionMediaType) {
                "album", "tag" -> prefs.setAlbumContentGridStyle(value)
                "folder" -> prefs.setFolderContentGridStyle(value)
            }
        }
    }

    fun updateViewOptionsSortOrder(dest: Destination, value: String) {
        scope.launch {
            when (dest) {
                Destination.BIN -> prefs.setBinSortOrder(value)
                Destination.FAVOURITES -> prefs.setFavouritesSortOrder(value)
                Destination.LOCKED_FOLDER -> prefs.setLockedFolderSortOrder(value)
                Destination.ARCHIVE -> prefs.setArchiveSortOrder(value)
                else -> prefs.setSortOrder(value)
            }
        }
    }

    fun updateViewOptionsGroupBy(dest: Destination, value: String) {
        scope.launch {
            when (dest) {
                Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS -> prefs.setDeviceFoldersCatalogueGroupBy(value)
                Destination.ALBUM_CATALOG -> prefs.setAlbumCatalogueGroupBy(value)
                Destination.TAG_TREE -> prefs.setTagTreeGroupBy(value)
                Destination.BIN -> prefs.setBinGroupBy(value)
                Destination.FAVOURITES -> prefs.setFavouritesGroupBy(value)
                Destination.LOCKED_FOLDER -> prefs.setLockedFolderGroupBy(value)
                Destination.ARCHIVE -> prefs.setArchiveGroupBy(value)
                else -> prefs.setGroupBy(value)
            }
        }
    }

    fun updateViewOptionsFolderSortOrder(dest: Destination, value: String) {
        scope.launch {
            when (dest) {
                Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS -> prefs.setDeviceFoldersCatalogueSortOrder(value)
                Destination.ALBUM_CATALOG -> prefs.setAlbumCatalogueSortOrder(value)
                Destination.TAG_TREE -> prefs.setTagTreeSortOrder(value)
                else -> prefs.setFolderSortOrder(value)
            }
        }
    }

    fun updateViewOptionsGridColumns(dest: Destination, value: Int) {
        scope.launch {
            when (dest) {
                Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS -> prefs.setDeviceFoldersCatalogueGridColumns(value)
                Destination.ALBUM_CATALOG -> prefs.setAlbumCatalogueGridColumns(value)
                Destination.TAG_TREE -> prefs.setTagTreeGridColumns(value)
                Destination.BIN -> prefs.setBinGridColumns(value)
                Destination.FAVOURITES -> prefs.setFavouritesGridColumns(value)
                Destination.LOCKED_FOLDER -> prefs.setLockedFolderGridColumns(value)
                Destination.ARCHIVE -> prefs.setArchiveGridColumns(value)
                else -> prefs.setGridColumns(value)
            }
        }
    }

    fun updateViewOptionsGridStyle(dest: Destination, value: String) {
        scope.launch {
            when (dest) {
                Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS -> prefs.setDeviceFoldersCatalogueGridStyle(value)
                Destination.ALBUM_CATALOG -> prefs.setAlbumCatalogueGridStyle(value)
                Destination.TAG_TREE -> prefs.setTagTreeGridStyle(value)
                Destination.BIN -> prefs.setBinGridStyle(value)
                Destination.FAVOURITES -> prefs.setFavouritesGridStyle(value)
                Destination.LOCKED_FOLDER -> prefs.setLockedFolderGridStyle(value)
                Destination.ARCHIVE -> prefs.setArchiveGridStyle(value)
                else -> prefs.setGridStyle(value)
            }
        }
    }

    fun updateViewOptionsListView(dest: Destination, value: Boolean) {
        when (dest) {
            Destination.DEVICE_FOLDERS, Destination.HIDDEN_FOLDERS -> scope.launch { prefs.setDeviceFoldersCatalogueListView(value) }
            Destination.ALBUM_CATALOG -> {
                onSetAlbumCatalogListView(value)
                scope.launch { prefs.setAlbumCatalogueListView(value) }
            }
            Destination.TAG_TREE -> scope.launch { prefs.setTagTreeListView(value) }
            Destination.BIN -> scope.launch { prefs.setBinListView(value) }
            Destination.FAVOURITES -> scope.launch { prefs.setFavouritesListView(value) }
            Destination.LOCKED_FOLDER -> scope.launch { prefs.setLockedFolderListView(value) }
            Destination.ARCHIVE -> scope.launch { prefs.setArchiveListView(value) }
            else -> Unit
        }
    }
}

fun resolveInboxMediaItem(uri: String, existingMedia: List<MediaItem>): MediaItem {
    val trimmed = uri.trim()
    val isRemote = trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    val isContent = trimmed.startsWith("content://", ignoreCase = true)
    val localPath = when {
        trimmed.startsWith("file://", ignoreCase = true) -> Uri.parse(trimmed).path ?: trimmed.removePrefix("file://")
        !isRemote && !isContent -> trimmed
        else -> null
    }
    val file = localPath?.let { File(it) }
    val normalizedUri = when {
        file != null && !trimmed.startsWith("file://", ignoreCase = true) -> Uri.fromFile(file).toString()
        else -> trimmed
    }
    val fallbackName = when {
        file != null && file.exists() -> file.name
        else -> trimmed.substringBefore('?').substringBefore('#').substringAfterLast('/').ifBlank { "media_item" }
    }
    val classified = MediaClassifier.resolveLocalMediaMimeType(fallbackName.ifBlank { normalizedUri })
    val isBookmarkCacheAsset = localPath?.contains("/clips/assets/") == true ||
        localPath?.contains("/clips/thumbs/") == true ||
        fallbackName.startsWith("thumb_screenshot_")
    val match = existingMedia.firstOrNull { candidate ->
        candidate.uri == normalizedUri ||
            candidate.uri == trimmed ||
            (!isBookmarkCacheAsset &&
                !isRemote &&
                candidate.name.isNotBlank() &&
                candidate.name.equals(fallbackName, ignoreCase = true) &&
                file != null &&
                file.exists() &&
                (candidate.sizeBytes <= 0L || candidate.sizeBytes == file.length()))
    }
    return if (match != null) {
        if (classified.isAudio && (match.mimeType.isNullOrBlank() || match.mimeType.startsWith("image/"))) {
            match.copy(mimeType = classified.mimeType)
        } else {
            match
        }
    } else {
        val modifiedMillis = file?.takeIf { it.exists() }?.lastModified()?.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        MediaItem(
            id = normalizedUri.hashCode().toLong(),
            uri = normalizedUri,
            name = fallbackName,
            mimeType = classified.mimeType,
            dateAddedSeconds = modifiedMillis / 1000L,
            dateTakenMillis = modifiedMillis,
            sizeBytes = if (file != null && file.exists()) file.length() else 0L,
            width = 0,
            height = 0,
            relativePath = "",
            isVideo = classified.isVideo
        )
    }
}

fun shareMultipleMediaItems(context: Context, items: List<MediaItem>) {
    if (items.isEmpty()) return
    runCatching {
        if (items.size == 1) {
            val item = items.first()
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = item.mimeType ?: MediaClassifier.resolveLocalMediaMimeType(item.name.ifBlank { item.uri }).mimeType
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
