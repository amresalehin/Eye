package com.amresalehin.emregallery.studio.imagetoolbox

import com.amresalehin.emregallery.core.ui.EmreTextField
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesomeMosaic
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.max
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.people.ui.PeopleMinimalPill
import com.amresalehin.emregallery.studio.imagetoolbox.develop.DevelopHistogram
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopControls
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopEngine
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopPresets
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopRecipeClipboard
import com.amresalehin.emregallery.people.ui.formatHistoryRelativeTime

private enum class StudioSubTab(val label: String) {
    DEVELOP("Develop"),
    CROP("Crop"),
    FILTERS("Filters"),
    ADJUST("Adjust"),
    DRAW("Draw"),
    WATERMARK("Watermark"),
    RESIZE("Resize"),
    SPLIT("Split"),
    COMPARE("Compare"),
    PALETTE("Palette"),
    PDF("PDF"),
    ZIP("ZIP"),
    BASE64("Base64"),
    HISTORY("History")
}

private enum class StudioHistoryFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    UNDONE("Undone")
}

private data class StudioHistoryEvent(
    val id: Long,
    val label: String,
    val before: StudioEditSnapshot,
    val after: StudioEditSnapshot,
    val createdAt: Long
)

private fun studioEditActionLabel(
    before: StudioEditSnapshot,
    after: StudioEditSnapshot
): String {
    val oldTransform = before.transform
    val newTransform = after.transform
    if (oldTransform.cropRect != newTransform.cropRect || oldTransform.aspectRatio != newTransform.aspectRatio) return "Crop"
    if (oldTransform.rotationDegrees != newTransform.rotationDegrees) return "Rotate"
    if (oldTransform.straightenDegrees != newTransform.straightenDegrees) return "Straighten"
    if (oldTransform.flipHorizontal != newTransform.flipHorizontal || oldTransform.flipVertical != newTransform.flipVertical) return "Flip"

    val oldDev = before.develop
    val newDev = after.develop
    if (oldDev != newDev) {
        return when {
            oldDev.activePresetId != newDev.activePresetId && newDev.activePresetId != null ->
                EmreDevelopPresets.ALL.firstOrNull { it.id == newDev.activePresetId }?.name ?: "Develop preset"
            oldDev.treatment != newDev.treatment -> newDev.treatment.label
            oldDev.wb != newDev.wb -> "White balance"
            oldDev.light != newDev.light -> "Develop light"
            oldDev.curve != newDev.curve -> "Tone curve"
            oldDev.color != newDev.color -> "Develop color"
            oldDev.mixer != newDev.mixer -> "Color mixer"
            oldDev.grading != newDev.grading -> "Color grading"
            oldDev.effects != newDev.effects -> "Develop effects"
            oldDev.vignette != newDev.vignette -> "Vignette"
            oldDev.grain != newDev.grain -> "Film grain"
            oldDev.detail != newDev.detail -> "Detail"
            oldDev.pointColors != newDev.pointColors -> "Point color"
            oldDev.masks != newDev.masks -> "Mask"
            oldDev.lensBlur != newDev.lensBlur -> "Lens blur"
            oldDev.optics != newDev.optics -> "Optics"
            oldDev.geometry != newDev.geometry -> "Geometry"
            oldDev.spots != newDev.spots -> "Heal / Clone"
            oldDev.redEyes != newDev.redEyes -> "Red eye"
            oldDev.calibration != newDev.calibration -> "Calibration"
            oldDev.channelMixer != newDev.channelMixer -> "Channel mixer"
            oldDev.negative != newDev.negative -> "Film negative"
            else -> "Develop"
        }
    }

    val oldAdjustments = before.adjustments
    val newAdjustments = after.adjustments
    if (oldAdjustments.preset != newAdjustments.preset) return "${newAdjustments.preset.label} filter"
    if (oldAdjustments.brightness != newAdjustments.brightness) return "Brightness"
    if (oldAdjustments.contrast != newAdjustments.contrast) return "Contrast"
    if (oldAdjustments.saturation != newAdjustments.saturation) return "Saturation"
    if (oldAdjustments.exposure != newAdjustments.exposure) return "Exposure"
    if (oldAdjustments.warmth != newAdjustments.warmth) return "Warmth"
    if (oldAdjustments.tint != newAdjustments.tint) return "Tint"
    if (oldAdjustments.vignette != newAdjustments.vignette) return "Vignette"
    if (oldAdjustments.blurRadius != newAdjustments.blurRadius) return "Blur"
    if (oldAdjustments.sharpen != newAdjustments.sharpen) return "Sharpen"
    if (oldAdjustments.pixelateSize != newAdjustments.pixelateSize) return "Pixelate"
    if (oldAdjustments.grain != newAdjustments.grain) return "Grain"

    if (before.strokes != after.strokes) {
        return if (after.strokes.size < before.strokes.size) "Clear markup" else "Draw markup"
    }

    val oldWatermark = before.watermark
    val newWatermark = after.watermark
    if (oldWatermark != newWatermark) {
        return when {
            oldWatermark.text != newWatermark.text -> "Watermark text"
            oldWatermark.anchor != newWatermark.anchor -> "Watermark position"
            oldWatermark.fontSizeRatio != newWatermark.fontSizeRatio -> "Watermark size"
            oldWatermark.opacity != newWatermark.opacity -> "Watermark opacity"
            oldWatermark.rotationDegrees != newWatermark.rotationDegrees -> "Watermark rotation"
            else -> "Watermark"
        }
    }
    return "Edit"
}

private val MARKUP_SWATCHES = listOf(
    0xFFFFFFFF.toInt(),
    0xFF111111.toInt(),
    0xFFE53935.toInt(),
    0xFFFB8C00.toInt(),
    0xFFFDD835.toInt(),
    0xFF43A047.toInt(),
    0xFF1E88E5.toInt(),
    0xFF8E24AA.toInt()
)

@Composable
fun ImageToolboxScreen(
    request: ImageToolboxRequest,
    allGalleryMedia: List<MediaItem>,
    onBack: () -> Unit,
    onSaved: (result: ToolboxSaveResult, returnToViewer: Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val galleryImages = remember(allGalleryMedia) {
        allGalleryMedia.filter { !it.isVideo && !it.isTrashed }
    }

    var selectedItems by remember(request) {
        mutableStateOf(request.items.filter { !it.isVideo })
    }
    var activeTool by remember(request) {
        mutableStateOf(
            request.initialTool ?: when {
                request.items.size == 1 -> ImageToolboxTool.SINGLE_EDIT
                else -> null
            }
        )
    }
    var selectedCategory by remember { mutableStateOf(ImageToolboxCategory.ALL) }
    var showPickerSheet by remember { mutableStateOf(false) }
    var pickerAllowMultiple by remember { mutableStateOf(true) }

    // Studio & transform state with Undo/Redo
    var snapshot by remember { mutableStateOf(StudioEditSnapshot()) }
    val undoStack = remember { mutableStateListOf<StudioEditSnapshot>() }
    val redoStack = remember { mutableStateListOf<StudioEditSnapshot>() }
    val historyEvents = remember { mutableStateListOf<StudioHistoryEvent>() }
    val historyId = remember { mutableLongStateOf(0L) }
    var allowHistoryCoalescing by remember { mutableStateOf(false) }
    var studioSubTab by remember { mutableStateOf(StudioSubTab.DEVELOP) }
    var developHistogram by remember { mutableStateOf<DevelopHistogram?>(null) }
    var copiedRecipeVersion by remember { mutableIntStateOf(0) }
    var showOriginalCompare by remember { mutableStateOf(false) }

    // Resize / Convert / Weight Resize options
    var resizeOptions by remember { mutableStateOf(ResizeConvertOptions()) }
    var widthInput by remember { mutableStateOf("1920") }
    var heightInput by remember { mutableStateOf("1080") }
    var targetKbInput by remember { mutableStateOf("500") }

    // Markup brush controls
    var markupTool by remember { mutableStateOf(MarkupToolType.PEN) }
    var markupColorArgb by remember { mutableIntStateOf(0xFFFFFFFF.toInt()) }
    var markupWidthFraction by remember { mutableFloatStateOf(0.012f) }

    // Collage / Stitch options
    var collageOptions by remember { mutableStateOf(StitchCollageOptions()) }

    // PDF options
    var pdfPageSizing by remember { mutableStateOf(PdfPageSizing.A4) }
    var pdfMarginDp by remember { mutableIntStateOf(24) }
    var primaryLoadFailed by remember { mutableStateOf(false) }
    var lastPrimaryUri by remember { mutableStateOf<String?>(null) }
    var renderedStrokeCount by remember { mutableIntStateOf(0) }
    var previousTool by remember { mutableStateOf<ImageToolboxTool?>(activeTool) }
    var watermarkLogoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pickingWatermarkLogo by remember { mutableStateOf(false) }
    var gridSplitOptions by remember { mutableStateOf(GridSplitOptions()) }
    var pdfExtractOptions by remember { mutableStateOf(PdfExtractOptions()) }
    var selectedPdfUri by remember { mutableStateOf<Uri?>(null) }
    var pdfPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pdfPageCount by remember { mutableIntStateOf(0) }
    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedPdfUri = uri
        }
    }

    // Palette / Eyedropper state
    var paletteSwatches by remember { mutableStateOf<List<PaletteColorSwatch>>(emptyList()) }
    var sampledSwatch by remember { mutableStateOf<PaletteColorSwatch?>(null) }
    var sampledPoint by remember { mutableStateOf<NormalizedPoint?>(null) }

    // Base64 state
    var base64Text by remember { mutableStateOf("") }
    var decodedBase64Bitmap by remember { mutableStateOf<Bitmap?>(null) }

    // Decoded preview bitmaps
    var primarySourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var secondarySourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var renderedPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var renderedPreviewTransform by remember { mutableStateOf(TransformState()) }
    var collagePreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var batchProgress by remember { mutableStateOf<BatchEditProgress?>(null) }
    var previewAreaFraction by remember(request) { mutableFloatStateOf(0.60f) }
    var workspaceHeightPx by remember { mutableFloatStateOf(1f) }

    fun pushSnapshot(next: StudioEditSnapshot) {
        if (next == snapshot) return
        val now = System.currentTimeMillis()
        val actionLabel = studioEditActionLabel(snapshot, next)

        // A fresh edit after Undo branches from the current point and discards the redo tail.
        while (historyEvents.size > undoStack.size) {
            historyEvents.removeAt(historyEvents.lastIndex)
        }

        val previousEvent = historyEvents.lastOrNull()
        val coalesceWithPrevious = allowHistoryCoalescing &&
            previousEvent != null &&
            previousEvent.label == actionLabel &&
            now - previousEvent.createdAt <= 650L

        if (coalesceWithPrevious) {
            historyEvents[historyEvents.lastIndex] = previousEvent!!.copy(
                after = next,
                createdAt = now
            )
        } else {
            undoStack += snapshot
            historyEvents += StudioHistoryEvent(
                id = ++historyId.longValue,
                label = actionLabel,
                before = snapshot,
                after = next,
                createdAt = now
            )
        }

        if (undoStack.size > 25) {
            undoStack.removeAt(0)
            if (historyEvents.isNotEmpty()) historyEvents.removeAt(0)
        }
        redoStack.clear()
        snapshot = next
        allowHistoryCoalescing = true
    }

    fun performUndo() {
        if (undoStack.isNotEmpty()) {
            allowHistoryCoalescing = false
            redoStack += snapshot
            snapshot = undoStack.removeAt(undoStack.lastIndex)
        }
    }

    fun performRedo() {
        if (redoStack.isNotEmpty()) {
            allowHistoryCoalescing = false
            undoStack += snapshot
            snapshot = redoStack.removeAt(redoStack.lastIndex)
        }
    }

    fun resetEdits() {
        undoStack.clear()
        redoStack.clear()
        historyEvents.clear()
        allowHistoryCoalescing = false
        snapshot = StudioEditSnapshot()
        showOriginalCompare = false
    }

    fun clearEditHistory() {
        undoStack.clear()
        redoStack.clear()
        historyEvents.clear()
        allowHistoryCoalescing = false
    }

    fun undoHistoryEntry(eventIndex: Int) {
        val appliedCount = undoStack.size
        if (eventIndex !in 0 until appliedCount) return
        allowHistoryCoalescing = false
        // State sequence = prior states, current state, then redo states in forward order.
        val states = undoStack.toList() + listOf(snapshot) + redoStack.asReversed()
        snapshot = states[eventIndex]
        undoStack.clear()
        undoStack.addAll(states.take(eventIndex))
        redoStack.clear()
        redoStack.addAll(states.drop(eventIndex + 1).asReversed())
    }

    fun restoreHistoryEntry(eventIndex: Int) {
        val appliedCount = undoStack.size
        val states = undoStack.toList() + listOf(snapshot) + redoStack.asReversed()
        val targetStateIndex = eventIndex + 1
        if (eventIndex < appliedCount || targetStateIndex !in states.indices) return
        allowHistoryCoalescing = false
        snapshot = states[targetStateIndex]
        undoStack.clear()
        undoStack.addAll(states.take(targetStateIndex))
        redoStack.clear()
        redoStack.addAll(states.drop(targetStateIndex + 1).asReversed())
    }

    // Clear bitmap references on dispose so Compose never renders recycled bitmaps
    DisposableEffect(Unit) {
        onDispose {
            primarySourceBitmap = null
            secondarySourceBitmap = null
            renderedPreviewBitmap = null
            collagePreviewBitmap = null
            decodedBase64Bitmap = null
            watermarkLogoBitmap = null
            pdfPreviewBitmap = null
        }
    }

    LaunchedEffect(snapshot.watermark.imageUri) {
        val logoUri = snapshot.watermark.imageUri
        watermarkLogoBitmap = if (logoUri.isNullOrBlank()) {
            null
        } else {
            ImageToolboxEngine.decodeBitmap(context, logoUri, maxEdgePx = 512)
        }
    }

    LaunchedEffect(selectedPdfUri) {
        val uri = selectedPdfUri
        if (uri == null) {
            pdfPreviewBitmap = null
            pdfPageCount = 0
        } else {
            val (preview, count) = runCatching {
                ImageToolboxEngine.renderPdfPreviewPage(context, uri, pageIndex = 0)
            }.getOrDefault(null to 0)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            pdfPreviewBitmap = preview
            pdfPageCount = count
            if (count == 0) {
                onShowMessage("Could not read selected PDF")
            }
        }
    }

    // Load primary & secondary preview bitmaps whenever selectedItems changes
    LaunchedEffect(selectedItems) {
        val first = selectedItems.firstOrNull()
        val primaryChanged = first?.uri != lastPrimaryUri
        if (primaryChanged) {
            lastPrimaryUri = first?.uri
            if (selectedItems.size <= 1) {
                snapshot = StudioEditSnapshot()
                undoStack.clear()
                redoStack.clear()
                historyEvents.clear()
                allowHistoryCoalescing = false
                showOriginalCompare = false
                sampledSwatch = null
                sampledPoint = null
                renderedStrokeCount = 0
            }
        }

        val decodedFirst = first?.let { ImageToolboxEngine.decodeBitmap(context, it.uri, maxEdgePx = 1280) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        renderedPreviewTransform = TransformState()
        primarySourceBitmap = decodedFirst
        primaryLoadFailed = first != null && decodedFirst == null

        if (decodedFirst != null) {
            val realW = if (first != null && first.width > 0) first.width else decodedFirst.width
            val realH = if (first != null && first.height > 0) first.height else decodedFirst.height
            widthInput = realW.toString()
            heightInput = realH.toString()
            resizeOptions = resizeOptions.copy(widthPx = realW, heightPx = realH)
            paletteSwatches = withContext(Dispatchers.Default) {
                ImageToolboxEngine.extractDominantPalette(decodedFirst, maxColors = 8)
            }
        } else {
            paletteSwatches = emptyList()
        }

        val second = selectedItems.getOrNull(1)
        val decodedSecond = second?.let { ImageToolboxEngine.decodeBitmap(context, it.uri, maxEdgePx = 1080) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        secondarySourceBitmap = decodedSecond
    }

    // Keep the workspace preview synchronized with every edit and resize option.
    // Rendering is isolated from the UI thread and cancelled when newer state arrives.
    LaunchedEffect(primarySourceBitmap, snapshot, watermarkLogoBitmap, activeTool, studioSubTab, resizeOptions) {
        val src = primarySourceBitmap
        if (src == null || src.isRecycled) {
            renderedPreviewBitmap = null
            renderedStrokeCount = 0
            return@LaunchedEffect
        }

        val snapshotToRender = snapshot
        val logoToRender = watermarkLogoBitmap
        val isResizePreview = activeTool == ImageToolboxTool.RESIZE_COMPRESS ||
            activeTool == ImageToolboxTool.WEIGHT_RESIZE ||
            (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.RESIZE)

        val rendered = withContext(Dispatchers.Default) {
            val edited = ImageToolboxEngine.renderStudioSnapshot(src, snapshotToRender, logoToRender, draftPreview = true)
            if (!isResizePreview) {
                edited
            } else {
                val (targetWidth, targetHeight) = ImageToolboxEngine.computeTargetDimensions(
                    edited.width,
                    edited.height,
                    resizeOptions
                )
                // Preview resolution is capped; export still uses the full-resolution source.
                val scale = minOf(1f, 1280f / maxOf(targetWidth, targetHeight).toFloat())
                val previewWidth = (targetWidth * scale).roundToInt().coerceAtLeast(1)
                val previewHeight = (targetHeight * scale).roundToInt().coerceAtLeast(1)
                val preview = if (edited.width == previewWidth && edited.height == previewHeight) {
                    edited
                } else {
                    Bitmap.createScaledBitmap(edited, previewWidth, previewHeight, true).also {
                        if (!edited.isRecycled) edited.recycle()
                    }
                }
                preview
            }
        }

        // A cancelled render must never replace a newer preview.
        try {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (!rendered.isRecycled) rendered.recycle()
            throw cancelled
        }

        val old = renderedPreviewBitmap
        renderedPreviewBitmap = rendered
        renderedPreviewTransform = snapshotToRender.transform
        renderedStrokeCount = snapshotToRender.strokes.size
        if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DEVELOP) {
            developHistogram = withContext(Dispatchers.Default) {
                EmreDevelopEngine.computeHistogram(rendered)
            }
        }
        if (old != null && old !== rendered && !old.isRecycled) {
            // Let Compose complete a frame with the replacement before releasing the old bitmap.
            withFrameNanos { }
            if (!old.isRecycled) old.recycle()
        }
    }

    // Render live Collage/Stitch preview when active
    LaunchedEffect(activeTool, selectedItems, collageOptions) {
        if (activeTool != ImageToolboxTool.COLLAGE_STITCH || selectedItems.size < 2) {
            collagePreviewBitmap = null
            return@LaunchedEffect
        }
        val composed = withContext(Dispatchers.IO) {
            val loaded = selectedItems.take(9).mapNotNull {
                ImageToolboxEngine.decodeBitmap(context, it.uri, maxEdgePx = 960)
            }
            try {
                ImageToolboxEngine.composeStitchOrCollage(
                    loaded,
                    collageOptions.copy(targetMaxEdgePx = 1080)
                )
            } finally {
                loaded.forEach { it.recycle() }
            }
        }
        try {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (composed != null && !composed.isRecycled) composed.recycle()
            throw cancelled
        }
        collagePreviewBitmap = composed
    }

    // Sync resize mode when entering or leaving WEIGHT_RESIZE
    LaunchedEffect(activeTool) {
        if (activeTool == ImageToolboxTool.WEIGHT_RESIZE) {
            resizeOptions = resizeOptions.copy(mode = ResizeMode.TARGET_SIZE_KB)
        } else if (previousTool == ImageToolboxTool.WEIGHT_RESIZE && resizeOptions.mode == ResizeMode.TARGET_SIZE_KB) {
            resizeOptions = resizeOptions.copy(mode = ResizeMode.KEEP_SIZE)
        }
        previousTool = activeTool
    }

    BackHandler(enabled = activeTool != null && request.initialTool == null) {
        activeTool = null
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onShowMessage("Copied $label")
    }

    fun triggerSaveAction() {
        val tool = activeTool ?: return
        val effectiveTool = if (tool == ImageToolboxTool.SINGLE_EDIT) {
            when (studioSubTab) {
                StudioSubTab.SPLIT -> ImageToolboxTool.IMAGE_SPLITTER
                StudioSubTab.PDF -> ImageToolboxTool.PDF_EXPORT
                StudioSubTab.ZIP -> ImageToolboxTool.ZIP_EXPORT
                StudioSubTab.BASE64 -> ImageToolboxTool.BASE64_UTILS
                StudioSubTab.RESIZE -> ImageToolboxTool.RESIZE_COMPRESS
                else -> tool
            }
        } else {
            tool
        }
        if (isSaving) return
        scope.launch {
            isSaving = true
            batchProgress = null
            try {
                val result = when (effectiveTool) {
                    ImageToolboxTool.COLLAGE_STITCH -> {
                        if (selectedItems.isEmpty()) error("Select at least one image")
                        val fullBitmaps = withContext(Dispatchers.IO) {
                            selectedItems.take(9).mapNotNull {
                                ImageToolboxEngine.decodeBitmap(context, it.uri, maxEdgePx = 2048)
                            }
                        }
                        try {
                            val composed = withContext(Dispatchers.Default) {
                                ImageToolboxEngine.composeStitchOrCollage(fullBitmaps, collageOptions)
                            } ?: error("Could not compose collage")
                            try {
                                ImageToolboxEngine.saveBitmapToGallery(
                                    context = context,
                                    bitmap = composed,
                                    baseName = "collage",
                                    format = resizeOptions.format,
                                    quality = resizeOptions.quality,
                                    preserveExif = false,
                                    suffix = "collage"
                                )
                            } finally {
                                composed.recycle()
                            }
                        } finally {
                            fullBitmaps.forEach { it.recycle() }
                        }
                    }

                    ImageToolboxTool.PDF_EXPORT -> {
                        ImageToolboxEngine.exportImagesToPdf(
                            context = context,
                            items = selectedItems,
                            pageSizing = pdfPageSizing,
                            marginDp = pdfMarginDp,
                            onProgress = { batchProgress = it }
                        )
                    }

                    ImageToolboxTool.BASE64_UTILS -> {
                        val bmp = decodedBase64Bitmap ?: error("Decode a valid Base64 image first")
                        ImageToolboxEngine.saveBitmapToGallery(
                            context = context,
                            bitmap = bmp,
                            baseName = "base64_decoded",
                            format = OutputImageFormat.PNG,
                            preserveExif = false,
                            suffix = "decoded"
                        )
                    }

                    ImageToolboxTool.IMAGE_SPLITTER -> {
                        val first = selectedItems.firstOrNull() ?: error("Select an image to split")
                        ImageToolboxEngine.exportSplitGridToGallery(
                            context = context,
                            item = first,
                            options = gridSplitOptions,
                            format = resizeOptions.format,
                            quality = resizeOptions.quality,
                            onProgress = { batchProgress = it }
                        )
                    }

                    ImageToolboxTool.PDF_TO_IMAGES -> {
                        val uri = selectedPdfUri ?: error("Select a PDF file first")
                        ImageToolboxEngine.extractPdfPagesToGallery(
                            context = context,
                            pdfUri = uri,
                            options = pdfExtractOptions,
                            onProgress = { batchProgress = it }
                        )
                    }

                    ImageToolboxTool.ZIP_EXPORT -> {
                        if (selectedItems.isEmpty()) error("Select at least one image")
                        ImageToolboxEngine.exportImagesToZip(
                            context = context,
                            items = selectedItems,
                            snapshot = snapshot,
                            resizeOptions = resizeOptions,
                            onProgress = { batchProgress = it }
                        )
                    }

                    else -> {
                        if (selectedItems.isEmpty()) error("Select at least one image")
                        val effectiveResizeOptions = when (effectiveTool) {
                            ImageToolboxTool.SINGLE_EDIT,
                            ImageToolboxTool.RESIZE_COMPRESS,
                            ImageToolboxTool.WEIGHT_RESIZE -> resizeOptions
                            else -> ResizeConvertOptions(preserveExif = resizeOptions.preserveExif)
                        }
                        ImageToolboxEngine.runBatchEdit(
                            context = context,
                            items = selectedItems,
                            snapshot = snapshot,
                            resizeOptions = effectiveResizeOptions,
                            onProgress = { batchProgress = it }
                        )
                    }
                }
                onShowMessage(result.summary)
                onSaved(
                    result,
                    request.returnToViewerOnSave &&
                        selectedItems.size == 1 &&
                        effectiveTool !in setOf(ImageToolboxTool.PDF_EXPORT, ImageToolboxTool.PDF_TO_IMAGES, ImageToolboxTool.ZIP_EXPORT, ImageToolboxTool.IMAGE_SPLITTER)
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                onShowMessage(t.message ?: "Operation failed")
            } finally {
                isSaving = false
                batchProgress = null
            }
        }
    }

    val canSaveCurrentTool = when {
        activeTool == null || activeTool == ImageToolboxTool.COMPARE || activeTool == ImageToolboxTool.COLOR_PALETTE -> false
        activeTool == ImageToolboxTool.BASE64_UTILS || (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.BASE64) -> decodedBase64Bitmap != null
        activeTool == ImageToolboxTool.PDF_TO_IMAGES -> selectedPdfUri != null && pdfPageCount > 0
        activeTool == ImageToolboxTool.COLLAGE_STITCH -> selectedItems.size >= 2
        else -> selectedItems.isNotEmpty() && !(selectedItems.size == 1 && primaryLoadFailed)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("image_toolbox_screen")
    ) {
        if (activeTool == null) {
            // =============================================================
            // HUB MODE
            // =============================================================
            val visibleTools = remember(selectedCategory) {
                if (selectedCategory == ImageToolboxCategory.ALL) {
                    ImageToolboxTool.entries
                } else {
                    ImageToolboxTool.entries.filter { it.category == selectedCategory }
                }
            }

            LazyColumn(
                flingBehavior = rememberGalleryFlingBehavior(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 76.dp,
                    bottom = 104.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {

                val rows = visibleTools.chunked(2)
                items(rows.size) { rowIndex ->
                    val pair = rows[rowIndex]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { tool ->
                            ToolboxToolCard(
                                title = tool.title,
                                badge = when {
                                    tool.requiresMultipleImages -> "Multi-image"
                                    tool.supportsBatch -> "Single & Batch"
                                    else -> tool.category.label
                                },
                                icon = iconForTool(tool),
                                onClick = {
                                    activeTool = tool
                                    if (selectedItems.isEmpty() && !tool.canRunWithoutImages) {
                                        pickerAllowMultiple = tool.supportsBatch || tool.requiresMultipleImages
                                        showPickerSheet = true
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("toolbox_tool_${tool.name.lowercase()}")
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            // =============================================================
            // ACTIVE TOOL WORKSPACE (Fixed Canvas Container + Scrollable Controls)
            // =============================================================
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(top = 72.dp, bottom = 88.dp)
                    .onSizeChanged { workspaceHeightPx = it.height.toFloat().coerceAtLeast(1f) }
            ) {
                // Fixed Preview Canvas Container (stays pinned while scrolling controls)
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(previewAreaFraction)
                        .padding(horizontal = 16.dp)
                        .testTag("image_toolbox_fixed_canvas")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when (activeTool) {
                            ImageToolboxTool.CROP_ROTATE -> {
                                val bmp = primarySourceBitmap
                                if (bmp != null) {
                                    InteractiveCropPreview(
                                        bitmap = bmp,
                                        cropRect = snapshot.transform.cropRect,
                                        transform = snapshot.transform,
                                        onCropChange = { newRect ->
                                            snapshot = snapshot.copy(
                                                transform = snapshot.transform.copy(cropRect = newRect)
                                            )
                                        },
                                        onCropChangeFinished = { newRect ->
                                            pushSnapshot(snapshot.copy(
                                                transform = snapshot.transform.copy(cropRect = newRect)
                                            ))
                                        }
                                    )
                                } else {
                                    EmptyPickPlaceholder(
                                        label = if (primaryLoadFailed) "Could not decode image — tap to pick another" else "Select an image from your gallery"
                                    ) {
                                        pickerAllowMultiple = false
                                        showPickerSheet = true
                                    }
                                }
                            }

                            ImageToolboxTool.DRAW_MARKUP -> {
                                val bmp = renderedPreviewBitmap ?: primarySourceBitmap
                                if (bmp != null) {
                                    val pendingStrokes = if (snapshot.strokes.size > renderedStrokeCount) {
                                        snapshot.strokes.drop(renderedStrokeCount)
                                    } else {
                                        emptyList()
                                    }
                                    InteractiveMarkupCanvas(
                                        bitmap = bmp,
                                        tool = markupTool,
                                        colorArgb = markupColorArgb,
                                        widthFraction = markupWidthFraction,
                                        existingStrokes = pendingStrokes,
                                        onAddStroke = { stroke ->
                                            pushSnapshot(snapshot.copy(strokes = snapshot.strokes + stroke))
                                        }
                                    )
                                } else {
                                    EmptyPickPlaceholder(
                                        label = if (primaryLoadFailed) "Could not decode image — tap to pick another" else "Select an image from your gallery"
                                    ) {
                                        pickerAllowMultiple = false
                                        showPickerSheet = true
                                    }
                                }
                            }

                            ImageToolboxTool.COLLAGE_STITCH -> {
                                val bmp = collagePreviewBitmap
                                if (bmp != null) {
                                    BitmapPreviewCard(bitmap = bmp)
                                } else {
                                    EmptyPickPlaceholder(label = "Pick 2+ images to stitch or build a collage") {
                                        pickerAllowMultiple = true
                                        showPickerSheet = true
                                    }
                                }
                            }

                            ImageToolboxTool.COMPARE -> {
                                val left = primarySourceBitmap
                                val right = secondarySourceBitmap ?: renderedPreviewBitmap
                                if (left != null && right != null) {
                                    SplitComparePreview(leftBitmap = left, rightBitmap = right)
                                } else {
                                    EmptyPickPlaceholder(label = "Pick 2 images to compare side by side") {
                                        pickerAllowMultiple = true
                                        showPickerSheet = true
                                    }
                                }
                            }

                            ImageToolboxTool.COLOR_PALETTE -> {
                                val bmp = primarySourceBitmap
                                if (bmp != null) {
                                    EyedropperPreview(
                                        bitmap = bmp,
                                        samplePoint = sampledPoint,
                                        onSample = { pt ->
                                            sampledPoint = pt
                                            sampledSwatch = ImageToolboxEngine.samplePixelColor(bmp, pt.x, pt.y)
                                        }
                                    )
                                } else {
                                    EmptyPickPlaceholder {
                                        pickerAllowMultiple = false
                                        showPickerSheet = true
                                    }
                                }
                            }

                            ImageToolboxTool.BASE64_UTILS -> {
                                val bmp = decodedBase64Bitmap ?: primarySourceBitmap
                                if (bmp != null) {
                                    BitmapPreviewCard(bitmap = bmp)
                                }
                            }

                            ImageToolboxTool.IMAGE_SPLITTER -> {
                                val bmp = primarySourceBitmap
                                if (bmp != null) {
                                    GridSplitPreview(
                                        bitmap = bmp,
                                        rows = gridSplitOptions.rows,
                                        cols = gridSplitOptions.cols
                                    )
                                } else {
                                    EmptyPickPlaceholder(label = "Select an image to slice into tiles") {
                                        pickerAllowMultiple = false
                                        showPickerSheet = true
                                    }
                                }
                            }

                            ImageToolboxTool.PDF_TO_IMAGES -> {
                                val bmp = pdfPreviewBitmap
                                if (bmp != null) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        BitmapPreviewCard(bitmap = bmp)
                                        Surface(
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.65f),
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(10.dp)
                                        ) {
                                            Text(
                                                text = "$pdfPageCount ${if (pdfPageCount == 1) "page" else "pages"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                } else {
                                    EmptyPickPlaceholder(label = "Tap to select a PDF file to extract pages") {
                                        openPdfLauncher.launch(arrayOf("application/pdf"))
                                    }
                                }
                            }

                            else -> {
                                val displayBmp = if (showOriginalCompare) primarySourceBitmap else (renderedPreviewBitmap ?: primarySourceBitmap)
                                if (displayBmp != null) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val useImmediateTransform = activeTool == ImageToolboxTool.SINGLE_EDIT && !showOriginalCompare
                                        val rotationDelta = if (useImmediateTransform) {
                                            (snapshot.transform.rotationDegrees - renderedPreviewTransform.rotationDegrees) +
                                                (snapshot.transform.straightenDegrees - renderedPreviewTransform.straightenDegrees)
                                        } else 0f
                                        val flipHorizontalDelta = useImmediateTransform &&
                                            snapshot.transform.flipHorizontal != renderedPreviewTransform.flipHorizontal
                                        val flipVerticalDelta = useImmediateTransform &&
                                            snapshot.transform.flipVertical != renderedPreviewTransform.flipVertical

                                        if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.CROP && primarySourceBitmap != null) {
                                            InteractiveCropPreview(
                                                bitmap = primarySourceBitmap!!,
                                                cropRect = snapshot.transform.cropRect,
                                                transform = snapshot.transform,
                                                onCropChange = { newRect ->
                                                    snapshot = snapshot.copy(
                                                        transform = snapshot.transform.copy(cropRect = newRect)
                                                    )
                                                },
                                                onCropChangeFinished = { newRect ->
                                                    pushSnapshot(snapshot.copy(
                                                        transform = snapshot.transform.copy(cropRect = newRect)
                                                    ))
                                                }
                                            )
                                        } else if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DRAW) {
                                            val pendingStrokes = if (snapshot.strokes.size > renderedStrokeCount) {
                                                snapshot.strokes.drop(renderedStrokeCount)
                                            } else {
                                                emptyList()
                                            }
                                            InteractiveMarkupCanvas(
                                                bitmap = displayBmp,
                                                tool = markupTool,
                                                colorArgb = markupColorArgb,
                                                widthFraction = markupWidthFraction,
                                                existingStrokes = pendingStrokes,
                                                onAddStroke = { stroke ->
                                                    pushSnapshot(snapshot.copy(strokes = snapshot.strokes + stroke))
                                                },
                                                rotationDegrees = rotationDelta,
                                                flipHorizontal = flipHorizontalDelta,
                                                flipVertical = flipVerticalDelta
                                            )
                                        } else if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.COMPARE && primarySourceBitmap != null) {
                                            SplitComparePreview(
                                                leftBitmap = primarySourceBitmap!!,
                                                rightBitmap = renderedPreviewBitmap ?: primarySourceBitmap!!
                                            )
                                        } else if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.PALETTE) {
                                            EyedropperPreview(
                                                bitmap = displayBmp,
                                                samplePoint = sampledPoint,
                                                onSample = { pt ->
                                                    sampledPoint = pt
                                                    sampledSwatch = ImageToolboxEngine.samplePixelColor(displayBmp, pt.x, pt.y)
                                                }
                                            )
                                        } else if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.SPLIT) {
                                            GridSplitPreview(
                                                bitmap = displayBmp,
                                                rows = gridSplitOptions.rows,
                                                cols = gridSplitOptions.cols
                                            )
                                        } else if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.BASE64) {
                                            BitmapPreviewCard(bitmap = decodedBase64Bitmap ?: displayBmp)
                                        } else {
                                            BitmapPreviewCard(
                                                bitmap = displayBmp,
                                                rotationDegrees = rotationDelta,
                                                flipHorizontal = flipHorizontalDelta,
                                                flipVertical = flipVerticalDelta
                                            )
                                        }

                                        if (snapshot.hasChanges && !(activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab in setOf(StudioSubTab.CROP, StudioSubTab.DRAW, StudioSubTab.COMPARE, StudioSubTab.PALETTE, StudioSubTab.SPLIT, StudioSubTab.BASE64))) {
                                            ToolboxPillChip(
                                                label = if (showOriginalCompare) "Original" else "Compare",
                                                selected = showOriginalCompare,
                                                icon = Icons.Outlined.Visibility,
                                                onClick = { showOriginalCompare = !showOriginalCompare },
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(10.dp)
                                            )
                                        }
                                    }
                                } else {
                                    EmptyPickPlaceholder {
                                        pickerAllowMultiple = activeTool!!.supportsBatch
                                        showPickerSheet = true
                                    }
                                }
                            }
                        }
                    }

                }

                // Drag handle to resize the preview and controls regions.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .pointerInput(workspaceHeightPx) {
                            detectVerticalDragGestures { change, dragAmount ->
                                change.consume()
                                previewAreaFraction = (previewAreaFraction + dragAmount / workspaceHeightPx)
                                    .coerceIn(0.30f, 0.80f)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = 42.dp, height = 5.dp),
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    ) {}
                }

                // History is a dedicated scrollable view; all other tools retain the standard controls list.
                if (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.HISTORY) {
                    StudioHistoryPanel(
                        entries = historyEvents.toList(),
                        activeCount = undoStack.size,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f - previewAreaFraction),
                        onUndoEntry = ::undoHistoryEntry,
                        onRestoreEntry = ::restoreHistoryEntry,
                        onClearHistory = ::clearEditHistory
                    )
                } else {
                // Scrollable Tool Controls Panel underneath the fixed canvas
                LazyColumn(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 16.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f - previewAreaFraction)
                ) {
                    // Tool-specific Controls Panel
                    item(key = "controls_panel") {
                        when {
                            activeTool == ImageToolboxTool.CROP_ROTATE ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.CROP) -> {
                                CropTransformControls(
                                    snapshot = snapshot,
                                    imageWidth = primarySourceBitmap?.width ?: 1000,
                                    imageHeight = primarySourceBitmap?.height ?: 1000,
                                    onUpdate = ::pushSnapshot
                                )
                            }

                            activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DEVELOP -> {
                                val hasCopied = remember(copiedRecipeVersion) {
                                    EmreDevelopRecipeClipboard.copiedRecipe != null
                                }
                                EmreDevelopControls(
                                    settings = snapshot.develop,
                                    histogram = developHistogram,
                                    onChange = { nextDev -> pushSnapshot(snapshot.copy(develop = nextDev)) },
                                    onAutoDevelop = {
                                        val srcBmp = primarySourceBitmap ?: return@EmreDevelopControls
                                        scope.launch {
                                            val auto = withContext(Dispatchers.Default) {
                                                EmreDevelopEngine.computeAutoDevelop(srcBmp, snapshot.develop)
                                            }
                                            pushSnapshot(snapshot.copy(develop = auto))
                                            onShowMessage("Auto tone applied")
                                        }
                                    },
                                    onCopyRecipe = {
                                        EmreDevelopRecipeClipboard.copiedRecipe = snapshot.develop
                                        copiedRecipeVersion++
                                        onShowMessage("Develop recipe copied")
                                    },
                                    onPasteRecipe = {
                                        val copied = EmreDevelopRecipeClipboard.copiedRecipe
                                        if (copied != null) {
                                            pushSnapshot(snapshot.copy(develop = copied))
                                            onShowMessage("Develop recipe pasted")
                                        }
                                    },
                                    hasCopiedRecipe = hasCopied
                                )
                            }

                            activeTool == ImageToolboxTool.FILTERS_ADJUST ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && (studioSubTab == StudioSubTab.FILTERS || studioSubTab == StudioSubTab.ADJUST)) -> {
                                FiltersAndAdjustControls(
                                    adjustments = snapshot.adjustments,
                                    showFiltersFirst = activeTool == ImageToolboxTool.FILTERS_ADJUST || studioSubTab == StudioSubTab.FILTERS,
                                    onChange = { nextAdj -> pushSnapshot(snapshot.copy(adjustments = nextAdj)) },
                                    onCommit = { nextAdj -> pushSnapshot(snapshot.copy(adjustments = nextAdj)) }
                                )
                            }

                            activeTool == ImageToolboxTool.DRAW_MARKUP ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DRAW) -> {
                                DrawMarkupControls(
                                    activeTool = markupTool,
                                    onSelectTool = { markupTool = it },
                                    colorArgb = markupColorArgb,
                                    onSelectColor = { markupColorArgb = it },
                                    widthFraction = markupWidthFraction,
                                    onWidthChange = { markupWidthFraction = it },
                                    strokeCount = snapshot.strokes.size,
                                    onClearStrokes = { pushSnapshot(snapshot.copy(strokes = emptyList())) }
                                )
                            }

                            activeTool == ImageToolboxTool.WATERMARK ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.WATERMARK) -> {
                                WatermarkControls(
                                    watermark = snapshot.watermark,
                                    onChange = { wm -> pushSnapshot(snapshot.copy(watermark = wm)) },
                                    onPickLogo = {
                                        pickingWatermarkLogo = true
                                        pickerAllowMultiple = false
                                        showPickerSheet = true
                                    },
                                    onClearLogo = {
                                        pushSnapshot(snapshot.copy(watermark = snapshot.watermark.copy(imageUri = null)))
                                    },
                                    onInsertDateStamp = {
                                        val millis = selectedItems.firstOrNull()?.dateTakenMillis
                                            ?.takeIf { it > 0L }
                                            ?: System.currentTimeMillis()
                                        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                                            .format(java.util.Date(millis))
                                        pushSnapshot(snapshot.copy(watermark = snapshot.watermark.copy(text = stamp)))
                                    }
                                )
                            }

                            activeTool == ImageToolboxTool.RESIZE_COMPRESS ||
                                activeTool == ImageToolboxTool.WEIGHT_RESIZE ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.RESIZE) -> {
                                ResizeConvertControls(
                                    options = resizeOptions,
                                    widthInput = widthInput,
                                    heightInput = heightInput,
                                    targetKbInput = targetKbInput,
                                    sourceWidth = primarySourceBitmap?.width ?: 1920,
                                    sourceHeight = primarySourceBitmap?.height ?: 1080,
                                    onWidthInputChange = { txt ->
                                        widthInput = txt
                                        txt.toIntOrNull()?.let { w ->
                                            val srcW = (primarySourceBitmap?.width ?: 1920).coerceAtLeast(1)
                                            val srcH = (primarySourceBitmap?.height ?: 1080).coerceAtLeast(1)
                                            val newH = if (resizeOptions.lockAspectRatio) {
                                                ((w.toFloat() / srcW) * srcH).roundToInt().coerceAtLeast(1)
                                            } else resizeOptions.heightPx
                                            if (resizeOptions.lockAspectRatio) heightInput = newH.toString()
                                            resizeOptions = resizeOptions.copy(widthPx = w, heightPx = newH)
                                        }
                                    },
                                    onHeightInputChange = { txt ->
                                        heightInput = txt
                                        txt.toIntOrNull()?.let { h ->
                                            val srcW = (primarySourceBitmap?.width ?: 1920).coerceAtLeast(1)
                                            val srcH = (primarySourceBitmap?.height ?: 1080).coerceAtLeast(1)
                                            val newW = if (resizeOptions.lockAspectRatio) {
                                                ((h.toFloat() / srcH) * srcW).roundToInt().coerceAtLeast(1)
                                            } else resizeOptions.widthPx
                                            if (resizeOptions.lockAspectRatio) widthInput = newW.toString()
                                            resizeOptions = resizeOptions.copy(widthPx = newW, heightPx = h)
                                        }
                                    },
                                    onTargetKbInputChange = { txt ->
                                        targetKbInput = txt
                                        txt.toIntOrNull()?.let { kb ->
                                            resizeOptions = resizeOptions.copy(targetSizeKb = kb.coerceAtLeast(8))
                                        }
                                    },
                                    onOptionsChange = { resizeOptions = it }
                                )
                            }

                            activeTool == ImageToolboxTool.COLLAGE_STITCH -> {
                                CollageStitchControls(
                                    options = collageOptions,
                                    onChange = { collageOptions = it }
                                )
                            }

                            activeTool == ImageToolboxTool.COLOR_PALETTE ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.PALETTE) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (sampledSwatch != null) {
                                        Text(
                                            text = "Sampled Pixel",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        PaletteSwatchRow(
                                            swatch = sampledSwatch!!,
                                            onCopyHex = { copyToClipboard("HEX", it) }
                                        )
                                    }
                                    if (paletteSwatches.isNotEmpty()) {
                                        Text(
                                            text = "Dominant Palette",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        paletteSwatches.forEach { swatch ->
                                            PaletteSwatchRow(
                                                swatch = swatch,
                                                onCopyHex = { copyToClipboard("HEX", it) }
                                            )
                                        }
                                    }
                                }
                            }

                            activeTool == ImageToolboxTool.PDF_EXPORT ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.PDF) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "Page Size",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    ToolboxAdaptivePillRow(
                                        items = PdfPageSizing.entries,
                                        label = { it.label },
                                        selected = { pdfPageSizing == it },
                                        onClick = { pdfPageSizing = it }
                                    )
                                    if (pdfPageSizing != PdfPageSizing.FIT_IMAGE) {
                                        ToolboxSliderRow(
                                            label = "Page Margin",
                                            value = pdfMarginDp.toFloat(),
                                            valueRange = 0f..72f,
                                            valueText = "${pdfMarginDp}dp",
                                            onValueChange = { pdfMarginDp = it.roundToInt() }
                                        )
                                    }
                                }
                            }

                            activeTool == ImageToolboxTool.IMAGE_SPLITTER ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.SPLIT) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "Grid Presets (${gridSplitOptions.rows} × ${gridSplitOptions.cols} = ${gridSplitOptions.rows * gridSplitOptions.cols} tiles)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    val presets = listOf(
                                        "2×2" to GridSplitOptions(2, 2),
                                        "3×3" to GridSplitOptions(3, 3),
                                        "1×3" to GridSplitOptions(1, 3),
                                        "3×1" to GridSplitOptions(3, 1),
                                        "2×3" to GridSplitOptions(2, 3),
                                        "3×2" to GridSplitOptions(3, 2)
                                    )
                                    ToolboxAdaptivePillRow(
                                        items = presets,
                                        label = { it.first },
                                        selected = { it.second == gridSplitOptions },
                                        minItemWidth = 64.dp,
                                        onClick = { (_, opt) -> gridSplitOptions = opt }
                                    )
                                    ToolboxSliderRow(
                                        label = "Rows",
                                        value = gridSplitOptions.rows.toFloat(),
                                        valueRange = 1f..6f,
                                        valueText = "${gridSplitOptions.rows}",
                                        onValueChange = { gridSplitOptions = gridSplitOptions.copy(rows = it.roundToInt()) }
                                    )
                                    ToolboxSliderRow(
                                        label = "Columns",
                                        value = gridSplitOptions.cols.toFloat(),
                                        valueRange = 1f..6f,
                                        valueText = "${gridSplitOptions.cols}",
                                        onValueChange = { gridSplitOptions = gridSplitOptions.copy(cols = it.roundToInt()) }
                                    )
                                    ToolboxAdaptivePillRow(
                                        items = OutputImageFormat.entries,
                                        label = { it.label },
                                        selected = { resizeOptions.format == it },
                                        minItemWidth = 76.dp,
                                        onClick = { fmt -> resizeOptions = resizeOptions.copy(format = fmt) }
                                    )
                                }
                            }

                            activeTool == ImageToolboxTool.PDF_TO_IMAGES -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    ToolboxPillChip(
                                        label = if (selectedPdfUri != null) "Change PDF ($pdfPageCount pages)" else "Choose PDF Document",
                                        selected = true,
                                        icon = Icons.Default.PictureAsPdf,
                                        onClick = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    ToolboxSliderRow(
                                        label = "Render Scale",
                                        value = pdfExtractOptions.scaleFactor,
                                        valueRange = 1f..3f,
                                        valueText = String.format(java.util.Locale.US, "%.1fx", pdfExtractOptions.scaleFactor),
                                        onValueChange = { pdfExtractOptions = pdfExtractOptions.copy(scaleFactor = it) }
                                    )
                                    ToolboxAdaptivePillRow(
                                        items = OutputImageFormat.entries,
                                        label = { it.label },
                                        selected = { pdfExtractOptions.format == it },
                                        minItemWidth = 76.dp,
                                        onClick = { fmt -> pdfExtractOptions = pdfExtractOptions.copy(format = fmt) }
                                    )
                                }
                            }

                            activeTool == ImageToolboxTool.ZIP_EXPORT ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.ZIP) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "Archive ${selectedItems.size} ${if (selectedItems.size == 1) "image" else "images"} into a ZIP in Documents/EmreGallery",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    ToolboxAdaptivePillRow(
                                        items = OutputImageFormat.entries,
                                        label = { it.label },
                                        selected = { resizeOptions.format == it },
                                        minItemWidth = 76.dp,
                                        onClick = { fmt -> resizeOptions = resizeOptions.copy(format = fmt) }
                                    )
                                    if (resizeOptions.format.supportsQuality) {
                                        ToolboxSliderRow(
                                            label = "Quality",
                                            value = resizeOptions.quality.toFloat(),
                                            valueRange = 10f..100f,
                                            valueText = "${resizeOptions.quality}%",
                                            onValueChange = { resizeOptions = resizeOptions.copy(quality = it.roundToInt()) }
                                        )
                                    }
                                }
                            }

                            activeTool == ImageToolboxTool.BASE64_UTILS ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.BASE64) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        ToolboxPillChip(
                                            label = "Encode",
                                            selected = true,
                                            icon = Icons.Default.Code,
                                            onClick = {
                                                val bmp = primarySourceBitmap
                                                if (bmp == null) {
                                                    pickerAllowMultiple = false
                                                    showPickerSheet = true
                                                } else {
                                                    scope.launch {
                                                        base64Text = withContext(Dispatchers.Default) {
                                                            ImageToolboxEngine.encodeToBase64DataUri(bmp, resizeOptions.format, resizeOptions.quality)
                                                        }
                                                        onShowMessage("Encoded ${base64Text.length} chars")
                                                    }
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        ToolboxPillChip(
                                            label = "Decode",
                                            selected = false,
                                            icon = Icons.Default.Image,
                                            onClick = {
                                                scope.launch {
                                                    val decoded = withContext(Dispatchers.Default) {
                                                        ImageToolboxEngine.decodeFromBase64(base64Text)
                                                    }
                                                    if (decoded != null) {
                                                        decodedBase64Bitmap = decoded
                                                        onShowMessage("Decoded ${decoded.width}×${decoded.height}")
                                                    } else {
                                                        onShowMessage("Invalid Base64 image data")
                                                    }
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (base64Text.isNotBlank()) {
                                            ToolboxPillChip(
                                                label = "Copy",
                                                selected = false,
                                                icon = Icons.Default.ContentCopy,
                                                onClick = { copyToClipboard("Base64", base64Text) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    EmreTextField(
                                        value = base64Text,
                                        onValueChange = { base64Text = it },
                                        label = { Text("Base64 / Data URI") },
                                        maxLines = 6,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            activeTool == ImageToolboxTool.COMPARE ||
                                (activeTool == ImageToolboxTool.SINGLE_EDIT && studioSubTab == StudioSubTab.COMPARE) -> Unit
                        }
                    }
                }
                }
            }
        }
        // Default floating pill Top Bar: Back + Title + all editor action buttons
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 4.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(
                            onClick = {
                                if (activeTool != null && request.initialTool == null) {
                                    activeTool = null
                                } else {
                                    onBack()
                                }
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("image_toolbox_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            if (activeTool != ImageToolboxTool.SINGLE_EDIT) {
                                Text(
                                    text = activeTool?.title ?: "Image Toolbox",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            if (activeTool != null && selectedItems.size > 1) {
                                Text(
                                    text = "${selectedItems.size} images · Batch",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }

                    // All action buttons consolidated cleanly inside the top bar
                    if (activeTool != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (activeTool != ImageToolboxTool.BASE64_UTILS) {
                                IconButton(
                                    onClick = {
                                        pickerAllowMultiple = activeTool!!.supportsBatch || activeTool!!.requiresMultipleImages
                                        showPickerSheet = true
                                    },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("toolbox_top_pick_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PhotoLibrary,
                                        contentDescription = "Change images",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            if (selectedItems.size > 1 && activeTool != ImageToolboxTool.BASE64_UTILS) {
                                IconButton(
                                    onClick = { selectedItems = emptyList() },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Clear selected images",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            if (activeTool == ImageToolboxTool.SINGLE_EDIT && primarySourceBitmap != null) {
                                IconButton(
                                    onClick = { showOriginalCompare = !showOriginalCompare },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CompareArrows,
                                        contentDescription = "Compare original",
                                        tint = if (showOriginalCompare) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            if (undoStack.isNotEmpty() || redoStack.isNotEmpty() || snapshot.hasChanges) {
                                IconButton(
                                    onClick = ::performUndo,
                                    enabled = undoStack.isNotEmpty(),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                        contentDescription = "Undo",
                                        tint = if (undoStack.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                                IconButton(
                                    onClick = ::performRedo,
                                    enabled = redoStack.isNotEmpty(),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = "Redo",
                                        tint = if (redoStack.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                                IconButton(
                                    onClick = ::resetEdits,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.RestartAlt,
                                        contentDescription = "Reset edits",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            if (isSaving) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = MaterialTheme.colorScheme.inverseOnSurface,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        val progress = batchProgress
                                        Text(
                                            text = if (progress != null) "${progress.current}/${progress.total}" else "Saving…",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            } else if (canSaveCurrentTool) {
                                ToolboxPillChip(
                                    label = when {
                                        activeTool == ImageToolboxTool.PDF_EXPORT -> "Export PDF"
                                        activeTool == ImageToolboxTool.PDF_TO_IMAGES -> "Extract ($pdfPageCount)"
                                        activeTool == ImageToolboxTool.IMAGE_SPLITTER -> "Split (${gridSplitOptions.rows * gridSplitOptions.cols})"
                                        activeTool == ImageToolboxTool.ZIP_EXPORT -> "Export ZIP"
                                        selectedItems.size > 1 && activeTool != ImageToolboxTool.COLLAGE_STITCH -> "Run (${selectedItems.size})"
                                        else -> "Save"
                                    },
                                    selected = true,
                                    icon = Icons.Outlined.Check,
                                    onClick = { triggerSaveAction() },
                                    modifier = Modifier.testTag("image_toolbox_save_button")
                                )
                            }
                        }
                    }
                }
            }
        }

        // Standard editor-style Floating Bottom Navigation Bar (Adobe / Picsart tool & option dock)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 6.dp,
                shadowElevation = 10.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .testTag("image_toolbox_bottom_bar")
            ) {
                when (activeTool) {
                    null -> {
                        ToolboxAdaptiveBottomNavRow(
                            items = ImageToolboxCategory.entries,
                            key = { it.name },
                            label = { it.label },
                            icon = ::iconForCategory,
                            selected = { selectedCategory == it },
                            onClick = { selectedCategory = it }
                        )
                    }

                    ImageToolboxTool.SINGLE_EDIT -> {
                        ToolboxAdaptiveBottomNavRow(
                            items = StudioSubTab.entries,
                            key = { it.name },
                            label = { it.label },
                            icon = ::iconForStudioSubTab,
                            selected = { studioSubTab == it },
                            tag = { "toolbox_editor_tab_${it.name.lowercase()}" },
                            onClick = { studioSubTab = it }
                        )
                    }

                    else -> {
                        ToolboxAdaptiveBottomNavRow(
                            items = ImageToolboxTool.entries,
                            key = { it.name },
                            label = { it.shortTitle },
                            icon = ::iconForTool,
                            selected = { activeTool == it },
                            tag = { "toolbox_bottom_tool_${it.name.lowercase()}" },
                            onClick = { tool ->
                                activeTool = tool
                                if (selectedItems.isEmpty() && !tool.canRunWithoutImages) {
                                    pickerAllowMultiple = tool.supportsBatch || tool.requiresMultipleImages
                                    showPickerSheet = true
                                }
                            }
                        )
                    }
                }
            }
        }

        if (showPickerSheet) {
            ToolboxMediaPickerSheet(
                allImages = galleryImages,
                initialSelectedUris = if (pickingWatermarkLogo) {
                    setOfNotNull(snapshot.watermark.imageUri)
                } else {
                    selectedItems.map { it.uri }.toSet()
                },
                allowMultiple = if (pickingWatermarkLogo) false else pickerAllowMultiple,
                onConfirm = { picked ->
                    if (pickingWatermarkLogo) {
                        val logoUri = picked.firstOrNull()?.uri
                        if (logoUri != null) {
                            pushSnapshot(snapshot.copy(watermark = snapshot.watermark.copy(imageUri = logoUri)))
                        }
                        pickingWatermarkLogo = false
                    } else {
                        selectedItems = picked
                    }
                    showPickerSheet = false
                },
                onDismiss = {
                    pickingWatermarkLogo = false
                    showPickerSheet = false
                }
            )
        }
    }
}

@Composable
private fun BitmapPreviewCard(
    bitmap: Bitmap,
    rotationDegrees: Float = 0f,
    flipHorizontal: Boolean = false,
    flipVertical: Boolean = false
) {
    val img = remember(bitmap) { bitmap.asImageBitmap() }
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offsetX by remember(bitmap) { mutableFloatStateOf(0f) }
    var offsetY by remember(bitmap) { mutableFloatStateOf(0f) }
    val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 6f)
                    scale = next
                    offsetX = if (next == 1f) 0f else offsetX + pan.x
                    offsetY = if (next == 1f) 0f else offsetY + pan.y
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // Size the unrotated image so its rotated bounds remain inside the canvas.
        // rotation/flip are graphics-layer properties and do not wait for bitmap rendering.
        val radians = Math.toRadians(rotationDegrees.toDouble())
        val cosAngle = abs(cos(radians)).toFloat()
        val sinAngle = abs(sin(radians)).toFloat()
        val fittedHeight = minOf(
            maxHeight.value / (sinAngle * aspect + cosAngle).coerceAtLeast(0.001f),
            maxWidth.value / (cosAngle * aspect + sinAngle).coerceAtLeast(0.001f)
        ).coerceAtLeast(1f).dp
        val fittedWidth = fittedHeight * aspect

        Image(
            bitmap = img,
            contentDescription = "Image preview. Pinch to zoom.",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .width(fittedWidth)
                .height(fittedHeight)
                .graphicsLayer {
                    rotationZ = rotationDegrees
                    scaleX = scale * (if (flipHorizontal) -1f else 1f)
                    scaleY = scale * (if (flipVertical) -1f else 1f)
                    translationX = offsetX
                    translationY = offsetY
                    clip = false
                }
        )
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.62f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
        ) {
            val swapAxes = abs(((rotationDegrees % 180f) + 180f) % 180f - 90f) < 45f
            Text(
                text = if (swapAxes) "${bitmap.height} × ${bitmap.width}" else "${bitmap.width} × ${bitmap.height}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun EmptyPickPlaceholder(
    label: String = "Select an image from your gallery",
    onPick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onPick)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.PhotoLibrary,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(34.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


@Composable
private fun StudioHistoryPanel(
    entries: List<StudioHistoryEvent>,
    activeCount: Int,
    modifier: Modifier = Modifier,
    onUndoEntry: (Int) -> Unit,
    onRestoreEntry: (Int) -> Unit = {},
    onClearHistory: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    bottomContentPadding: Dp = 16.dp
) {
    var activeFilter by remember { mutableStateOf(StudioHistoryFilter.ALL) }
    var showClearDialog by remember { mutableStateOf(false) }

    val safeActiveCount = activeCount.coerceIn(0, entries.size)
    val undoneCount = entries.size - safeActiveCount
    val showFilterRow = safeActiveCount > 0 && undoneCount > 0
    val visibleEntries = remember(entries, activeFilter, safeActiveCount, showFilterRow) {
        entries.mapIndexed { index, entry ->
            Triple(index, entry, index >= safeActiveCount)
        }.asReversed().filter { (_, _, isUndone) ->
            !showFilterRow || when (activeFilter) {
                StudioHistoryFilter.ALL -> true
                StudioHistoryFilter.ACTIVE -> !isUndone
                StudioHistoryFilter.UNDONE -> isUndone
            }
        }
    }

    val scope = rememberCoroutineScope()
    val showBackToTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (safeActiveCount > 0) "History · $safeActiveCount" else "History",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (entries.isNotEmpty()) {
                IconButton(
                    onClick = { showClearDialog = true },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Clear history",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        if (showFilterRow) {
            CenteredScrollablePillRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                spacing = 8.dp,
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                StudioHistoryFilter.entries.forEach { filter ->
                    val label = when (filter) {
                        StudioHistoryFilter.ALL -> "All · ${entries.size}"
                        StudioHistoryFilter.ACTIVE -> "Active · $safeActiveCount"
                        StudioHistoryFilter.UNDONE -> "Undone · $undoneCount"
                    }
                    PeopleMinimalPill(
                        label = label,
                        selected = activeFilter == filter,
                        onClick = { activeFilter = filter }
                    )
                }
            }
        }

        if (visibleEntries.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = bottomContentPadding),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "No history yet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    state = listState,
                    flingBehavior = rememberGalleryFlingBehavior(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = bottomContentPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(visibleEntries, key = { it.second.id }) { (index, entry, isUndone) ->
                        val timeText = formatHistoryRelativeTime(entry.createdAt)
                        val metaLine = buildList {
                            add(if (isUndone) "Undone" else entry.label)
                            if (timeText.isNotBlank()) add(timeText)
                        }.joinToString(" · ")

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (isUndone) {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = studioHistoryIcon(entry.label),
                                            contentDescription = null,
                                            tint = if (isUndone) {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = entry.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isUndone) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = metaLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }

                                if (!isUndone) {
                                    OutlinedButton(
                                        onClick = { onUndoEntry(index) },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text("Undo", style = MaterialTheme.typography.labelMedium)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { onRestoreEntry(index) },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text("Restore", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }

                HomeFastScrollbar(
                    listState = listState,
                    topContentPadding = 6.dp,
                    bottomContentPadding = bottomContentPadding,
                    thumbColor = MaterialTheme.colorScheme.primary
                )
                CollectionBackToTopButton(
                    visible = showBackToTop,
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    bottomPadding = bottomContentPadding
                )
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = {
                Text(
                    text = "Clear history?",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Past edits will no longer be undoable. Your current canvas will stay unchanged.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    shape = CircleShape,
                    onClick = {
                        showClearDialog = false
                        onClearHistory()
                    }
                ) {
                    Text("Clear")
                }
            }
        )
    }
}

private fun studioHistoryIcon(label: String): ImageVector {
    val normalized = label.lowercase()
    return when {
        "crop" in normalized || "rotate" in normalized || "straighten" in normalized || "flip" in normalized ->
            Icons.Default.FilterCenterFocus
        "filter" in normalized -> Icons.Outlined.AutoAwesome
        "draw" in normalized || "markup" in normalized -> Icons.Outlined.Edit
        "watermark" in normalized -> Icons.Default.TextFields
        else -> Icons.Outlined.Tune
    }
}

@Composable
private fun CropTransformControls(
    snapshot: StudioEditSnapshot,
    imageWidth: Int,
    imageHeight: Int,
    onUpdate: (StudioEditSnapshot) -> Unit
) {
    val transform = snapshot.transform
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolboxAdaptivePillRow(
            items = CropAspectRatio.entries,
            label = { it.label },
            selected = { transform.aspectRatio == it },
            minItemWidth = 68.dp,
            onClick = { ratio ->
                val fitted = if (ratio == CropAspectRatio.FREE) {
                    NormalizedCropRect.FULL
                } else {
                    NormalizedCropRect.FULL.fitToAspect(ratio.ratio, imageWidth, imageHeight)
                }
                onUpdate(
                    snapshot.copy(
                        transform = transform.copy(
                            aspectRatio = ratio,
                            cropRect = fitted
                        )
                    )
                )
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolboxPillChip(
                label = "Rotate 90°",
                selected = false,
                icon = Icons.Outlined.ScreenRotation,
                onClick = {
                    onUpdate(
                        snapshot.copy(
                            transform = transform.copy(rotationDegrees = (transform.rotationDegrees + 90) % 360)
                        )
                    )
                },
                modifier = Modifier.weight(1f)
            )
            ToolboxPillChip(
                label = "Flip H",
                selected = transform.flipHorizontal,
                icon = Icons.Default.CompareArrows,
                onClick = {
                    onUpdate(snapshot.copy(transform = transform.copy(flipHorizontal = !transform.flipHorizontal)))
                },
                modifier = Modifier.weight(1f)
            )
            ToolboxPillChip(
                label = "Flip V",
                selected = transform.flipVertical,
                icon = Icons.Default.SwapVert,
                onClick = {
                    onUpdate(snapshot.copy(transform = transform.copy(flipVertical = !transform.flipVertical)))
                },
                modifier = Modifier.weight(1f)
            )
        }

        ToolboxSliderRow(
            label = "Straighten",
            value = transform.straightenDegrees,
            valueRange = -45f..45f,
            valueText = "${transform.straightenDegrees.roundToInt()}°",
            onValueChange = { deg ->
                onUpdate(snapshot.copy(transform = transform.copy(straightenDegrees = deg)))
            }
        )

        ToolboxAdaptivePillRow(
            items = CropShape.entries,
            label = { it.label },
            selected = { transform.cropShape == it },
            minItemWidth = 76.dp,
            onClick = { shape ->
                onUpdate(snapshot.copy(transform = transform.copy(cropShape = shape)))
            }
        )

        if (transform.cropShape == CropShape.ROUNDED) {
            ToolboxSliderRow(
                label = "Corner Radius",
                value = transform.shapeCornerRadiusFraction,
                valueRange = 0.02f..0.45f,
                valueText = "${(transform.shapeCornerRadiusFraction * 100f).roundToInt()}%",
                onValueChange = { frac ->
                    onUpdate(snapshot.copy(transform = transform.copy(shapeCornerRadiusFraction = frac)))
                }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Auto-trim solid borders", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = transform.autoTrimBorders,
                onCheckedChange = { enabled ->
                    onUpdate(snapshot.copy(transform = transform.copy(autoTrimBorders = enabled)))
                }
            )
        }
    }
}

@Composable
private fun FiltersAndAdjustControls(
    adjustments: ImageAdjustments,
    showFiltersFirst: Boolean,
    onChange: (ImageAdjustments) -> Unit,
    onCommit: (ImageAdjustments) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showFiltersFirst) {
            ToolboxAdaptivePillRow(
                items = ImageFilterPreset.entries,
                label = { it.label },
                selected = { adjustments.preset == it },
                minItemWidth = 80.dp,
                onClick = { preset -> onCommit(adjustments.copy(preset = preset)) }
            )
        }

        ToolboxSliderRow(
            label = "Brightness",
            value = adjustments.brightness,
            valueRange = -0.8f..0.8f,
            valueText = "${(adjustments.brightness * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(brightness = it)) }
        )
        ToolboxSliderRow(
            label = "Contrast",
            value = adjustments.contrast,
            valueRange = 0.3f..2.0f,
            valueText = "${(adjustments.contrast * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(contrast = it)) }
        )
        ToolboxSliderRow(
            label = "Saturation",
            value = adjustments.saturation,
            valueRange = 0f..2.0f,
            valueText = "${(adjustments.saturation * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(saturation = it)) }
        )
        ToolboxSliderRow(
            label = "Exposure",
            value = adjustments.exposure,
            valueRange = -1.5f..1.5f,
            valueText = String.format(java.util.Locale.US, "%.1f EV", adjustments.exposure),
            onValueChange = { onChange(adjustments.copy(exposure = it)) }
        )
        ToolboxSliderRow(
            label = "Warmth",
            value = adjustments.warmth,
            valueRange = -1f..1f,
            valueText = "${(adjustments.warmth * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(warmth = it)) }
        )
        ToolboxSliderRow(
            label = "Tint",
            value = adjustments.tint,
            valueRange = -1f..1f,
            valueText = "${(adjustments.tint * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(tint = it)) }
        )
        ToolboxSliderRow(
            label = "Highlights",
            value = adjustments.highlights,
            valueRange = -1f..1f,
            valueText = "${(adjustments.highlights * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(highlights = it)) }
        )
        ToolboxSliderRow(
            label = "Shadows",
            value = adjustments.shadows,
            valueRange = -1f..1f,
            valueText = "${(adjustments.shadows * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(shadows = it)) }
        )
        ToolboxSliderRow(
            label = "Fade",
            value = adjustments.fade,
            valueRange = 0f..1f,
            valueText = "${(adjustments.fade * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(fade = it)) }
        )
        ToolboxSliderRow(
            label = "Vignette",
            value = adjustments.vignette,
            valueRange = 0f..1f,
            valueText = "${(adjustments.vignette * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(vignette = it)) }
        )
        ToolboxSliderRow(
            label = "Blur",
            value = adjustments.blurRadius.toFloat(),
            valueRange = 0f..18f,
            valueText = "${adjustments.blurRadius}px",
            onValueChange = { onChange(adjustments.copy(blurRadius = it.roundToInt())) }
        )
        ToolboxSliderRow(
            label = "Sharpen",
            value = adjustments.sharpen,
            valueRange = 0f..1f,
            valueText = "${(adjustments.sharpen * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(sharpen = it)) }
        )
        ToolboxSliderRow(
            label = "Grain",
            value = adjustments.grain,
            valueRange = 0f..1f,
            valueText = "${(adjustments.grain * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(grain = it)) }
        )
        ToolboxSliderRow(
            label = "Pixelate",
            value = adjustments.pixelateSize.toFloat(),
            valueRange = 0f..48f,
            valueText = if (adjustments.pixelateSize > 0) "${adjustments.pixelateSize}px" else "Off",
            onValueChange = { onChange(adjustments.copy(pixelateSize = it.roundToInt())) }
        )
    }
}

@Composable
private fun DrawMarkupControls(
    activeTool: MarkupToolType,
    onSelectTool: (MarkupToolType) -> Unit,
    colorArgb: Int,
    onSelectColor: (Int) -> Unit,
    widthFraction: Float,
    onWidthChange: (Float) -> Unit,
    strokeCount: Int,
    onClearStrokes: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolboxAdaptivePillRow(
            items = MarkupToolType.entries,
            label = { it.label },
            selected = { activeTool == it },
            minItemWidth = 76.dp,
            onClick = { onSelectTool(it) }
        )

        if (activeTool != MarkupToolType.PIXELATE_BRUSH) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MARKUP_SWATCHES.forEach { swatch ->
                    val selected = swatch == colorArgb
                    Box(
                        modifier = Modifier
                            .size(if (selected) 32.dp else 26.dp)
                            .clip(CircleShape)
                            .background(Color(swatch))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                            .clickable { onSelectColor(swatch) }
                    )
                }
            }
        }

        ToolboxSliderRow(
            label = "Stroke Size",
            value = widthFraction,
            valueRange = 0.004f..0.04f,
            valueText = "${(widthFraction * 1000f).roundToInt()}",
            onValueChange = onWidthChange
        )

        if (strokeCount > 0) {
            ToolboxPillChip(
                label = "Clear Markup ($strokeCount)",
                selected = false,
                icon = Icons.Outlined.Delete,
                onClick = onClearStrokes,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun WatermarkControls(
    watermark: WatermarkOptions,
    onChange: (WatermarkOptions) -> Unit,
    onPickLogo: () -> Unit = {},
    onClearLogo: () -> Unit = {},
    onInsertDateStamp: () -> Unit = {}
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EmreTextField(
            value = watermark.text,
            onValueChange = { onChange(watermark.copy(text = it)) },
            label = { Text("Watermark text") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolboxPillChip(
                label = if (watermark.imageUri.isNullOrBlank()) "Add Logo" else "Change Logo",
                selected = !watermark.imageUri.isNullOrBlank(),
                icon = Icons.Default.Image,
                onClick = onPickLogo,
                modifier = Modifier.weight(1f)
            )
            if (!watermark.imageUri.isNullOrBlank()) {
                ToolboxPillChip(
                    label = "Remove Logo",
                    selected = false,
                    icon = Icons.Outlined.Close,
                    onClick = onClearLogo,
                    modifier = Modifier.weight(1f)
                )
            } else {
                ToolboxPillChip(
                    label = "Date Stamp",
                    selected = false,
                    icon = Icons.Default.History,
                    onClick = onInsertDateStamp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (!watermark.imageUri.isNullOrBlank()) {
            ToolboxSliderRow(
                label = "Logo Size",
                value = watermark.imageScaleRatio,
                valueRange = 0.08f..0.55f,
                valueText = "${(watermark.imageScaleRatio * 100f).roundToInt()}%",
                onValueChange = { onChange(watermark.copy(imageScaleRatio = it)) }
            )
        }
        ToolboxSliderRow(
            label = "Size",
            value = watermark.fontSizeRatio,
            valueRange = 0.02f..0.14f,
            valueText = "${(watermark.fontSizeRatio * 100f).roundToInt()}%",
            onValueChange = { onChange(watermark.copy(fontSizeRatio = it)) }
        )
        ToolboxSliderRow(
            label = "Opacity",
            value = watermark.opacity,
            valueRange = 0.1f..1f,
            valueText = "${(watermark.opacity * 100f).roundToInt()}%",
            onValueChange = { onChange(watermark.copy(opacity = it)) }
        )
        ToolboxSliderRow(
            label = "Rotation",
            value = watermark.rotationDegrees,
            valueRange = -90f..90f,
            valueText = "${watermark.rotationDegrees.roundToInt()}°",
            onValueChange = { onChange(watermark.copy(rotationDegrees = it)) }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolboxPillChip(
                label = "Tiled",
                selected = watermark.tiled,
                onClick = { onChange(watermark.copy(tiled = !watermark.tiled)) },
                modifier = Modifier.weight(1f)
            )
            ToolboxPillChip(
                label = if (watermark.darkInk) "Dark Ink" else "Light Ink",
                selected = watermark.darkInk,
                onClick = { onChange(watermark.copy(darkInk = !watermark.darkInk)) },
                modifier = Modifier.weight(1f)
            )
            ToolboxPillChip(
                label = "Pill",
                selected = watermark.withPillBackdrop,
                onClick = { onChange(watermark.copy(withPillBackdrop = !watermark.withPillBackdrop)) },
                modifier = Modifier.weight(1f)
            )
        }
        if (!watermark.tiled) {
            ToolboxAdaptivePillRow(
                items = WatermarkAnchor.entries,
                label = { it.label },
                selected = { watermark.anchor == it },
                minItemWidth = 84.dp,
                onClick = { anchor -> onChange(watermark.copy(anchor = anchor)) }
            )
        }
    }
}

@Composable
private fun ResizeConvertControls(
    options: ResizeConvertOptions,
    widthInput: String,
    heightInput: String,
    targetKbInput: String,
    sourceWidth: Int,
    sourceHeight: Int,
    onWidthInputChange: (String) -> Unit,
    onHeightInputChange: (String) -> Unit,
    onTargetKbInputChange: (String) -> Unit,
    onOptionsChange: (ResizeConvertOptions) -> Unit
) {
    val computedDims = remember(sourceWidth, sourceHeight, options) {
        ImageToolboxEngine.computeTargetDimensions(sourceWidth, sourceHeight, options)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Output Format
        ToolboxAdaptivePillRow(
            items = OutputImageFormat.entries,
            label = { it.label },
            selected = { options.format == it },
            minItemWidth = 76.dp,
            onClick = { fmt -> onOptionsChange(options.copy(format = fmt)) }
        )

        // Resize Mode
        ToolboxAdaptivePillRow(
            items = ResizeMode.entries,
            label = { it.label },
            selected = { options.mode == it },
            minItemWidth = 86.dp,
            onClick = { mode -> onOptionsChange(options.copy(mode = mode)) }
        )

        when (options.mode) {
            ResizeMode.DIMENSIONS -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EmreTextField(
                        value = widthInput,
                        onValueChange = onWidthInputChange,
                        label = { Text("Width px") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    EmreTextField(
                        value = heightInput,
                        onValueChange = onHeightInputChange,
                        label = { Text("Height px") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Lock aspect ratio", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = options.lockAspectRatio,
                        onCheckedChange = { onOptionsChange(options.copy(lockAspectRatio = it)) }
                    )
                }
            }

            ResizeMode.PERCENTAGE -> {
                ToolboxSliderRow(
                    label = "Scale (${computedDims.first} × ${computedDims.second})",
                    value = options.scalePercent.toFloat(),
                    valueRange = 10f..200f,
                    valueText = "${options.scalePercent}%",
                    onValueChange = { onOptionsChange(options.copy(scalePercent = it.roundToInt())) }
                )
            }

            ResizeMode.TARGET_SIZE_KB -> {
                EmreTextField(
                    value = targetKbInput,
                    onValueChange = onTargetKbInputChange,
                    label = { Text("Target max size (KB)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                ToolboxAdaptivePillRow(
                    items = listOf(100, 250, 500, 1024, 2048),
                    label = { presetKb -> if (presetKb >= 1024) "${presetKb / 1024} MB" else "$presetKb KB" },
                    selected = { options.targetSizeKb == it },
                    minItemWidth = 64.dp,
                    onClick = { presetKb -> onTargetKbInputChange(presetKb.toString()) }
                )
            }

            ResizeMode.KEEP_SIZE -> Unit
        }

        if (options.format.supportsQuality && options.mode != ResizeMode.TARGET_SIZE_KB) {
            ToolboxSliderRow(
                label = "Compression Quality",
                value = options.quality.toFloat(),
                valueRange = 10f..100f,
                valueText = "${options.quality}%",
                onValueChange = { onOptionsChange(options.copy(quality = it.roundToInt())) }
            )
        }

        if (options.mode == ResizeMode.PERCENTAGE || options.mode == ResizeMode.DIMENSIONS) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Prevent upscaling", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = options.preventUpscale,
                    onCheckedChange = { onOptionsChange(options.copy(preventUpscale = it)) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Preserve EXIF metadata", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = options.preserveExif,
                onCheckedChange = { onOptionsChange(options.copy(preserveExif = it)) }
            )
        }
    }
}

@Composable
private fun CollageStitchControls(
    options: StitchCollageOptions,
    onChange: (StitchCollageOptions) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ToolboxAdaptivePillRow(
            items = StitchCollageLayout.entries,
            label = { it.label },
            selected = { options.layout == it },
            minItemWidth = 86.dp,
            onClick = { layout -> onChange(options.copy(layout = layout)) }
        )
        ToolboxSliderRow(
            label = "Spacing",
            value = options.spacingPx.toFloat(),
            valueRange = 0f..48f,
            valueText = "${options.spacingPx}px",
            onValueChange = { onChange(options.copy(spacingPx = it.roundToInt())) }
        )
        ToolboxSliderRow(
            label = "Corner Radius",
            value = options.cornerRadiusPx.toFloat(),
            valueRange = 0f..64f,
            valueText = "${options.cornerRadiusPx}px",
            onValueChange = { onChange(options.copy(cornerRadiusPx = it.roundToInt())) }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolboxPillChip(
                label = "Black BG",
                selected = options.backgroundArgb == 0xFF121212.toInt(),
                onClick = { onChange(options.copy(backgroundArgb = 0xFF121212.toInt())) },
                modifier = Modifier.weight(1f)
            )
            ToolboxPillChip(
                label = "White BG",
                selected = options.backgroundArgb == AndroidColor.WHITE,
                onClick = { onChange(options.copy(backgroundArgb = AndroidColor.WHITE)) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun iconForTool(tool: ImageToolboxTool): ImageVector = when (tool) {
    ImageToolboxTool.SINGLE_EDIT -> Icons.Outlined.Tune
    ImageToolboxTool.CROP_ROTATE -> Icons.Default.FilterCenterFocus
    ImageToolboxTool.FILTERS_ADJUST -> Icons.Outlined.AutoAwesome
    ImageToolboxTool.RESIZE_COMPRESS -> Icons.Default.HighQuality
    ImageToolboxTool.WEIGHT_RESIZE -> Icons.Default.Download
    ImageToolboxTool.DRAW_MARKUP -> Icons.Outlined.Edit
    ImageToolboxTool.WATERMARK -> Icons.Default.TextFields
    ImageToolboxTool.COLLAGE_STITCH -> Icons.Default.AutoAwesomeMosaic
    ImageToolboxTool.COMPARE -> Icons.Default.CompareArrows
    ImageToolboxTool.COLOR_PALETTE -> Icons.Default.Palette
    ImageToolboxTool.PDF_EXPORT -> Icons.Default.PictureAsPdf
    ImageToolboxTool.BASE64_UTILS -> Icons.Default.Code
    ImageToolboxTool.IMAGE_SPLITTER -> Icons.Default.GridView
    ImageToolboxTool.PDF_TO_IMAGES -> Icons.Default.PictureAsPdf
    ImageToolboxTool.ZIP_EXPORT -> Icons.Default.Download
}

@Composable
private fun <T> ToolboxAdaptiveBottomNavRow(
    items: List<T>,
    key: (T) -> Any,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
    tag: ((T) -> String)? = null,
    minTabWidth: Dp = 64.dp
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedKey = key
    @Suppress("UNUSED_VARIABLE")
    val unusedMinTabWidth = minTabWidth
    CenteredScrollablePillRow(
        modifier = Modifier.fillMaxSize(),
        rowModifier = Modifier.fillMaxHeight(),
        spacing = 6.dp,
        contentPadding = PaddingValues(horizontal = 10.dp),
        outlinedRow = false
    ) {
        items.forEach { item ->
            val itemMod = if (tag != null) Modifier.testTag(tag(item)) else Modifier
            ToolboxBottomNavItem(
                label = label(item),
                icon = icon(item),
                selected = selected(item),
                onClick = { onClick(item) },
                modifier = itemMod
            )
        }
    }
}

@Composable
private fun ToolboxBottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    val iconTint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val labelColor = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = CircleShape,
                color = pillColor,
                modifier = Modifier
                    .height(30.dp)
                    .width(if (selected) 52.dp else 36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

private fun iconForCategory(category: ImageToolboxCategory): ImageVector = when (category) {
    ImageToolboxCategory.ALL -> Icons.Default.GridView
    ImageToolboxCategory.EDIT -> Icons.Outlined.Edit
    ImageToolboxCategory.TRANSFORM -> Icons.Default.HighQuality
    ImageToolboxCategory.FILTERS -> Icons.Outlined.AutoAwesome
    ImageToolboxCategory.COMPOSE -> Icons.Default.AutoAwesomeMosaic
    ImageToolboxCategory.UTILITIES -> Icons.Outlined.Tune
}

private fun iconForStudioSubTab(tab: StudioSubTab): ImageVector = when (tab) {
    StudioSubTab.DEVELOP -> Icons.Outlined.Tune
    StudioSubTab.CROP -> Icons.Default.FilterCenterFocus
    StudioSubTab.FILTERS -> Icons.Outlined.AutoAwesome
    StudioSubTab.ADJUST -> Icons.Outlined.Tune
    StudioSubTab.DRAW -> Icons.Outlined.Edit
    StudioSubTab.WATERMARK -> Icons.Default.TextFields
    StudioSubTab.RESIZE -> Icons.Default.HighQuality
    StudioSubTab.SPLIT -> Icons.Default.GridView
    StudioSubTab.COMPARE -> Icons.Default.CompareArrows
    StudioSubTab.PALETTE -> Icons.Default.Palette
    StudioSubTab.PDF -> Icons.Default.PictureAsPdf
    StudioSubTab.ZIP -> Icons.Default.Download
    StudioSubTab.BASE64 -> Icons.Default.Code
    StudioSubTab.HISTORY -> Icons.Default.History
}
