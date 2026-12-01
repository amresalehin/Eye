package com.amresalehin.emregallery.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.graphics.Bitmap
import java.io.File

data class ExtractedVideoPreview(
    val thumbnailPath: String?,
    val durationMillis: Long?
)

/**
 * Generates a small local JPEG preview and reads duration from the completed output file.
 * This is intentionally performed by the background download worker, never during scrolling.
 */
object VideoPreviewExtractor {
    fun extract(
        context: Context,
        videoFile: File,
        itemId: String,
        fallbackDurationMillis: Long? = null
    ): ExtractedVideoPreview {
        if (!videoFile.exists() || !videoFile.isFile || videoFile.length() <= 0L) {
            return ExtractedVideoPreview(null, fallbackDurationMillis)
        }

        var retriever: MediaMetadataRetriever? = null
        var frame: Bitmap? = null
        var duration: Long? = null
        var thumbnailPath: String? = null
        try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(videoFile.absolutePath)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: fallbackDurationMillis?.takeIf { it > 0L }

            frame = runCatching {
                retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull() ?: runCatching {
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull()

            if (frame != null) {
                val directory = File(context.filesDir, "media_thumbnails")
                if (directory.exists() || directory.mkdirs()) {
                    val safeId = itemId.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(100)
                    val target = File(directory, "$safeId.jpg")
                    val temporary = File(directory, "$safeId.jpg.tmp")
                    val written = runCatching {
                        temporary.outputStream().buffered().use { output ->
                            if (!frame!!.compress(Bitmap.CompressFormat.JPEG, 84, output)) {
                                throw IllegalStateException("JPEG thumbnail compression failed")
                            }
                            output.flush()
                        }
                        if (target.exists()) target.delete()
                        if (!temporary.renameTo(target)) {
                            temporary.copyTo(target, overwrite = true)
                            temporary.delete()
                        }
                        target.exists() && target.length() > 0L
                    }.getOrDefault(false)
                    if (written) thumbnailPath = target.absolutePath
                    else runCatching { temporary.delete() }
                }
            }
        } catch (_: Exception) {
            // The download remains valid even when the device codec cannot decode a preview.
        } finally {
            runCatching { retriever?.release() }
            runCatching { frame?.recycle() }
        }

        return ExtractedVideoPreview(
            thumbnailPath = thumbnailPath,
            durationMillis = duration ?: fallbackDurationMillis?.takeIf { it > 0L }
        )
    }
}
