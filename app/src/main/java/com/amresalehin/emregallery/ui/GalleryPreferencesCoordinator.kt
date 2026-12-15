package com.amresalehin.emregallery.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.ocr.MlKitLanguage
import com.amresalehin.emregallery.ocr.PpOcrV5ScriptPack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Handles presentation option updates and OCR language toggles against [PreferencesRepository].
 */
class GalleryPreferencesCoordinator(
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
                "album" -> prefs.setAlbumContentListView(enabled)
                "folder" -> prefs.setFolderContentListView(enabled)
            }
        }
    }

    fun setCollectionSortOrder(collectionMediaType: String?, value: String) {
        scope.launch {
            when (collectionMediaType) {
                "album" -> prefs.setAlbumContentSortOrder(value)
                "folder" -> prefs.setFolderContentSortOrder(value)
            }
        }
    }

    fun setCollectionGroupBy(collectionMediaType: String?, value: String) {
        scope.launch {
            when (collectionMediaType) {
                "album" -> prefs.setAlbumContentGroupBy(value)
                "folder" -> prefs.setFolderContentGroupBy(value)
            }
        }
    }

    fun setCollectionGridColumns(collectionMediaType: String?, value: Int) {
        scope.launch {
            when (collectionMediaType) {
                "album" -> prefs.setAlbumContentGridColumns(value)
                "folder" -> prefs.setFolderContentGridColumns(value)
            }
        }
    }

    fun setCollectionGridStyle(collectionMediaType: String?, value: String) {
        scope.launch {
            when (collectionMediaType) {
                "album" -> prefs.setAlbumContentGridStyle(value)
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
                Destination.DEVICE_FOLDERS -> prefs.setDeviceFoldersCatalogueGroupBy(value)
                Destination.VIEW_OPTIONS -> prefs.setViewOptionsGroupBy(value)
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
                Destination.DEVICE_FOLDERS -> prefs.setDeviceFoldersCatalogueSortOrder(value)
                Destination.VIEW_OPTIONS -> prefs.setViewOptionsSortOrder(value)
                Destination.ALBUM_CATALOG -> prefs.setAlbumCatalogueSortOrder(value)
                Destination.TAG_TREE -> prefs.setTagTreeSortOrder(value)
                else -> prefs.setFolderSortOrder(value)
            }
        }
    }

    fun updateViewOptionsGridColumns(dest: Destination, value: Int) {
        scope.launch {
            when (dest) {
                Destination.DEVICE_FOLDERS -> prefs.setDeviceFoldersCatalogueGridColumns(value)
                Destination.VIEW_OPTIONS -> prefs.setViewOptionsGridColumns(value)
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
                Destination.DEVICE_FOLDERS -> prefs.setDeviceFoldersCatalogueGridStyle(value)
                Destination.VIEW_OPTIONS -> prefs.setViewOptionsGridStyle(value)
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
            Destination.DEVICE_FOLDERS -> scope.launch { prefs.setDeviceFoldersCatalogueListView(value) }
            Destination.VIEW_OPTIONS -> scope.launch { prefs.setViewOptionsListView(value) }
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
    val file = File(uri.removePrefix("file://"))
    val fallbackName = if (file.exists()) file.name else uri.substringAfterLast('/').ifBlank { "media_item" }
    val classified = MediaClassifier.resolveLocalMediaMimeType(fallbackName.ifBlank { uri })
    val match = existingMedia.firstOrNull { it.uri == uri || (it.name.isNotBlank() && uri.contains(it.name)) }
    return if (match != null) {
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
