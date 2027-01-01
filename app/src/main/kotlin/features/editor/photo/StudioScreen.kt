package com.amresalehin.emre.imagestudio

import com.amresalehin.emre.core.ui.EmreTextField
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
import androidx.compose.material3.Checkbox
import com.amresalehin.emre.imagestudio.develop.DevelopCopyGroup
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
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.max
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.people.ui.PeopleMinimalPill
import com.amresalehin.emre.imagestudio.develop.DevelopHistogram
import com.amresalehin.emre.imagestudio.develop.DevelopLutRegistry
import com.amresalehin.emre.imagestudio.develop.DevelopLutSettings
import com.amresalehin.emre.imagestudio.develop.EmreDevelopControls
import com.amresalehin.emre.imagestudio.develop.EmreDevelopEngine
import com.amresalehin.emre.imagestudio.develop.EmreDevelopPresets
import com.amresalehin.emre.imagestudio.develop.EmreDevelopRecipeClipboard
import com.amresalehin.emre.people.ui.formatHistoryRelativeTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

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
fun ImageStudioScreen(
    request: ImageStudioRequest,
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
                request.items.size == 1 -> ImageStudioTool.SINGLE_EDIT
                else -> null
            }
        )
    }
    var selectedCategory by remember { mutableStateOf(ImageStudioCategory.ALL) }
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
    var showSelectivePasteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (EmreDevelopRecipeClipboard.copiedRecipe == null) {
            val loaded = withContext(Dispatchers.IO) {
                EmreDevelopRecipeClipboard.loadFromPrefs(context)
            }
            if (loaded != null) {
                copiedRecipeVersion++
            }
        }
    }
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
    var previousTool by remember { mutableStateOf<ImageStudioTool?>(activeTool) }
    var watermarkLogoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pickingWatermarkLogo by remember { mutableStateOf(false) }
    var gridSplitOptions by remember { mutableStateOf(GridSplitOptions()) }
    var pdfExtractOptions by remember { mutableStateOf(PdfExtractOptions()) }
    var selectedPdfUri by remember { mutableStateOf<Uri?>(null) }
    var pdfPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pdfPageCount by remember { mutableIntStateOf(0) }
    var developLutRevision by remember { mutableIntStateOf(0) }

    LaunchedEffect(snapshot.develop.lut.uri) {
        val uriStr = snapshot.develop.lut.uri ?: return@LaunchedEffect
        if (DevelopLutRegistry.resolve(uriStr) == null) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    DevelopLutRegistry.loadAndRegister(
                        context = context,
                        uri = android.net.Uri.parse(uriStr),
                        fileName = snapshot.develop.lut.name.takeIf { it.isNotBlank() }
                    )
                }.getOrNull()
            }
            if (loaded != null) {
                developLutRevision++
            }
        }
    }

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

    val openDevelopLutLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { lutUri ->
        if (lutUri != null) {
            scope.launch {
                val displayName = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.query(
                            lutUri,
                            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                            null,
                            null,
                            null
                        )?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull() ?: lutUri.lastPathSegment?.substringAfterLast('/') ?: "Custom LUT"
                }
                val parsed = withContext(Dispatchers.IO) {
                    DevelopLutRegistry.loadAndRegister(context, lutUri, displayName)
                }
                if (parsed != null) {
                    val nextDevelop = snapshot.develop.copy(
                        lut = DevelopLutSettings(
                            uri = lutUri.toString(),
                            name = displayName,
                            intensity = 100f
                        ),
                        disabledSections = snapshot.develop.disabledSections - "lut"
                    )
                    pushSnapshot(snapshot.copy(develop = nextDevelop))
                    developLutRevision++
                    onShowMessage("Loaded LUT: $displayName")
                } else {
                    onShowMessage("Unsupported or invalid .cube / .3dl LUT file")
                }
            }
        }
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
            ImageStudioEngine.decodeBitmap(context, logoUri, maxEdgePx = 512)
        }
    }

    LaunchedEffect(selectedPdfUri) {
        val uri = selectedPdfUri
        if (uri == null) {
            pdfPreviewBitmap = null
            pdfPageCount = 0
        } else {
            val (preview, count) = runCatching {
                ImageStudioEngine.renderPdfPreviewPage(context, uri, pageIndex = 0)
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

        val decodedFirst = first?.let { ImageStudioEngine.decodeBitmap(context, it.uri, maxEdgePx = 1280) }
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
                ImageStudioEngine.extractDominantPalette(decodedFirst, maxColors = 8)
            }
        } else {
            paletteSwatches = emptyList()
        }

        val second = selectedItems.getOrNull(1)
        val decodedSecond = second?.let { ImageStudioEngine.decodeBitmap(context, it.uri, maxEdgePx = 1080) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        secondarySourceBitmap = decodedSecond
    }

    // Keep the workspace preview synchronized with every edit and resize option.
    // Rendering is isolated from the UI thread and cancelled when newer state arrives.
    LaunchedEffect(primarySourceBitmap, snapshot, watermarkLogoBitmap, activeTool, studioSubTab, resizeOptions, developLutRevision) {
        val src = primarySourceBitmap
        if (src == null || src.isRecycled) {
            renderedPreviewBitmap = null
            renderedStrokeCount = 0
            return@LaunchedEffect
        }

        val snapshotToRender = snapshot
        val logoToRender = watermarkLogoBitmap
        val isResizePreview = activeTool == ImageStudioTool.RESIZE_COMPRESS ||
            activeTool == ImageStudioTool.WEIGHT_RESIZE ||
            (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.RESIZE)

        val rendered = withContext(Dispatchers.Default) {
            val edited = ImageStudioEngine.renderStudioSnapshot(src, snapshotToRender, logoToRender, draftPreview = true)
            if (!isResizePreview) {
                edited
            } else {
                val (targetWidth, targetHeight) = ImageStudioEngine.computeTargetDimensions(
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
        if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DEVELOP) {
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
        if (activeTool != ImageStudioTool.COLLAGE_STITCH || selectedItems.size < 2) {
            collagePreviewBitmap = null
            return@LaunchedEffect
        }
        val composed = withContext(Dispatchers.IO) {
            val loaded = selectedItems.take(9).mapNotNull {
                ImageStudioEngine.decodeBitmap(context, it.uri, maxEdgePx = 960)
            }
            try {
                ImageStudioEngine.composeStitchOrCollage(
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
        if (activeTool == ImageStudioTool.WEIGHT_RESIZE) {
            resizeOptions = resizeOptions.copy(mode = ResizeMode.TARGET_SIZE_KB)
        } else if (previousTool == ImageStudioTool.WEIGHT_RESIZE && resizeOptions.mode == ResizeMode.TARGET_SIZE_KB) {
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
        val effectiveTool = if (tool == ImageStudioTool.SINGLE_EDIT) {
            when (studioSubTab) {
                StudioSubTab.SPLIT -> ImageStudioTool.IMAGE_SPLITTER
                StudioSubTab.PDF -> ImageStudioTool.PDF_EXPORT
                StudioSubTab.ZIP -> ImageStudioTool.ZIP_EXPORT
                StudioSubTab.BASE64 -> ImageStudioTool.BASE64_UTILS
                StudioSubTab.RESIZE -> ImageStudioTool.RESIZE_COMPRESS
                else -> tool
            }
        } else {
            tool
        }
        if (isSaving) return
        StudioSaveBgScope.launch {
            isSaving = true
            batchProgress = null
            try {
                val result = when (effectiveTool) {
                    ImageStudioTool.COLLAGE_STITCH -> {
                        if (selectedItems.isEmpty()) error("Select at least one image")
                        val fullBitmaps = withContext(Dispatchers.IO) {
                            selectedItems.take(9).mapNotNull {
                                ImageStudioEngine.decodeBitmap(context, it.uri, maxEdgePx = 2048)
                            }
                        }
                        try {
                            val composed = withContext(Dispatchers.Default) {
                                ImageStudioEngine.composeStitchOrCollage(fullBitmaps, collageOptions)
                            } ?: error("Could not compose collage")
                            try {
                                ImageStudioEngine.saveBitmapToGallery(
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

                    ImageStudioTool.PDF_EXPORT -> {
                        ImageStudioEngine.exportImagesToPdf(
                            context = context,
                            items = selectedItems,
                            pageSizing = pdfPageSizing,
                            marginDp = pdfMarginDp,
                            onProgress = { batchProgress = it }
                        )
                    }

                    ImageStudioTool.BASE64_UTILS -> {
                        val bmp = decodedBase64Bitmap ?: error("Decode a valid Base64 image first")
                        ImageStudioEngine.saveBitmapToGallery(
                            context = context,
                            bitmap = bmp,
                            baseName = "base64_decoded",
                            format = OutputImageFormat.PNG,
                            preserveExif = false,
                            suffix = "decoded"
                        )
                    }

                    ImageStudioTool.IMAGE_SPLITTER -> {
                        val first = selectedItems.firstOrNull() ?: error("Select an image to split")
                        ImageStudioEngine.exportSplitGridToGallery(
                            context = context,
                            item = first,
                            options = gridSplitOptions,
                            format = resizeOptions.format,
                            quality = resizeOptions.quality,
                            onProgress = { batchProgress = it }
                        )
                    }

                    ImageStudioTool.PDF_TO_IMAGES -> {
                        val uri = selectedPdfUri ?: error("Select a PDF file first")
                        ImageStudioEngine.extractPdfPagesToGallery(
                            context = context,
                            pdfUri = uri,
                            options = pdfExtractOptions,
                            onProgress = { batchProgress = it }
                        )
                    }

                    ImageStudioTool.ZIP_EXPORT -> {
                        if (selectedItems.isEmpty()) error("Select at least one image")
                        ImageStudioEngine.exportImagesToZip(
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
                            ImageStudioTool.SINGLE_EDIT,
                            ImageStudioTool.RESIZE_COMPRESS,
                            ImageStudioTool.WEIGHT_RESIZE -> resizeOptions
                            else -> ResizeConvertOptions(preserveExif = resizeOptions.preserveExif)
                        }
                        ImageStudioEngine.runBatchEdit(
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
                        effectiveTool !in setOf(ImageStudioTool.PDF_EXPORT, ImageStudioTool.PDF_TO_IMAGES, ImageStudioTool.ZIP_EXPORT, ImageStudioTool.IMAGE_SPLITTER)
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
        activeTool == null || activeTool == ImageStudioTool.COMPARE || activeTool == ImageStudioTool.COLOR_PALETTE -> false
        activeTool == ImageStudioTool.BASE64_UTILS || (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.BASE64) -> decodedBase64Bitmap != null
        activeTool == ImageStudioTool.PDF_TO_IMAGES -> selectedPdfUri != null && pdfPageCount > 0
        activeTool == ImageStudioTool.COLLAGE_STITCH -> selectedItems.size >= 2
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
                if (selectedCategory == ImageStudioCategory.ALL) {
                    ImageStudioTool.entries
                } else {
                    ImageStudioTool.entries.filter { it.category == selectedCategory }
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
                            StudioToolCard(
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
                            ImageStudioTool.CROP_ROTATE -> {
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

                            ImageStudioTool.DRAW_MARKUP -> {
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

                            ImageStudioTool.COLLAGE_STITCH -> {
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

                            ImageStudioTool.COMPARE -> {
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

                            ImageStudioTool.COLOR_PALETTE -> {
                                val bmp = primarySourceBitmap
                                if (bmp != null) {
                                    EyedropperPreview(
                                        bitmap = bmp,
                                        samplePoint = sampledPoint,
                                        onSample = { pt ->
                                            sampledPoint = pt
                                            sampledSwatch = ImageStudioEngine.samplePixelColor(bmp, pt.x, pt.y)
                                        }
                                    )
                                } else {
                                    EmptyPickPlaceholder {
                                        pickerAllowMultiple = false
                                        showPickerSheet = true
                                    }
                                }
                            }

                            ImageStudioTool.BASE64_UTILS -> {
                                val bmp = decodedBase64Bitmap ?: primarySourceBitmap
                                if (bmp != null) {
                                    BitmapPreviewCard(bitmap = bmp)
                                }
                            }

                            ImageStudioTool.IMAGE_SPLITTER -> {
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

                            ImageStudioTool.PDF_TO_IMAGES -> {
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
                                        val useImmediateTransform = activeTool == ImageStudioTool.SINGLE_EDIT && !showOriginalCompare
                                        val rotationDelta = if (useImmediateTransform) {
                                            (snapshot.transform.rotationDegrees - renderedPreviewTransform.rotationDegrees) +
                                                (snapshot.transform.straightenDegrees - renderedPreviewTransform.straightenDegrees)
                                        } else 0f
                                        val flipHorizontalDelta = useImmediateTransform &&
                                            snapshot.transform.flipHorizontal != renderedPreviewTransform.flipHorizontal
                                        val flipVerticalDelta = useImmediateTransform &&
                                            snapshot.transform.flipVertical != renderedPreviewTransform.flipVertical

                                        if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.CROP && primarySourceBitmap != null) {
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
                                        } else if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DRAW) {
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
                                        } else if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.COMPARE && primarySourceBitmap != null) {
                                            SplitComparePreview(
                                                leftBitmap = primarySourceBitmap!!,
                                                rightBitmap = renderedPreviewBitmap ?: primarySourceBitmap!!
                                            )
                                        } else if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.PALETTE) {
                                            EyedropperPreview(
                                                bitmap = displayBmp,
                                                samplePoint = sampledPoint,
                                                onSample = { pt ->
                                                    sampledPoint = pt
                                                    sampledSwatch = ImageStudioEngine.samplePixelColor(displayBmp, pt.x, pt.y)
                                                }
                                            )
                                        } else if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.SPLIT) {
                                            GridSplitPreview(
                                                bitmap = displayBmp,
                                                rows = gridSplitOptions.rows,
                                                cols = gridSplitOptions.cols
                                            )
                                        } else if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.BASE64) {
                                            BitmapPreviewCard(bitmap = decodedBase64Bitmap ?: displayBmp)
                                        } else {
                                            BitmapPreviewCard(
                                                bitmap = displayBmp,
                                                rotationDegrees = rotationDelta,
                                                flipHorizontal = flipHorizontalDelta,
                                                flipVertical = flipVerticalDelta
                                            )
                                        }

                                        if (snapshot.hasChanges && !(activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab in setOf(StudioSubTab.CROP, StudioSubTab.DRAW, StudioSubTab.COMPARE, StudioSubTab.PALETTE, StudioSubTab.SPLIT, StudioSubTab.BASE64))) {
                                            StudioPillChip(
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
                if (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.HISTORY) {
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
                            activeTool == ImageStudioTool.CROP_ROTATE ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.CROP) -> {
                                CropTransformControls(
                                    snapshot = snapshot,
                                    imageWidth = primarySourceBitmap?.width ?: 1000,
                                    imageHeight = primarySourceBitmap?.height ?: 1000,
                                    onUpdate = ::pushSnapshot
                                )
                            }

                            activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DEVELOP -> {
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
                                        val srcName = selectedItems.firstOrNull()?.name.orEmpty()
                                        EmreDevelopRecipeClipboard.copy(
                                            settings = snapshot.develop,
                                            sourceName = srcName
                                        )
                                        EmreDevelopRecipeClipboard.saveToPrefs(context)
                                        copiedRecipeVersion++
                                        onShowMessage("Copied look (${EmreDevelopRecipeClipboard.summaryLabel()})")
                                    },
                                    onPasteRecipe = {
                                        if (EmreDevelopRecipeClipboard.hasRecipe) {
                                            val merged = EmreDevelopRecipeClipboard.pasteInto(snapshot.develop)
                                            pushSnapshot(snapshot.copy(develop = merged))
                                            onShowMessage("Develop look pasted")
                                        }
                                    },
                                    onSelectivePaste = {
                                        if (EmreDevelopRecipeClipboard.hasRecipe) {
                                            showSelectivePasteDialog = true
                                        }
                                    },
                                    hasCopiedRecipe = hasCopied,
                                    onImportLut = { openDevelopLutLauncher.launch(arrayOf("*/*")) }
                                )
                            }

                            activeTool == ImageStudioTool.FILTERS_ADJUST ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && (studioSubTab == StudioSubTab.FILTERS || studioSubTab == StudioSubTab.ADJUST)) -> {
                                FiltersAndAdjustControls(
                                    adjustments = snapshot.adjustments,
                                    showFiltersFirst = activeTool == ImageStudioTool.FILTERS_ADJUST || studioSubTab == StudioSubTab.FILTERS,
                                    onChange = { nextAdj -> pushSnapshot(snapshot.copy(adjustments = nextAdj)) },
                                    onCommit = { nextAdj -> pushSnapshot(snapshot.copy(adjustments = nextAdj)) }
                                )
                            }

                            activeTool == ImageStudioTool.DRAW_MARKUP ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.DRAW) -> {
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

                            activeTool == ImageStudioTool.WATERMARK ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.WATERMARK) -> {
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

                            activeTool == ImageStudioTool.RESIZE_COMPRESS ||
                                activeTool == ImageStudioTool.WEIGHT_RESIZE ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.RESIZE) -> {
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

                            activeTool == ImageStudioTool.COLLAGE_STITCH -> {
                                CollageStitchControls(
                                    options = collageOptions,
                                    onChange = { collageOptions = it }
                                )
                            }

                            activeTool == ImageStudioTool.COLOR_PALETTE ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.PALETTE) -> {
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

                            activeTool == ImageStudioTool.PDF_EXPORT ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.PDF) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "Page Size",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    StudioAdaptivePillRow(
                                        items = PdfPageSizing.entries,
                                        label = { it.label },
                                        selected = { pdfPageSizing == it },
                                        onClick = { pdfPageSizing = it }
                                    )
                                    if (pdfPageSizing != PdfPageSizing.FIT_IMAGE) {
                                        StudioSliderRow(
                                            label = "Page Margin",
                                            value = pdfMarginDp.toFloat(),
                                            valueRange = 0f..72f,
                                            valueText = "${pdfMarginDp}dp",
                                            onValueChange = { pdfMarginDp = it.roundToInt() }
                                        )
                                    }
                                }
                            }

                            activeTool == ImageStudioTool.IMAGE_SPLITTER ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.SPLIT) -> {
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
                                    StudioAdaptivePillRow(
                                        items = presets,
                                        label = { it.first },
                                        selected = { it.second == gridSplitOptions },
                                        minItemWidth = 64.dp,
                                        onClick = { (_, opt) -> gridSplitOptions = opt }
                                    )
                                    StudioSliderRow(
                                        label = "Rows",
                                        value = gridSplitOptions.rows.toFloat(),
                                        valueRange = 1f..6f,
                                        valueText = "${gridSplitOptions.rows}",
                                        onValueChange = { gridSplitOptions = gridSplitOptions.copy(rows = it.roundToInt()) }
                                    )
                                    StudioSliderRow(
                                        label = "Columns",
                                        value = gridSplitOptions.cols.toFloat(),
                                        valueRange = 1f..6f,
                                        valueText = "${gridSplitOptions.cols}",
                                        onValueChange = { gridSplitOptions = gridSplitOptions.copy(cols = it.roundToInt()) }
                                    )
                                    StudioAdaptivePillRow(
                                        items = OutputImageFormat.entries,
                                        label = { it.label },
                                        selected = { resizeOptions.format == it },
                                        minItemWidth = 76.dp,
                                        onClick = { fmt -> resizeOptions = resizeOptions.copy(format = fmt) }
                                    )
                                }
                            }

                            activeTool == ImageStudioTool.PDF_TO_IMAGES -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    StudioPillChip(
                                        label = if (selectedPdfUri != null) "Change PDF ($pdfPageCount pages)" else "Choose PDF Document",
                                        selected = true,
                                        icon = Icons.Default.PictureAsPdf,
                                        onClick = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    StudioSliderRow(
                                        label = "Render Scale",
                                        value = pdfExtractOptions.scaleFactor,
                                        valueRange = 1f..3f,
                                        valueText = String.format(java.util.Locale.US, "%.1fx", pdfExtractOptions.scaleFactor),
                                        onValueChange = { pdfExtractOptions = pdfExtractOptions.copy(scaleFactor = it) }
                                    )
                                    StudioAdaptivePillRow(
                                        items = OutputImageFormat.entries,
                                        label = { it.label },
                                        selected = { pdfExtractOptions.format == it },
                                        minItemWidth = 76.dp,
                                        onClick = { fmt -> pdfExtractOptions = pdfExtractOptions.copy(format = fmt) }
                                    )
                                }
                            }

                            activeTool == ImageStudioTool.ZIP_EXPORT ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.ZIP) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "Archive ${selectedItems.size} ${if (selectedItems.size == 1) "image" else "images"} into a ZIP in Documents/Emre",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    StudioAdaptivePillRow(
                                        items = OutputImageFormat.entries,
                                        label = { it.label },
                                        selected = { resizeOptions.format == it },
                                        minItemWidth = 76.dp,
                                        onClick = { fmt -> resizeOptions = resizeOptions.copy(format = fmt) }
                                    )
                                    if (resizeOptions.format.supportsQuality) {
                                        StudioSliderRow(
                                            label = "Quality",
                                            value = resizeOptions.quality.toFloat(),
                                            valueRange = 10f..100f,
                                            valueText = "${resizeOptions.quality}%",
                                            onValueChange = { resizeOptions = resizeOptions.copy(quality = it.roundToInt()) }
                                        )
                                    }
                                }
                            }

                            activeTool == ImageStudioTool.BASE64_UTILS ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.BASE64) -> {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        StudioPillChip(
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
                                                            ImageStudioEngine.encodeToBase64DataUri(bmp, resizeOptions.format, resizeOptions.quality)
                                                        }
                                                        onShowMessage("Encoded ${base64Text.length} chars")
                                                    }
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        StudioPillChip(
                                            label = "Decode",
                                            selected = false,
                                            icon = Icons.Default.Image,
                                            onClick = {
                                                scope.launch {
                                                    val decoded = withContext(Dispatchers.Default) {
                                                        ImageStudioEngine.decodeFromBase64(base64Text)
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
                                            StudioPillChip(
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

                            activeTool == ImageStudioTool.COMPARE ||
                                (activeTool == ImageStudioTool.SINGLE_EDIT && studioSubTab == StudioSubTab.COMPARE) -> Unit
                        }
                    }
                }
                }
            }
        }
        // Default floating pill Top Bar: Back + Title + all editor action buttons
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                onClick = {
                    if (activeTool != null && request.initialTool == null) {
                        activeTool = null
                    } else {
                        onBack()
                    }
                },
                modifier = Modifier
                    .size(44.dp)
                    .testTag("image_toolbox_back_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            val showStudioTitlePill = activeTool != ImageStudioTool.SINGLE_EDIT || selectedItems.size > 1
            if (showStudioTitlePill) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(horizontal = 10.dp)
                ) {
                    val hasSubtitle = activeTool != null && selectedItems.size > 1
                    Column(
                        modifier = Modifier.padding(
                            horizontal = 16.dp,
                            vertical = if (hasSubtitle) 6.dp else 10.dp
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (activeTool != ImageStudioTool.SINGLE_EDIT) {
                            Text(
                                text = activeTool?.title ?: "Image Studio",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                        if (hasSubtitle) {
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
            }

            if (activeTool != null) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.height(44.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (activeTool != ImageStudioTool.BASE64_UTILS) {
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
                        if (selectedItems.size > 1 && activeTool != ImageStudioTool.BASE64_UTILS) {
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
                        if (activeTool == ImageStudioTool.SINGLE_EDIT && primarySourceBitmap != null) {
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
                            StudioPillChip(
                                label = when {
                                    activeTool == ImageStudioTool.PDF_EXPORT -> "Export PDF"
                                    activeTool == ImageStudioTool.PDF_TO_IMAGES -> "Extract ($pdfPageCount)"
                                    activeTool == ImageStudioTool.IMAGE_SPLITTER -> "Split (${gridSplitOptions.rows * gridSplitOptions.cols})"
                                    activeTool == ImageStudioTool.ZIP_EXPORT -> "Export ZIP"
                                    selectedItems.size > 1 && activeTool != ImageStudioTool.COLLAGE_STITCH -> "Run (${selectedItems.size})"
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
            } else {
                Spacer(modifier = Modifier.size(44.dp))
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
                            items = ImageStudioCategory.entries,
                            key = { it.name },
                            label = { it.label },
                            icon = ::iconForCategory,
                            selected = { selectedCategory == it },
                            onClick = { selectedCategory = it }
                        )
                    }

                    ImageStudioTool.SINGLE_EDIT -> {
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
                            items = ImageStudioTool.entries,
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

        if (showSelectivePasteDialog && EmreDevelopRecipeClipboard.hasRecipe) {
            var chosenGroups by remember(copiedRecipeVersion) {
                mutableStateOf(EmreDevelopRecipeClipboard.copiedGroups)
            }
            AlertDialog(
                onDismissRequest = { showSelectivePasteDialog = false },
                title = { Text("Selective Paste Look") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val src = EmreDevelopRecipeClipboard.copiedSourceName
                        if (src.isNotBlank()) {
                            Text(
                                text = "From $src",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DevelopCopyGroup.entries.forEach { group ->
                            val checked = group in chosenGroups
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        chosenGroups = if (checked) chosenGroups - group else chosenGroups + group
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = group.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        chosenGroups = if (isChecked) chosenGroups + group else chosenGroups - group
                                    }
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = chosenGroups.isNotEmpty(),
                        onClick = {
                            val merged = EmreDevelopRecipeClipboard.pasteInto(snapshot.develop, chosenGroups)
                            pushSnapshot(snapshot.copy(develop = merged))
                            showSelectivePasteDialog = false
                            onShowMessage("Pasted ${chosenGroups.size} adjustment groups")
                        }
                    ) {
                        Text("Paste")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSelectivePasteDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showPickerSheet) {
            StudioMediaPickerSheet(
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
        StudioAdaptivePillRow(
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
            StudioPillChip(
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
            StudioPillChip(
                label = "Flip H",
                selected = transform.flipHorizontal,
                icon = Icons.Default.CompareArrows,
                onClick = {
                    onUpdate(snapshot.copy(transform = transform.copy(flipHorizontal = !transform.flipHorizontal)))
                },
                modifier = Modifier.weight(1f)
            )
            StudioPillChip(
                label = "Flip V",
                selected = transform.flipVertical,
                icon = Icons.Default.SwapVert,
                onClick = {
                    onUpdate(snapshot.copy(transform = transform.copy(flipVertical = !transform.flipVertical)))
                },
                modifier = Modifier.weight(1f)
            )
        }

        StudioSliderRow(
            label = "Straighten",
            value = transform.straightenDegrees,
            valueRange = -45f..45f,
            valueText = "${transform.straightenDegrees.roundToInt()}°",
            onValueChange = { deg ->
                onUpdate(snapshot.copy(transform = transform.copy(straightenDegrees = deg)))
            }
        )

        StudioAdaptivePillRow(
            items = CropShape.entries,
            label = { it.label },
            selected = { transform.cropShape == it },
            minItemWidth = 76.dp,
            onClick = { shape ->
                onUpdate(snapshot.copy(transform = transform.copy(cropShape = shape)))
            }
        )

        if (transform.cropShape == CropShape.ROUNDED) {
            StudioSliderRow(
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
            StudioAdaptivePillRow(
                items = ImageFilterPreset.entries,
                label = { it.label },
                selected = { adjustments.preset == it },
                minItemWidth = 80.dp,
                onClick = { preset -> onCommit(adjustments.copy(preset = preset)) }
            )
        }

        StudioSliderRow(
            label = "Brightness",
            value = adjustments.brightness,
            valueRange = -0.8f..0.8f,
            valueText = "${(adjustments.brightness * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(brightness = it)) }
        )
        StudioSliderRow(
            label = "Contrast",
            value = adjustments.contrast,
            valueRange = 0.3f..2.0f,
            valueText = "${(adjustments.contrast * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(contrast = it)) }
        )
        StudioSliderRow(
            label = "Saturation",
            value = adjustments.saturation,
            valueRange = 0f..2.0f,
            valueText = "${(adjustments.saturation * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(saturation = it)) }
        )
        StudioSliderRow(
            label = "Exposure",
            value = adjustments.exposure,
            valueRange = -1.5f..1.5f,
            valueText = String.format(java.util.Locale.US, "%.1f EV", adjustments.exposure),
            onValueChange = { onChange(adjustments.copy(exposure = it)) }
        )
        StudioSliderRow(
            label = "Warmth",
            value = adjustments.warmth,
            valueRange = -1f..1f,
            valueText = "${(adjustments.warmth * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(warmth = it)) }
        )
        StudioSliderRow(
            label = "Tint",
            value = adjustments.tint,
            valueRange = -1f..1f,
            valueText = "${(adjustments.tint * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(tint = it)) }
        )
        StudioSliderRow(
            label = "Highlights",
            value = adjustments.highlights,
            valueRange = -1f..1f,
            valueText = "${(adjustments.highlights * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(highlights = it)) }
        )
        StudioSliderRow(
            label = "Shadows",
            value = adjustments.shadows,
            valueRange = -1f..1f,
            valueText = "${(adjustments.shadows * 100f).roundToInt()}",
            onValueChange = { onChange(adjustments.copy(shadows = it)) }
        )
        StudioSliderRow(
            label = "Fade",
            value = adjustments.fade,
            valueRange = 0f..1f,
            valueText = "${(adjustments.fade * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(fade = it)) }
        )
        StudioSliderRow(
            label = "Vignette",
            value = adjustments.vignette,
            valueRange = 0f..1f,
            valueText = "${(adjustments.vignette * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(vignette = it)) }
        )
        StudioSliderRow(
            label = "Blur",
            value = adjustments.blurRadius.toFloat(),
            valueRange = 0f..18f,
            valueText = "${adjustments.blurRadius}px",
            onValueChange = { onChange(adjustments.copy(blurRadius = it.roundToInt())) }
        )
        StudioSliderRow(
            label = "Sharpen",
            value = adjustments.sharpen,
            valueRange = 0f..1f,
            valueText = "${(adjustments.sharpen * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(sharpen = it)) }
        )
        StudioSliderRow(
            label = "Grain",
            value = adjustments.grain,
            valueRange = 0f..1f,
            valueText = "${(adjustments.grain * 100f).roundToInt()}%",
            onValueChange = { onChange(adjustments.copy(grain = it)) }
        )
        StudioSliderRow(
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
        StudioAdaptivePillRow(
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

        StudioSliderRow(
            label = "Stroke Size",
            value = widthFraction,
            valueRange = 0.004f..0.04f,
            valueText = "${(widthFraction * 1000f).roundToInt()}",
            onValueChange = onWidthChange
        )

        if (strokeCount > 0) {
            StudioPillChip(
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
            StudioPillChip(
                label = if (watermark.imageUri.isNullOrBlank()) "Add Logo" else "Change Logo",
                selected = !watermark.imageUri.isNullOrBlank(),
                icon = Icons.Default.Image,
                onClick = onPickLogo,
                modifier = Modifier.weight(1f)
            )
            if (!watermark.imageUri.isNullOrBlank()) {
                StudioPillChip(
                    label = "Remove Logo",
                    selected = false,
                    icon = Icons.Outlined.Close,
                    onClick = onClearLogo,
                    modifier = Modifier.weight(1f)
                )
            } else {
                StudioPillChip(
                    label = "Date Stamp",
                    selected = false,
                    icon = Icons.Default.History,
                    onClick = onInsertDateStamp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (!watermark.imageUri.isNullOrBlank()) {
            StudioSliderRow(
                label = "Logo Size",
                value = watermark.imageScaleRatio,
                valueRange = 0.08f..0.55f,
                valueText = "${(watermark.imageScaleRatio * 100f).roundToInt()}%",
                onValueChange = { onChange(watermark.copy(imageScaleRatio = it)) }
            )
        }
        StudioSliderRow(
            label = "Size",
            value = watermark.fontSizeRatio,
            valueRange = 0.02f..0.14f,
            valueText = "${(watermark.fontSizeRatio * 100f).roundToInt()}%",
            onValueChange = { onChange(watermark.copy(fontSizeRatio = it)) }
        )
        StudioSliderRow(
            label = "Opacity",
            value = watermark.opacity,
            valueRange = 0.1f..1f,
            valueText = "${(watermark.opacity * 100f).roundToInt()}%",
            onValueChange = { onChange(watermark.copy(opacity = it)) }
        )
        StudioSliderRow(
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
            StudioPillChip(
                label = "Tiled",
                selected = watermark.tiled,
                onClick = { onChange(watermark.copy(tiled = !watermark.tiled)) },
                modifier = Modifier.weight(1f)
            )
            StudioPillChip(
                label = if (watermark.darkInk) "Dark Ink" else "Light Ink",
                selected = watermark.darkInk,
                onClick = { onChange(watermark.copy(darkInk = !watermark.darkInk)) },
                modifier = Modifier.weight(1f)
            )
            StudioPillChip(
                label = "Pill",
                selected = watermark.withPillBackdrop,
                onClick = { onChange(watermark.copy(withPillBackdrop = !watermark.withPillBackdrop)) },
                modifier = Modifier.weight(1f)
            )
        }
        if (!watermark.tiled) {
            StudioAdaptivePillRow(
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
        ImageStudioEngine.computeTargetDimensions(sourceWidth, sourceHeight, options)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Output Format
        StudioAdaptivePillRow(
            items = OutputImageFormat.entries,
            label = { it.label },
            selected = { options.format == it },
            minItemWidth = 76.dp,
            onClick = { fmt -> onOptionsChange(options.copy(format = fmt)) }
        )

        // Resize Mode
        StudioAdaptivePillRow(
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
                StudioSliderRow(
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
                StudioAdaptivePillRow(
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
            StudioSliderRow(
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
        StudioAdaptivePillRow(
            items = StitchCollageLayout.entries,
            label = { it.label },
            selected = { options.layout == it },
            minItemWidth = 86.dp,
            onClick = { layout -> onChange(options.copy(layout = layout)) }
        )
        StudioSliderRow(
            label = "Spacing",
            value = options.spacingPx.toFloat(),
            valueRange = 0f..48f,
            valueText = "${options.spacingPx}px",
            onValueChange = { onChange(options.copy(spacingPx = it.roundToInt())) }
        )
        StudioSliderRow(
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
            StudioPillChip(
                label = "Black BG",
                selected = options.backgroundArgb == 0xFF121212.toInt(),
                onClick = { onChange(options.copy(backgroundArgb = 0xFF121212.toInt())) },
                modifier = Modifier.weight(1f)
            )
            StudioPillChip(
                label = "White BG",
                selected = options.backgroundArgb == AndroidColor.WHITE,
                onClick = { onChange(options.copy(backgroundArgb = AndroidColor.WHITE)) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun iconForTool(tool: ImageStudioTool): ImageVector = when (tool) {
    ImageStudioTool.SINGLE_EDIT -> Icons.Outlined.Tune
    ImageStudioTool.CROP_ROTATE -> Icons.Default.FilterCenterFocus
    ImageStudioTool.FILTERS_ADJUST -> Icons.Outlined.AutoAwesome
    ImageStudioTool.RESIZE_COMPRESS -> Icons.Default.HighQuality
    ImageStudioTool.WEIGHT_RESIZE -> Icons.Default.Download
    ImageStudioTool.DRAW_MARKUP -> Icons.Outlined.Edit
    ImageStudioTool.WATERMARK -> Icons.Default.TextFields
    ImageStudioTool.COLLAGE_STITCH -> Icons.Default.AutoAwesomeMosaic
    ImageStudioTool.COMPARE -> Icons.Default.CompareArrows
    ImageStudioTool.COLOR_PALETTE -> Icons.Default.Palette
    ImageStudioTool.PDF_EXPORT -> Icons.Default.PictureAsPdf
    ImageStudioTool.BASE64_UTILS -> Icons.Default.Code
    ImageStudioTool.IMAGE_SPLITTER -> Icons.Default.GridView
    ImageStudioTool.PDF_TO_IMAGES -> Icons.Default.PictureAsPdf
    ImageStudioTool.ZIP_EXPORT -> Icons.Default.Download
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

private fun iconForCategory(category: ImageStudioCategory): ImageVector = when (category) {
    ImageStudioCategory.ALL -> Icons.Default.GridView
    ImageStudioCategory.EDIT -> Icons.Outlined.Edit
    ImageStudioCategory.TRANSFORM -> Icons.Default.HighQuality
    ImageStudioCategory.FILTERS -> Icons.Outlined.AutoAwesome
    ImageStudioCategory.COMPOSE -> Icons.Default.AutoAwesomeMosaic
    ImageStudioCategory.UTILITIES -> Icons.Outlined.Tune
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

private val StudioSaveBgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
