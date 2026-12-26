package com.amresalehin.emregallery.studio.imagetoolbox

import androidx.compose.runtime.Immutable
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopSettings

enum class ImageToolboxCategory(val label: String) {
    ALL("All"),
    EDIT("Edit"),
    TRANSFORM("Transform"),
    FILTERS("Filters"),
    COMPOSE("Compose"),
    UTILITIES("Utilities")
}

enum class ImageToolboxTool(
    val title: String,
    val shortTitle: String,
    val category: ImageToolboxCategory,
    val supportsBatch: Boolean = false,
    val requiresMultipleImages: Boolean = false,
    val canRunWithoutImages: Boolean = false
) {
    SINGLE_EDIT(
        title = "Studio Edit",
        shortTitle = "Studio",
        category = ImageToolboxCategory.EDIT,
        supportsBatch = false
    ),
    CROP_ROTATE(
        title = "Crop & Rotate",
        shortTitle = "Crop",
        category = ImageToolboxCategory.TRANSFORM,
        supportsBatch = true
    ),
    FILTERS_ADJUST(
        title = "Filters & Tone",
        shortTitle = "Filters",
        category = ImageToolboxCategory.FILTERS,
        supportsBatch = true
    ),
    RESIZE_COMPRESS(
        title = "Resize & Convert",
        shortTitle = "Resize",
        category = ImageToolboxCategory.TRANSFORM,
        supportsBatch = true
    ),
    WEIGHT_RESIZE(
        title = "Target Size",
        shortTitle = "Target KB",
        category = ImageToolboxCategory.TRANSFORM,
        supportsBatch = true
    ),
    DRAW_MARKUP(
        title = "Draw & Markup",
        shortTitle = "Draw",
        category = ImageToolboxCategory.EDIT,
        supportsBatch = false
    ),
    WATERMARK(
        title = "Watermark",
        shortTitle = "Watermark",
        category = ImageToolboxCategory.COMPOSE,
        supportsBatch = true
    ),
    COLLAGE_STITCH(
        title = "Stitch & Collage",
        shortTitle = "Collage",
        category = ImageToolboxCategory.COMPOSE,
        supportsBatch = true,
        requiresMultipleImages = true
    ),
    COMPARE(
        title = "Compare",
        shortTitle = "Compare",
        category = ImageToolboxCategory.UTILITIES,
        supportsBatch = false,
        requiresMultipleImages = true
    ),
    COLOR_PALETTE(
        title = "Color & Palette",
        shortTitle = "Palette",
        category = ImageToolboxCategory.UTILITIES,
        supportsBatch = false
    ),
    PDF_EXPORT(
        title = "Image to PDF",
        shortTitle = "PDF",
        category = ImageToolboxCategory.UTILITIES,
        supportsBatch = true
    ),
    BASE64_UTILS(
        title = "Base64 & Codec",
        shortTitle = "Base64",
        category = ImageToolboxCategory.UTILITIES,
        supportsBatch = false,
        canRunWithoutImages = true
    ),
    IMAGE_SPLITTER(
        title = "Grid Splitter",
        shortTitle = "Split",
        category = ImageToolboxCategory.TRANSFORM,
        supportsBatch = false
    ),
    PDF_TO_IMAGES(
        title = "PDF to Images",
        shortTitle = "PDF→Img",
        category = ImageToolboxCategory.UTILITIES,
        supportsBatch = false,
        canRunWithoutImages = true
    ),
    ZIP_EXPORT(
        title = "Batch ZIP",
        shortTitle = "ZIP",
        category = ImageToolboxCategory.UTILITIES,
        supportsBatch = true
    )
}

@Immutable
data class ImageToolboxRequest(
    val items: List<MediaItem> = emptyList(),
    val initialTool: ImageToolboxTool? = null,
    val returnToViewerOnSave: Boolean = false
)

enum class OutputImageFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val supportsQuality: Boolean
) {
    JPEG("JPEG", "jpg", "image/jpeg", true),
    PNG("PNG", "png", "image/png", false),
    WEBP_LOSSY("WebP", "webp", "image/webp", true),
    WEBP_LOSSLESS("WebP Lossless", "webp", "image/webp", false)
}

enum class CropAspectRatio(val label: String, val ratio: Float?) {
    FREE("Free", null),
    SQUARE("1:1", 1f),
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_3_2("3:2", 3f / 2f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_9_16("9:16", 9f / 16f),
    RATIO_4_5("4:5", 4f / 5f),
    RATIO_2_3("2:3", 2f / 3f)
}

@Immutable
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = (right - left).coerceAtLeast(MIN_SIZE)
    val height: Float get() = (bottom - top).coerceAtLeast(MIN_SIZE)
    val isFull: Boolean
        get() = left <= 0.002f && top <= 0.002f && right >= 0.998f && bottom >= 0.998f

    fun clamped(): NormalizedCropRect {
        val l = left.coerceIn(0f, 1f - MIN_SIZE)
        val t = top.coerceIn(0f, 1f - MIN_SIZE)
        val r = right.coerceIn(l + MIN_SIZE, 1f)
        val b = bottom.coerceIn(t + MIN_SIZE, 1f)
        return NormalizedCropRect(l, t, r, b)
    }

    fun fitToAspect(targetAspect: Float?, imageWidth: Int, imageHeight: Int): NormalizedCropRect {
        if (targetAspect == null || targetAspect <= 0f || imageWidth <= 0 || imageHeight <= 0) {
            return clamped()
        }
        val imageAspect = imageWidth.toFloat() / imageHeight.toFloat()
        val normalizedTarget = targetAspect / imageAspect
        val cx = (left + right) * 0.5f
        val cy = (top + bottom) * 0.5f
        var w = width
        var h = height
        if (w / h > normalizedTarget) {
            w = h * normalizedTarget
        } else {
            h = w / normalizedTarget
        }
        if (w > 1f) {
            h /= w
            w = 1f
        }
        if (h > 1f) {
            w /= h
            h = 1f
        }
        if (w < MIN_SIZE) {
            w = MIN_SIZE
            h = (w / normalizedTarget).coerceIn(MIN_SIZE, 1f)
        }
        if (h < MIN_SIZE) {
            h = MIN_SIZE
            w = (h * normalizedTarget).coerceIn(MIN_SIZE, 1f)
        }
        val halfW = (w * 0.5f).coerceIn(MIN_SIZE * 0.5f, 0.5f)
        val halfH = (h * 0.5f).coerceIn(MIN_SIZE * 0.5f, 0.5f)
        val clampedCx = cx.coerceIn(halfW, 1f - halfW)
        val clampedCy = cy.coerceIn(halfH, 1f - halfH)
        return NormalizedCropRect(
            left = (clampedCx - halfW).coerceIn(0f, 1f - MIN_SIZE),
            top = (clampedCy - halfH).coerceIn(0f, 1f - MIN_SIZE),
            right = (clampedCx + halfW).coerceIn(MIN_SIZE, 1f),
            bottom = (clampedCy + halfH).coerceIn(MIN_SIZE, 1f)
        ).clamped()
    }

    companion object {
        const val MIN_SIZE = 0.05f
        val FULL = NormalizedCropRect(0f, 0f, 1f, 1f)
    }
}

enum class CropShape(val label: String) {
    RECTANGLE("Rect"),
    ROUNDED("Rounded"),
    CIRCLE("Circle"),
    SQUIRCLE("Squircle")
}

@Immutable
data class TransformState(
    val cropRect: NormalizedCropRect = NormalizedCropRect.FULL,
    val aspectRatio: CropAspectRatio = CropAspectRatio.FREE,
    val rotationDegrees: Int = 0,
    val straightenDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropShape: CropShape = CropShape.RECTANGLE,
    val shapeCornerRadiusFraction: Float = 0.14f,
    val autoTrimBorders: Boolean = false
) {
    val isIdentity: Boolean
        get() = cropRect.isFull &&
            rotationDegrees % 360 == 0 &&
            kotlin.math.abs(straightenDegrees) < 0.05f &&
            !flipHorizontal &&
            !flipVertical &&
            cropShape == CropShape.RECTANGLE &&
            !autoTrimBorders
}

enum class ImageFilterPreset(val label: String) {
    NONE("Original"),
    MONOCHROME("Mono"),
    NOIR("Noir"),
    SILVER("Silver"),
    SEPIA("Sepia"),
    WARM("Warm"),
    COOL("Cool"),
    FADE("Fade"),
    VIVID("Vivid"),
    MATTE("Matte"),
    KODAK_GOLD("Gold"),
    PORTRA("Portra"),
    CINESTILL("Cine"),
    POLAROID("Instant"),
    HIGH_CONTRAST("Punch"),
    LOW_KEY("Low Key"),
    INVERT("Invert"),
    SOLARIZE("Solarize"),
    POSTERIZE("Posterize"),
    PIXELATE("Pixelate"),
    VIGNETTE("Vignette"),
    SHARPEN("Crisp"),
    EMBOSS("Emboss"),
    EDGE_DETECT("Sketch")
}

@Immutable
data class ImageAdjustments(
    val preset: ImageFilterPreset = ImageFilterPreset.NONE,
    val brightness: Float = 0f,       // -1f..+1f
    val contrast: Float = 1f,         // 0.2f..2.2f
    val saturation: Float = 1f,       // 0f..2.2f
    val exposure: Float = 0f,         // -2f..+2f EV stops
    val warmth: Float = 0f,           // -1f..+1f
    val tint: Float = 0f,             // -1f..+1f
    val highlights: Float = 0f,       // -1f..+1f
    val shadows: Float = 0f,          // -1f..+1f
    val fade: Float = 0f,             // 0f..1f
    val vignette: Float = 0f,         // 0f..1f
    val blurRadius: Int = 0,          // 0..24
    val sharpen: Float = 0f,          // 0f..1f
    val pixelateSize: Int = 0,        // 0..48
    val grain: Float = 0f             // 0f..1f
) {
    val isIdentity: Boolean
        get() = preset == ImageFilterPreset.NONE &&
            kotlin.math.abs(brightness) < 0.005f &&
            kotlin.math.abs(contrast - 1f) < 0.005f &&
            kotlin.math.abs(saturation - 1f) < 0.005f &&
            kotlin.math.abs(exposure) < 0.005f &&
            kotlin.math.abs(warmth) < 0.005f &&
            kotlin.math.abs(tint) < 0.005f &&
            kotlin.math.abs(highlights) < 0.005f &&
            kotlin.math.abs(shadows) < 0.005f &&
            fade < 0.005f &&
            vignette < 0.005f &&
            blurRadius <= 0 &&
            sharpen < 0.005f &&
            pixelateSize <= 1 &&
            grain < 0.005f
}

enum class ResizeMode(val label: String) {
    KEEP_SIZE("Original"),
    DIMENSIONS("Exact W×H"),
    PERCENTAGE("Scale %"),
    TARGET_SIZE_KB("Target KB")
}

@Immutable
data class ResizeConvertOptions(
    val mode: ResizeMode = ResizeMode.KEEP_SIZE,
    val widthPx: Int = 1920,
    val heightPx: Int = 1080,
    val lockAspectRatio: Boolean = true,
    val scalePercent: Int = 100,
    val targetSizeKb: Int = 500,
    val format: OutputImageFormat = OutputImageFormat.JPEG,
    val quality: Int = 90,
    val preserveExif: Boolean = true,
    val preventUpscale: Boolean = false,
    val alphaBackgroundArgb: Int = 0xFFFFFFFF.toInt()
)

enum class WatermarkAnchor(val label: String) {
    TOP_LEFT("Top Left"),
    TOP_CENTER("Top"),
    TOP_RIGHT("Top Right"),
    CENTER_LEFT("Left"),
    CENTER("Center"),
    CENTER_RIGHT("Right"),
    BOTTOM_LEFT("Bottom Left"),
    BOTTOM_CENTER("Bottom"),
    BOTTOM_RIGHT("Bottom Right")
}

@Immutable
data class WatermarkOptions(
    val text: String = "",
    val fontSizeRatio: Float = 0.045f,   // relative to min(width, height)
    val opacity: Float = 0.72f,
    val rotationDegrees: Float = 0f,
    val anchor: WatermarkAnchor = WatermarkAnchor.BOTTOM_RIGHT,
    val tiled: Boolean = false,
    val darkInk: Boolean = false,
    val withPillBackdrop: Boolean = true,
    val imageUri: String? = null,
    val imageScaleRatio: Float = 0.22f
) {
    val isActive: Boolean get() = text.isNotBlank() || !imageUri.isNullOrBlank()
}

enum class MarkupToolType(val label: String) {
    PEN("Pen"),
    HIGHLIGHTER("Highlight"),
    LINE("Line"),
    ARROW("Arrow"),
    RECTANGLE("Rect"),
    OVAL("Oval"),
    PIXELATE_BRUSH("Redact"),
    BLUR_BRUSH("Blur"),
    ERASER("Eraser")
}

@Immutable
data class NormalizedPoint(val x: Float, val y: Float)

@Immutable
data class MarkupStroke(
    val tool: MarkupToolType,
    val points: List<NormalizedPoint>,
    val colorArgb: Int,
    val widthFraction: Float = 0.012f,
    val alpha: Float = 1f
)

enum class StitchCollageLayout(val label: String) {
    VERTICAL_STITCH("Vertical"),
    HORIZONTAL_STITCH("Horizontal"),
    GRID_2X2("2×2 Grid"),
    GRID_3X3("3×3 Grid"),
    SPLIT_1_2("1 + 2 Split")
}

@Immutable
data class StitchCollageOptions(
    val layout: StitchCollageLayout = StitchCollageLayout.VERTICAL_STITCH,
    val spacingPx: Int = 12,
    val cornerRadiusPx: Int = 16,
    val backgroundArgb: Int = 0xFF121212.toInt(),
    val targetMaxEdgePx: Int = 2048
)

enum class PdfPageSizing(val label: String) {
    FIT_IMAGE("Fit Image"),
    A4("A4"),
    LETTER("Letter")
}

@Immutable
data class GridSplitOptions(
    val rows: Int = 3,
    val cols: Int = 3
)

@Immutable
data class PdfExtractOptions(
    val scaleFactor: Float = 2f,
    val format: OutputImageFormat = OutputImageFormat.PNG,
    val quality: Int = 92
)

@Immutable
data class PaletteColorSwatch(
    val argb: Int,
    val hex: String,
    val rgbLabel: String,
    val hslLabel: String,
    val population: Int
)

@Immutable
data class StudioEditSnapshot(
    val transform: TransformState = TransformState(),
    val develop: EmreDevelopSettings = EmreDevelopSettings(),
    val adjustments: ImageAdjustments = ImageAdjustments(),
    val strokes: List<MarkupStroke> = emptyList(),
    val watermark: WatermarkOptions = WatermarkOptions()
) {
    val hasChanges: Boolean
        get() = !transform.isIdentity ||
            !develop.isIdentity ||
            !adjustments.isIdentity ||
            strokes.isNotEmpty() ||
            watermark.isActive
}

@Immutable
data class BatchEditProgress(
    val current: Int,
    val total: Int,
    val currentName: String
)

@Immutable
data class ToolboxSaveResult(
    val savedUris: List<String>,
    val savedPaths: List<String>,
    val totalOutputBytes: Long,
    val summary: String,
    val primarySavedUri: String? = savedUris.firstOrNull(),
    val savedMimeType: String = "image/jpeg",
    val savedWidth: Int = 0,
    val savedHeight: Int = 0,
    val failedCount: Int = 0
)
