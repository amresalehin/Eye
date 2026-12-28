package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.studio.imagetoolbox.BatchEditProgress
import com.amresalehin.emregallery.studio.imagetoolbox.CropShape
import com.amresalehin.emregallery.studio.imagetoolbox.GridSplitOptions
import com.amresalehin.emregallery.studio.imagetoolbox.ImageToolboxEngine
import com.amresalehin.emregallery.studio.imagetoolbox.OutputImageFormat
import com.amresalehin.emregallery.studio.imagetoolbox.ResizeConvertOptions
import com.amresalehin.emregallery.studio.imagetoolbox.ResizeMode
import com.amresalehin.emregallery.studio.imagetoolbox.StudioEditSnapshot
import com.amresalehin.emregallery.studio.imagetoolbox.ToolboxSaveResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/**
 * MediaStore & legacy storage persistence, EXIF tag preservation, batch edit orchestration,
 * grid-tile gallery export, and batch ZIP archiving.
 */
internal object ToolboxStorageExporter {

    private const val TOOLBOX_RELATIVE_PICTURES_DIR = "Pictures/EmreGallery/ImageToolbox"
    private const val TOOLBOX_RELATIVE_DOCUMENTS_DIR = "Documents/EmreGallery"

    private val PRESERVED_EXIF_TAGS = listOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_IMAGE_DESCRIPTION
    )

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }

    /**
     * Writes a document (PDF, ZIP, etc.) to `Documents/EmreGallery` via MediaStore `IS_PENDING`
     * on Android Q+ or legacy external storage + `MediaScannerConnection` on older API levels.
     * Cleans up the pending entry or output file if [writer] throws.
     */
    fun writeDocumentToStorage(
        context: Context,
        fileName: String,
        mimeType: String,
        writer: (OutputStream) -> Unit
    ): Triple<String?, String?, Long> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, TOOLBOX_RELATIVE_DOCUMENTS_DIR)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
            if (uri != null) {
                try {
                    val outStream = resolver.openOutputStream(uri)
                        ?: throw IOException("Could not open output stream for $fileName")
                    val bytesWritten = CountingOutputStream(outStream).use { counting ->
                        writer(counting)
                        counting.flush()
                        counting.bytesWritten
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return Triple(uri.toString(), "$TOOLBOX_RELATIVE_DOCUMENTS_DIR/$fileName", bytesWritten)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            }
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "EmreGallery"
        ).apply { mkdirs() }
        val outFile = File(dir, fileName)
        val bytesWritten = try {
            CountingOutputStream(FileOutputStream(outFile)).use { counting ->
                writer(counting)
                counting.flush()
                counting.bytesWritten
            }
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            throw t
        }
        MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf(mimeType), null)
        return Triple(Uri.fromFile(outFile).toString(), outFile.absolutePath, bytesWritten)
    }

    // -------------------------------------------------------------------------
    // MediaStore Image Persistence & Auto-Refresh
    // -------------------------------------------------------------------------

    suspend fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        baseName: String,
        format: OutputImageFormat = OutputImageFormat.JPEG,
        quality: Int = 92,
        sourceUriForExif: String? = null,
        preserveExif: Boolean = true,
        preEncodedBytes: ByteArray? = null,
        suffix: String = "edited",
        alphaBackgroundArgb: Int = Color.WHITE
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val bytes = preEncodedBytes ?: ImageCodecAndColor.encodeBitmap(bitmap, format, quality, alphaBackgroundArgb)
        val cleanBase = baseName.substringBeforeLast('.').ifBlank { "image" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(48)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val baseFileName = "${cleanBase}_${suffix}_${stamp}"
        val fileName = "$baseFileName.${format.extension}"

        val exifValues = if (preserveExif && !sourceUriForExif.isNullOrBlank() && format == OutputImageFormat.JPEG) {
            readSafeExifTags(context, Uri.parse(sourceUriForExif))
        } else {
            emptyMap()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, TOOLBOX_RELATIVE_PICTURES_DIR)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val insertedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create MediaStore entry for $fileName")

            try {
                resolver.openOutputStream(insertedUri)?.use { out ->
                    out.write(bytes)
                } ?: throw IOException("Could not open output stream for $fileName")

                if (exifValues.isNotEmpty()) {
                    runCatching {
                        resolver.openFileDescriptor(insertedUri, "rw")?.use { pfd ->
                            val exif = ExifInterface(pfd.fileDescriptor)
                            exifValues.forEach { (tag, value) -> exif.setAttribute(tag, value) }
                            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                            exif.saveAttributes()
                        }
                    }
                }

                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(insertedUri, values, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(insertedUri, null, null) }
                throw t
            }

            ToolboxSaveResult(
                savedUris = listOf(insertedUri.toString()),
                savedPaths = listOf("$TOOLBOX_RELATIVE_PICTURES_DIR/$fileName"),
                totalOutputBytes = bytes.size.toLong(),
                summary = "Saved $fileName (${ImageCodecAndColor.formatByteCount(bytes.size.toLong())})",
                savedMimeType = format.mimeType,
                savedWidth = bitmap.width,
                savedHeight = bitmap.height
            )
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "EmreGallery/ImageToolbox"
            ).apply { mkdirs() }
            var outFile = File(dir, fileName)
            var dedup = 1
            while (outFile.exists()) {
                outFile = File(dir, "${baseFileName}_${dedup}.${format.extension}")
                dedup++
            }
            FileOutputStream(outFile).use { it.write(bytes) }
            if (exifValues.isNotEmpty()) {
                runCatching {
                    val exif = ExifInterface(outFile.absolutePath)
                    exifValues.forEach { (tag, value) -> exif.setAttribute(tag, value) }
                    exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    exif.saveAttributes()
                }
            }
            MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf(format.mimeType), null)
            ToolboxSaveResult(
                savedUris = listOf(Uri.fromFile(outFile).toString()),
                savedPaths = listOf(outFile.absolutePath),
                totalOutputBytes = bytes.size.toLong(),
                summary = "Saved ${outFile.name} (${ImageCodecAndColor.formatByteCount(bytes.size.toLong())})",
                savedMimeType = format.mimeType,
                savedWidth = bitmap.width,
                savedHeight = bitmap.height
            )
        }
    }

    private fun readSafeExifTags(context: Context, uri: Uri): Map<String, String> {
        return runCatching {
            ImageBitmapIO.openUriStream(context, uri)?.use { stream ->
                val exif = ExifInterface(stream)
                buildMap {
                    PRESERVED_EXIF_TAGS.forEach { tag ->
                        val value = exif.getAttribute(tag)
                        if (!value.isNullOrBlank()) put(tag, value)
                    }
                }
            } ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    // -------------------------------------------------------------------------
    // Batch Runner (Resize/Convert, Target KB, Filters, Watermark, Rotate/Flip)
    // -------------------------------------------------------------------------

    suspend fun runBatchEdit(
        context: Context,
        items: List<MediaItem>,
        snapshot: StudioEditSnapshot,
        resizeOptions: ResizeConvertOptions,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val savedUris = mutableListOf<String>()
        val savedPaths = mutableListOf<String>()
        var totalBytes = 0L
        var failedCount = 0
        var lastMimeType = resizeOptions.format.mimeType
        var lastWidth = 0
        var lastHeight = 0
        val watermarkLogo = snapshot.watermark.imageUri?.takeIf { it.isNotBlank() }?.let {
            ImageBitmapIO.decodeBitmap(context, it, maxEdgePx = 1024)
        }
        try {
            items.forEachIndexed { idx, item ->
                coroutineContext.ensureActive()
                onProgress(BatchEditProgress(idx + 1, items.size, item.name))
                val decoded = ImageBitmapIO.decodeBitmap(context, item.uri, maxEdgePx = 4096)
                if (decoded == null) {
                    failedCount++
                    return@forEachIndexed
                }
                var processed: Bitmap? = null
                var resized: Bitmap? = null
                try {
                    processed = if (snapshot.hasChanges) {
                        ImageToolboxEngine.renderStudioSnapshot(decoded, snapshot, watermarkLogo)
                    } else {
                        decoded
                    }
                    val (targetW, targetH) = ImageBitmapIO.computeTargetDimensions(processed.width, processed.height, resizeOptions)
                    resized = if (targetW != processed.width || targetH != processed.height) {
                        Bitmap.createScaledBitmap(processed, targetW, targetH, true)
                    } else {
                        processed
                    }
                    val encodedResult = if (resizeOptions.mode == ResizeMode.TARGET_SIZE_KB) {
                        ImageCodecAndColor.compressToTargetSize(
                            bitmap = resized,
                            format = resizeOptions.format,
                            targetSizeKb = resizeOptions.targetSizeKb,
                            alphaBackgroundArgb = resizeOptions.alphaBackgroundArgb
                        )
                    } else {
                        null
                    }
                    val preferredFormat = if (
                        snapshot.transform.cropShape != CropShape.RECTANGLE &&
                        resizeOptions.mode == ResizeMode.KEEP_SIZE &&
                        resizeOptions.format == OutputImageFormat.JPEG
                    ) {
                        OutputImageFormat.PNG
                    } else {
                        resizeOptions.format
                    }
                    val effectiveFormat = encodedResult?.format ?: preferredFormat
                    val saveRes = saveBitmapToGallery(
                        context = context,
                        bitmap = resized,
                        baseName = item.name,
                        format = effectiveFormat,
                        quality = resizeOptions.quality,
                        sourceUriForExif = item.uri,
                        preserveExif = resizeOptions.preserveExif,
                        preEncodedBytes = encodedResult?.bytes,
                        suffix = if (items.size > 1) "batch" else "edited",
                        alphaBackgroundArgb = resizeOptions.alphaBackgroundArgb
                    )
                    savedUris += saveRes.savedUris
                    savedPaths += saveRes.savedPaths
                    totalBytes += saveRes.totalOutputBytes
                    lastMimeType = effectiveFormat.mimeType
                    lastWidth = encodedResult?.finalWidth ?: resized.width
                    lastHeight = encodedResult?.finalHeight ?: resized.height
                } finally {
                    if (resized != null && resized !== processed && resized !== decoded) resized.recycle()
                    if (processed != null && processed !== decoded) processed.recycle()
                    decoded.recycle()
                }
            }
        } finally {
            watermarkLogo?.recycle()
        }

        if (savedUris.isEmpty()) {
            throw IOException("Could not decode any of the selected images.")
        }
        val failedNote = if (failedCount > 0) " ($failedCount failed)" else ""
        ToolboxSaveResult(
            savedUris = savedUris,
            savedPaths = savedPaths,
            totalOutputBytes = totalBytes,
            summary = "Saved ${savedUris.size} ${if (savedUris.size == 1) "image" else "images"} (${ImageCodecAndColor.formatByteCount(totalBytes)})$failedNote",
            savedMimeType = lastMimeType,
            savedWidth = lastWidth,
            savedHeight = lastHeight,
            failedCount = failedCount
        )
    }

    // -------------------------------------------------------------------------
    // Grid Splitter Export
    // -------------------------------------------------------------------------

    suspend fun exportSplitGridToGallery(
        context: Context,
        item: MediaItem,
        options: GridSplitOptions,
        format: OutputImageFormat = OutputImageFormat.PNG,
        quality: Int = 92,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val decoded = ImageBitmapIO.decodeBitmap(context, item.uri, maxEdgePx = 4096)
            ?: throw IOException("Could not decode image for grid splitting.")
        val tiles = try {
            ImageTransformProcessor.splitImageGrid(decoded, options)
        } finally {
            decoded.recycle()
        }
        val savedUris = mutableListOf<String>()
        val savedPaths = mutableListOf<String>()
        var totalBytes = 0L
        val cols = options.cols.coerceIn(1, 6)
        try {
            tiles.forEachIndexed { idx, tile ->
                coroutineContext.ensureActive()
                val row = idx / cols + 1
                val col = idx % cols + 1
                onProgress(BatchEditProgress(idx + 1, tiles.size, "Tile ${row}x${col}"))
                val res = saveBitmapToGallery(
                    context = context,
                    bitmap = tile,
                    baseName = item.name,
                    format = format,
                    quality = quality,
                    preserveExif = false,
                    suffix = "tile_r${row}c${col}"
                )
                savedUris += res.savedUris
                savedPaths += res.savedPaths
                totalBytes += res.totalOutputBytes
            }
        } finally {
            tiles.forEach { if (!it.isRecycled) it.recycle() }
        }
        ToolboxSaveResult(
            savedUris = savedUris,
            savedPaths = savedPaths,
            totalOutputBytes = totalBytes,
            summary = "Split into ${savedUris.size} tiles (${ImageCodecAndColor.formatByteCount(totalBytes)})",
            savedMimeType = format.mimeType
        )
    }

    // -------------------------------------------------------------------------
    // Batch ZIP Archive Export
    // -------------------------------------------------------------------------

    suspend fun exportImagesToZip(
        context: Context,
        items: List<MediaItem>,
        snapshot: StudioEditSnapshot = StudioEditSnapshot(),
        resizeOptions: ResizeConvertOptions = ResizeConvertOptions(),
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Select at least one image to export as ZIP." }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val fileName = "ImageToolbox_$stamp.zip"
        var exportedCount = 0
        var failedCount = 0
        val usedNames = HashSet<String>()
        val watermarkLogo = snapshot.watermark.imageUri?.takeIf { it.isNotBlank() }?.let {
            ImageBitmapIO.decodeBitmap(context, it, maxEdgePx = 1024)
        }

        fun writeEntries(zipOut: ZipOutputStream) {
            items.forEachIndexed { idx, item ->
                onProgress(BatchEditProgress(idx + 1, items.size, item.name))
                val decoded = ImageBitmapIO.decodeBitmapSync(context, item.uri, maxEdgePx = 4096)
                if (decoded == null) {
                    failedCount++
                    return@forEachIndexed
                }
                var processed: Bitmap? = null
                var resized: Bitmap? = null
                try {
                    processed = if (snapshot.hasChanges) {
                        ImageToolboxEngine.renderStudioSnapshot(decoded, snapshot, watermarkLogo)
                    } else {
                        decoded
                    }
                    val (tw, th) = ImageBitmapIO.computeTargetDimensions(processed.width, processed.height, resizeOptions)
                    resized = if (tw != processed.width || th != processed.height) {
                        Bitmap.createScaledBitmap(processed, tw, th, true)
                    } else {
                        processed
                    }
                    val bytes = ImageCodecAndColor.encodeBitmap(
                        resized,
                        resizeOptions.format,
                        resizeOptions.quality,
                        resizeOptions.alphaBackgroundArgb
                    )
                    val clean = item.name.substringBeforeLast('.').ifBlank { "image_${idx + 1}" }
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                        .take(48)
                    var entryName = "$clean.${resizeOptions.format.extension}"
                    var dup = 1
                    while (!usedNames.add(entryName)) {
                        entryName = "${clean}_${dup}.${resizeOptions.format.extension}"
                        dup++
                    }
                    zipOut.putNextEntry(ZipEntry(entryName))
                    zipOut.write(bytes)
                    zipOut.closeEntry()
                    exportedCount++
                } finally {
                    if (resized != null && resized !== processed && resized !== decoded) resized.recycle()
                    if (processed != null && processed !== decoded) processed.recycle()
                    decoded.recycle()
                }
            }
        }

        try {
            val (savedUri, savedPath, bytesWritten) = writeDocumentToStorage(
                context = context,
                fileName = fileName,
                mimeType = "application/zip"
            ) { outStream ->
                val zos = ZipOutputStream(outStream)
                writeEntries(zos)
                zos.finish()
                zos.flush()
                if (exportedCount == 0) {
                    throw IOException("Could not decode any selected images for ZIP export.")
                }
            }
            val failedNote = if (failedCount > 0) " ($failedCount skipped)" else ""
            ToolboxSaveResult(
                savedUris = listOfNotNull(savedUri),
                savedPaths = listOfNotNull(savedPath),
                totalOutputBytes = bytesWritten,
                summary = "Archived $exportedCount ${if (exportedCount == 1) "image" else "images"} into $fileName (${ImageCodecAndColor.formatByteCount(bytesWritten)})$failedNote",
                savedMimeType = "application/zip",
                failedCount = failedCount
            )
        } finally {
            watermarkLogo?.recycle()
        }
    }
}
