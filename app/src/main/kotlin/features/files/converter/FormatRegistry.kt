package com.amresalehin.emregallery.files.converter

import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

/**
 * Format extension registry, quick presets, smart batch target resolution,
 * page-range parsing, and safe output path construction.
 */
internal object FileConverterFormatRegistry {

    internal val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif", "ico", "wbmp", "dng")
    internal val VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "m4v", "3gp", "3gpp", "ts", "mts", "avi")
    internal val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "amr", "3ga", "wma")
    internal val PDF_EXTS = setOf("pdf")
    internal val DOC_EXTS = setOf("txt", "md", "markdown", "html", "htm", "rtf", "docx", "odt", "epub", "log")
    internal val SUBTITLE_EXTS = setOf("srt", "vtt", "lrc")
    internal val DATA_EXTS = setOf("json", "csv", "tsv", "xml", "yaml", "yml", "ini", "properties", "xlsx")
    internal val ARCHIVE_EXTS = setOf("zip", "tar", "gz", "tgz", "cbz")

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

    // -------------------------------------------------------------------------
    // Output Path & Naming Helpers
    // -------------------------------------------------------------------------

    internal fun resolveOutputDirectory(source: File, options: ConversionOptions): File {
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

    internal fun baseNameWithoutExt(file: File): String {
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
}
