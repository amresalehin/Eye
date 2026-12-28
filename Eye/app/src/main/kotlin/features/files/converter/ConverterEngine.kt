package com.amresalehin.emregallery.files.converter

import android.content.Context
import android.graphics.Bitmap
import com.amresalehin.emregallery.files.explorer.FileExplorerToolsEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

/**
 * Filee-inspired high-speed offline multi-format file converter.
 *
 * Thin façade & batch orchestrator delegating format compatibility, image, PDF, media,
 * document/subtitle, structured data, and archive pipelines to dedicated modules.
 */
object FileConverterEngine {

    val quickPresets: List<ConversionPreset>
        get() = FileConverterFormatRegistry.quickPresets

    fun extensionOf(path: String): String = FileConverterFormatRegistry.extensionOf(path)

    fun isSupportedInput(path: String): Boolean = FileConverterFormatRegistry.isSupportedInput(path)

    fun compatibleTargetsForExtension(ext: String): List<ConvertFormat> =
        FileConverterFormatRegistry.compatibleTargetsForExtension(ext)

    fun compatibleTargetsFor(paths: List<String>): List<ConvertFormat> =
        FileConverterFormatRegistry.compatibleTargetsFor(paths)

    fun parsePageRange(spec: String, pageCount: Int): List<Int> =
        FileConverterFormatRegistry.parsePageRange(spec, pageCount)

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
                val res = PdfFileConverter.mergeIntoSinglePdf(existingFiles, options)
                onProgress?.invoke(ConversionProgress(existingFiles.size, existingFiles.size, res.sourceName, System.currentTimeMillis() - startMs))
                listOf(res)
            }
            options.targetFormat == ConvertFormat.CBZ && existingFiles.all { extensionOf(it.path) in FileConverterFormatRegistry.IMAGE_EXTS } -> {
                onProgress?.invoke(ConversionProgress(0, existingFiles.size, "Packing CBZ…", 0L))
                val res = ArchiveFileConverter.packFilesToArchive(existingFiles, options)
                onProgress?.invoke(ConversionProgress(existingFiles.size, existingFiles.size, res.sourceName, System.currentTimeMillis() - startMs))
                listOf(res)
            }
            (options.targetFormat == ConvertFormat.ZIP || options.targetFormat == ConvertFormat.TAR || options.targetFormat == ConvertFormat.TAR_GZ) &&
                (options.mergeBatchIntoSingle || existingFiles.size > 1 && existingFiles.none { extensionOf(it.path) in FileConverterFormatRegistry.ARCHIVE_EXTS || extensionOf(it.path) == "tar.gz" }) -> {
                onProgress?.invoke(ConversionProgress(0, existingFiles.size, "Packing archive…", 0L))
                val res = ArchiveFileConverter.packFilesToArchive(existingFiles, options)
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
            val outDir = FileConverterFormatRegistry.resolveOutputDirectory(source, options)
            if (!outDir.exists()) outDir.mkdirs()

            val outputs: List<File> = when {
                // Base64 encoding (any file)
                target == ConvertFormat.BASE64 -> listOf(ArchiveFileConverter.convertToBase64(source, outDir, options))

                // GZIP single file
                target == ConvertFormat.GZ -> listOf(ArchiveFileConverter.compressSingleGzip(source, outDir, options))

                // Archive re-packing or single-file archive creation
                target == ConvertFormat.ZIP || target == ConvertFormat.TAR || target == ConvertFormat.TAR_GZ -> {
                    if (srcExt in FileConverterFormatRegistry.ARCHIVE_EXTS || srcExt == "tar.gz") {
                        listOf(ArchiveFileConverter.repackArchive(source, srcExt, outDir, options))
                    } else {
                        listOf(ArchiveFileConverter.packSingleToArchive(source, outDir, options))
                    }
                }

                // Image -> Image / PDF / CBZ
                srcExt in FileConverterFormatRegistry.IMAGE_EXTS -> ImageFileConverter.convertImageFile(source, outDir, options)

                // PDF -> Images / Compress / Split / CBZ
                srcExt in FileConverterFormatRegistry.PDF_EXTS -> PdfFileConverter.convertPdfFile(source, outDir, options)

                // CBZ/ZIP of images -> PDF
                (srcExt == "cbz" || srcExt == "zip") && target == ConvertFormat.PDF -> {
                    listOf(PdfFileConverter.convertCbzToPdf(source, outDir, options))
                }

                // Video / Audio
                srcExt in FileConverterFormatRegistry.VIDEO_EXTS || srcExt in FileConverterFormatRegistry.AUDIO_EXTS -> MediaFileConverter.convertMediaFile(source, srcExt, outDir, options)

                // Subtitles
                srcExt in FileConverterFormatRegistry.SUBTITLE_EXTS -> listOf(DocumentFileConverter.convertSubtitleFile(source, srcExt, outDir, options))

                // Structured Data
                srcExt in FileConverterFormatRegistry.DATA_EXTS -> listOf(StructuredDataConverter.convertDataFile(source, srcExt, outDir, options))

                // Documents
                srcExt in FileConverterFormatRegistry.DOC_EXTS -> listOf(DocumentFileConverter.convertDocumentFile(source, srcExt, outDir, options))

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
    // Internal Delegates (preserved for cross-module & test compatibility)
    // -------------------------------------------------------------------------

    internal fun buildOutputFile(
        outDir: File,
        baseName: String,
        targetExt: String,
        options: ConversionOptions
    ): File = FileConverterFormatRegistry.buildOutputFile(outDir, baseName, targetExt, options)

    internal fun encodeBmp(bitmap: Bitmap, outFile: File) =
        ImageFileConverter.encodeBmp(bitmap, outFile)

    internal fun encodeIco(bitmap: Bitmap, outFile: File) =
        ImageFileConverter.encodeIco(bitmap, outFile)

    internal fun writeWavHeader(
        out: OutputStream,
        pcmDataBytes: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int = 16
    ) = MediaFileConverter.writeWavHeader(out, pcmDataBytes, sampleRate, channels, bitsPerSample)

    internal fun stripRtfToText(rtf: String): String =
        DocumentFileConverter.stripRtfToText(rtf)

    internal fun htmlToMarkdown(html: String): String =
        DocumentFileConverter.htmlToMarkdown(html)

    internal fun markdownToHtmlBody(md: String): String =
        DocumentFileConverter.markdownToHtmlBody(md)

    internal fun textToRtf(text: String): String =
        DocumentFileConverter.textToRtf(text)

    internal fun writeMinimalDocx(text: String, outFile: File) =
        DocumentFileConverter.writeMinimalDocx(text, outFile)

    internal fun parseStructuredData(source: File, srcExt: String): TabularData =
        StructuredDataConverter.parseStructuredData(source, srcExt)

    internal fun parseDelimited(text: String, delimiter: Char): TabularData =
        StructuredDataConverter.parseDelimited(text, delimiter)
}
