package com.amresalehin.emregallery.files.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.Immutable
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.amresalehin.emregallery.files.explorer.FileExplorerToolsEngine

enum class ConvertCategory(val label: String) {
    IMAGE("Image"),
    PDF("PDF"),
    MEDIA("Audio & Video"),
    DOCUMENT("Document"),
    DATA("Data"),
    ARCHIVE("Archive")
}

enum class ConvertFormat(
    val label: String,
    val extension: String,
    val category: ConvertCategory,
    val isBatchMergeCapable: Boolean = false
) {
    // Images
    JPG("JPG", "jpg", ConvertCategory.IMAGE),
    PNG("PNG", "png", ConvertCategory.IMAGE),
    WEBP("WebP", "webp", ConvertCategory.IMAGE),
    WEBP_LOSSLESS("WebP Lossless", "webp", ConvertCategory.IMAGE),
    BMP("BMP", "bmp", ConvertCategory.IMAGE),
    ICO("ICO", "ico", ConvertCategory.IMAGE),

    // PDF
    PDF("PDF", "pdf", ConvertCategory.PDF, isBatchMergeCapable = true),
    PDF_MERGE("Merge PDF", "pdf", ConvertCategory.PDF, isBatchMergeCapable = true),
    PDF_COMPRESS("Compress PDF", "pdf", ConvertCategory.PDF),
    PDF_SPLIT("Split PDF", "pdf", ConvertCategory.PDF),

    // Media
    MP4_REMUX("MP4 (Fast Remux)", "mp4", ConvertCategory.MEDIA),
    M4A("M4A Audio", "m4a", ConvertCategory.MEDIA),
    WAV("WAV Audio", "wav", ConvertCategory.MEDIA),
    VIDEO_FRAME_JPG("Frame JPG", "jpg", ConvertCategory.MEDIA),
    VIDEO_FRAME_PNG("Frame PNG", "png", ConvertCategory.MEDIA),

    // Documents & Subtitles
    TXT("TXT", "txt", ConvertCategory.DOCUMENT),
    MD("Markdown", "md", ConvertCategory.DOCUMENT),
    HTML("HTML", "html", ConvertCategory.DOCUMENT),
    DOCX("DOCX", "docx", ConvertCategory.DOCUMENT),
    RTF("RTF", "rtf", ConvertCategory.DOCUMENT),
    SRT("SRT", "srt", ConvertCategory.DOCUMENT),
    VTT("VTT", "vtt", ConvertCategory.DOCUMENT),

    // Structured Data
    JSON("JSON", "json", ConvertCategory.DATA),
    CSV("CSV", "csv", ConvertCategory.DATA),
    TSV("TSV", "tsv", ConvertCategory.DATA),
    XML("XML", "xml", ConvertCategory.DATA),
    YAML("YAML", "yaml", ConvertCategory.DATA),

    // Archives & Utility
    ZIP("ZIP", "zip", ConvertCategory.ARCHIVE, isBatchMergeCapable = true),
    TAR("TAR", "tar", ConvertCategory.ARCHIVE, isBatchMergeCapable = true),
    TAR_GZ("TAR.GZ", "tar.gz", ConvertCategory.ARCHIVE, isBatchMergeCapable = true),
    GZ("GZIP", "gz", ConvertCategory.ARCHIVE),
    CBZ("CBZ", "cbz", ConvertCategory.ARCHIVE, isBatchMergeCapable = true),
    BASE64("Base64", "txt", ConvertCategory.DATA)
}

enum class ConvertOutputMode(val label: String) {
    BESIDE_ORIGINAL("Beside original"),
    CONVERTED_FOLDER("Download/Converted"),
    CUSTOM_FOLDER("Custom folder")
}

@Immutable
data class ConversionOptions(
    val targetFormat: ConvertFormat,
    val quality: Int = 85,
    val maxDimensionPx: Int = 0,          // 0 = keep original
    val scalePercent: Int = 100,          // 10..200
    val rotateDegrees: Int = 0,           // 0, 90, 180, 270
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val grayscale: Boolean = false,
    val stripMetadata: Boolean = false,
    val pdfDpi: Int = 150,                // 72..300
    val pdfPageRange: String = "",        // e.g. "1-3, 5"
    val mergeBatchIntoSingle: Boolean = false,
    val audioBitrateKbps: Int = 192,      // 96, 128, 192, 256, 320
    val zipCompressionLevel: Int = Deflater.DEFAULT_COMPRESSION,
    val outputMode: ConvertOutputMode = ConvertOutputMode.BESIDE_ORIGINAL,
    val customOutputDir: String? = null,
    val filenameSuffix: String = "",
    val overwriteExisting: Boolean = false,
    val moveOriginalsToTrash: Boolean = false
)

@Immutable
data class ConversionPreset(
    val id: String,
    val label: String,
    val detail: String,
    val options: ConversionOptions
)

@Immutable
data class ConversionProgress(
    val completedFiles: Int,
    val totalFiles: Int,
    val currentFileName: String,
    val elapsedMs: Long
) {
    val fraction: Float
        get() = if (totalFiles > 0) (completedFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f) else 0f
}

@Immutable
data class ConversionItemResult(
    val sourcePath: String,
    val sourceName: String,
    val outputPaths: List<String>,
    val inputBytes: Long,
    val outputBytes: Long,
    val durationMs: Long,
    val success: Boolean,
    val message: String
) {
    val savedBytes: Long get() = inputBytes - outputBytes
}

@Immutable
data class BatchConversionSummary(
    val results: List<ConversionItemResult>,
    val totalInputBytes: Long,
    val totalOutputBytes: Long,
    val totalDurationMs: Long,
    val trashedOriginalsCount: Int = 0
) {
    val successCount: Int get() = results.count { it.success }
    val failureCount: Int get() = results.count { !it.success }
    val allOutputPaths: List<String> get() = results.flatMap { it.outputPaths }
}

/**
 * Filee-inspired high-speed offline multi-format file converter.
 *
 * Runs 100% locally on-device with parallel batch execution, automatic format compatibility
 * routing, hardware-accelerated image/media codecs, native PDF tools, document/subtitle/data
 * converters, and archive re-packing.
 */
object FileConverterEngine {

    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif", "ico", "wbmp", "dng")
    private val VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "m4v", "3gp", "3gpp", "ts", "mts", "avi")
    private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "amr", "3ga", "wma")
    private val PDF_EXTS = setOf("pdf")
    private val DOC_EXTS = setOf("txt", "md", "markdown", "html", "htm", "rtf", "docx", "odt", "epub", "log")
    private val SUBTITLE_EXTS = setOf("srt", "vtt", "lrc")
    private val DATA_EXTS = setOf("json", "csv", "tsv", "xml", "yaml", "yml", "ini", "properties", "xlsx")
    private val ARCHIVE_EXTS = setOf("zip", "tar", "gz", "tgz", "cbz")

    val quickPresets: List<ConversionPreset> = listOf(
        ConversionPreset(
            id = "webp_compact",
            label = "WebP Compact",
            detail = "WebP · 80% quality",
            options = ConversionOptions(targetFormat = ConvertFormat.WEBP, quality = 80)
        ),
        ConversionPreset(
            id = "jpg_share",
            label = "JPG Clean Share",
            detail = "JPG · 85% · Strip EXIF",
            options = ConversionOptions(targetFormat = ConvertFormat.JPG, quality = 85, stripMetadata = true)
        ),
        ConversionPreset(
            id = "jpg_1080p",
            label = "Resize 1080p",
            detail = "JPG · Max 1920px",
            options = ConversionOptions(targetFormat = ConvertFormat.JPG, quality = 85, maxDimensionPx = 1920)
        ),
        ConversionPreset(
            id = "merge_pdf",
            label = "Merge to PDF",
            detail = "Combine into 1 PDF",
            options = ConversionOptions(targetFormat = ConvertFormat.PDF_MERGE, mergeBatchIntoSingle = true)
        ),
        ConversionPreset(
            id = "pdf_png",
            label = "PDF to PNG",
            detail = "150 DPI pages",
            options = ConversionOptions(targetFormat = ConvertFormat.PNG, pdfDpi = 150)
        ),
        ConversionPreset(
            id = "pdf_compress",
            label = "Compress PDF",
            detail = "110 DPI · 72% JPEG",
            options = ConversionOptions(targetFormat = ConvertFormat.PDF_COMPRESS, pdfDpi = 110, quality = 72)
        ),
        ConversionPreset(
            id = "remux_mp4",
            label = "Fast MP4 Remux",
            detail = "Lossless container copy",
            options = ConversionOptions(targetFormat = ConvertFormat.MP4_REMUX)
        ),
        ConversionPreset(
            id = "extract_m4a",
            label = "Extract M4A",
            detail = "AAC 192 kbps audio",
            options = ConversionOptions(targetFormat = ConvertFormat.M4A, audioBitrateKbps = 192)
        ),
        ConversionPreset(
            id = "pack_zip",
            label = "Pack to ZIP",
            detail = "Bundle all files",
            options = ConversionOptions(targetFormat = ConvertFormat.ZIP, mergeBatchIntoSingle = true)
        )
    )

    fun extensionOf(path: String): String {
        val name = File(path).name.lowercase(Locale.ROOT)
        if (name.endsWith(".tar.gz")) return "tar.gz"
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.length - 1) name.substring(dot + 1) else ""
    }

    fun isSupportedInput(path: String): Boolean {
        val ext = extensionOf(path)
        return ext in IMAGE_EXTS || ext in VIDEO_EXTS || ext in AUDIO_EXTS ||
            ext in PDF_EXTS || ext in DOC_EXTS || ext in SUBTITLE_EXTS ||
            ext in DATA_EXTS || ext in ARCHIVE_EXTS || ext == "tar.gz"
    }

    /**
     * Returns all compatible target formats for a single file extension.
     */
    fun compatibleTargetsForExtension(ext: String): List<ConvertFormat> {
        val lower = ext.lowercase(Locale.ROOT)
        val targets = LinkedHashSet<ConvertFormat>()
        when {
            lower in IMAGE_EXTS -> {
                targets.addAll(
                    listOf(
                        ConvertFormat.JPG, ConvertFormat.PNG, ConvertFormat.WEBP,
                        ConvertFormat.WEBP_LOSSLESS, ConvertFormat.BMP, ConvertFormat.ICO,
                        ConvertFormat.PDF, ConvertFormat.CBZ, ConvertFormat.BASE64
                    )
                )
            }
            lower in PDF_EXTS -> {
                targets.addAll(
                    listOf(
                        ConvertFormat.PNG, ConvertFormat.JPG, ConvertFormat.WEBP,
                        ConvertFormat.PDF_COMPRESS, ConvertFormat.PDF_SPLIT, ConvertFormat.PDF_MERGE,
                        ConvertFormat.CBZ
                    )
                )
            }
            lower in VIDEO_EXTS -> {
                targets.addAll(
                    listOf(
                        ConvertFormat.MP4_REMUX, ConvertFormat.M4A, ConvertFormat.WAV,
                        ConvertFormat.VIDEO_FRAME_JPG, ConvertFormat.VIDEO_FRAME_PNG
                    )
                )
            }
            lower in AUDIO_EXTS -> {
                targets.addAll(listOf(ConvertFormat.M4A, ConvertFormat.WAV))
            }
            lower in SUBTITLE_EXTS -> {
                targets.addAll(
                    listOf(
                        ConvertFormat.SRT, ConvertFormat.VTT, ConvertFormat.TXT,
                        ConvertFormat.HTML, ConvertFormat.PDF
                    )
                )
            }
            lower in DOC_EXTS -> {
                targets.addAll(
                    listOf(
                        ConvertFormat.PDF, ConvertFormat.TXT, ConvertFormat.MD,
                        ConvertFormat.HTML, ConvertFormat.DOCX, ConvertFormat.RTF
                    )
                )
            }
            lower in DATA_EXTS -> {
                targets.addAll(
                    listOf(
                        ConvertFormat.JSON, ConvertFormat.CSV, ConvertFormat.TSV,
                        ConvertFormat.XML, ConvertFormat.YAML, ConvertFormat.HTML,
                        ConvertFormat.MD, ConvertFormat.TXT, ConvertFormat.PDF
                    )
                )
            }
            lower in ARCHIVE_EXTS || lower == "tar.gz" -> {
                targets.addAll(listOf(ConvertFormat.ZIP, ConvertFormat.TAR, ConvertFormat.TAR_GZ, ConvertFormat.GZ))
                if (lower == "cbz" || lower == "zip") {
                    targets.add(ConvertFormat.PDF)
                }
            }
        }
        // Universal targets available for any file
        targets.addAll(listOf(ConvertFormat.ZIP, ConvertFormat.TAR, ConvertFormat.TAR_GZ, ConvertFormat.GZ, ConvertFormat.BASE64))
        return targets.toList()
    }

    /**
     * Filee-style smart format resolver for a batch of 1..N selected files.
     * Computes the intersection of compatible targets across all selected files,
     * plus batch merge targets when all files are images or PDFs.
     */
    fun compatibleTargetsFor(paths: List<String>): List<ConvertFormat> {
        if (paths.isEmpty()) return emptyList()
        val filePaths = paths.filter { !File(it).isDirectory }
        if (filePaths.isEmpty()) {
            return listOf(ConvertFormat.ZIP, ConvertFormat.TAR, ConvertFormat.TAR_GZ)
        }
        val sets = filePaths.map { compatibleTargetsForExtension(extensionOf(it)).toSet() }
        val intersection = sets.reduce { acc, next -> acc.intersect(next) }.toMutableSet()
        if (filePaths.size >= 2 && filePaths.all { extensionOf(it) in IMAGE_EXTS || extensionOf(it) in PDF_EXTS }) {
            intersection.add(ConvertFormat.PDF_MERGE)
        }
        // Preserve enum order for clean UI display
        return ConvertFormat.entries.filter { it in intersection }
    }

    /**
     * Parses 1-indexed page ranges like `"1-3, 5, 8-10"` into sorted 0-indexed page indices.
     * Blank input returns all pages `0 until pageCount`.
     */
    fun parsePageRange(spec: String, pageCount: Int): List<Int> {
        if (pageCount <= 0) return emptyList()
        val trimmed = spec.trim()
        if (trimmed.isEmpty()) return (0 until pageCount).toList()
        val indices = LinkedHashSet<Int>()
        for (token in trimmed.split(',', ';')) {
            val part = token.trim()
            if (part.isEmpty()) continue
            val dash = part.indexOf('-')
            if (dash > 0) {
                val start = part.substring(0, dash).trim().toIntOrNull() ?: continue
                val end = part.substring(dash + 1).trim().toIntOrNull() ?: continue
                val lo = min(start, end).coerceIn(1, pageCount)
                val hi = max(start, end).coerceIn(1, pageCount)
                for (p in lo..hi) indices.add(p - 1)
            } else {
                val single = part.toIntOrNull() ?: continue
                if (single in 1..pageCount) indices.add(single - 1)
            }
        }
        return if (indices.isEmpty()) (0 until pageCount).toList() else indices.sorted()
    }

    /**
     * Runs a parallel batch conversion across all selected files.
     * One failure never stops the rest of the batch.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun convertBatch(
        context: Context?,
        sourcePaths: List<String>,
        options: ConversionOptions,
        onProgress: ((ConversionProgress) -> Unit)? = null
    ): BatchConversionSummary {
        val startMs = System.currentTimeMillis()
        val existingFiles = sourcePaths.map { File(it) }.filter { it.exists() }
        if (existingFiles.isEmpty()) {
            return BatchConversionSummary(emptyList(), 0L, 0L, 0L)
        }

        val results: List<ConversionItemResult> = when {
            // Batch-merge flows: combine all inputs into 1 output file
            options.targetFormat == ConvertFormat.PDF_MERGE ||
                (options.targetFormat == ConvertFormat.PDF && options.mergeBatchIntoSingle && existingFiles.size > 1) -> {
                onProgress?.invoke(ConversionProgress(0, existingFiles.size, "Merging ${existingFiles.size} files…", 0L))
                val res = mergeIntoSinglePdf(existingFiles, options)
                onProgress?.invoke(ConversionProgress(existingFiles.size, existingFiles.size, res.sourceName, System.currentTimeMillis() - startMs))
                listOf(res)
            }
            options.targetFormat == ConvertFormat.CBZ && existingFiles.all { extensionOf(it.path) in IMAGE_EXTS } -> {
                onProgress?.invoke(ConversionProgress(0, existingFiles.size, "Packing CBZ…", 0L))
                val res = packFilesToArchive(existingFiles, options)
                onProgress?.invoke(ConversionProgress(existingFiles.size, existingFiles.size, res.sourceName, System.currentTimeMillis() - startMs))
                listOf(res)
            }
            (options.targetFormat == ConvertFormat.ZIP || options.targetFormat == ConvertFormat.TAR || options.targetFormat == ConvertFormat.TAR_GZ) &&
                (options.mergeBatchIntoSingle || existingFiles.size > 1 && existingFiles.none { extensionOf(it.path) in ARCHIVE_EXTS || extensionOf(it.path) == "tar.gz" }) -> {
                onProgress?.invoke(ConversionProgress(0, existingFiles.size, "Packing archive…", 0L))
                val res = packFilesToArchive(existingFiles, options)
                onProgress?.invoke(ConversionProgress(existingFiles.size, existingFiles.size, res.sourceName, System.currentTimeMillis() - startMs))
                listOf(res)
            }
            else -> {
                val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                val dispatcher = Dispatchers.IO.limitedParallelism(workerCount)
                val doneCount = AtomicInteger(0)
                coroutineScope {
                    existingFiles.map { file ->
                        async(dispatcher) {
                            coroutineContext.ensureActive()
                            val itemRes = convertSingleFile(file, options)
                            val done = doneCount.incrementAndGet()
                            onProgress?.invoke(
                                ConversionProgress(
                                    completedFiles = done,
                                    totalFiles = existingFiles.size,
                                    currentFileName = file.name,
                                    elapsedMs = System.currentTimeMillis() - startMs
                                )
                            )
                            itemRes
                        }
                    }.awaitAll()
                }
            }
        }

        var trashedCount = 0
        if (options.moveOriginalsToTrash && context != null) {
            val succeededSources = results
                .filter { it.success && it.outputPaths.isNotEmpty() }
                .flatMap { res ->
                    if (res.sourcePath == "__batch__") existingFiles.map { it.absolutePath }
                    else listOf(res.sourcePath)
                }
                .filter { src -> results.none { it.outputPaths.contains(src) } }
                .distinct()
            if (succeededSources.isNotEmpty()) {
                val trashRes = runCatching {
                    FileExplorerToolsEngine.moveToTrash(context, succeededSources)
                }.getOrNull()
                trashedCount = trashRes?.successCount ?: 0
            }
        }

        val totalIn = results.sumOf { it.inputBytes }
        val totalOut = results.sumOf { it.outputBytes }
        return BatchConversionSummary(
            results = results,
            totalInputBytes = totalIn,
            totalOutputBytes = totalOut,
            totalDurationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
            trashedOriginalsCount = trashedCount
        )
    }

    /**
     * Converts a single file according to [options].
     */
    fun convertSingleFile(source: File, options: ConversionOptions): ConversionItemResult {
        val t0 = System.currentTimeMillis()
        val inputBytes = if (source.isFile) source.length() else 0L
        if (!source.exists()) {
            return ConversionItemResult(
                sourcePath = source.absolutePath,
                sourceName = source.name,
                outputPaths = emptyList(),
                inputBytes = 0L,
                outputBytes = 0L,
                durationMs = 0L,
                success = false,
                message = "File not found"
            )
        }

        return try {
            val srcExt = extensionOf(source.path)
            val target = options.targetFormat
            val outDir = resolveOutputDirectory(source, options)
            if (!outDir.exists()) outDir.mkdirs()

            val outputs: List<File> = when {
                // Base64 encoding (any file)
                target == ConvertFormat.BASE64 -> listOf(convertToBase64(source, outDir, options))

                // GZIP single file
                target == ConvertFormat.GZ -> listOf(compressSingleGzip(source, outDir, options))

                // Archive re-packing or single-file archive creation
                target == ConvertFormat.ZIP || target == ConvertFormat.TAR || target == ConvertFormat.TAR_GZ -> {
                    if (srcExt in ARCHIVE_EXTS || srcExt == "tar.gz") {
                        listOf(repackArchive(source, srcExt, outDir, options))
                    } else {
                        listOf(packSingleToArchive(source, outDir, options))
                    }
                }

                // Image -> Image / PDF / CBZ
                srcExt in IMAGE_EXTS -> convertImageFile(source, outDir, options)

                // PDF -> Images / Compress / Split / CBZ
                srcExt in PDF_EXTS -> convertPdfFile(source, outDir, options)

                // CBZ/ZIP of images -> PDF
                (srcExt == "cbz" || srcExt == "zip") && target == ConvertFormat.PDF -> {
                    listOf(convertCbzToPdf(source, outDir, options))
                }

                // Video / Audio
                srcExt in VIDEO_EXTS || srcExt in AUDIO_EXTS -> convertMediaFile(source, srcExt, outDir, options)

                // Subtitles
                srcExt in SUBTITLE_EXTS -> listOf(convertSubtitleFile(source, srcExt, outDir, options))

                // Structured Data
                srcExt in DATA_EXTS -> listOf(convertDataFile(source, srcExt, outDir, options))

                // Documents
                srcExt in DOC_EXTS -> listOf(convertDocumentFile(source, srcExt, outDir, options))

                else -> throw IllegalArgumentException("Unsupported conversion: .$srcExt → ${target.label}")
            }

            val outBytes = outputs.sumOf { it.length() }
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            ConversionItemResult(
                sourcePath = source.absolutePath,
                sourceName = source.name,
                outputPaths = outputs.map { it.absolutePath },
                inputBytes = inputBytes,
                outputBytes = outBytes,
                durationMs = elapsed,
                success = true,
                message = if (outputs.size == 1) outputs.first().name else "${outputs.size} files created"
            )
        } catch (t: Throwable) {
            ConversionItemResult(
                sourcePath = source.absolutePath,
                sourceName = source.name,
                outputPaths = emptyList(),
                inputBytes = inputBytes,
                outputBytes = 0L,
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = false,
                message = t.message ?: "Conversion failed"
            )
        }
    }

    // -------------------------------------------------------------------------
    // Output Path & Naming Helpers
    // -------------------------------------------------------------------------

    private fun resolveOutputDirectory(source: File, options: ConversionOptions): File {
        return when (options.outputMode) {
            ConvertOutputMode.BESIDE_ORIGINAL -> source.parentFile ?: File(".")
            ConvertOutputMode.CONVERTED_FOLDER -> {
                val root = android.os.Environment.getExternalStorageDirectory()
                if (root != null && root.exists()) File(root, "Download/Converted")
                else File(source.parentFile ?: File("."), "Converted")
            }
            ConvertOutputMode.CUSTOM_FOLDER -> {
                val custom = options.customOutputDir?.trim().orEmpty()
                if (custom.isNotEmpty()) File(custom) else (source.parentFile ?: File("."))
            }
        }
    }

    private fun baseNameWithoutExt(file: File): String {
        val name = file.name
        if (name.lowercase(Locale.ROOT).endsWith(".tar.gz")) {
            return name.dropLast(7)
        }
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    internal fun buildOutputFile(
        outDir: File,
        baseName: String,
        targetExt: String,
        options: ConversionOptions
    ): File {
        val safeBaseName = baseName.replace('/', '_').replace('\\', '_').replace('\u0000', '_').replace("..", "_")
        val safeSuffix = options.filenameSuffix.replace('/', '_').replace('\\', '_').replace('\u0000', '_').replace("..", "_")
        // Keep compound extensions such as "tar.gz" intact; only sanitize path separators.
        val safeExt = targetExt
            .replace('/', '_')
            .replace('\\', '_')
            .replace('\u0000', '_')
            .trim()
            .trim('.')
        val cleanBase = "$safeBaseName$safeSuffix"
        val canonicalOutDir = outDir.canonicalPath
        fun ensureInside(file: File): File {
            val canonical = file.canonicalPath
            if (!canonical.startsWith("$canonicalOutDir${File.separator}") && canonical != canonicalOutDir) {
                throw SecurityException("Blocked output path outside target directory: ${file.name}")
            }
            return file
        }
        val candidate = ensureInside(File(outDir, "$cleanBase.$safeExt"))
        if (options.overwriteExisting || !candidate.exists()) {
            return candidate
        }
        var counter = 1
        while (counter < 10_000) {
            val numbered = ensureInside(File(outDir, "$cleanBase ($counter).$safeExt"))
            if (!numbered.exists()) return numbered
            counter++
        }
        return ensureInside(File(outDir, "${cleanBase}_${System.currentTimeMillis()}.$safeExt"))
    }

    // -------------------------------------------------------------------------
    // 1. Image Pipeline
    // -------------------------------------------------------------------------

    private fun decodeBitmap(file: File): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        val raw = BitmapFactory.decodeFile(file.absolutePath)
            ?: throw IllegalStateException("Could not decode image: ${file.name}")

        // Apply EXIF orientation on API < 28
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return raw
        }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    private fun transformBitmap(input: Bitmap, options: ConversionOptions): Bitmap {
        var current = input

        // Resize by maxDimensionPx or scalePercent
        val targetW: Int
        val targetH: Int
        if (options.maxDimensionPx > 0 && max(current.width, current.height) > options.maxDimensionPx) {
            val ratio = options.maxDimensionPx.toFloat() / max(current.width, current.height).toFloat()
            targetW = (current.width * ratio).roundToInt().coerceAtLeast(1)
            targetH = (current.height * ratio).roundToInt().coerceAtLeast(1)
        } else if (options.scalePercent != 100 && options.scalePercent in 10..200) {
            val ratio = options.scalePercent / 100f
            targetW = (current.width * ratio).roundToInt().coerceAtLeast(1)
            targetH = (current.height * ratio).roundToInt().coerceAtLeast(1)
        } else {
            targetW = current.width
            targetH = current.height
        }

        if (targetW != current.width || targetH != current.height) {
            val scaled = Bitmap.createScaledBitmap(current, targetW, targetH, true)
            if (scaled !== current) current.recycle()
            current = scaled
        }

        // Rotate / Flip
        val normRot = ((options.rotateDegrees % 360) + 360) % 360
        if (normRot != 0 || options.flipHorizontal || options.flipVertical) {
            val matrix = Matrix()
            if (normRot != 0) matrix.postRotate(normRot.toFloat())
            val sx = if (options.flipHorizontal) -1f else 1f
            val sy = if (options.flipVertical) -1f else 1f
            if (sx != 1f || sy != 1f) matrix.postScale(sx, sy)
            val transformed = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
            if (transformed !== current) current.recycle()
            current = transformed
        }

        // Grayscale
        if (options.grayscale) {
            val gray = Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(gray)
            val paint = Paint().apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            }
            canvas.drawBitmap(current, 0f, 0f, paint)
            current.recycle()
            current = gray
        }

        return current
    }

    private fun convertImageFile(source: File, outDir: File, options: ConversionOptions): List<File> {
        val raw = decodeBitmap(source)
        val bitmap = transformBitmap(raw, options)
        val base = baseNameWithoutExt(source)
        try {
            return when (options.targetFormat) {
                ConvertFormat.JPG -> {
                    val out = buildOutputFile(outDir, base, "jpg", options)
                    writeBitmapCompressed(bitmap, out, Bitmap.CompressFormat.JPEG, options.quality)
                    if (!options.stripMetadata) copyBasicExif(source, out)
                    listOf(out)
                }
                ConvertFormat.PNG -> {
                    val out = buildOutputFile(outDir, base, "png", options)
                    writeBitmapCompressed(bitmap, out, Bitmap.CompressFormat.PNG, 100)
                    listOf(out)
                }
                ConvertFormat.WEBP -> {
                    val out = buildOutputFile(outDir, base, "webp", options)
                    val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    writeBitmapCompressed(bitmap, out, fmt, options.quality)
                    listOf(out)
                }
                ConvertFormat.WEBP_LOSSLESS -> {
                    val out = buildOutputFile(outDir, base, "webp", options)
                    val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    writeBitmapCompressed(bitmap, out, fmt, 100)
                    listOf(out)
                }
                ConvertFormat.BMP -> {
                    val out = buildOutputFile(outDir, base, "bmp", options)
                    encodeBmp(bitmap, out)
                    listOf(out)
                }
                ConvertFormat.ICO -> {
                    val out = buildOutputFile(outDir, base, "ico", options)
                    encodeIco(bitmap, out)
                    listOf(out)
                }
                ConvertFormat.PDF -> {
                    val out = buildOutputFile(outDir, base, "pdf", options)
                    writeBitmapsToPdf(listOf(bitmap), out)
                    listOf(out)
                }
                else -> throw IllegalArgumentException("Cannot convert image to ${options.targetFormat.label}")
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun writeBitmapCompressed(bitmap: Bitmap, outFile: File, format: Bitmap.CompressFormat, quality: Int) {
        val safeQuality = quality.coerceIn(10, 100)
        // For JPEG, flatten transparency onto white background so transparent PNGs don't turn black
        val toWrite = if (format == Bitmap.CompressFormat.JPEG && bitmap.hasAlpha()) {
            val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flattened)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bitmap, 0f, 0f, null)
            flattened
        } else {
            bitmap
        }
        try {
            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                if (!toWrite.compress(format, safeQuality, bos)) {
                    throw IllegalStateException("Bitmap compression failed")
                }
            }
        } finally {
            if (toWrite !== bitmap) toWrite.recycle()
        }
    }

    private fun copyBasicExif(source: File, destJpg: File) {
        runCatching {
            val srcExif = ExifInterface(source.absolutePath)
            val dstExif = ExifInterface(destJpg.absolutePath)
            val tags = listOf(
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF
            )
            var copiedAny = false
            for (tag in tags) {
                val value = srcExif.getAttribute(tag)
                if (!value.isNullOrBlank()) {
                    dstExif.setAttribute(tag, value)
                    copiedAny = true
                }
            }
            if (copiedAny) dstExif.saveAttributes()
        }
    }

    /**
     * Pure-Kotlin 24-bit uncompressed BMP encoder (fast row-buffered writer).
     */
    internal fun encodeBmp(bitmap: Bitmap, outFile: File) {
        val w = bitmap.width
        val h = bitmap.height
        val rowStride = (w * 3 + 3) and 3.inv()
        val pixelDataSize = rowStride * h
        val fileSize = 54 + pixelDataSize

        val header = ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN).apply {
            // BITMAPFILEHEADER (14 bytes)
            put('B'.code.toByte())
            put('M'.code.toByte())
            putInt(fileSize)
            putShort(0)
            putShort(0)
            putInt(54)
            // BITMAPINFOHEADER (40 bytes)
            putInt(40)
            putInt(w)
            putInt(h)
            putShort(1)
            putShort(24)
            putInt(0)
            putInt(pixelDataSize)
            putInt(2835) // 72 DPI
            putInt(2835)
            putInt(0)
            putInt(0)
        }

        val pixels = IntArray(w)
        val rowBytes = ByteArray(rowStride)
        BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { out ->
            out.write(header.array())
            for (y in h - 1 downTo 0) {
                bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
                var pos = 0
                for (x in 0 until w) {
                    val px = pixels[x]
                    rowBytes[pos++] = (px and 0xFF).toByte()          // B
                    rowBytes[pos++] = ((px shr 8) and 0xFF).toByte()  // G
                    rowBytes[pos++] = ((px shr 16) and 0xFF).toByte() // R
                }
                while (pos < rowStride) rowBytes[pos++] = 0
                out.write(rowBytes)
            }
        }
    }

    /**
     * Pure-Kotlin Windows `.ico` encoder using PNG-in-ICO payload (up to 256×256).
     */
    internal fun encodeIco(bitmap: Bitmap, outFile: File) {
        val maxDim = max(bitmap.width, bitmap.height)
        val iconBmp = if (maxDim > 256) {
            val ratio = 256f / maxDim.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).roundToInt().coerceIn(1, 256),
                (bitmap.height * ratio).roundToInt().coerceIn(1, 256),
                true
            )
        } else {
            bitmap
        }
        try {
            val pngBuf = ByteArrayOutputStream()
            iconBmp.compress(Bitmap.CompressFormat.PNG, 100, pngBuf)
            val pngBytes = pngBuf.toByteArray()

            val header = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).apply {
                // ICONDIR (6 bytes)
                putShort(0)
                putShort(1) // ICO type
                putShort(1) // 1 image
                // ICONDIRENTRY (16 bytes)
                put(if (iconBmp.width >= 256) 0.toByte() else iconBmp.width.toByte())
                put(if (iconBmp.height >= 256) 0.toByte() else iconBmp.height.toByte())
                put(0) // color palette
                put(0) // reserved
                putShort(1) // color planes
                putShort(32) // bpp
                putInt(pngBytes.size)
                putInt(22) // offset
            }
            BufferedOutputStream(FileOutputStream(outFile)).use { out ->
                out.write(header.array())
                out.write(pngBytes)
            }
        } finally {
            if (iconBmp !== bitmap) iconBmp.recycle()
        }
    }

    private fun writeBitmapsToPdf(bitmaps: List<Bitmap>, outFile: File) {
        val doc = PdfDocument()
        try {
            bitmaps.forEachIndexed { idx, bmp ->
                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                val page = doc.startPage(pageInfo)
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(page)
            }
            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                doc.writeTo(bos)
            }
        } finally {
            doc.close()
        }
    }

    // -------------------------------------------------------------------------
    // 2. PDF Pipeline
    // -------------------------------------------------------------------------

    private fun convertPdfFile(source: File, outDir: File, options: ConversionOptions): List<File> {
        val base = baseNameWithoutExt(source)
        val pfd = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        try {
            val pagesToProcess = parsePageRange(options.pdfPageRange, renderer.pageCount)
            if (pagesToProcess.isEmpty()) throw IllegalStateException("PDF has no pages")

            return when (options.targetFormat) {
                ConvertFormat.PNG, ConvertFormat.JPG, ConvertFormat.WEBP -> {
                    val dpiScale = (options.pdfDpi.coerceIn(72, 300) / 72f)
                    val ext = options.targetFormat.extension
                    val compressFmt = when (options.targetFormat) {
                        ConvertFormat.PNG -> Bitmap.CompressFormat.PNG
                        ConvertFormat.JPG -> Bitmap.CompressFormat.JPEG
                        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            Bitmap.CompressFormat.WEBP_LOSSY
                        } else {
                            @Suppress("DEPRECATION")
                            Bitmap.CompressFormat.WEBP
                        }
                    }
                    val outputs = ArrayList<File>(pagesToProcess.size)
                    for (pageIdx in pagesToProcess) {
                        renderer.openPage(pageIdx).use { page ->
                            val w = (page.width * dpiScale).roundToInt().coerceAtLeast(1)
                            val h = (page.height * dpiScale).roundToInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val pageName = if (pagesToProcess.size == 1) base else "${base}_p${pageIdx + 1}"
                                val out = buildOutputFile(outDir, pageName, ext, options)
                                writeBitmapCompressed(bmp, out, compressFmt, options.quality)
                                outputs.add(out)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                    outputs
                }

                ConvertFormat.PDF_COMPRESS, ConvertFormat.PDF_SPLIT -> {
                    val dpi = if (options.targetFormat == ConvertFormat.PDF_COMPRESS) {
                        options.pdfDpi.coerceIn(72, 150)
                    } else {
                        options.pdfDpi.coerceIn(110, 200)
                    }
                    val dpiScale = dpi / 72f
                    val suffix = if (options.targetFormat == ConvertFormat.PDF_COMPRESS) "_compressed" else "_split"
                    val out = buildOutputFile(outDir, "$base$suffix", "pdf", options)
                    val doc = PdfDocument()
                    try {
                        pagesToProcess.forEachIndexed { outIdx, pageIdx ->
                            renderer.openPage(pageIdx).use { page ->
                                val w = (page.width * dpiScale).roundToInt().coerceAtLeast(1)
                                val h = (page.height * dpiScale).roundToInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                try {
                                    bmp.eraseColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                    // Re-encode via JPEG for real size reduction on PDF_COMPRESS
                                    val finalBmp = if (options.targetFormat == ConvertFormat.PDF_COMPRESS) {
                                        val baos = ByteArrayOutputStream()
                                        bmp.compress(Bitmap.CompressFormat.JPEG, options.quality.coerceIn(35, 85), baos)
                                        val bytes = baos.toByteArray()
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: bmp
                                    } else {
                                        bmp
                                    }
                                    try {
                                        val info = PdfDocument.PageInfo.Builder(page.width, page.height, outIdx + 1).create()
                                        val newPage = doc.startPage(info)
                                        val destRect = android.graphics.Rect(0, 0, page.width, page.height)
                                        newPage.canvas.drawBitmap(finalBmp, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
                                        doc.finishPage(newPage)
                                    } finally {
                                        if (finalBmp !== bmp) finalBmp.recycle()
                                    }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                        BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { doc.writeTo(it) }
                    } finally {
                        doc.close()
                    }
                    listOf(out)
                }

                ConvertFormat.CBZ -> {
                    val out = buildOutputFile(outDir, base, "cbz", options)
                    val dpiScale = (options.pdfDpi.coerceIn(72, 240) / 72f)
                    ZipOutputStream(BufferedOutputStream(FileOutputStream(out), 64 * 1024)).use { zos ->
                        zos.setLevel(options.zipCompressionLevel)
                        for (pageIdx in pagesToProcess) {
                            renderer.openPage(pageIdx).use { page ->
                                val w = (page.width * dpiScale).roundToInt().coerceAtLeast(1)
                                val h = (page.height * dpiScale).roundToInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                try {
                                    bmp.eraseColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val entryName = String.format(Locale.US, "page_%04d.jpg", pageIdx + 1)
                                    zos.putNextEntry(ZipEntry(entryName))
                                    bmp.compress(Bitmap.CompressFormat.JPEG, options.quality.coerceIn(50, 95), zos)
                                    zos.closeEntry()
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                    listOf(out)
                }

                else -> throw IllegalArgumentException("Unsupported PDF target: ${options.targetFormat.label}")
            }
        } finally {
            renderer.close()
            pfd.close()
        }
    }

    private fun mergeIntoSinglePdf(files: List<File>, options: ConversionOptions): ConversionItemResult {
        val t0 = System.currentTimeMillis()
        val totalIn = files.sumOf { if (it.isFile) it.length() else 0L }
        return try {
            val outDir = resolveOutputDirectory(files.first(), options)
            if (!outDir.exists()) outDir.mkdirs()
            val base = "${baseNameWithoutExt(files.first())}_merged"
            val out = buildOutputFile(outDir, base, "pdf", options)
            val doc = PdfDocument()
            var pageNum = 1
            try {
                for (file in files) {
                    val ext = extensionOf(file.path)
                    if (ext in IMAGE_EXTS) {
                        val raw = decodeBitmap(file)
                        val bmp = transformBitmap(raw, options)
                        try {
                            val info = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, pageNum++).create()
                            val page = doc.startPage(info)
                            page.canvas.drawColor(Color.WHITE)
                            page.canvas.drawBitmap(bmp, 0f, 0f, null)
                            doc.finishPage(page)
                        } finally {
                            bmp.recycle()
                        }
                    } else if (ext in PDF_EXTS) {
                        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        val renderer = PdfRenderer(pfd)
                        val scale = options.pdfDpi.coerceIn(100, 200) / 72f
                        try {
                            for (i in 0 until renderer.pageCount) {
                                renderer.openPage(i).use { p ->
                                    val w = (p.width * scale).roundToInt().coerceAtLeast(1)
                                    val h = (p.height * scale).roundToInt().coerceAtLeast(1)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    try {
                                        bmp.eraseColor(Color.WHITE)
                                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                        val info = PdfDocument.PageInfo.Builder(p.width, p.height, pageNum++).create()
                                        val outPage = doc.startPage(info)
                                        outPage.canvas.drawBitmap(
                                            bmp,
                                            null,
                                            android.graphics.Rect(0, 0, p.width, p.height),
                                            Paint(Paint.FILTER_BITMAP_FLAG)
                                        )
                                        doc.finishPage(outPage)
                                    } finally {
                                        bmp.recycle()
                                    }
                                }
                            }
                        } finally {
                            renderer.close()
                            pfd.close()
                        }
                    }
                }
                BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { doc.writeTo(it) }
            } finally {
                doc.close()
            }
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files merged",
                outputPaths = listOf(out.absolutePath),
                inputBytes = totalIn,
                outputBytes = out.length(),
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = true,
                message = out.name
            )
        } catch (t: Throwable) {
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files",
                outputPaths = emptyList(),
                inputBytes = totalIn,
                outputBytes = 0L,
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = false,
                message = t.message ?: "PDF merge failed"
            )
        }
    }

    private fun convertCbzToPdf(source: File, outDir: File, options: ConversionOptions): File {
        val out = buildOutputFile(outDir, baseNameWithoutExt(source), "pdf", options)
        val doc = PdfDocument()
        try {
            ZipFile(source).use { zip ->
                val imageEntries = zip.entries().asSequence()
                    .filter { !it.isDirectory && extensionOf(it.name) in IMAGE_EXTS }
                    .sortedBy { it.name.lowercase(Locale.ROOT) }
                    .toList()
                if (imageEntries.isEmpty()) throw IllegalStateException("No images found in archive")
                imageEntries.forEachIndexed { idx, entry ->
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@forEachIndexed
                    try {
                        val info = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                        val page = doc.startPage(info)
                        page.canvas.drawColor(Color.WHITE)
                        page.canvas.drawBitmap(bmp, 0f, 0f, null)
                        doc.finishPage(page)
                    } finally {
                        bmp.recycle()
                    }
                }
            }
            BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return out
    }

    // -------------------------------------------------------------------------
    // 3. Hardware-Accelerated Audio & Video Pipeline
    // -------------------------------------------------------------------------

    private fun convertMediaFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): List<File> {
        val base = baseNameWithoutExt(source)
        return when (options.targetFormat) {
            ConvertFormat.MP4_REMUX -> {
                val out = buildOutputFile(outDir, base, "mp4", options)
                remuxContainer(source, out, audioOnly = false)
                listOf(out)
            }
            ConvertFormat.M4A -> {
                val out = buildOutputFile(outDir, base, "m4a", options)
                // Try zero-reencode fast AAC remux first; fall back to hardware MediaCodec transcode
                val remuxed = runCatching { remuxContainer(source, out, audioOnly = true) }.isSuccess
                if (!remuxed || out.length() == 0L) {
                    out.delete()
                    transcodeAudioToAacM4a(source, out, options.audioBitrateKbps)
                }
                listOf(out)
            }
            ConvertFormat.WAV -> {
                val out = buildOutputFile(outDir, base, "wav", options)
                decodeAudioToWav(source, out)
                listOf(out)
            }
            ConvertFormat.VIDEO_FRAME_JPG, ConvertFormat.VIDEO_FRAME_PNG -> {
                val fmt = if (options.targetFormat == ConvertFormat.VIDEO_FRAME_PNG) {
                    Bitmap.CompressFormat.PNG
                } else {
                    Bitmap.CompressFormat.JPEG
                }
                val ext = options.targetFormat.extension
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(source.absolutePath)
                    val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(0L)
                        ?: throw IllegalStateException("Could not extract video frame")
                    try {
                        val out = buildOutputFile(outDir, "${base}_frame", ext, options)
                        writeBitmapCompressed(frame, out, fmt, options.quality)
                        listOf(out)
                    } finally {
                        frame.recycle()
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }
            else -> throw IllegalArgumentException("Unsupported media conversion: .$srcExt → ${options.targetFormat.label}")
        }
    }

    /**
     * Zero-reencode container remux / audio extraction via MediaExtractor + MediaMuxer.
     * Runs at raw storage I/O speed!
     */
    private fun remuxContainer(source: File, outFile: File, audioOnly: Boolean) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(source.absolutePath)
            val trackMap = LinkedHashMap<Int, Int>()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val include = if (audioOnly) {
                    mime == MediaFormat.MIMETYPE_AUDIO_AAC
                } else {
                    mime.startsWith("video/") || mime.startsWith("audio/")
                }
                if (include) {
                    val dstTrack = muxer.addTrack(format)
                    trackMap[i] = dstTrack
                    extractor.selectTrack(i)
                }
            }
            if (trackMap.isEmpty()) {
                throw IllegalStateException(
                    if (audioOnly) "No direct AAC audio track to remux" else "No compatible video/audio tracks found"
                )
            }

            // Preserve rotation hint if present on video
            if (!audioOnly) {
                val retriever = MediaMetadataRetriever()
                runCatching {
                    retriever.setDataSource(source.absolutePath)
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
                    if (rot != null) muxer.setOrientationHint(rot)
                }
                runCatching { retriever.release() }
            }

            muxer.start()
            val buffer = ByteBuffer.allocateDirect(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = trackMap[srcTrack]
                if (dstTrack != null) {
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(dstTrack, buffer, info)
                }
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Decodes any Android-supported audio/video track to 16-bit PCM WAV via hardware MediaCodec.
     */
    private fun decodeAudioToWav(source: File, outFile: File) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(source.absolutePath)
            var audioTrack = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrack < 0 || inputFormat == null) {
                throw IllegalStateException("No audio track found in ${source.name}")
            }
            extractor.selectTrack(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            val pcmTemp = File(outFile.parentFile, ".${outFile.name}.pcm.tmp")
            var totalPcmBytes = 0L
            try {
                BufferedOutputStream(FileOutputStream(pcmTemp), 64 * 1024).use { pcmOut ->
                    val info = MediaCodec.BufferInfo()
                    var inputDone = false
                    var outputDone = false
                    while (!outputDone) {
                        if (!inputDone) {
                            val inIdx = decoder.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inBuf = decoder.getInputBuffer(inIdx)!!
                                val read = extractor.readSampleData(inBuf, 0)
                                if (read < 0) {
                                    decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    decoder.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        val outIdx = decoder.dequeueOutputBuffer(info, 10_000L)
                        when {
                            outIdx >= 0 -> {
                                if (info.size > 0) {
                                    val outBuf = decoder.getOutputBuffer(outIdx)!!
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val chunk = ByteArray(info.size)
                                    outBuf.get(chunk)
                                    pcmOut.write(chunk)
                                    totalPcmBytes += chunk.size
                                }
                                decoder.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFmt = decoder.outputFormat
                                if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                }
                                if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                            }
                        }
                    }
                }
                writeWavWithHeader(pcmTemp, outFile, totalPcmBytes, sampleRate, channels)
            } finally {
                pcmTemp.delete()
            }
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    internal fun writeWavHeader(out: OutputStream, pcmDataBytes: Long, sampleRate: Int, channels: Int, bitsPerSample: Int = 16) {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val dataSize = pcmDataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val riffSize = (36 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        out.write(header.array())
    }

    private fun writeWavWithHeader(pcmFile: File, wavFile: File, pcmBytes: Long, sampleRate: Int, channels: Int) {
        BufferedOutputStream(FileOutputStream(wavFile), 64 * 1024).use { out ->
            writeWavHeader(out, pcmBytes, sampleRate, channels)
            BufferedInputStream(FileInputStream(pcmFile), 64 * 1024).use { inp ->
                inp.copyTo(out, 64 * 1024)
            }
        }
    }

    /**
     * Hardware MediaCodec decode -> AAC-LC encode -> M4A muxer.
     */
    private fun transcodeAudioToAacM4a(source: File, outFile: File, bitrateKbps: Int) {
        val wavTemp = File(outFile.parentFile, ".${outFile.name}.wav.tmp")
        try {
            decodeAudioToWav(source, wavTemp)
            // Read WAV header parameters
            val header = ByteArray(44)
            FileInputStream(wavTemp).use { it.read(header) }
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt().coerceIn(1, 2)
            val sampleRate = bb.getInt(24).coerceIn(8000, 96000)

            val encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps.coerceIn(64, 320) * 1000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }

            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            var muxer: MediaMuxer? = null
            try {
                encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var muxerTrack = -1
                var muxerStarted = false

                val pcmStream = BufferedInputStream(FileInputStream(wavTemp), 64 * 1024)
                pcmStream.skip(44L)
                val readChunk = ByteArray(8192)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var totalSamples = 0L
                val bytesPerFrame = channels * 2

                pcmStream.use { inp ->
                    while (!outputDone) {
                        if (!inputDone) {
                            val inIdx = encoder.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inBuf = encoder.getInputBuffer(inIdx)!!
                                inBuf.clear()
                                val maxRead = min(readChunk.size, inBuf.remaining())
                                val n = inp.read(readChunk, 0, maxRead)
                                if (n < 0) {
                                    encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    inBuf.put(readChunk, 0, n)
                                    val ptsUs = (totalSamples * 1_000_000L) / sampleRate
                                    totalSamples += n / bytesPerFrame
                                    encoder.queueInputBuffer(inIdx, 0, n, ptsUs, 0)
                                }
                            }
                        }

                        val outIdx = encoder.dequeueOutputBuffer(info, 10_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                muxerTrack = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            outIdx >= 0 -> {
                                val outBuf = encoder.getOutputBuffer(outIdx)!!
                                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxerStarted) {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    muxer.writeSampleData(muxerTrack, outBuf, info)
                                }
                                encoder.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            }
                        }
                    }
                }
                if (muxerStarted) muxer.stop()
            } finally {
                runCatching { encoder.stop() }
                runCatching { encoder.release() }
                runCatching { muxer?.release() }
            }
        } finally {
            wavTemp.delete()
        }
    }

    // -------------------------------------------------------------------------
    // 4. Documents & Subtitles Pipeline
    // -------------------------------------------------------------------------

    private fun extractDocumentText(source: File, srcExt: String): String {
        return when (srcExt) {
            "html", "htm" -> Jsoup.parse(source, "UTF-8").text()
            "rtf" -> stripRtfToText(source.readText(Charsets.UTF_8))
            "docx" -> extractXmlTextFromZip(source, "word/document.xml", paragraphTag = "w:p")
            "odt" -> extractXmlTextFromZip(source, "content.xml", paragraphTag = "text:p")
            "epub" -> extractEpubText(source)
            else -> source.readText(Charsets.UTF_8)
        }
    }

    internal fun stripRtfToText(rtf: String): String {
        val noGroups = rtf
            .replace(Regex("\\{\\\\\\*[^{}]*\\}"), "")
            .replace(Regex("\\\\par[d]?\\b"), "\n")
            .replace(Regex("\\\\line\\b"), "\n")
            .replace(Regex("\\\\tab\\b"), "\t")
            .replace(Regex("\\\\'[0-9a-fA-F]{2}")) { m ->
                val code = m.value.substring(2).toIntOrNull(16) ?: 32
                code.toChar().toString()
            }
            .replace(Regex("\\\\[a-zA-Z]+-?\\d* ?"), "")
            .replace("{", "")
            .replace("}", "")
        return noGroups.lines().joinToString("\n") { it.trimEnd() }.trim()
    }

    private fun extractXmlTextFromZip(source: File, entryPath: String, paragraphTag: String): String {
        ZipFile(source).use { zip ->
            val entry = zip.getEntry(entryPath) ?: throw IllegalStateException("Missing $entryPath in ${source.name}")
            val xml = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val doc = Jsoup.parse(xml, "", Parser.xmlParser())
            val paragraphs = doc.select(paragraphTag.replace(":", "|"))
            if (paragraphs.isNotEmpty()) {
                return paragraphs.joinToString("\n") { it.text() }.trim()
            }
            return doc.text().trim()
        }
    }

    private fun extractEpubText(source: File): String {
        val sb = StringBuilder()
        ZipFile(source).use { zip ->
            val htmlEntries = zip.entries().asSequence()
                .filter { !it.isDirectory && (it.name.endsWith(".xhtml", true) || it.name.endsWith(".html", true) || it.name.endsWith(".htm", true)) }
                .sortedBy { it.name }
                .toList()
            for (entry in htmlEntries) {
                val html = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val text = Jsoup.parse(html).text().trim()
                if (text.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    sb.append(text)
                }
            }
        }
        return sb.toString()
    }

    private fun convertDocumentFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = baseNameWithoutExt(source)
        val plainText = extractDocumentText(source, srcExt)
        val title = base

        return when (options.targetFormat) {
            ConvertFormat.TXT -> {
                val out = buildOutputFile(outDir, base, "txt", options)
                out.writeText(plainText, Charsets.UTF_8)
                out
            }
            ConvertFormat.MD -> {
                val out = buildOutputFile(outDir, base, "md", options)
                val md = if (srcExt == "html" || srcExt == "htm") htmlToMarkdown(source.readText(Charsets.UTF_8)) else plainText
                out.writeText(md, Charsets.UTF_8)
                out
            }
            ConvertFormat.HTML -> {
                val out = buildOutputFile(outDir, base, "html", options)
                val bodyHtml = if (srcExt == "md" || srcExt == "markdown") {
                    markdownToHtmlBody(source.readText(Charsets.UTF_8))
                } else {
                    plainText.split("\n\n").joinToString("\n") { para ->
                        "<p>${escapeHtml(para).replace("\n", "<br>")}</p>"
                    }
                }
                out.writeText(wrapStandaloneHtml(title, bodyHtml), Charsets.UTF_8)
                out
            }
            ConvertFormat.RTF -> {
                val out = buildOutputFile(outDir, base, "rtf", options)
                out.writeText(textToRtf(plainText), Charsets.UTF_8)
                out
            }
            ConvertFormat.DOCX -> {
                val out = buildOutputFile(outDir, base, "docx", options)
                writeMinimalDocx(plainText, out)
                out
            }
            ConvertFormat.PDF -> {
                val out = buildOutputFile(outDir, base, "pdf", options)
                writeTextToPdf(title, plainText, out)
                out
            }
            else -> throw IllegalArgumentException("Unsupported document target: ${options.targetFormat.label}")
        }
    }

    internal fun htmlToMarkdown(html: String): String {
        val doc = Jsoup.parse(html)
        val sb = StringBuilder()
        for (el in doc.body().children()) {
            when (el.tagName().lowercase(Locale.ROOT)) {
                "h1" -> sb.append("# ").append(el.text()).append("\n\n")
                "h2" -> sb.append("## ").append(el.text()).append("\n\n")
                "h3" -> sb.append("### ").append(el.text()).append("\n\n")
                "ul", "ol" -> {
                    el.select("li").forEach { li -> sb.append("- ").append(li.text()).append("\n") }
                    sb.append("\n")
                }
                "pre", "code" -> sb.append("```\n").append(el.text()).append("\n```\n\n")
                else -> {
                    val txt = el.text().trim()
                    if (txt.isNotEmpty()) sb.append(txt).append("\n\n")
                }
            }
        }
        return sb.toString().trim().ifEmpty { doc.text() }
    }

    internal fun markdownToHtmlBody(md: String): String {
        val sb = StringBuilder()
        for (line in md.lines()) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("### ") -> sb.append("<h3>").append(escapeHtml(trimmed.drop(4))).append("</h3>\n")
                trimmed.startsWith("## ") -> sb.append("<h2>").append(escapeHtml(trimmed.drop(3))).append("</h2>\n")
                trimmed.startsWith("# ") -> sb.append("<h1>").append(escapeHtml(trimmed.drop(2))).append("</h1>\n")
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> sb.append("<p>&bull; ").append(escapeHtml(trimmed.drop(2))).append("</p>\n")
                trimmed.isEmpty() -> sb.append("<br>\n")
                else -> sb.append("<p>").append(escapeHtml(line)).append("</p>\n")
            }
        }
        return sb.toString()
    }

    private fun wrapStandaloneHtml(title: String, bodyHtml: String): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <meta charset="UTF-8">
        <meta name="viewport" content="width=device-width, initial-scale=1.0">
        <title>${escapeHtml(title)}</title>
        <style>
          body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; max-width: 860px; margin: 32px auto; padding: 0 20px; line-height: 1.6; color: #1a1a1a; background: #fff; }
          table { border-collapse: collapse; width: 100%; margin: 16px 0; font-size: 14px; }
          th, td { border: 1px solid #d4d4d4; padding: 8px 10px; text-align: left; }
          th { background: #f2f2f2; font-weight: 600; }
          pre { background: #f5f5f5; padding: 12px; border-radius: 8px; overflow-x: auto; }
        </style>
        </head>
        <body>
        $bodyHtml
        </body>
        </html>
    """.trimIndent()

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    internal fun textToRtf(text: String): String {
        val sb = StringBuilder("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Arial;}}\\fs22 ")
        for (ch in text) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '{' -> sb.append("\\{")
                '}' -> sb.append("\\}")
                '\n' -> sb.append("\\par\n")
                '\r' -> Unit
                else -> if (ch.code < 128) sb.append(ch) else sb.append("\\u${ch.code}?")
            }
        }
        sb.append("}")
        return sb.toString()
    }

    /**
     * Generates a valid OpenXML `.docx` document without any external dependencies.
     */
    internal fun writeMinimalDocx(text: String, outFile: File) {
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
        """.trimIndent()

        val rels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val bodyXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
            for (line in text.lines()) {
                append("<w:p><w:r><w:t xml:space=\"preserve\">")
                append(escapeHtml(line))
                append("</w:t></w:r></w:p>")
            }
            append("</w:body></w:document>")
        }

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
            fun putText(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            putText("[Content_Types].xml", contentTypes)
            putText("_rels/.rels", rels)
            putText("word/document.xml", bodyXml)
        }
    }

    private fun writeTextToPdf(title: String, text: String, outFile: File) {
        val pageWidth = 595 // A4 @ 72 DPI
        val pageHeight = 842
        val margin = 42
        val contentWidth = pageWidth - margin * 2
        val contentHeight = pageHeight - margin * 2

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
        }
        val fullText = if (title.isNotBlank()) "$title\n\n$text" else text
        val layout = StaticLayout.Builder.obtain(fullText, 0, fullText.length, paint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.15f)
            .build()

        val doc = PdfDocument()
        try {
            var currentLine = 0
            var pageNum = 1
            while (currentLine < layout.lineCount) {
                val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum++).create()
                val page = doc.startPage(info)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val pageTopY = layout.getLineTop(currentLine)
                var endLine = currentLine
                while (endLine < layout.lineCount && (layout.getLineBottom(endLine) - pageTopY) <= contentHeight) {
                    endLine++
                }
                if (endLine == currentLine) endLine++

                canvas.save()
                canvas.translate(margin.toFloat(), (margin - pageTopY).toFloat())
                canvas.clipRect(0, pageTopY, contentWidth, layout.getLineBottom(endLine - 1))
                layout.draw(canvas)
                canvas.restore()
                doc.finishPage(page)
                currentLine = endLine
            }
            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun convertSubtitleFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = baseNameWithoutExt(source)
        val raw = source.readText(Charsets.UTF_8)
        return when (options.targetFormat) {
            ConvertFormat.VTT -> {
                val out = buildOutputFile(outDir, base, "vtt", options)
                val body = if (srcExt == "srt") {
                    raw.replace(Regex("(\\d{2}:\\d{2}:\\d{2}),(\\d{3})"), "$1.$2")
                } else {
                    raw.removePrefix("WEBVTT").trimStart()
                }
                out.writeText("WEBVTT\n\n$body", Charsets.UTF_8)
                out
            }
            ConvertFormat.SRT -> {
                val out = buildOutputFile(outDir, base, "srt", options)
                val cleaned = raw.removePrefix("WEBVTT").trimStart()
                    .replace(Regex("(\\d{2}:\\d{2}:\\d{2})\\.(\\d{3})"), "$1,$2")
                out.writeText(cleaned, Charsets.UTF_8)
                out
            }
            ConvertFormat.TXT -> {
                val out = buildOutputFile(outDir, base, "txt", options)
                val plain = raw.lines()
                    .filter { line ->
                        val t = line.trim()
                        t.isNotEmpty() && t != "WEBVTT" && !t.matches(Regex("^\\d+$")) && !t.contains("-->")
                    }
                    .joinToString("\n")
                out.writeText(plain, Charsets.UTF_8)
                out
            }
            ConvertFormat.HTML -> {
                val out = buildOutputFile(outDir, base, "html", options)
                out.writeText(wrapStandaloneHtml(base, "<pre>${escapeHtml(raw)}</pre>"), Charsets.UTF_8)
                out
            }
            ConvertFormat.PDF -> {
                val out = buildOutputFile(outDir, base, "pdf", options)
                writeTextToPdf(base, raw, out)
                out
            }
            else -> throw IllegalArgumentException("Unsupported subtitle target: ${options.targetFormat.label}")
        }
    }

    // -------------------------------------------------------------------------
    // 5. Structured Data Pipeline (JSON / CSV / TSV / XML / YAML / XLSX)
    // -------------------------------------------------------------------------

    internal data class TabularData(
        val headers: List<String>,
        val rows: List<List<String>>
    )

    internal fun parseStructuredData(source: File, srcExt: String): TabularData {
        return when (srcExt) {
            "csv" -> parseDelimited(source.readText(Charsets.UTF_8), ',')
            "tsv" -> parseDelimited(source.readText(Charsets.UTF_8), '\t')
            "json" -> parseJsonToTable(source.readText(Charsets.UTF_8))
            "xml" -> parseXmlToTable(source.readText(Charsets.UTF_8))
            "yaml", "yml", "ini", "properties" -> parseKeyValueToTable(source.readText(Charsets.UTF_8))
            "xlsx" -> parseXlsxToTable(source)
            else -> parseDelimited(source.readText(Charsets.UTF_8), ',')
        }
    }

    internal fun parseDelimited(text: String, delimiter: Char): TabularData {
        val parsedRows = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(ch)
                    }
                }
                ch == '"' -> inQuotes = true
                ch == delimiter -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                }
                ch == '\r' -> Unit
                ch == '\n' -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                    if (currentRow.any { it.isNotEmpty() }) parsedRows.add(currentRow.toList())
                    currentRow.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            parsedRows.add(currentRow.toList())
        }
        if (parsedRows.isEmpty()) return TabularData(emptyList(), emptyList())
        val headers = parsedRows.first()
        val rows = parsedRows.drop(1)
        return TabularData(headers, rows)
    }

    private fun parseJsonToTable(text: String): TabularData {
        val trimmed = text.trim()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            val headerSet = LinkedHashSet<String>()
            val objs = ArrayList<JSONObject>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                if (obj != null) {
                    objs.add(obj)
                    obj.keys().forEach { headerSet.add(it) }
                } else {
                    headerSet.add("value")
                    objs.add(JSONObject().put("value", arr.opt(i)?.toString() ?: ""))
                }
            }
            val headers = headerSet.toList()
            val rows = objs.map { obj -> headers.map { h -> obj.opt(h)?.toString() ?: "" } }
            return TabularData(headers, rows)
        } else {
            val obj = JSONObject(trimmed)
            val rows = ArrayList<List<String>>()
            obj.keys().forEach { k -> rows.add(listOf(k, obj.opt(k)?.toString() ?: "")) }
            return TabularData(listOf("key", "value"), rows)
        }
    }

    private fun parseXmlToTable(xml: String): TabularData {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val root = doc.children().firstOrNull() ?: return TabularData(emptyList(), emptyList())
        val children = root.children()
        if (children.isEmpty()) return TabularData(listOf(root.tagName()), listOf(listOf(root.text())))
        val headerSet = LinkedHashSet<String>()
        for (item in children) {
            if (item.children().isNotEmpty()) {
                item.children().forEach { headerSet.add(it.tagName()) }
            } else {
                headerSet.add(item.tagName())
            }
        }
        val headers = headerSet.toList()
        val rows = children.map { item ->
            if (item.children().isNotEmpty()) {
                headers.map { h -> item.selectFirst(h)?.text() ?: "" }
            } else {
                headers.map { h -> if (item.tagName() == h) item.text() else "" }
            }
        }
        return TabularData(headers, rows)
    }

    private fun parseKeyValueToTable(text: String): TabularData {
        val rows = ArrayList<List<String>>()
        for (line in text.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) continue
            val sep = trimmed.indexOf(':').takeIf { it > 0 } ?: trimmed.indexOf('=').takeIf { it > 0 }
            if (sep != null) {
                rows.add(listOf(trimmed.substring(0, sep).trim(), trimmed.substring(sep + 1).trim()))
            }
        }
        return TabularData(listOf("key", "value"), rows)
    }

    private fun parseXlsxToTable(source: File): TabularData {
        ZipFile(source).use { zip ->
            val sharedStrings = ArrayList<String>()
            zip.getEntry("xl/sharedStrings.xml")?.let { ssEntry ->
                val ssXml = zip.getInputStream(ssEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val ssDoc = Jsoup.parse(ssXml, "", Parser.xmlParser())
                for (si in ssDoc.select("si")) {
                    sharedStrings.add(si.text())
                }
            }
            val sheetEntry = zip.getEntry("xl/worksheets/sheet1.xml")
                ?: zip.entries().asSequence().firstOrNull { it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
                ?: throw IllegalStateException("No worksheet found in XLSX")
            val sheetXml = zip.getInputStream(sheetEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val doc = Jsoup.parse(sheetXml, "", Parser.xmlParser())
            val allRows = ArrayList<List<String>>()
            for (rowEl in doc.select("row")) {
                val cells = rowEl.select("c").map { c ->
                    val type = c.attr("t")
                    val v = c.selectFirst("v")?.text() ?: c.selectFirst("is")?.text() ?: ""
                    if (type == "s") {
                        val idx = v.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else v
                    } else {
                        v
                    }
                }
                if (cells.isNotEmpty()) allRows.add(cells)
            }
            if (allRows.isEmpty()) return TabularData(emptyList(), emptyList())
            return TabularData(allRows.first(), allRows.drop(1))
        }
    }

    private fun convertDataFile(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = baseNameWithoutExt(source)
        val table = parseStructuredData(source, srcExt)

        return when (options.targetFormat) {
            ConvertFormat.JSON -> {
                val out = buildOutputFile(outDir, base, "json", options)
                val arr = JSONArray()
                for (row in table.rows) {
                    val obj = JSONObject()
                    table.headers.forEachIndexed { idx, h ->
                        obj.put(h, row.getOrElse(idx) { "" })
                    }
                    arr.put(obj)
                }
                out.writeText(arr.toString(2), Charsets.UTF_8)
                out
            }
            ConvertFormat.CSV -> {
                val out = buildOutputFile(outDir, base, "csv", options)
                out.writeText(serializeDelimited(table, ','), Charsets.UTF_8)
                out
            }
            ConvertFormat.TSV -> {
                val out = buildOutputFile(outDir, base, "tsv", options)
                out.writeText(serializeDelimited(table, '\t'), Charsets.UTF_8)
                out
            }
            ConvertFormat.XML -> {
                val out = buildOutputFile(outDir, base, "xml", options)
                val xml = buildString {
                    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<records>\n")
                    for (row in table.rows) {
                        append("  <record>\n")
                        table.headers.forEachIndexed { idx, h ->
                            val tag = h.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "col_$idx" }
                            append("    <$tag>${escapeHtml(row.getOrElse(idx) { "" })}</$tag>\n")
                        }
                        append("  </record>\n")
                    }
                    append("</records>\n")
                }
                out.writeText(xml, Charsets.UTF_8)
                out
            }
            ConvertFormat.YAML -> {
                val out = buildOutputFile(outDir, base, "yaml", options)
                val yaml = buildString {
                    for (row in table.rows) {
                        table.headers.forEachIndexed { idx, h ->
                            val prefix = if (idx == 0) "- " else "  "
                            val value = row.getOrElse(idx) { "" }
                            val quoted = if (value.contains(':') || value.contains('#') || value.contains('\n')) {
                                "\"${value.replace("\"", "\\\"")}\""
                            } else {
                                value
                            }
                            append("$prefix$h: $quoted\n")
                        }
                    }
                }
                out.writeText(yaml, Charsets.UTF_8)
                out
            }
            ConvertFormat.MD -> {
                val out = buildOutputFile(outDir, base, "md", options)
                val md = buildString {
                    if (table.headers.isNotEmpty()) {
                        append("| ").append(table.headers.joinToString(" | ")).append(" |\n")
                        append("| ").append(table.headers.joinToString(" | ") { "---" }).append(" |\n")
                        for (row in table.rows) {
                            val padded = table.headers.indices.map { i -> row.getOrElse(i) { "" }.replace("|", "\\|") }
                            append("| ").append(padded.joinToString(" | ")).append(" |\n")
                        }
                    }
                }
                out.writeText(md, Charsets.UTF_8)
                out
            }
            ConvertFormat.HTML -> {
                val out = buildOutputFile(outDir, base, "html", options)
                val htmlTable = buildString {
                    append("<table><thead><tr>")
                    table.headers.forEach { append("<th>${escapeHtml(it)}</th>") }
                    append("</tr></thead><tbody>")
                    for (row in table.rows) {
                        append("<tr>")
                        table.headers.indices.forEach { i -> append("<td>${escapeHtml(row.getOrElse(i) { "" })}</td>") }
                        append("</tr>")
                    }
                    append("</tbody></table>")
                }
                out.writeText(wrapStandaloneHtml(base, htmlTable), Charsets.UTF_8)
                out
            }
            ConvertFormat.TXT -> {
                val out = buildOutputFile(outDir, base, "txt", options)
                out.writeText(serializeDelimited(table, '\t'), Charsets.UTF_8)
                out
            }
            ConvertFormat.PDF -> {
                val out = buildOutputFile(outDir, base, "pdf", options)
                writeTextToPdf(base, serializeDelimited(table, '\t'), out)
                out
            }
            else -> throw IllegalArgumentException("Unsupported data target: ${options.targetFormat.label}")
        }
    }

    private fun serializeDelimited(table: TabularData, delimiter: Char): String {
        fun esc(v: String): String {
            return if (delimiter == ',' && (v.contains(',') || v.contains('"') || v.contains('\n'))) {
                "\"${v.replace("\"", "\"\"")}\""
            } else {
                v.replace('\n', ' ')
            }
        }
        return buildString {
            if (table.headers.isNotEmpty()) {
                append(table.headers.joinToString(delimiter.toString()) { esc(it) }).append('\n')
            }
            for (row in table.rows) {
                append(table.headers.indices.joinToString(delimiter.toString()) { i -> esc(row.getOrElse(i) { "" }) })
                append('\n')
            }
        }
    }

    // -------------------------------------------------------------------------
    // 6. Archives & Base64 Pipeline (ZIP / TAR / TAR.GZ / GZ / CBZ)
    // -------------------------------------------------------------------------

    private fun convertToBase64(source: File, outDir: File, options: ConversionOptions): File {
        val out = buildOutputFile(outDir, "${baseNameWithoutExt(source)}_b64", "txt", options)
        val bytes = source.readBytes()
        val encoded = Base64.getEncoder().encodeToString(bytes)
        out.writeText(encoded, Charsets.UTF_8)
        return out
    }

    private fun compressSingleGzip(source: File, outDir: File, options: ConversionOptions): File {
        val out = buildOutputFile(outDir, source.name, "gz", options)
        BufferedInputStream(FileInputStream(source), 64 * 1024).use { inp ->
            GZIPOutputStream(BufferedOutputStream(FileOutputStream(out), 64 * 1024)).use { gzos ->
                inp.copyTo(gzos, 64 * 1024)
            }
        }
        return out
    }

    private fun packSingleToArchive(source: File, outDir: File, options: ConversionOptions): File {
        val base = baseNameWithoutExt(source)
        return when (options.targetFormat) {
            ConvertFormat.ZIP, ConvertFormat.CBZ -> {
                val out = buildOutputFile(outDir, base, options.targetFormat.extension, options)
                writeZipArchive(listOf(source), out, options.zipCompressionLevel)
                out
            }
            ConvertFormat.TAR -> {
                val out = buildOutputFile(outDir, base, "tar", options)
                writeTarArchive(listOf(source), out, gzip = false)
                out
            }
            ConvertFormat.TAR_GZ -> {
                val out = buildOutputFile(outDir, base, "tar.gz", options)
                writeTarArchive(listOf(source), out, gzip = true)
                out
            }
            else -> throw IllegalArgumentException("Unsupported archive format: ${options.targetFormat.label}")
        }
    }

    private fun packFilesToArchive(files: List<File>, options: ConversionOptions): ConversionItemResult {
        val t0 = System.currentTimeMillis()
        val totalIn = files.sumOf { if (it.isFile) it.length() else 0L }
        return try {
            val outDir = resolveOutputDirectory(files.first(), options)
            if (!outDir.exists()) outDir.mkdirs()
            val base = if (files.size == 1) baseNameWithoutExt(files.first()) else "${baseNameWithoutExt(files.first())}_bundle"
            val out = buildOutputFile(outDir, base, options.targetFormat.extension, options)
            when (options.targetFormat) {
                ConvertFormat.ZIP, ConvertFormat.CBZ -> writeZipArchive(files, out, options.zipCompressionLevel)
                ConvertFormat.TAR -> writeTarArchive(files, out, gzip = false)
                ConvertFormat.TAR_GZ -> writeTarArchive(files, out, gzip = true)
                else -> throw IllegalArgumentException("Unsupported bundle archive format: ${options.targetFormat.label}")
            }
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files packed",
                outputPaths = listOf(out.absolutePath),
                inputBytes = totalIn,
                outputBytes = out.length(),
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = true,
                message = out.name
            )
        } catch (t: Throwable) {
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files",
                outputPaths = emptyList(),
                inputBytes = totalIn,
                outputBytes = 0L,
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = false,
                message = t.message ?: "Archive packing failed"
            )
        }
    }

    private fun repackArchive(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = baseNameWithoutExt(source)
        val out = buildOutputFile(outDir, base, options.targetFormat.extension, options)
        val tempDir = File(outDir, ".repack_${System.nanoTime()}").apply { mkdirs() }
        try {
            // Extract source archive into tempDir
            if (srcExt == "zip" || srcExt == "cbz") {
                ZipFile(source).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val target = File(tempDir, entry.name)
                        if (!target.canonicalPath.startsWith(tempDir.canonicalPath)) continue
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { inp ->
                                BufferedOutputStream(FileOutputStream(target), 32 * 1024).use { inp.copyTo(it) }
                            }
                        }
                    }
                }
            } else {
                FileExplorerToolsEngine.extractTarOrGzip(source.absolutePath, tempDir.absolutePath)
            }
            val extractedChildren = tempDir.listFiles()?.toList().orEmpty()
            if (extractedChildren.isEmpty()) throw IllegalStateException("Archive is empty")
            when (options.targetFormat) {
                ConvertFormat.ZIP, ConvertFormat.CBZ -> writeZipArchive(extractedChildren, out, options.zipCompressionLevel)
                ConvertFormat.TAR -> writeTarArchive(extractedChildren, out, gzip = false)
                ConvertFormat.TAR_GZ -> writeTarArchive(extractedChildren, out, gzip = true)
                else -> throw IllegalArgumentException("Unsupported archive target: ${options.targetFormat.label}")
            }
            return out
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun writeZipArchive(files: List<File>, outFile: File, compressionLevel: Int) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), 64 * 1024)).use { zos ->
            zos.setLevel(compressionLevel.coerceIn(0, 9))
            fun addRec(file: File, prefix: String) {
                val entryName = if (prefix.isEmpty()) file.name else "$prefix/${file.name}"
                if (file.isDirectory) {
                    val children = file.listFiles().orEmpty()
                    if (children.isEmpty()) {
                        zos.putNextEntry(ZipEntry("$entryName/"))
                        zos.closeEntry()
                    } else {
                        for (child in children) addRec(child, entryName)
                    }
                } else {
                    zos.putNextEntry(ZipEntry(entryName))
                    BufferedInputStream(FileInputStream(file), 64 * 1024).use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                }
            }
            for (f in files) addRec(f, "")
        }
    }

    private fun writeTarArchive(files: List<File>, outFile: File, gzip: Boolean) {
        val rawOut: OutputStream = BufferedOutputStream(FileOutputStream(outFile), 64 * 1024)
        val targetOut: OutputStream = if (gzip) GZIPOutputStream(rawOut) else rawOut
        targetOut.use { out ->
            fun addRec(file: File, prefix: String) {
                val entryName = if (prefix.isEmpty()) file.name else "$prefix/${file.name}"
                if (file.isDirectory) {
                    writeTarHeader(out, "$entryName/", 0L, isDir = true, mtimeSec = file.lastModified() / 1000L)
                    file.listFiles().orEmpty().forEach { addRec(it, entryName) }
                } else {
                    val size = file.length()
                    writeTarHeader(out, entryName, size, isDir = false, mtimeSec = file.lastModified() / 1000L)
                    BufferedInputStream(FileInputStream(file), 64 * 1024).use { it.copyTo(out, 64 * 1024) }
                    val pad = ((512L - (size % 512L)) % 512L).toInt()
                    if (pad > 0) out.write(ByteArray(pad))
                }
            }
            for (f in files) addRec(f, "")
            // Two 512-byte zero blocks mark EOF in POSIX TAR
            out.write(ByteArray(1024))
        }
    }

    private fun writeTarHeader(out: OutputStream, name: String, size: Long, isDir: Boolean, mtimeSec: Long) {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, min(nameBytes.size, 100))

        fun writeOctal(value: Long, offset: Int, length: Int) {
            val s = value.toString(8).padStart(length - 1, '0')
            val bytes = s.toByteArray(Charsets.US_ASCII)
            System.arraycopy(bytes, max(0, bytes.size - (length - 1)), header, offset, min(bytes.size, length - 1))
            header[offset + length - 1] = 0
        }

        writeOctal(if (isDir) 0x1EDL else 0x1A4L, 100, 8) // 0755 / 0644
        writeOctal(0L, 108, 8)
        writeOctal(0L, 116, 8)
        writeOctal(size, 124, 12)
        writeOctal(mtimeSec.coerceAtLeast(0L), 136, 12)
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = if (isDir) '5'.code.toByte() else '0'.code.toByte()
        "ustar\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
        "00".toByteArray(Charsets.US_ASCII).copyInto(header, 263)

        var checksum = 0L
        for (b in header) checksum += (b.toInt() and 0xFF)
        writeOctal(checksum, 148, 7)
        header[155] = ' '.code.toByte()
        out.write(header)
    }
}
