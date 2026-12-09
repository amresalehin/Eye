package com.amresalehin.emregallery.data

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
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
import okio.Buffer
import java.io.File
import java.util.Locale

/**
 * Coil fetcher for encrypted Locked Vault media files.
 * Decrypts images/GIFs into an in-memory buffer for Coil decoding and temporarily extracts
 * video thumbnails without leaving decrypted copies on disk.
 */
class VaultMediaFetcher(
    private val context: Context,
    private val file: File,
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (!file.isFile) return null
        val isVideo = VideoThumbnailExtractor.looksLikeVideoUri(uri)
        if (isVideo) {
            val widthPx = (options.size.width as? Dimension.Pixels)?.px?.coerceIn(96, 512) ?: 360
            val heightPx = (options.size.height as? Dimension.Pixels)?.px?.coerceIn(96, 512) ?: 360
            val ext = file.extension.ifBlank { "mp4" }
            val tempFile = VaultCrypto.decryptToTempFile(context, file, ".$ext")
            return try {
                val bitmap = VideoThumbnailExtractor.extract(
                    context = context,
                    uri = Uri.fromFile(tempFile),
                    widthPx = widthPx,
                    heightPx = heightPx
                ) ?: return null
                DrawableResult(
                    drawable = BitmapDrawable(context.resources, bitmap),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            } finally {
                runCatching { tempFile.delete() }
            }
        }

        val buffer = Buffer()
        VaultCrypto.openDecryptedStream(file).use { input ->
            val chunk = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                buffer.write(chunk, 0, read)
            }
        }
        val mimeType = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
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
