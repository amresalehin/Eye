package com.amresalehin.emregallery.capcraft

import android.net.Uri
import androidx.compose.runtime.Composable
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ui.NativeVideoEditorScreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared helpers for Emre Gallery's native Video Editor destination.
 */
object CapCraftLauncher {
    val isBundled: Boolean
        get() = CapCraftPlatformBridge.isBundled

    fun extractUris(items: List<MediaItem>): List<Uri> =
        items
            .filter { item ->
                val mime = item.mimeType?.lowercase().orEmpty()
                item.isVideo || mime.startsWith("video/") || mime.startsWith("image/")
            }
            .map { Uri.parse(it.uri) }

    fun nextProjectName(existingNames: Collection<String>, nowMillis: Long = System.currentTimeMillis()): String {
        val day = SimpleDateFormat("MMdd", Locale.US).format(Date(nowMillis))
        val pattern = Regex("^$day-(\\d+)$")
        val maxIndex = existingNames.mapNotNull { pattern.find(it)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return "%s-%02d".format(Locale.US, day, maxIndex + 1)
    }

    fun formatDuration(durationUs: Long): String {
        if (durationUs <= 0L) return "0:00"
        val totalSeconds = (durationUs / 1_000_000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
        } else {
            "%d:%02d".format(Locale.US, minutes, seconds)
        }
    }

    fun formatSize(sizeBytes: Long): String {
        if (sizeBytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            sizeBytes >= gb -> "%.1f GB".format(Locale.US, sizeBytes / gb)
            sizeBytes >= mb -> "%.1f MB".format(Locale.US, sizeBytes / mb)
            sizeBytes >= kb -> "%.0f KB".format(Locale.US, sizeBytes / kb)
            else -> "$sizeBytes B"
        }
    }
}

/**
 * Entry composable wired into GalleryDestinationHost for Destination.VIDEO_EDITOR.
 */
@Composable
fun VideoEditorScreen(
    request: VideoEditorRequest?,
    onBack: () -> Unit,
) {
    NativeVideoEditorScreen(
        request = request,
        onBack = onBack,
    )
}
