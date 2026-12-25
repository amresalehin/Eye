package com.amresalehin.emregallery.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import okhttp3.Request
import java.io.File
import com.amresalehin.emregallery.core.storage.OkHttpDownloader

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
        fallbackDurationMillis: Long? = null,
        fallbackThumbnailUrl: String? = null,
        requestHeaders: Map<String, String> = emptyMap()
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
                val directory = File(context.cacheDir, "media_thumbnails")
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
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("VideoPreviewExtractor", "Suppressed exception: ${e.message}", e) }
            // The download remains valid even when the device codec cannot decode a preview.
        } finally {
            runCatching { retriever?.release() }
            runCatching { frame?.recycle() }
        }

        if (thumbnailPath == null && !fallbackThumbnailUrl.isNullOrBlank() &&
            !MediaClassifier.isStreamManifestUrl(fallbackThumbnailUrl)
        ) {
            thumbnailPath = persistRemotePoster(context, fallbackThumbnailUrl, itemId, requestHeaders)
        }

        return ExtractedVideoPreview(
            thumbnailPath = thumbnailPath,
            durationMillis = duration ?: fallbackDurationMillis?.takeIf { it > 0L }
        )
    }
    private fun persistRemotePoster(
        context: Context,
        posterUrl: String,
        itemId: String,
        requestHeaders: Map<String, String>
    ): String? {
        if (!posterUrl.startsWith("http://", true) && !posterUrl.startsWith("https://", true)) {
            return null
        }
        return runCatching {
            val builder = Request.Builder()
                .url(posterUrl)
                .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                .header(
                    "User-Agent",
                    requestHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                        ?: OkHttpDownloader.DEFAULT_USER_AGENT
                )
            requestHeaders.forEach { (name, value) ->
                if (value.isNotBlank() && value.length <= 2048 &&
                    name.lowercase() in setOf("referer", "origin", "cookie", "accept-language")
                ) {
                    builder.header(name, value)
                }
            }
            OkHttpDownloader.client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                if (body.contentLength() > 12L * 1024L * 1024L) return@use null
                val bitmap = body.byteStream().use { BitmapFactory.decodeStream(it) } ?: return@use null
                try {
                    val directory = File(context.cacheDir, "media_thumbnails")
                    if (!directory.exists() && !directory.mkdirs()) return@use null
                    val safeId = itemId.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(100)
                    val target = File(directory, "$safeId.jpg")
                    val temporary = File(directory, "$safeId.jpg.tmp")
                    temporary.outputStream().buffered().use { output ->
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)) {
                            throw IllegalStateException("Poster thumbnail compression failed")
                        }
                        output.flush()
                    }
                    if (target.exists()) target.delete()
                    if (!temporary.renameTo(target)) {
                        temporary.copyTo(target, overwrite = true)
                        temporary.delete()
                    }
                    target.takeIf { it.exists() && it.length() > 0L }?.absolutePath
                } finally {
                    bitmap.recycle()
                }
            }
        }.getOrNull()
    }

}
