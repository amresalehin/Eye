package com.amresalehin.emregallery.studio.imagetoolbox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopEngine
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ImageBitmapIO
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ImageCodecAndColor
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ImageCollageComposer
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ImageFilterProcessor
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ImageMarkupProcessor
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ImageTransformProcessor
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ImageWatermarkProcessor
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ToolboxPdfProcessor
import com.amresalehin.emregallery.studio.imagetoolbox.engine.ToolboxStorageExporter

/**
 * Pure Android-native image processing & MediaStore persistence facade for Emre's
 * bundled Image Toolbox suite.
 *
 * Delegates domain-specific processing to cohesive internal engines under
 * [com.amresalehin.emregallery.studio.imagetoolbox.engine] while preserving
 * 100% source and binary compatibility for all callers.
 *
 * Uses zero third-party native dependencies so APK size, 16 KB page alignment, R8 shrinking,
 * and AGP 9.1.1 / Kotlin 2.2.10 compatibility stay untouched.
 */
object ImageToolboxEngine {

    // -------------------------------------------------------------------------
    // Safe EXIF-aware Bitmap Decoding & Resize Geometry
    // -------------------------------------------------------------------------

    suspend fun decodeBitmap(
        context: Context,
        uriString: String,
        maxEdgePx: Int = 1440
    ): Bitmap? = ImageBitmapIO.decodeBitmap(context, uriString, maxEdgePx)

    fun computeTargetDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        options: ResizeConvertOptions
    ): Pair<Int, Int> = ImageBitmapIO.computeTargetDimensions(sourceWidth, sourceHeight, options)

    // -------------------------------------------------------------------------
    // Full Studio Pipeline
    // -------------------------------------------------------------------------

    fun renderStudioSnapshot(
        source: Bitmap,
        snapshot: StudioEditSnapshot,
        watermarkBitmap: Bitmap? = null,
        draftPreview: Boolean = false
    ): Bitmap {
        var current = source
        var ownsCurrent = false

        if (!snapshot.transform.isIdentity) {
            val next = applyTransform(current, snapshot.transform)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (!snapshot.develop.isIdentity) {
            val next = EmreDevelopEngine.render(current, snapshot.develop, draft = draftPreview)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (!snapshot.adjustments.isIdentity) {
            val next = applyAdjustmentsAndFilter(current, snapshot.adjustments)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (snapshot.strokes.isNotEmpty()) {
            val next = applyMarkupStrokes(current, snapshot.strokes)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (snapshot.watermark.isActive) {
            val next = applyWatermark(current, snapshot.watermark, watermarkBitmap)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        return if (ownsCurrent) current else current.copy(Bitmap.Config.ARGB_8888, false)
    }

    // -------------------------------------------------------------------------
    // Crop, Rotate, Straighten, Flip & Grid Slicer
    // -------------------------------------------------------------------------

    fun autoTrimSolidBorders(source: Bitmap, tolerance: Int = 18): Bitmap =
        ImageTransformProcessor.autoTrimSolidBorders(source, tolerance)

    fun applyCropShapeMask(
        source: Bitmap,
        shape: CropShape,
        cornerRadiusFraction: Float = 0.14f
    ): Bitmap = ImageTransformProcessor.applyCropShapeMask(source, shape, cornerRadiusFraction)

    fun applyTransform(source: Bitmap, transform: TransformState): Bitmap =
        ImageTransformProcessor.applyTransform(source, transform)

    fun splitImageGrid(source: Bitmap, options: GridSplitOptions): List<Bitmap> =
        ImageTransformProcessor.splitImageGrid(source, options)

    // -------------------------------------------------------------------------
    // Color Adjustments, Tone Curves & Filter Presets
    // -------------------------------------------------------------------------

    fun buildColorMatrix(adjustments: ImageAdjustments): ColorMatrix =
        ImageFilterProcessor.buildColorMatrix(adjustments)

    fun applyAdjustmentsAndFilter(source: Bitmap, adjustments: ImageAdjustments): Bitmap =
        ImageFilterProcessor.applyAdjustmentsAndFilter(source, adjustments)

    // -------------------------------------------------------------------------
    // Markup Drawing, Pixelate/Blur Censor Brush & Eraser
    // -------------------------------------------------------------------------

    fun applyMarkupStrokes(source: Bitmap, strokes: List<MarkupStroke>): Bitmap =
        ImageMarkupProcessor.applyMarkupStrokes(source, strokes)

    // -------------------------------------------------------------------------
    // Watermark Overlay (Text & Image Logo)
    // -------------------------------------------------------------------------

    fun applyWatermark(
        source: Bitmap,
        options: WatermarkOptions,
        watermarkBitmap: Bitmap? = null
    ): Bitmap = ImageWatermarkProcessor.applyWatermark(source, options, watermarkBitmap)

    // -------------------------------------------------------------------------
    // Stitch & Collage Composer
    // -------------------------------------------------------------------------

    fun composeStitchOrCollage(
        bitmaps: List<Bitmap>,
        options: StitchCollageOptions
    ): Bitmap? = ImageCollageComposer.composeStitchOrCollage(bitmaps, options)

    // -------------------------------------------------------------------------
    // Encoding, Target-Size Compression, Base64 & Color Analysis
    // -------------------------------------------------------------------------

    data class EncodedImageBytes(
        val bytes: ByteArray,
        val finalQuality: Int,
        val finalWidth: Int,
        val finalHeight: Int,
        val format: OutputImageFormat = OutputImageFormat.JPEG,
        val targetMet: Boolean = true
    )

    fun encodeBitmap(
        bitmap: Bitmap,
        format: OutputImageFormat,
        quality: Int,
        alphaBackgroundArgb: Int = Color.WHITE
    ): ByteArray = ImageCodecAndColor.encodeBitmap(bitmap, format, quality, alphaBackgroundArgb)

    fun compressToTargetSize(
        bitmap: Bitmap,
        format: OutputImageFormat,
        targetSizeKb: Int,
        alphaBackgroundArgb: Int = Color.WHITE
    ): EncodedImageBytes = ImageCodecAndColor.compressToTargetSize(bitmap, format, targetSizeKb, alphaBackgroundArgb)

    fun samplePixelColor(bitmap: Bitmap, normX: Float, normY: Float): PaletteColorSwatch =
        ImageCodecAndColor.samplePixelColor(bitmap, normX, normY)

    fun extractDominantPalette(bitmap: Bitmap, maxColors: Int = 8): List<PaletteColorSwatch> =
        ImageCodecAndColor.extractDominantPalette(bitmap, maxColors)

    fun argbToSwatch(argb: Int, population: Int = 1): PaletteColorSwatch =
        ImageCodecAndColor.argbToSwatch(argb, population)

    fun encodeToBase64DataUri(
        bitmap: Bitmap,
        format: OutputImageFormat = OutputImageFormat.JPEG,
        quality: Int = 85
    ): String = ImageCodecAndColor.encodeToBase64DataUri(bitmap, format, quality)

    fun decodeFromBase64(rawInput: String, maxEdgePx: Int = 4096): Bitmap? =
        ImageCodecAndColor.decodeFromBase64(rawInput, maxEdgePx)

    fun formatByteCount(bytes: Long): String =
        ImageCodecAndColor.formatByteCount(bytes)

    // -------------------------------------------------------------------------
    // PDF Export, Preview & Extraction
    // -------------------------------------------------------------------------

    suspend fun exportImagesToPdf(
        context: Context,
        items: List<MediaItem>,
        pageSizing: PdfPageSizing,
        marginDp: Int = 24,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = ToolboxPdfProcessor.exportImagesToPdf(context, items, pageSizing, marginDp, onProgress)

    suspend fun renderPdfPreviewPage(
        context: Context,
        pdfUri: Uri,
        pageIndex: Int = 0,
        maxEdgePx: Int = 1080
    ): Pair<Bitmap?, Int> = ToolboxPdfProcessor.renderPdfPreviewPage(context, pdfUri, pageIndex, maxEdgePx)

    suspend fun extractPdfPagesToGallery(
        context: Context,
        pdfUri: Uri,
        baseName: String = "pdf_page",
        options: PdfExtractOptions = PdfExtractOptions(),
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = ToolboxPdfProcessor.extractPdfPagesToGallery(context, pdfUri, baseName, options, onProgress)

    // -------------------------------------------------------------------------
    // MediaStore Persistence, Batch Runner, Grid Export & ZIP Archiving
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
    ): ToolboxSaveResult = ToolboxStorageExporter.saveBitmapToGallery(
        context = context,
        bitmap = bitmap,
        baseName = baseName,
        format = format,
        quality = quality,
        sourceUriForExif = sourceUriForExif,
        preserveExif = preserveExif,
        preEncodedBytes = preEncodedBytes,
        suffix = suffix,
        alphaBackgroundArgb = alphaBackgroundArgb
    )

    suspend fun runBatchEdit(
        context: Context,
        items: List<MediaItem>,
        snapshot: StudioEditSnapshot,
        resizeOptions: ResizeConvertOptions,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = ToolboxStorageExporter.runBatchEdit(context, items, snapshot, resizeOptions, onProgress)

    suspend fun exportSplitGridToGallery(
        context: Context,
        item: MediaItem,
        options: GridSplitOptions,
        format: OutputImageFormat = OutputImageFormat.PNG,
        quality: Int = 92,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = ToolboxStorageExporter.exportSplitGridToGallery(context, item, options, format, quality, onProgress)

    suspend fun exportImagesToZip(
        context: Context,
        items: List<MediaItem>,
        snapshot: StudioEditSnapshot = StudioEditSnapshot(),
        resizeOptions: ResizeConvertOptions = ResizeConvertOptions(),
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = ToolboxStorageExporter.exportImagesToZip(context, items, snapshot, resizeOptions, onProgress)
}
