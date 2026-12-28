package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.Options
import coil.size.Dimension
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Typed Coil model for non-image/video file explorer thumbnails.
 * [lastModifiedMillis] and [sizeBytes] are already available on [FileEntry],
 * so cache validation requires zero extra filesystem stat calls on the UI thread.
 */
data class FilePreviewRequest(
    val path: String,
    val extension: String,
    val lastModifiedMillis: Long,
    val sizeBytes: Long,
    val isDarkTheme: Boolean = false
)

class FilePreviewKeyer : Keyer<FilePreviewRequest> {
    override fun key(data: FilePreviewRequest, options: Options): String {
        val w = (options.size.width as? Dimension.Pixels)?.px ?: 256
        val ext = data.extension.lowercase()
        val themeSuffix = if (ext in FileExplorerThumbnailFetcher.TEXT_PREVIEW_EXTENSIONS) {
            if (data.isDarkTheme) ":d" else ":l"
        } else {
            ""
        }
        return "file_preview:${data.path}:${data.lastModifiedMillis}:${data.sizeBytes}:$w$themeSuffix"
    }
}

/**
 * High-speed, bounded-concurrency Coil [Fetcher] for non-media File Explorer previews:
 * - PDF first-page bitmap (Android [PdfRenderer])
 * - Audio embedded album art ([MediaMetadataRetriever])
 * - APK application icon ([PackageManager.getPackageArchiveInfo])
 * - EPUB / CBZ cover or first page, and DOCX / PPTX / XLSX embedded thumbnail (O(1) ZipFile central directory lookup)
 * - Lightweight text/code mini-page card (reads only the first 1 KB)
 *
 * Uses a two-tier strategy (Coil RAM cache + bounded WebP disk cache) plus an in-memory
 * negative-hit cache so files without extractable previews (e.g., tagless MP3s or encrypted PDFs)
 * never re-trigger native decoders during scrolling.
 */
class FileExplorerThumbnailFetcher(
    private val context: Context,
    private val request: FilePreviewRequest,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        currentCoroutineContext().ensureActive()

        if (SafStorageBridge.isSafPath(request.path) || request.sizeBytes <= 0L) {
            return null
        }

        val ext = request.extension.lowercase()
        if (ext !in SUPPORTED_EXTENSIONS) return null

        val targetPx = ((options.size.width as? Dimension.Pixels)?.px ?: 256).coerceIn(96, 512)
        val themeTag = if (ext in TEXT_PREVIEW_EXTENSIONS) {
            if (request.isDarkTheme) "d" else "l"
        } else {
            "n"
        }
        val cacheKey = "${request.path}|${request.lastModifiedMillis}|${request.sizeBytes}|$targetPx|$themeTag"

        // Instant miss for files already known to have no extractable preview
        if (negativeCache.get(cacheKey) != null) return null

        val keepAlpha = ext == "apk"
        val diskFile = diskCacheFile(context, cacheKey)
        if (diskFile.length() > 0L) {
            val decodeOpts = BitmapFactory.Options().apply {
                inPreferredConfig = if (keepAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
            }
            val cached = BitmapFactory.decodeFile(diskFile.absolutePath, decodeOpts)
            if (cached != null) {
                return DrawableResult(
                    drawable = BitmapDrawable(context.resources, cached),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            }
        }

        currentCoroutineContext().ensureActive()

        val bitmap: Bitmap? = when (ext) {
            "pdf" -> pdfSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                decodePdfFirstPage(request.path, targetPx)
            }
            in AUDIO_EXTENSIONS -> ioSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                decodeAudioArt(request.path, targetPx)
            }
            "apk" -> ioSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                decodeApkIcon(context, request.path, targetPx)
            }
            in OFFICE_OOXML_EXTENSIONS -> ioSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                decodeOfficeThumbnail(request.path, targetPx)
            }
            "epub", "cbz" -> ioSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                decodeBookOrComicCover(request.path, ext, targetPx)
            }
            in TEXT_PREVIEW_EXTENSIONS -> ioSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                renderTextSnippetPreview(request.path, ext, targetPx, request.isDarkTheme)
            }
            else -> null
        }

        if (bitmap == null) {
            negativeCache.put(cacheKey, Unit)
            return null
        }

        // Persist WebP cache off the critical decode path so visible tiles render immediately.
        scheduleAsyncDiskWrite(context.applicationContext, cacheKey, diskFile, bitmap, keepAlpha = keepAlpha)

        return DrawableResult(
            drawable = BitmapDrawable(context.resources, bitmap),
            isSampled = true,
            dataSource = DataSource.DISK
        )
    }

    class Factory(private val context: Context) : Fetcher.Factory<FilePreviewRequest> {
        override fun create(
            data: FilePreviewRequest,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = FileExplorerThumbnailFetcher(context, data, options)
    }

    companion object {
        private const val CACHE_DIR_NAME = "file_preview_cache"
        private const val MAX_DISK_CACHE_BYTES = 32L * 1024L * 1024L
        private const val PRUNE_TARGET_BYTES = 24L * 1024L * 1024L
        private const val PRUNE_EVERY_N_WRITES = 60
        private const val MAX_ZIP_IMAGE_ENTRY_BYTES = 8L * 1024L * 1024L
        private const val TEXT_SNIPPET_READ_BYTES = 1024

        val AUDIO_EXTENSIONS = setOf(
            "mp3", "m4a", "flac", "ogg", "opus", "aac", "wav", "wma"
        )

        val OFFICE_OOXML_EXTENSIONS = setOf(
            "docx", "pptx", "xlsx"
        )

        val BOOK_COMIC_EXTENSIONS = setOf(
            "epub", "cbz"
        )

        val TEXT_PREVIEW_EXTENSIONS = FileEntry.TEXT_EDITABLE_EXTENSIONS

        val SUPPORTED_EXTENSIONS: Set<String> = buildSet {
            add("pdf")
            add("apk")
            addAll(AUDIO_EXTENSIONS)
            addAll(OFFICE_OOXML_EXTENSIONS)
            addAll(BOOK_COMIC_EXTENSIONS)
            addAll(TEXT_PREVIEW_EXTENSIONS)
        }

        private val ZIP_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

        private const val MAX_PENDING_DISK_WRITES = 48
        private val HEX_CHARS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')

        // Bounded native decoder concurrency so rapid scrolling never stalls RenderThread or spikes RAM
        private val pdfSemaphore = Semaphore(permits = 3)
        private val ioSemaphore = Semaphore(permits = 4)
        private val negativeCache = LruCache<String, Unit>(2000)
        private val writeCounter = AtomicInteger(0)

        @Volatile
        private var cachedCacheDir: File? = null

        @OptIn(ExperimentalCoroutinesApi::class)
        private val diskWriteScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
        private val pendingDiskWrites = ConcurrentHashMap.newKeySet<String>()

        fun isSupportedExtension(extension: String): Boolean =
            extension.lowercase() in SUPPORTED_EXTENSIONS

        fun clearCache(context: Context) {
            negativeCache.evictAll()
            runCatching {
                File(context.cacheDir, CACHE_DIR_NAME).deleteRecursively()
            }
        }

        private fun decodePdfFirstPage(path: String, targetPx: Int): Bitmap? {
            val file = File(path)
            if (!file.exists() || !file.canRead()) return null
            return runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        if (renderer.pageCount <= 0) return null
                        renderer.openPage(0).use { page ->
                            val scale = targetPx.toFloat() / max(page.width, page.height).coerceAtLeast(1)
                            val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                            val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                            // PdfRenderer requires ARGB_8888; render on white paper then compact to RGB_565
                            val argb = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            argb.eraseColor(Color.WHITE)
                            page.render(argb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val compact = argb.copy(Bitmap.Config.RGB_565, false)
                            if (compact != null) {
                                argb.recycle()
                                compact
                            } else {
                                argb
                            }
                        }
                    }
                }
            }.getOrNull()
        }

        private fun decodeAudioArt(path: String, targetPx: Int): Bitmap? {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(path)
                val bytes = retriever.embeddedPicture ?: return null
                decodeSampledBytes(bytes, targetPx)
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

        private fun decodeApkIcon(context: Context, path: String, targetPx: Int): Bitmap? {
            return runCatching {
                val pm = context.packageManager
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(path, 0)
                } ?: return null
                val appInfo = pkgInfo.applicationInfo ?: return null
                appInfo.sourceDir = path
                appInfo.publicSourceDir = path
                val drawable = appInfo.loadIcon(pm) ?: return null
                val size = targetPx.coerceAtMost(192)
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
                bmp
            }.getOrNull()
        }

        private fun decodeOfficeThumbnail(path: String, targetPx: Int): Bitmap? {
            val file = File(path)
            if (!file.exists() || !file.canRead()) return null
            return runCatching {
                ZipFile(file).use { zip ->
                    // OOXML stores embedded thumbnails at docProps/thumbnail.{jpeg,jpg,png}
                    val thumbEntry = zip.getEntry("docProps/thumbnail.jpeg")
                        ?: zip.getEntry("docProps/thumbnail.jpg")
                        ?: zip.getEntry("docProps/thumbnail.png")
                        ?: findFirstOfficeMediaImage(zip)
                        ?: return null
                    decodeZipImageEntry(zip, thumbEntry, targetPx)
                }
            }.getOrNull()
        }

        private fun findFirstOfficeMediaImage(zip: ZipFile): ZipEntry? {
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory || entry.size > MAX_ZIP_IMAGE_ENTRY_BYTES) continue
                val name = entry.name.lowercase()
                val isMediaFolder = name.startsWith("word/media/") ||
                    name.startsWith("ppt/media/") ||
                    name.startsWith("xl/media/")
                if (isMediaFolder && name.substringAfterLast('.', "") in ZIP_IMAGE_EXTENSIONS) {
                    return entry
                }
            }
            return null
        }

        private fun decodeBookOrComicCover(path: String, ext: String, targetPx: Int): Bitmap? {
            val file = File(path)
            if (!file.exists() || !file.canRead()) return null
            return runCatching {
                ZipFile(file).use { zip ->
                    var coverCandidate: ZipEntry? = null
                    var firstImage: ZipEntry? = null
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory || entry.size > MAX_ZIP_IMAGE_ENTRY_BYTES) continue
                        val name = entry.name
                        val lower = name.lowercase()
                        if (lower.startsWith("__macosx/") || lower.contains("/.")) continue
                        val entryExt = lower.substringAfterLast('.', "")
                        if (entryExt !in ZIP_IMAGE_EXTENSIONS) continue

                        if (ext == "epub" && lower.substringAfterLast('/').contains("cover")) {
                            coverCandidate = entry
                            break
                        }
                        if (firstImage == null || name.compareTo(firstImage.name, ignoreCase = true) < 0) {
                            firstImage = entry
                        }
                    }
                    val chosen = coverCandidate ?: firstImage ?: return null
                    decodeZipImageEntry(zip, chosen, targetPx)
                }
            }.getOrNull()
        }

        private fun decodeZipImageEntry(zip: ZipFile, entry: ZipEntry, targetPx: Int): Bitmap? {
            if (entry.size > MAX_ZIP_IMAGE_ENTRY_BYTES) return null
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            if (bytes.isEmpty()) return null
            return decodeSampledBytes(bytes, targetPx)
        }

        private fun renderTextSnippetPreview(
            path: String,
            ext: String,
            targetPx: Int,
            isDarkTheme: Boolean
        ): Bitmap? {
            val file = File(path)
            if (!file.exists() || !file.canRead()) return null
            val rawBytes = runCatching {
                val buf = ByteArray(TEXT_SNIPPET_READ_BYTES)
                val read = FileInputStream(file).use { it.read(buf) }
                if (read <= 0) return null
                buf.copyOf(read)
            }.getOrNull() ?: return null

            // Reject binary files masquerading with text extensions
            if (rawBytes.any { it == 0.toByte() }) return null

            val text = rawBytes.toString(Charsets.UTF_8)
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .trim()
            if (text.isEmpty()) return null

            val lines = text.lineSequence()
                .map { it.replace('\t', ' ').trimEnd() }
                .take(12)
                .toList()
            if (lines.isEmpty()) return null

            val size = targetPx.coerceIn(144, 360)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)

            val bgColor = if (isDarkTheme) Color.rgb(28, 30, 36) else Color.rgb(250, 250, 248)
            val textColor = if (isDarkTheme) Color.rgb(218, 222, 232) else Color.rgb(42, 46, 56)
            val accentColor = if (isDarkTheme) Color.rgb(122, 162, 247) else Color.rgb(59, 108, 212)
            val ruleColor = if (isDarkTheme) Color.rgb(46, 50, 62) else Color.rgb(228, 230, 236)

            canvas.drawColor(bgColor)

            val pad = size * 0.09f
            val headerBarHeight = size * 0.04f
            val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
            canvas.drawRect(0f, 0f, size.toFloat(), headerBarHeight, accentPaint)

            val rulePaint = Paint().apply {
                color = ruleColor
                strokeWidth = 1f
            }

            val isCode = ext in CODE_EXTENSIONS
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textColor
                textSize = (size * 0.068f).coerceIn(10f, 22f)
                typeface = if (isCode) Typeface.MONOSPACE else Typeface.SANS_SERIF
            }

            val lineHeight = textPaint.textSize * 1.38f
            val maxTextWidth = size - pad * 2f
            var y = headerBarHeight + pad + textPaint.textSize

            for (line in lines) {
                if (y > size - pad * 0.6f) break
                if (line.isNotBlank()) {
                    val count = textPaint.breakText(line, true, maxTextWidth, null)
                    val clipped = if (count < line.length) line.substring(0, count) else line
                    canvas.drawText(clipped, pad, y, textPaint)
                }
                canvas.drawLine(pad, y + lineHeight * 0.25f, size - pad, y + lineHeight * 0.25f, rulePaint)
                y += lineHeight
            }

            return bmp
        }

        private val CODE_EXTENSIONS = setOf(
            "kt", "kts", "java", "py", "js", "ts", "jsx", "tsx", "c", "cpp", "h", "hpp",
            "cs", "go", "rs", "rb", "php", "sh", "bash", "zsh", "sql", "json", "xml",
            "yml", "yaml", "toml", "html", "htm", "css", "gradle"
        )

        private fun decodeSampledBytes(bytes: ByteArray, targetPx: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }

        private fun calculateInSampleSize(width: Int, height: Int, reqSize: Int): Int {
            var inSampleSize = 1
            val maxDim = max(width, height)
            while (maxDim / (inSampleSize * 2) >= reqSize) {
                inSampleSize *= 2
            }
            return inSampleSize
        }

        private fun resolveCacheDir(context: Context): File {
            cachedCacheDir?.let { return it }
            return File(context.cacheDir, CACHE_DIR_NAME).also { dir ->
                if (!dir.exists()) dir.mkdirs()
                cachedCacheDir = dir
            }
        }

        private fun diskCacheFile(context: Context, key: String): File {
            val dir = resolveCacheDir(context)
            val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
            val hex = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val b = digest[i].toInt() and 0xFF
                hex[i * 2] = HEX_CHARS[b ushr 4]
                hex[i * 2 + 1] = HEX_CHARS[b and 0x0F]
            }
            return File(dir, "${String(hex)}.webp")
        }

        private fun scheduleAsyncDiskWrite(
            appContext: Context,
            cacheKey: String,
            file: File,
            bitmap: Bitmap,
            keepAlpha: Boolean
        ) {
            if (pendingDiskWrites.size >= MAX_PENDING_DISK_WRITES) return
            if (!pendingDiskWrites.add(cacheKey)) return
            val targetConfig = if (keepAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
            val snapshot = runCatching { bitmap.copy(targetConfig, false) }.getOrNull()
            if (snapshot == null) {
                pendingDiskWrites.remove(cacheKey)
                return
            }
            diskWriteScope.launch {
                try {
                    UiResponsivenessCoordinator.awaitUiIdle()
                    persistToDisk(appContext, file, snapshot, keepAlpha)
                } finally {
                    snapshot.recycle()
                    pendingDiskWrites.remove(cacheKey)
                }
            }
        }

        private fun persistToDisk(context: Context, file: File, bitmap: Bitmap, keepAlpha: Boolean) {
            runCatching {
                val format = when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && keepAlpha ->
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                        Bitmap.CompressFormat.WEBP_LOSSY
                    else -> @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                }
                FileOutputStream(file).use { out ->
                    bitmap.compress(format, 75, out)
                }
                if (writeCounter.incrementAndGet() % PRUNE_EVERY_N_WRITES == 0) {
                    pruneDiskCacheIfNeeded(resolveCacheDir(context))
                }
            }
        }

        private fun pruneDiskCacheIfNeeded(dir: File) {
            val files = dir.listFiles() ?: return
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= MAX_DISK_CACHE_BYTES) return
            files.sortBy { it.lastModified() }
            for (f in files) {
                if (totalBytes <= PRUNE_TARGET_BYTES) break
                val len = f.length()
                if (f.delete()) {
                    totalBytes -= len
                }
            }
        }
    }
}
