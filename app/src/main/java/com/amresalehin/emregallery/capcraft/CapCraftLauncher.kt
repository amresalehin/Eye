package com.amresalehin.emregallery.capcraft

import android.net.Uri
import androidx.compose.runtime.Composable
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ui.NativeVideoEditorScreen

/**
 * Compatibility facade for Emre Gallery's pure-Kotlin Media3 Video Editor.
 */
object CapCraftLauncher {
    val isBundled: Boolean = true

    fun extractVideoItems(items: List<MediaItem>): List<MediaItem> =
        items.filter { item ->
            val mime = item.mimeType?.lowercase().orEmpty()
            item.isVideo || mime.startsWith("video/")
        }

    fun extractUris(items: List<MediaItem>): List<Uri> =
        extractVideoItems(items).mapNotNull { item ->
            if (item.uri.isBlank()) null else runCatching { Uri.parse(item.uri) }.getOrNull()
        }
}

/**
 * Entry composable wired into GalleryDestinationHost for Destination.VIDEO_EDITOR.
 */
@Composable
fun VideoEditorScreen(
    request: VideoEditorRequest?,
    allGalleryMedia: List<MediaItem> = emptyList(),
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit = {},
    onSaved: (VideoSaveResult, Boolean) -> Unit = { _, _ -> },
) {
    NativeVideoEditorScreen(
        request = request,
        allGalleryMedia = allGalleryMedia,
        onBack = onBack,
        onShowMessage = onShowMessage,
        onSaved = onSaved,
    )
}
