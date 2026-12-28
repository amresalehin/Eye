package com.amresalehin.emregallery.files.converter

import androidx.compose.runtime.Immutable
import java.util.zip.Deflater
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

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

internal data class TabularData(
    val headers: List<String>,
    val rows: List<List<String>>
)
