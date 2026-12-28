package com.amresalehin.emregallery.gallery.locked

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.Dimension
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okio.Buffer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import com.amresalehin.emregallery.core.media.VideoThumbnailExtractor
import com.amresalehin.emregallery.core.storage.*

/**
 * Coil fetcher for encrypted Locked Vault media files.
 * Prefers compact encrypted thumbnails generated at lock time for grid previews and video
 * thumbnails, falling back to bounded in-memory decryption for full-resolution images.
 */
class VaultMediaFetcher(
    private val context: Context,
    private val file: File,
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    companion object {
        private const val TAG = "VaultMediaFetcher"
        private const val THUMB_MAX_BYTES = 2 * 1024 * 1024
        private const val THUMB_REQUEST_LIMIT_PX = 512

        @OptIn(ExperimentalCoroutinesApi::class)
        private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    }

    private fun decodeEncryptedThumb(thumbFile: File): SourceResult? {
        if (!thumbFile.isFile || thumbFile.length() <= 0L) return null
        return try {
            val bytes = VaultCrypto.readDecryptedBytesBounded(thumbFile, THUMB_MAX_BYTES) ?: return null
            val buffer = Buffer().apply { write(bytes) }
            SourceResult(
                source = ImageSource(buffer, context),
                mimeType = "image/jpeg",
                dataSource = DataSource.DISK
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode encrypted vault thumbnail ${thumbFile.name}", e)
            null
        }
    }

    override suspend fun fetch(): FetchResult? {
        if (!file.isFile) return null
        val existingThumb = LockedVaultManager.findThumbnailFileFor(file)
        val reqWidth = (options.size.width as? Dimension.Pixels)?.px
        val reqHeight = (options.size.height as? Dimension.Pixels)?.px
        val isThumbnailRequest =
            (reqWidth != null && reqWidth <= THUMB_REQUEST_LIMIT_PX) ||
                (reqHeight != null && reqHeight <= THUMB_REQUEST_LIMIT_PX)

        val isVideo = LockedVaultManager.isVideoThumbFile(existingThumb) ||
            VideoThumbnailExtractor.looksLikeVideoUri(uri) ||
            LockedVaultManager(context).isVaultFileVideo(file, uri)
        if (isVideo) {
            // Fast path: use the compact encrypted thumbnail generated at lock time without decrypting the video.
            existingThumb?.let { decodeEncryptedThumb(it) }?.let { return it }

            // Legacy fallback: extract once from a temporary decrypted copy, then cache the encrypted thumbnail.
            val widthPx = reqWidth?.coerceIn(96, 512) ?: 360
            val heightPx = reqHeight?.coerceIn(96, 512) ?: 360
            val ext = file.extension.takeIf { it.isNotBlank() && !it.equals("enc", ignoreCase = true) } ?: "mp4"
            val tempFile = VaultCrypto.decryptToTempFile(context, file, ".$ext")
            return try {
                val bitmap = VideoThumbnailExtractor.extract(
                    context = context,
                    uri = Uri.fromFile(tempFile),
                    widthPx = widthPx,
                    heightPx = heightPx
                ) ?: return null
                // Lazily persist encrypted thumbnail off the critical decode path.
                val targetThumb = LockedVaultManager.thumbnailFileFor(file, isVideo = true)
                val snapshot = runCatching { bitmap.copy(Bitmap.Config.RGB_565, false) }.getOrNull()
                if (snapshot != null) {
                    persistScope.launch {
                        try {
                            UiResponsivenessCoordinator.awaitUiIdle()
                            runCatching {
                                val baos = ByteArrayOutputStream()
                                if (snapshot.compress(Bitmap.CompressFormat.JPEG, 80, baos)) {
                                    VaultCrypto.encryptToFile(ByteArrayInputStream(baos.toByteArray()), targetThumb)
                                }
                            }
                        } finally {
                            snapshot.recycle()
                        }
                    }
                }
                DrawableResult(
                    drawable = BitmapDrawable(context.resources, bitmap),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            } finally {
                runCatching { tempFile.delete() }
            }
        }

        // For grid thumbnails of images/GIFs (or oversized files), prefer the compact encrypted thumbnail.
        if (isThumbnailRequest || file.length() > VaultCrypto.MAX_IN_MEMORY_BYTES) {
            existingThumb?.let { decodeEncryptedThumb(it) }?.let { return it }
        }

        val decryptedBytes = VaultCrypto.readDecryptedBytesBounded(file, VaultCrypto.MAX_IN_MEMORY_BYTES)
        if (decryptedBytes == null) {
            Log.w(TAG, "Vault image ${file.name} exceeds in-memory cap (${VaultCrypto.MAX_IN_MEMORY_BYTES} bytes); falling back to thumbnail")
            return existingThumb?.let { decodeEncryptedThumb(it) }
        }

        val buffer = Buffer().apply { write(decryptedBytes) }
        val mimeType = file.extension
            .takeIf { it.isNotBlank() && !it.equals("enc", ignoreCase = true) }
            ?.lowercase(Locale.ROOT)
            ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
        return SourceResult(
            source = ImageSource(buffer, context),
            mimeType = mimeType,
            dataSource = DataSource.DISK
        )
    }

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (!VaultCrypto.isVaultUri(context, data)) return null
            val path = data.path ?: return null
            val file = File(path)
            if (!VaultCrypto.isEncrypted(file)) return null
            return VaultMediaFetcher(context, file, data, options)
        }
    }
}
