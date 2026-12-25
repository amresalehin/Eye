package com.amresalehin.emregallery.gallery.viewer

import android.app.Activity
import android.graphics.Rect
import android.content.Context
import android.widget.Toast
import android.content.ClipboardManager
import android.content.ClipData
import android.content.pm.ActivityInfo
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.ViewConfiguration
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import com.amresalehin.emregallery.PipPlaybackSession
import com.amresalehin.emregallery.PlayerPipActivity
import com.amresalehin.emregallery.supportsPictureInPicture
import com.amresalehin.emregallery.displayOrientedVideoDimensions
import com.amresalehin.emregallery.resolvePictureInPictureVideoGeometry
import com.amresalehin.emregallery.core.catalog.StoryGroup
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import android.graphics.RectF
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.engine.FaceEngineRegistry
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.data.StoredFace
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import android.graphics.BitmapFactory
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.provider.MediaStore
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.amresalehin.emregallery.files.explorer.ClipboardOperation
import com.amresalehin.emregallery.files.explorer.ConflictPolicy
import com.amresalehin.emregallery.files.explorer.FileClipboard
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import java.io.File
import java.io.FileOutputStream
import com.amresalehin.emregallery.core.media.ThumbnailBoundsTracker
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.gallery.collections.ViewerPhotoStackStrip
import com.amresalehin.emregallery.people.ui.AssignFacesSheet
import com.amresalehin.emregallery.people.ui.FaceBoundingBoxEditorDialog
import com.amresalehin.emregallery.people.ui.PeopleMinimalPill
import com.amresalehin.emregallery.people.ui.ViewerFaceBoxesOverlay
import com.amresalehin.emregallery.people.ui.ViewerOverlayFace

/**
 * Returns true when a media item's vertical axis is its longer axis.
 * Unknown or square dimensions keep the existing landscape fullscreen default.
 */
internal fun mediaPrefersPortraitOrientation(
    width: Int,
    height: Int,
    rotationDegrees: Int = 0
): Boolean {
    val (displayWidth, displayHeight) =
        displayOrientedVideoDimensions(width, height, rotationDegrees)
    return displayWidth > 0 && displayHeight > 0 && displayHeight > displayWidth
}

/**
 * Fullscreen media viewer screen supporting:
 * - Shared-element return animation back to original source thumbnail
 * - Playback continuity between videos (respects user Play/Pause intent)
 * - Safe layout of video playback controls without overlapping bottom action buttons
 * - True fullscreen immersive video playback with status/navigation bar hiding and pure black backdrop
 * - Fluid pinch/double-tap zoom/pan
 * - Unified 1:1 gesture-coordinated details drawer
 */
@Composable
fun ViewerScreen(
    item: MediaItem,
    items: List<MediaItem>,
    customAlbums: List<CustomAlbum>,
    storyTitle: String? = null,
    storyGroups: List<StoryGroup> = emptyList(),
    initialStoryIndex: Int = 0,
    defaultOcrLanguages: Set<String> = setOf("eng"),
    defaultOcrModel: String = "fast",
    defaultMlKitLanguages: Set<String> = setOf("latin"),
    defaultPpOcrScriptPacks: Set<String> = setOf("en"),
    defaultOcrEngine: String = "tesseract",
    customTags: Set<String>,
    customPeople: Set<String>,
    onAddTag: (String) -> Unit,
    onAddPerson: (String) -> Unit,
    favourite: Boolean,
    isHidden: Boolean,
    isBin: Boolean,
    isArchived: Boolean,
    showControls: Boolean,
    showDetails: Boolean,
    onToggleControls: () -> Unit,
    onToggleDetails: () -> Unit,
    onBack: () -> Unit,
    onFavourite: () -> Unit,
    onToggleHide: () -> Unit,
    onToggleBin: () -> Unit,
    onToggleArchive: () -> Unit,
    onDeletePermanently: (() -> Unit)? = null,
    onAddTo: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onOpenNeighbor: (MediaItem) -> Unit,
    onOpenRelatedMedia: ((String) -> Unit)? = null,
    onOpenMap: () -> Unit,
    onOpenPerson: ((personId: String, engineId: String) -> Unit)? = null,
    onAddTags: (Collection<String>) -> Unit = { tags -> tags.forEach(onAddTag) },
    onAddToNamedAlbum: (Collection<String>) -> Unit = {},
    onOpenAiSettings: (() -> Unit)? = null,
    onOpenTag: (String) -> Unit = {},
    onOpenAlbum: (String) -> Unit = {},
    onKeepOnlyStackPhoto: ((List<MediaItem>) -> Unit)? = null,
    onConvertCompress: (() -> Unit)? = null,
    onRevealInFiles: ((String) -> Unit)? = null,
    onRefreshMedia: (() -> Unit)? = null,
    onShowMessage: ((String) -> Unit)? = null,
    transitionProgress: Animatable<Float, AnimationVector1D> = remember { Animatable(0f) }
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val viewerPrefsRepo = remember(context) {
        com.amresalehin.emregallery.core.preferences.PreferencesRepository.getInstance(context.applicationContext)
    }
    val viewerPhotoStacksEnabled by viewerPrefsRepo.photoStacksEnabled.collectAsState(initial = false)
    val viewerUnstackedStackIds by viewerPrefsRepo.unstackedStackIds.collectAsState(initial = emptySet())
    val viewerStackTopPicks by viewerPrefsRepo.stackTopPicks.collectAsState(initial = emptyMap())
    val viewerFavourites by viewerPrefsRepo.favourites.collectAsState(initial = emptySet())
    var localBinnedStackUris by remember(items) { mutableStateOf<Set<String>>(emptySet()) }
    var viewerStackVisualSignals by remember {
        mutableStateOf(com.amresalehin.emregallery.gallery.collections.PhotoStackSignalStore.peekCachedSignals())
    }
    LaunchedEffect(viewerPhotoStacksEnabled, items, localBinnedStackUris, storyGroups) {
        val eligibleItems = if (localBinnedStackUris.isEmpty()) items else items.filterNot { it.uri in localBinnedStackUris }
        if (!viewerPhotoStacksEnabled || storyGroups.isNotEmpty() || eligibleItems.size < 2) {
            return@LaunchedEffect
        }
        val loaded = com.amresalehin.emregallery.gallery.collections.PhotoStackSignalStore.loadSignalsForMedia(
            context = context,
            media = eligibleItems,
            onProgressiveUpdate = { partial -> viewerStackVisualSignals = partial }
        )
        viewerStackVisualSignals = loaded
    }
    val viewerStackProjection = remember(
        items,
        localBinnedStackUris,
        viewerPhotoStacksEnabled,
        viewerUnstackedStackIds,
        viewerStackTopPicks,
        viewerFavourites,
        storyGroups,
        viewerStackVisualSignals
    ) {
        val eligibleItems = if (localBinnedStackUris.isEmpty()) items else items.filterNot { it.uri in localBinnedStackUris }
        if (!viewerPhotoStacksEnabled || storyGroups.isNotEmpty() || eligibleItems.size < 2) {
            com.amresalehin.emregallery.gallery.collections.StackedMediaProjection(eligibleItems, emptyMap(), emptyMap())
        } else {
            com.amresalehin.emregallery.gallery.collections.PhotoStackEngine.project(
                sortedMedia = eligibleItems,
                unstackedIds = viewerUnstackedStackIds,
                customTopPicks = viewerStackTopPicks,
                favourites = viewerFavourites,
                visualSignals = viewerStackVisualSignals
            )
        }
    }
    val activeViewerStack = remember(viewerStackProjection, item.uri) {
        viewerStackProjection.stackByMemberUri[item.uri]?.takeIf { it.count > 1 }
    }
    val density = LocalDensity.current
    val viewConfig = remember(context) { ViewConfiguration.get(context) }
    val minFlingVelocity = remember(viewConfig) { viewConfig.scaledMinimumFlingVelocity.toFloat() }

    // Session-wide playback intent: true by default, updated on manual user Play/Pause.
    // Switching videos retains user's paused or playing intent.
    var sessionPlayIntent by remember { mutableStateOf(true) }

    val isRemoteStream = remember(item.uri) {
        com.amresalehin.emregallery.files.rclone.RcloneServeManager.isLocalStreamUri(item.uri)
    }
    val isAudioItem = remember(item.uri, item.name, item.mimeType) {
        com.amresalehin.emregallery.core.media.MediaClassifier.isAudioMimeOrUri(item.mimeType, item.name.ifBlank { item.uri })
    }
    val isPlayableMedia = item.isVideo || isAudioItem

    val isStoryMode = storyTitle != null || storyGroups.isNotEmpty()

    // Video & Audio playback management with intent continuity
    val videoState = rememberViewerVideoState(
        uri = item.uri,
        isVideo = item.isVideo,
        showControls = showControls,
        isAudio = isAudioItem,
        mimeType = item.mimeType,
        sessionPlayIntent = sessionPlayIntent,
        initialDurationMs = item.durationMillis,
        trackProgress = isStoryMode,
        onPlayIntentChange = { sessionPlayIntent = it }
    )

    // Fullscreen follows the media's shape: its long axis aligns with the display's
    // long axis. The rotation control remains available for an intentional override.
    val activity = remember(context) { context.findActivity() }
    val canUsePictureInPicture = remember(context) { context.supportsPictureInPicture() }
    var pipContainerBounds by remember(item.uri) { mutableStateOf<Rect?>(null) }
    val originalRequestedOrientation = remember(activity) {
        activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    val prefersPortraitFullscreen = remember(
        item.uri,
        item.width,
        item.height,
        item.orientationDegrees,
        item.isVideo,
        videoState.videoWidth,
        videoState.videoHeight,
        videoState.videoRotationDegrees
    ) {
        if (!item.isVideo) {
            false
        } else {
            val geometry = resolvePictureInPictureVideoGeometry(
                stateWidth = videoState.videoWidth,
                stateHeight = videoState.videoHeight,
                stateRotationDegrees = videoState.videoRotationDegrees,
                fallbackWidth = item.width,
                fallbackHeight = item.height,
                fallbackRotationDegrees = item.orientationDegrees
            )
            mediaPrefersPortraitOrientation(
                geometry.width,
                geometry.height,
                geometry.rotationDegrees
            )
        }
    }
    var isFullscreenPortrait by remember(activity) { mutableStateOf(false) }
    val toggleFullscreenOrientation: () -> Unit = {
        val switchToPortrait = !isFullscreenPortrait
        isFullscreenPortrait = switchToPortrait
        activity?.requestedOrientation = if (switchToPortrait) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
    DisposableEffect(
        videoState.isFullscreen,
        activity,
        item.uri,
        item.width,
        item.height,
        prefersPortraitFullscreen
    ) {
        val window = activity?.window
        val insetsController = window?.let {
            WindowCompat.getInsetsController(it, it.decorView)
        }
        if (videoState.isFullscreen) {
            isFullscreenPortrait = prefersPortraitFullscreen
            activity?.requestedOrientation = if (prefersPortraitFullscreen) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            insetsController?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            isFullscreenPortrait = false
            activity?.requestedOrientation = originalRequestedOrientation
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            if (videoState.isFullscreen) {
                activity?.requestedOrientation = originalRequestedOrientation
            }
        }
    }

    val viewerBoundsOwner = remember { Any() }
    DisposableEffect(viewerBoundsOwner) {
        onDispose {
            ThumbnailBoundsTracker.clearActiveViewer(viewerBoundsOwner)
        }
    }

    var isClosing by remember { mutableStateOf(false) }
    LaunchedEffect(item.uri) {
        ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, item.uri)
        transitionProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 500f
            )
        )
    }

    // "More" bottom sheet state
    var showMore by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var folderTransferIsMove by remember { mutableStateOf<Boolean?>(null) }
    var confirmPermanentDelete by remember { mutableStateOf(false) }
    var confirmMoveToBin by remember { mutableStateOf(false) }

    // Zoom state of current active image
    var isCurrentZoomed by remember { mutableStateOf(false) }

    val isTransitionSettled by remember(transitionProgress) {
        derivedStateOf { transitionProgress.value >= 0.99f }
    }
    var hasCompletedEnterTransition by remember(item.uri) {
        mutableStateOf(transitionProgress.value >= 0.99f)
    }
    LaunchedEffect(isTransitionSettled) {
        if (isTransitionSettled) {
            hasCompletedEnterTransition = true
        }
    }

    // Interactive on-photo OCR text selection overlay state (Step 4)
    var viewerTextBoxes by remember(item.uri) { mutableStateOf<List<com.amresalehin.emregallery.intelligence.ocr.OcrTextBox>>(emptyList()) }
    var isTextSelectionActive by remember(item.uri) { mutableStateOf(false) }
    val restoreVersion by com.amresalehin.emregallery.studio.backup.BackupRestoreEvents.restoreVersion.collectAsState()
    val viewerFaceStore = remember(context, restoreVersion) { FaceClusterStore.getInstance(context.applicationContext) }
    val rawViewerFaceEngineId by remember(context) {
        FaceRecognitionSettings.activeEngineFlow(context)
    }.collectAsStateWithLifecycle()
    val viewerFaceEngineId = if (rawViewerFaceEngineId == com.amresalehin.emregallery.people.engine.EnteFaceConstants.ENGINE_ID) {
        com.amresalehin.emregallery.people.engine.EnteFaceConstants.ENGINE_ID
    } else {
        com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine.ENGINE_ID
    }
    var isFaceOverlayActive by remember(item.uri) { mutableStateOf(false) }
    var viewerOverlayFaces by remember(item.uri, viewerFaceEngineId, restoreVersion) { mutableStateOf<List<ViewerOverlayFace>>(emptyList()) }
    var viewerOverlayImageDims by remember(item.uri) { mutableStateOf(Pair(0, 0)) }
    var viewerOverlayReloadTick by remember(item.uri) { mutableIntStateOf(0) }
    var viewerOverlayFaceToAssign by remember(item.uri) { mutableStateOf<StoredFace?>(null) }
    var viewerOverlayTagBoxOpen by remember(item.uri) { mutableStateOf(false) }
    var viewerOverlayManualBounds by remember(item.uri) { mutableStateOf<RectF?>(null) }
    var viewerOverlayPeople by remember(viewerFaceEngineId, restoreVersion) { mutableStateOf<List<PersonSummary>>(emptyList()) }
    val overlayRefreshGeneration = remember(item.uri, viewerFaceEngineId, restoreVersion) { AtomicInteger(0) }

    LaunchedEffect(item.uri, isFaceOverlayActive, viewerOverlayReloadTick, viewerFaceEngineId, restoreVersion) {
        if (!isFaceOverlayActive || item.isVideo) return@LaunchedEffect
        suspend fun refreshOverlay() {
            val request = overlayRefreshGeneration.incrementAndGet()
            val loaded = withContext(Dispatchers.IO) {
                val faces = viewerFaceStore.facesForMedia(item.uri, viewerFaceEngineId)
                val people = viewerFaceStore.loadAllPeopleCached(viewerFaceEngineId)
                val peopleById = people.associateBy { it.id }
                val overlay = faces.map { f ->
                    val person = f.personId?.let { peopleById[it] }
                    val stored = StoredFace(
                        mediaUri = f.mediaUri,
                        faceIndex = f.faceIndex,
                        clusterId = f.clusterId,
                        embedding = FloatArray(0),
                        personId = f.personId,
                        boxLeft = f.boxLeft,
                        boxTop = f.boxTop,
                        boxRight = f.boxRight,
                        boxBottom = f.boxBottom,
                        engineId = f.engineId
                    )
                    val resolvedName = person?.takeIf { it.isNamed }?.displayName
                        ?: f.displayName.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                        ?: ""
                    ViewerOverlayFace(
                        face = stored,
                        personId = person?.id ?: f.personId,
                        displayName = resolvedName,
                        isNamed = resolvedName.isNotBlank()
                    )
                }
                val oriented = runCatching {
                    FaceImageDecoder.decodeOrientedImage(context, android.net.Uri.parse(item.uri), maxDimension = 256)
                }.getOrNull()
                val dims = if (oriented != null) {
                    Pair(oriented.originalWidth, oriented.originalHeight)
                } else {
                    Pair(item.width.coerceAtLeast(1), item.height.coerceAtLeast(1))
                }
                Triple(overlay, people, dims)
            }
            if (request == overlayRefreshGeneration.get()) {
                viewerOverlayFaces = loaded.first
                viewerOverlayPeople = loaded.second
                viewerOverlayImageDims = loaded.third
            }
        }

        kotlinx.coroutines.coroutineScope {
            launch {
                merge(
                    com.amresalehin.emregallery.people.data.FaceStoreEvents.mediaUpdates
                        .filter { it.isBlank() || it == item.uri }
                        .map { Unit },
                    com.amresalehin.emregallery.people.data.FaceStoreEvents.peopleUpdates
                ).collectLatest {
                    refreshOverlay()
                }
            }
            refreshOverlay()
        }
    }
    var isScanningTextForOverlay by remember(item.uri) { mutableStateOf(false) }
    var selectedTextBoxIndices by remember(item.uri) { mutableStateOf<Set<Int>>(emptySet()) }
    val latestTextItemUri by rememberUpdatedState(item.uri)
    suspend fun loadViewerTextBoxesForCurrentItem() {
        if (!isPlayableMedia) {
            val cachedBoxes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val results = com.amresalehin.emregallery.intelligence.ocr.TesseractOcr.readCachedResults(context, android.net.Uri.parse(item.uri))
                val resolvedEngine = com.amresalehin.emregallery.intelligence.ocr.OcrEngine.fromId(defaultOcrEngine)
                val preferredEngine = resolvedEngine.id
                val activeLanguages = when (resolvedEngine) {
                    com.amresalehin.emregallery.intelligence.ocr.OcrEngine.PP_OCRV5 -> defaultPpOcrScriptPacks
                    com.amresalehin.emregallery.intelligence.ocr.OcrEngine.GOOGLE_ML_KIT -> defaultMlKitLanguages
                    com.amresalehin.emregallery.intelligence.ocr.OcrEngine.TESSERACT -> defaultOcrLanguages
                    com.amresalehin.emregallery.intelligence.ocr.OcrEngine.DEEP_READ_VLM -> emptySet()
                }
                val engineMatches = results.filter { it.engine.equals(preferredEngine, ignoreCase = true) && it.hasBoxes }
                val activeMatches = if (activeLanguages.isNotEmpty()) {
                    engineMatches.filter { res ->
                        val modelMatches = resolvedEngine != com.amresalehin.emregallery.intelligence.ocr.OcrEngine.TESSERACT ||
                            res.modelId.equals(defaultOcrModel, ignoreCase = true)
                        modelMatches && activeLanguages.any { it.equals(res.languageCode, ignoreCase = true) }
                    }
                } else {
                    emptyList()
                }
                val boxPool = when {
                    activeMatches.isNotEmpty() -> activeMatches
                    engineMatches.isNotEmpty() -> engineMatches
                    else -> {
                        val ppMatches = results.filter { it.engine == com.amresalehin.emregallery.intelligence.ocr.PpOcrV5Engine.ENGINE_ID && it.hasBoxes }
                        if (ppMatches.isNotEmpty()) ppMatches else results.filter { it.hasBoxes }
                    }
                }
                com.amresalehin.emregallery.intelligence.ocr.OcrMultilingualMerger.mergeMultilingualBoxes(boxPool)
            }
            viewerTextBoxes = cachedBoxes
            if (cachedBoxes.isEmpty()) {
                isTextSelectionActive = false
                selectedTextBoxIndices = emptySet()
            }
        } else {
            viewerTextBoxes = emptyList()
            isTextSelectionActive = false
            selectedTextBoxIndices = emptySet()
        }
    }
    LaunchedEffect(item.uri, isPlayableMedia, hasCompletedEnterTransition) {
        if (!hasCompletedEnterTransition) return@LaunchedEffect
        loadViewerTextBoxesForCurrentItem()
    }
    LaunchedEffect(item.uri, isPlayableMedia) {
        if (isPlayableMedia) return@LaunchedEffect
        com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents.mutatedUris.collect { mutatedUri ->
            if (mutatedUri == null || mutatedUri == item.uri) {
                loadViewerTextBoxesForCurrentItem()
            }
        }
    }
    val copyViewerText: (String) -> Unit = { textToCopy ->
        if (textToCopy.isNotBlank()) {
            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Recognized text", textToCopy))
        }
    }
    val triggerTextSelectionMode: () -> Unit = {
        if (viewerTextBoxes.isNotEmpty()) {
            isTextSelectionActive = true
        } else if (!isScanningTextForOverlay && !isPlayableMedia) {
            val targetUri = item.uri
            isScanningTextForOverlay = true
            coroutineScope.launch {
                try {
                    val (detectedBoxes, fellBackToMlKit) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        try {
                            val uri = android.net.Uri.parse(targetUri)
                            val resolvedEngine = com.amresalehin.emregallery.intelligence.ocr.OcrEngine.fromId(defaultOcrEngine)
                            val wantsPpOcr = resolvedEngine == com.amresalehin.emregallery.intelligence.ocr.OcrEngine.PP_OCRV5
                            val usePpOcr = wantsPpOcr &&
                                com.amresalehin.emregallery.intelligence.ocr.PpOcrV5ScriptPack.resolveSelection(defaultPpOcrScriptPacks)
                                    .all { com.amresalehin.emregallery.intelligence.ocr.PpOcrV5ModelManager.isPackReady(context, it) }
                            val recognized = when {
                                usePpOcr -> com.amresalehin.emregallery.intelligence.ocr.PpOcrV5Engine.recognizeResults(context, uri, defaultPpOcrScriptPacks)
                                resolvedEngine == com.amresalehin.emregallery.intelligence.ocr.OcrEngine.TESSERACT -> {
                                    val tessModel = com.amresalehin.emregallery.intelligence.ocr.TesseractModel.fromId(defaultOcrModel)
                                    val tessLangs = defaultOcrLanguages.toList().ifEmpty { listOf("eng") }
                                    com.amresalehin.emregallery.intelligence.ocr.TesseractOcr.recognizeResults(context, uri, tessLangs, tessModel)
                                }
                                else -> com.amresalehin.emregallery.intelligence.ocr.MlKitOcr.recognizeResults(context, uri, defaultMlKitLanguages)
                            }
                            com.amresalehin.emregallery.intelligence.ocr.TesseractOcr.saveCachedResults(context, uri, recognized)
                            val mergedBoxes = com.amresalehin.emregallery.intelligence.ocr.OcrMultilingualMerger.mergeMultilingualBoxes(recognized)
                            mergedBoxes to (wantsPpOcr && !usePpOcr)
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            emptyList<com.amresalehin.emregallery.intelligence.ocr.OcrTextBox>() to false
                        }
                    }
                    if (latestTextItemUri == targetUri) {
                        if (fellBackToMlKit) {
                            android.widget.Toast.makeText(
                                context,
                                "PP-OCRv5 pack not downloaded; scanned with ML Kit",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                        viewerTextBoxes = detectedBoxes
                        if (detectedBoxes.isNotEmpty()) {
                            selectedTextBoxIndices = emptySet()
                            isTextSelectionActive = true
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                "No text detected in this photo",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                } finally {
                    if (latestTextItemUri == targetUri) {
                        isScanningTextForOverlay = false
                    }
                }
            }
        }
    }

    // Downward drag-to-dismiss offset
    val dismissOffsetY = remember { Animatable(0f) }
    LaunchedEffect(item.uri) {
        dismissOffsetY.snapTo(0f)
    }

    // Story mode state
    var activeStoryIndex by remember(storyGroups, initialStoryIndex) {
        mutableIntStateOf(initialStoryIndex.coerceIn(0, (storyGroups.size - 1).coerceAtLeast(0)))
    }
    var pendingStoryStartPage by remember(storyGroups, initialStoryIndex) {
        mutableIntStateOf(0)
    }

    val currentStory = remember(storyGroups, activeStoryIndex, storyTitle, items) {
        if (storyGroups.isNotEmpty()) {
            storyGroups.getOrElse(activeStoryIndex.coerceIn(0, storyGroups.size - 1)) {
                StoryGroup(storyTitle ?: "", items)
            }
        } else {
            StoryGroup(storyTitle ?: "", items)
        }
    }
    val currentStoryTitle = currentStory.title
    val currentStoryItems = currentStory.items.ifEmpty { items }
    val allStoryItems = remember(storyGroups, items) {
        if (storyGroups.isNotEmpty()) storyGroups.flatMap { it.items }.ifEmpty { items } else items
    }

    // Horizontal pager for media browsing
    val initialIndex = remember(items, currentStoryItems, isStoryMode, item.uri) {
        val list = if (isStoryMode) currentStoryItems else items
        val idx = list.indexOfFirst { it.uri == item.uri }
        if (idx >= 0) idx else 0
    }
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { if (isStoryMode) currentStoryItems.size else items.size }
    )
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress }
            .collect { UiResponsivenessCoordinator.setUiBusy("viewer_pager", it) }
    }
    DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("viewer_pager", false) }
    }

    // Keep the current page and +/-2 neighbors warm at full viewer resolution in RAM
    // once the opening transition has settled so frame-0 animation stays smooth.
    LaunchedEffect(hasCompletedEnterTransition, pagerState.currentPage, isStoryMode, currentStoryItems, items) {
        if (!hasCompletedEnterTransition) return@LaunchedEffect
        val activeList = if (isStoryMode) currentStoryItems else items
        ThumbnailUtils.prefetchViewerItems(
            context = context,
            items = activeList,
            centerIndex = pagerState.currentPage,
            radius = 2
        )
    }

    var storyProgress by remember { mutableFloatStateOf(0f) }
    var isStoryHolding by remember { mutableStateOf(false) }
    var showEndOfStory by remember { mutableStateOf(false) }

    // When moving between story groups, reset pager position and notify neighbor
    LaunchedEffect(activeStoryIndex) {
        if (isStoryMode) {
            storyProgress = 0f
            val targetPage = pendingStoryStartPage.coerceIn(0, (currentStoryItems.size - 1).coerceAtLeast(0))
            pendingStoryStartPage = 0
            if (pagerState.currentPage != targetPage) {
                pagerState.scrollToPage(targetPage)
            }
            val targetItem = currentStoryItems.getOrNull(targetPage)
            if (targetItem != null && targetItem.uri != item.uri) {
                onOpenNeighbor(targetItem)
                ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, targetItem.uri)
            }
        }
    }

    // Keep the pager collector alive while reading the latest parent selection.
    // Capturing item.uri directly here leaves the initial URI in the collector after
    // the first swipe, so returning to that item can fail to restore its playback state.
    val selectedItemUri by rememberUpdatedState(item.uri)
    val currentOnOpenNeighbor by rememberUpdatedState(onOpenNeighbor)
    val currentItems by rememberUpdatedState(items)
    val currentIsStoryMode by rememberUpdatedState(isStoryMode)

    // Sync pager position when parent changes selected media externally (e.g., Similar Media jump or back-stack pop).
    var isProgrammaticPageSync by remember { mutableStateOf(false) }
    LaunchedEffect(item.uri, items, isStoryMode, currentStoryItems) {
        val activeList = if (isStoryMode) currentStoryItems else items
        val targetIdx = activeList.indexOfFirst { it.uri == item.uri }
        if (targetIdx >= 0 && pagerState.currentPage != targetIdx) {
            isProgrammaticPageSync = true
            try {
                pagerState.scrollToPage(targetIdx)
                ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, item.uri)
            } finally {
                isProgrammaticPageSync = false
            }
        }
    }

    // Synchronize pager page settlement with parent selected media only when the page has settled.
    LaunchedEffect(pagerState, currentStoryItems) {
        snapshotFlow { pagerState.settledPage }.collect { settledPage ->
            if (isProgrammaticPageSync) return@collect
            storyProgress = 0f
            val activeList = if (currentIsStoryMode) currentStoryItems else currentItems
            val current = activeList.getOrNull(settledPage)
            if (current != null && current.uri != selectedItemUri) {
                currentOnOpenNeighbor(current)
                ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, current.uri)
            }
        }
    }

    val stepNext: () -> Unit = {
        if (!showEndOfStory && !isClosing && !pagerState.isScrollInProgress) {
            val activeList = if (isStoryMode) currentStoryItems else items
            if (pagerState.currentPage < activeList.size - 1) {
                val targetPage = pagerState.currentPage + 1
                storyProgress = 0f
                coroutineScope.launch {
                    pagerState.animateScrollToPage(
                        page = targetPage,
                        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing)
                    )
                }
            } else {
                // Reached last photo of current story. Check if more stories exist in sequence
                if (isStoryMode && activeStoryIndex < storyGroups.size - 1) {
                    pendingStoryStartPage = 0
                    activeStoryIndex++
                } else {
                    // All memories have finished playing
                    showEndOfStory = true
                }
            }
        }
    }

    val stepPrevious: () -> Unit = {
        if (!showEndOfStory && !isClosing && !pagerState.isScrollInProgress) {
            if (pagerState.currentPage > 0) {
                val targetPage = pagerState.currentPage - 1
                storyProgress = 0f
                coroutineScope.launch {
                    pagerState.animateScrollToPage(
                        page = targetPage,
                        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing)
                    )
                }
            } else {
                // At first photo of current story: return to previous story's last photo if available
                if (isStoryMode && activeStoryIndex > 0) {
                    val prevStoryIndex = activeStoryIndex - 1
                    val prevStoryItems = storyGroups[prevStoryIndex].items
                    pendingStoryStartPage = (prevStoryItems.size - 1).coerceAtLeast(0)
                    activeStoryIndex = prevStoryIndex
                    storyProgress = 0f
                }
            }
        }
    }

    // Auto-advance story timer (~4.5s per photo, synchronized with video playback for videos)
    if (isStoryMode) {
        val currentMediaList = currentStoryItems
        val currentActiveItem = currentMediaList.getOrNull(pagerState.currentPage) ?: item
        val isCurrentItemVideo = currentActiveItem.isVideo || com.amresalehin.emregallery.core.media.MediaClassifier.isAudioMimeOrUri(
            currentActiveItem.mimeType,
            currentActiveItem.name.ifBlank { currentActiveItem.uri }
        )
        val isPaused = isStoryHolding || showDetails || showMore || confirmMoveToBin || confirmPermanentDelete || isCurrentZoomed || isClosing || showEndOfStory || (isCurrentItemVideo && !videoState.isPlaying)

        LaunchedEffect(
            pagerState.settledPage,
            activeStoryIndex,
            isPaused,
            isCurrentItemVideo,
            videoState.isPlaying
        ) {
            if (showEndOfStory || isClosing || pagerState.isScrollInProgress) return@LaunchedEffect

            if (isCurrentItemVideo) {
                snapshotFlow { videoState.positionMs to videoState.durationMs }
                    .collect { (positionMs, durationMs) ->
                        if (showEndOfStory || isClosing || pagerState.isScrollInProgress) return@collect
                        if (durationMs > 0L) {
                            storyProgress = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            val threshold = if (durationMs > 500L) durationMs - 150L else (durationMs * 0.9f).toLong()
                            if (positionMs >= threshold) {
                                stepNext()
                            }
                        }
                    }
            } else {
                if (!isPaused) {
                    val totalDurationMs = 4500f
                    val startProgress = storyProgress
                    val startTime = android.os.SystemClock.elapsedRealtime()
                    while (!isPaused && storyProgress < 1f) {
                        val elapsed = android.os.SystemClock.elapsedRealtime() - startTime
                        val newProgress = (startProgress + elapsed / totalDurationMs).coerceIn(0f, 1f)
                        storyProgress = newProgress
                        if (newProgress >= 1f) {
                            stepNext()
                            break
                        }
                        delay(16L)
                    }
                }
            }
        }
    }

    // Scroll to target page if parent changes selected media (non-story mode only)
    LaunchedEffect(item.uri) {
        if (!isStoryMode && !pagerState.isScrollInProgress) {
            val targetIndex = items.indexOfFirst { it.uri == item.uri }
            if (targetIndex >= 0 && targetIndex != pagerState.currentPage && targetIndex != pagerState.settledPage) {
                pagerState.scrollToPage(targetIndex)
            }
        }
    }

    val shareMedia: () -> Unit = {
        if (isRemoteStream) {
            coroutineScope.launch {
                shareRemoteStreamMediaItem(context, item)
            }
        } else {
            shareMediaItem(context, item)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenWidthPx = constraints.maxWidth.toFloat()
        val screenHeightPx = constraints.maxHeight.toFloat()

        val ReturnSpringSpec = remember {
            spring<Float>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 650f
            )
        }

        // Shared return animation close initiator
        val initiateClose: () -> Unit = {
            if (!isClosing) {
                isClosing = true
                coroutineScope.launch {
                    if (showDetails) {
                        onToggleDetails()
                    }
                    ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, item.uri)
                    transitionProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = ReturnSpringSpec
                    )
                    ThumbnailBoundsTracker.clearActiveViewer(viewerBoundsOwner)
                    onBack()
                }
            }
        }

        // Hand the live player off to PlayerPipActivity in its own task so MainActivity
        // stays immediately usable while the video floats in native Android PiP.
        val enterPictureInPicture by rememberUpdatedState<() -> Unit>(
            newValue = {
                if (
                    item.isVideo &&
                    canUsePictureInPicture &&
                    videoState.isFirstFrameRendered &&
                    !videoState.isPreparing &&
                    !isClosing
                ) {
                    videoState.prepareForPictureInPictureHandoff()
                    val sessionId = PipPlaybackSession.stage(
                        state = videoState,
                        videoWidth = item.width,
                        videoHeight = item.height,
                        videoRotationDegrees = item.orientationDegrees,
                        containerBounds = pipContainerBounds
                    )
                    val launched = runCatching {
                        context.startActivity(PlayerPipActivity.createIntent(context, sessionId))
                        true
                    }.getOrDefault(false)
                    if (launched) {
                        isClosing = true
                        ThumbnailBoundsTracker.clearActiveViewer(viewerBoundsOwner)
                        onBack()
                    } else {
                        PipPlaybackSession.cancel(sessionId)
                        videoState.cancelPictureInPictureHandoff { sessionPlayIntent = it }
                    }
                }
            }
        )

        // --- Android Back Handling Priority ---
        // Priority 1: Video fullscreen mode exits first
        BackHandler(enabled = videoState.isFullscreen) {
            videoState.isFullscreen = false
        }

        // Priority 2: Dismiss active viewer overlays before exiting the viewer
        BackHandler(
            enabled = !videoState.isFullscreen && !isClosing &&
                (showDetails || isTextSelectionActive || isFaceOverlayActive)
        ) {
            when {
                showDetails -> onToggleDetails()
                isTextSelectionActive -> isTextSelectionActive = false
                isFaceOverlayActive -> isFaceOverlayActive = false
            }
        }

        // Priority 3: Predictive Back exits the viewer.
        // Keep `enabled` independent of `isClosing` so setting `isClosing = true` after the gesture
        // commits does not disable this handler and cancel its coroutine before `onBack()` executes.
        PredictiveBackHandler(
            enabled = !videoState.isFullscreen &&
                !showDetails && !isTextSelectionActive && !isFaceOverlayActive
        ) { progressFlow: Flow<BackEventCompat> ->
            if (isClosing) {
                progressFlow.collect { }
                return@PredictiveBackHandler
            }
            var gestureCommitted = false
            try {
                ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, item.uri)
                progressFlow.collect { backEvent ->
                    transitionProgress.snapTo((1f - backEvent.progress).coerceIn(0f, 1f))
                }
                gestureCommitted = true
                isClosing = true
                transitionProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = ReturnSpringSpec
                )
            } catch (e: CancellationException) {
                if (!gestureCommitted) {
                    // Restore on the composition scope because this handler's coroutine is cancelled.
                    coroutineScope.launch {
                        transitionProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = ReturnSpringSpec
                        )
                    }
                    throw e
                }
            } finally {
                if (gestureCommitted) {
                    ThumbnailBoundsTracker.clearActiveViewer(viewerBoundsOwner)
                    onBack()
                }
            }
        }

        val targetBounds = ThumbnailBoundsTracker.getBounds(item.uri)
        val bgThemeColor = MaterialTheme.colorScheme.background

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow()
                    val nextBounds = Rect(
                        bounds.left.roundToInt(),
                        bounds.top.roundToInt(),
                        bounds.right.roundToInt(),
                        bounds.bottom.roundToInt()
                    ).takeIf { !it.isEmpty }
                    if (pipContainerBounds != nextBounds) pipContainerBounds = nextBounds
                }
                .drawBehind {
                    when {
                        videoState.isFullscreen -> drawRect(bgThemeColor)
                        else -> {
                            val p = transitionProgress.value
                            val currentDismissY = dismissOffsetY.value
                            val dismissFraction = (abs(currentDismissY) / 540f).coerceIn(0f, 1f)
                            val backdropAlpha = (1f - dismissFraction * 0.70f).coerceIn(0.30f, 1f)
                            val scrimAlpha = (p * backdropAlpha).coerceIn(0f, 1f)
                            drawRect(bgThemeColor.copy(alpha = scrimAlpha))
                        }
                    }
                }
        ) {
            // Horizontal Media Pager with coordinated shared-element geometry
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = if (hasCompletedEnterTransition) 1 else 0,
                flingBehavior = PagerDefaults.flingBehavior(state = pagerState),
                userScrollEnabled = !isCurrentZoomed && !videoState.isFullscreen && !showDetails && !isClosing && isTransitionSettled,
                pageSpacing = 16.dp,
                modifier = Modifier.fillMaxSize(),
                key = { pageIndex ->
                    val activeList = if (isStoryMode) currentStoryItems else items
                    val uri = activeList.getOrNull(pageIndex)?.uri ?: pageIndex.toString()
                    if (isStoryMode) "${activeStoryIndex}_$uri" else uri
                }
            ) { pageIndex ->
                val activeList = if (isStoryMode) currentStoryItems else items
                val currentItem = activeList.getOrNull(pageIndex) ?: item
                val isCurrent = pageIndex == pagerState.currentPage
                val currentBounds = if (isCurrent) (targetBounds ?: ThumbnailBoundsTracker.getBounds(currentItem.uri)) else null

                val isCurrentAudio = com.amresalehin.emregallery.core.media.MediaClassifier.isAudioMimeOrUri(
                    currentItem.mimeType,
                    currentItem.name.ifBlank { currentItem.uri }
                )
                val isCurrentPlayable = currentItem.isVideo || isCurrentAudio

                ZoomableMediaItem(
                    item = currentItem,
                    isCurrentPage = isCurrent,
                    textSelectionBoxes = if (isCurrent && !isCurrentPlayable) viewerTextBoxes else emptyList(),
                    selectedTextBoxIndices = if (isCurrent) selectedTextBoxIndices else emptySet(),
                    isTextSelectionActive = isCurrent && isTextSelectionActive && !isCurrentPlayable,
                    onToggleTextBox = { idx ->
                        selectedTextBoxIndices = if (idx in selectedTextBoxIndices) {
                            selectedTextBoxIndices - idx
                        } else {
                            selectedTextBoxIndices + idx
                        }
                    },
                    onSelectTextBox = { idx ->
                        if (idx !in selectedTextBoxIndices) {
                            selectedTextBoxIndices = selectedTextBoxIndices + idx
                        }
                    },
                    isVideo = isCurrentPlayable,
                    isAudio = isCurrentAudio,
                    videoState = if (isCurrentPlayable && currentItem.uri == item.uri) videoState else null,
                    touchSlop = viewConfig.scaledTouchSlop.toFloat(),
                    minFlingVelocity = minFlingVelocity,
                    onToggleControls = {
                        if (!showDetails) onToggleControls()
                    },
                    onLongPress = {
                        if (!showDetails && !videoState.isFullscreen) showMore = true
                    },
                    onSwipeUp = {
                        if (!showDetails && !videoState.isFullscreen) {
                            onToggleDetails()
                        }
                    },
                    onSwipeDownDelta = { deltaDown ->
                        if (!isCurrentZoomed && !showDetails && !isClosing) {
                            coroutineScope.launch {
                                val next = (dismissOffsetY.value + deltaDown).coerceAtLeast(0f)
                                dismissOffsetY.snapTo(next)
                                if (!videoState.isFullscreen) {
                                    val p = (1f - (next / (screenHeightPx * 0.45f)).coerceIn(0f, 0.40f))
                                    transitionProgress.snapTo(p)
                                }
                            }
                        }
                    },
                    onSwipeDownRelease = { velocityDown ->
                        if (!isCurrentZoomed && !showDetails && !isClosing) {
                            val dismissDistanceThreshold = screenHeightPx * 0.12f
                            val shouldDismiss = dismissOffsetY.value > dismissDistanceThreshold ||
                                velocityDown > minFlingVelocity * 1.2f
                            if (videoState.isFullscreen) {
                                // A downward swipe exits fullscreen, keeping the media open and playback alive.
                                coroutineScope.launch {
                                    if (shouldDismiss) {
                                        videoState.isFullscreen = false
                                    }
                                    dismissOffsetY.animateTo(
                                        targetValue = 0f,
                                        initialVelocity = velocityDown,
                                        animationSpec = ReturnSpringSpec
                                    )
                                }
                            } else if (shouldDismiss) {
                                coroutineScope.launch {
                                    isClosing = true
                                    ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, item.uri)
                                    // Keep the release velocity moving the viewer toward its source thumbnail.
                                    val progressVelocity = if (screenHeightPx > 0f) {
                                        -(velocityDown / (screenHeightPx * 0.45f)).coerceIn(0f, 15f)
                                    } else 0f
                                    transitionProgress.animateTo(
                                        targetValue = 0f,
                                        initialVelocity = progressVelocity,
                                        animationSpec = ReturnSpringSpec
                                    )
                                    ThumbnailBoundsTracker.clearActiveViewer(viewerBoundsOwner)
                                    onBack()
                                }
                            } else {
                                coroutineScope.launch {
                                    launch {
                                        dismissOffsetY.animateTo(
                                            targetValue = 0f,
                                            initialVelocity = velocityDown,
                                            animationSpec = ReturnSpringSpec
                                        )
                                    }
                                    transitionProgress.animateTo(
                                        targetValue = 1f,
                                        animationSpec = ReturnSpringSpec
                                    )
                                }
                            }
                        }
                    },
                    onZoomChanged = { zoomed ->
                        if (isCurrent) isCurrentZoomed = zoomed
                    },
                    isStoryMode = isStoryMode,
                    onStoryTapLeft = stepPrevious,
                    onStoryTapRight = stepNext,
                    onStoryHoldingChanged = { isStoryHolding = it },
                    transitionProgressProvider = { transitionProgress.value },
                    targetBounds = currentBounds,
                    dismissOffsetYProvider = { dismissOffsetY.value },
                    isVideoSurfaceReady = !isClosing && (!videoState.isUsingLibVlc || hasCompletedEnterTransition),
                    faceOverlayFaces = if (
                        isCurrent &&
                        isFaceOverlayActive &&
                        !isPlayableMedia &&
                        !videoState.isFullscreen &&
                        !isStoryMode &&
                        !showDetails &&
                        !isClosing
                    ) viewerOverlayFaces else emptyList(),
                    faceOverlayImageDims = viewerOverlayImageDims,
                    isFaceOverlayActive = isCurrent &&
                        isFaceOverlayActive &&
                        !isPlayableMedia &&
                        !videoState.isFullscreen &&
                        !isStoryMode &&
                        !showDetails &&
                        !isClosing,
                    onTapFace = { entry ->
                        if (entry.isNamed && !entry.personId.isNullOrBlank() && onOpenPerson != null) {
                            onOpenPerson(entry.personId, viewerFaceEngineId)
                        } else {
                            viewerOverlayFaceToAssign = entry.face
                        }
                    }
                )
            }

            // Top App Bar in standard or story view
            if (!videoState.isFullscreen) {
                if (isStoryMode) {
                    val showStoryBar = !isStoryHolding && !isClosing && !showEndOfStory
                    AnimatedVisibility(
                        visible = showStoryBar,
                        enter = fadeIn(animationSpec = tween(150)),
                        exit = fadeOut(animationSpec = tween(150)),
                        modifier = Modifier.align(Alignment.TopCenter)
                    ) {
                        ViewerStoryTopBar(
                            storyTitle = currentStoryTitle,
                            currentIndex = pagerState.currentPage,
                            itemCount = currentStoryItems.size,
                            currentProgressProvider = { storyProgress },
                            isFavourite = favourite,
                            onBack = { initiateClose() },
                            onShare = shareMedia,
                            onToggleFavourite = onFavourite,
                            onMore = { showMore = true },
                            modifier = Modifier.graphicsLayer {
                                val p = transitionProgress.value
                                translationY = -(80.dp.toPx()) * (1f - p)
                                alpha = if (isClosing) ((p - 0.35f) / 0.65f).coerceIn(0f, 1f) else 1f
                            }
                        )
                    }
                } else if (showControls) {
                    ViewerTopAppBar(
                        isFavourite = favourite,
                        onBack = { initiateClose() },
                        onShare = shareMedia,
                        onToggleFavourite = onFavourite,
                        onMore = { showMore = true },
                        showFavourite = !isRemoteStream,
                        showMore = !isRemoteStream,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .graphicsLayer {
                                val p = transitionProgress.value
                                translationY = -(80.dp.toPx()) * (1f - p)
                                alpha = if (isClosing) ((p - 0.35f) / 0.65f).coerceIn(0f, 1f) else 1f
                            }
                    )
                }
            }

            // Floating fullscreen actions with adaptive theme colors and drop shadows in the upper corners.
            if (videoState.isFullscreen && showControls) {
                ViewerButton(
                    icon = Icons.Outlined.ArrowBack,
                    label = "Exit fullscreen",
                    onClick = { videoState.isFullscreen = false },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .displayCutoutPadding()
                        .padding(12.dp)
                )

                ViewerButton(
                    icon = Icons.Outlined.ScreenRotation,
                    label = if (isFullscreenPortrait) {
                        "Switch to landscape"
                    } else {
                        "Switch to portrait"
                    },
                    onClick = toggleFullscreenOrientation,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .displayCutoutPadding()
                        .padding(12.dp)
                )
            }

            // Coordinated bottom controls cluster: Video Player Controls Bar stacked cleanly above ViewerBottomActionBar.
            if (showControls) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .then(if (videoState.isFullscreen) Modifier else Modifier.navigationBarsPadding())
                        .graphicsLayer {
                            val p = transitionProgress.value
                            translationY = (80.dp.toPx()) * (1f - p)
                            alpha = if (isClosing) ((p - 0.35f) / 0.65f).coerceIn(0f, 1f) else 1f
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isPlayableMedia) {
                        VideoPlayerControlsBar(
                            videoState = videoState,
                            onEnterPictureInPicture = if (
                                item.isVideo &&
                                canUsePictureInPicture &&
                                videoState.isFirstFrameRendered &&
                                !videoState.isPreparing
                            ) {
                                enterPictureInPicture
                            } else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = if (videoState.isFullscreen) 20.dp else 4.dp)
                        )
                    }

                    if (!isPlayableMedia && !isRemoteStream && !videoState.isFullscreen && !isStoryMode) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ViewerTextSelectionPillBar(
                                modifier = Modifier.weight(1f, fill = false),
                                isSelectionActive = isTextSelectionActive,
                                isScanning = isScanningTextForOverlay,
                                boxCount = viewerTextBoxes.size,
                                selectedCount = selectedTextBoxIndices.size,
                                onToggleSelectionMode = {
                                    isFaceOverlayActive = false
                                    triggerTextSelectionMode()
                                },
                                onCopySelected = {
                                    copyViewerText(ViewerTextSelectionGeometry.joinSelectedText(viewerTextBoxes, selectedTextBoxIndices))
                                },
                                onCopyAll = {
                                    copyViewerText(
                                        ViewerTextSelectionGeometry.joinSelectedText(
                                            viewerTextBoxes,
                                            viewerTextBoxes.indices.toSet()
                                        )
                                    )
                                },
                                onSelectAll = {
                                    selectedTextBoxIndices = viewerTextBoxes.indices.toSet()
                                },
                                onClearSelection = {
                                    selectedTextBoxIndices = emptySet()
                                },
                                onShare = {
                                    val textToShare = if (selectedTextBoxIndices.isNotEmpty()) {
                                        ViewerTextSelectionGeometry.joinSelectedText(viewerTextBoxes, selectedTextBoxIndices)
                                    } else {
                                        ViewerTextSelectionGeometry.joinSelectedText(viewerTextBoxes, viewerTextBoxes.indices.toSet())
                                    }
                                    if (textToShare.isNotBlank()) {
                                        val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(android.content.Intent.EXTRA_TEXT, textToShare)
                                        }
                                        runCatching {
                                            context.startActivity(android.content.Intent.createChooser(shareIntent, "Share recognized text"))
                                        }
                                    }
                                },
                                onTranslate = {
                                    val textToTranslate = if (selectedTextBoxIndices.isNotEmpty()) {
                                        ViewerTextSelectionGeometry.joinSelectedText(viewerTextBoxes, selectedTextBoxIndices)
                                    } else {
                                        ViewerTextSelectionGeometry.joinSelectedText(viewerTextBoxes, viewerTextBoxes.indices.toSet())
                                    }
                                    if (textToTranslate.isNotBlank()) {
                                        val translateIntent = android.content.Intent(android.content.Intent.ACTION_PROCESS_TEXT).apply {
                                            type = "text/plain"
                                            putExtra(android.content.Intent.EXTRA_PROCESS_TEXT, textToTranslate)
                                            putExtra(android.content.Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                                        }
                                        val launched = runCatching {
                                            context.startActivity(android.content.Intent.createChooser(translateIntent, "Translate text"))
                                            true
                                        }.getOrDefault(false)
                                        if (!launched) {
                                            val webUri = android.net.Uri.parse(
                                                "https://translate.google.com/?sl=auto&tl=en&text=" +
                                                    android.net.Uri.encode(textToTranslate)
                                            )
                                            runCatching {
                                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, webUri))
                                            }
                                        }
                                    }
                                },
                                onExitSelectionMode = {
                                    isTextSelectionActive = false
                                    selectedTextBoxIndices = emptySet()
                                }
                            )
                            if (!isTextSelectionActive) {
                                PeopleMinimalPill(
                                    label = if (isFaceOverlayActive && viewerOverlayFaces.isNotEmpty()) {
                                        "Faces · ${viewerOverlayFaces.size}"
                                    } else {
                                        "Faces"
                                    },
                                    selected = isFaceOverlayActive,
                                    leadingIcon = Icons.Outlined.Face,
                                    onClick = {
                                        val next = !isFaceOverlayActive
                                        isFaceOverlayActive = next
                                        if (next) {
                                            isTextSelectionActive = false
                                            selectedTextBoxIndices = emptySet()
                                        }
                                    }
                                )
                                if (isFaceOverlayActive) {
                                    PeopleMinimalPill(
                                        label = "Tag",
                                        leadingIcon = Icons.Default.PersonAdd,
                                        onClick = { viewerOverlayTagBoxOpen = true }
                                    )
                                }
                            }
                        }
                    }

                    if (activeViewerStack != null && !videoState.isFullscreen && !isStoryMode) {
                        ViewerPhotoStackStrip(
                            stack = activeViewerStack,
                            currentItem = item,
                            onSelectItem = { target ->
                                val targetIndex = items.indexOfFirst { it.uri == target.uri }
                                if (targetIndex >= 0 && targetIndex != pagerState.currentPage) {
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(targetIndex)
                                    }
                                }
                            },
                            onSetTopPick = { stackId, mediaUri ->
                                coroutineScope.launch {
                                    viewerPrefsRepo.setPhotoStackTopPick(stackId, mediaUri)
                                }
                            },
                            onKeepOnlyCurrent = { others ->
                                localBinnedStackUris = localBinnedStackUris + others.map { it.uri }
                                onKeepOnlyStackPhoto?.invoke(others)
                            },
                            onUnstack = { stackId ->
                                coroutineScope.launch {
                                    viewerPrefsRepo.unstackPhotoStack(stackId)
                                }
                            },
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    if (!isRemoteStream && !videoState.isFullscreen && !isStoryMode) {
                        ViewerBottomActionBar(
                            isBin = isBin,
                            isHidden = isHidden,
                            isArchived = isArchived,
                            onToggleBin = {
                                if (isBin) {
                                    onToggleBin()
                                } else {
                                    confirmMoveToBin = true
                                }
                            },
                            onToggleHide = onToggleHide,
                            onToggleArchive = onToggleArchive,
                            onMove = onAddTo,
                            onEdit = if (!isAudioItem && !isBin) onEdit else null,
                            onDeletePermanently = if (isBin && onDeletePermanently != null) { { confirmPermanentDelete = true } } else null
                        )
                    }
                }
            }

            // Native Media Details Drawer (Modal Bottom Sheet)
            if (showDetails && !videoState.isFullscreen && !isClosing) {
                ViewerDetailsDrawer(
                    item = item,
                    items = items,
                    customAlbums = customAlbums,
                    customTags = customTags,
                    onClose = {
                        if (showDetails) onToggleDetails()
                    },
                    onShare = shareMedia,
                    onAddTo = onAddTo,
                    onToggleBin = {
                        if (isBin) {
                            onToggleBin()
                        } else {
                            confirmMoveToBin = true
                        }
                    },
                    onShowMore = { showMore = true },
                    onOpenMap = {
                        onOpenMap()
                    },
                    onAddTag = onAddTag,
                    isBin = isBin,
                    defaultOcrLanguages = defaultOcrLanguages,
                    defaultOcrModel = defaultOcrModel,
                    defaultMlKitLanguages = defaultMlKitLanguages,
                    defaultPpOcrScriptPacks = defaultPpOcrScriptPacks,
                    defaultOcrEngine = defaultOcrEngine,
                    onOpenPerson = onOpenPerson,
                    onAddTags = onAddTags,
                    onAddToNamedAlbum = onAddToNamedAlbum,
                    onOpenAiSettings = onOpenAiSettings,
                    onOpenTag = onOpenTag,
                    onOpenAlbum = onOpenAlbum,
                    onOpenRelatedMedia = { targetUri ->
                        val normalizedTarget = targetUri.trim()
                        if (onOpenRelatedMedia != null) {
                            onOpenRelatedMedia(normalizedTarget)
                        } else {
                            val activeList = if (isStoryMode) currentStoryItems else items
                            val targetIdx = activeList.indexOfFirst { it.uri == normalizedTarget }
                            if (targetIdx >= 0) {
                                val targetItem = activeList[targetIdx]
                                if (showDetails) onToggleDetails()
                                onOpenNeighbor(targetItem)
                                ThumbnailBoundsTracker.setActiveViewer(viewerBoundsOwner, targetItem.uri)
                                coroutineScope.launch { pagerState.scrollToPage(targetIdx) }
                            }
                        }
                    }
                )
            }

            val overlayAssignFace = viewerOverlayFaceToAssign
            if (overlayAssignFace != null) {
                AssignFacesSheet(
                    faceCount = 1,
                    allPeople = viewerOverlayPeople,
                    onDismissDetection = {
                        val target = overlayAssignFace
                        viewerOverlayFaceToAssign = null
                        coroutineScope.launch(Dispatchers.IO) {
                            viewerFaceStore.dismissFaces(
                                faces = listOf(target.mediaUri to target.faceIndex),
                                engineId = viewerFaceEngineId
                            )
                            withContext(Dispatchers.Main) { viewerOverlayReloadTick++ }
                        }
                    },
                    onDismiss = { viewerOverlayFaceToAssign = null },
                    onAssignToExisting = { targetPerson ->
                        val target = overlayAssignFace
                        viewerOverlayFaceToAssign = null
                        coroutineScope.launch(Dispatchers.IO) {
                            viewerFaceStore.assignFacesToPerson(
                                faces = listOf(target.mediaUri to target.faceIndex),
                                targetPersonId = targetPerson.id,
                                engineId = viewerFaceEngineId
                            )
                            withContext(Dispatchers.Main) { viewerOverlayReloadTick++ }
                        }
                    },
                    onCreateNewPerson = { newName ->
                        val target = overlayAssignFace
                        viewerOverlayFaceToAssign = null
                        coroutineScope.launch(Dispatchers.IO) {
                            viewerFaceStore.splitFacesIntoNewPerson(
                                faces = listOf(target.mediaUri to target.faceIndex),
                                newPersonName = newName,
                                engineId = viewerFaceEngineId
                            )
                            withContext(Dispatchers.Main) { viewerOverlayReloadTick++ }
                        }
                    }
                )
            }

            if (viewerOverlayTagBoxOpen) {
                val placeholder = remember(item.uri, viewerFaceEngineId) {
                    StoredFace(
                        mediaUri = item.uri,
                        faceIndex = -1,
                        clusterId = "",
                        embedding = FloatArray(0),
                        boxLeft = 0f,
                        boxTop = 0f,
                        boxRight = 0f,
                        boxBottom = 0f,
                        confidence = 1f,
                        quality = 1f,
                        engineId = viewerFaceEngineId
                    )
                }
                FaceBoundingBoxEditorDialog(
                    face = placeholder,
                    title = "Tag face",
                    confirmLabel = "Next",
                    onDismiss = { viewerOverlayTagBoxOpen = false },
                    onSave = { left, top, right, bottom ->
                        viewerOverlayTagBoxOpen = false
                        viewerOverlayManualBounds = RectF(left, top, right, bottom)
                        coroutineScope.launch(Dispatchers.IO) {
                            val loaded = viewerFaceStore.loadVisiblePeopleCached(viewerFaceEngineId)
                            withContext(Dispatchers.Main) { viewerOverlayPeople = loaded }
                        }
                    }
                )
            }

            val overlayManualBounds = viewerOverlayManualBounds
            if (overlayManualBounds != null) {
                AssignFacesSheet(
                    faceCount = 1,
                    allPeople = viewerOverlayPeople,
                    onDismiss = { viewerOverlayManualBounds = null },
                    onAssignToExisting = { targetPerson ->
                        val bounds = overlayManualBounds
                        viewerOverlayManualBounds = null
                        coroutineScope.launch(Dispatchers.IO) {
                            val embedded = runCatching {
                                val engFactory = FaceEngineRegistry.getFactory(viewerFaceEngineId)
                                if (engFactory != null && engFactory.isInstalled(context)) {
                                    val threshold = FaceRecognitionSettings.detectionConfidence(context, viewerFaceEngineId)
                                    engFactory.create(context, threshold).use { engine ->
                                        engine.embedFaces(
                                            android.net.Uri.parse(item.uri),
                                            listOf(RawFaceDetection(faceIndex = 0, bounds = bounds))
                                        ).firstOrNull()?.embedding
                                    }
                                } else null
                            }.getOrNull()
                            viewerFaceStore.addManualFaceTag(
                                mediaUri = item.uri,
                                left = bounds.left,
                                top = bounds.top,
                                right = bounds.right,
                                bottom = bounds.bottom,
                                targetPersonId = targetPerson.id,
                                rawEmbedding = embedded,
                                engineId = viewerFaceEngineId
                            )
                            withContext(Dispatchers.Main) { viewerOverlayReloadTick++ }
                        }
                    },
                    onCreateNewPerson = { newName ->
                        val bounds = overlayManualBounds
                        viewerOverlayManualBounds = null
                        coroutineScope.launch(Dispatchers.IO) {
                            val embedded = runCatching {
                                val engFactory = FaceEngineRegistry.getFactory(viewerFaceEngineId)
                                if (engFactory != null && engFactory.isInstalled(context)) {
                                    val threshold = FaceRecognitionSettings.detectionConfidence(context, viewerFaceEngineId)
                                    engFactory.create(context, threshold).use { engine ->
                                        engine.embedFaces(
                                            android.net.Uri.parse(item.uri),
                                            listOf(RawFaceDetection(faceIndex = 0, bounds = bounds))
                                        ).firstOrNull()?.embedding
                                    }
                                } else null
                            }.getOrNull()
                            viewerFaceStore.addManualFaceTag(
                                mediaUri = item.uri,
                                left = bounds.left,
                                top = bounds.top,
                                right = bounds.right,
                                bottom = bounds.bottom,
                                newPersonName = newName,
                                rawEmbedding = embedded,
                                engineId = viewerFaceEngineId
                            )
                            withContext(Dispatchers.Main) { viewerOverlayReloadTick++ }
                        }
                    }
                )
            }

            // End-of-memory constellation screen
            if (isStoryMode && showEndOfStory && !isClosing) {
                EndOfStoryOverlay(
                    storyItems = allStoryItems,
                    storyTitle = currentStoryTitle,
                    itemCount = allStoryItems.size,
                    onReplay = {
                        showEndOfStory = false
                        activeStoryIndex = 0
                        storyProgress = 0f
                        coroutineScope.launch {
                            pagerState.scrollToPage(0)
                        }
                    },
                    onClose = { initiateClose() }
                )
            }
        }
    }

    val notifyViewerMessage: (String) -> Unit = { msg ->
        if (onShowMessage != null) {
            onShowMessage(msg)
        } else {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val resolveItemFilePath: () -> String? = {
        resolveViewerAbsolutePath(context, item)
    }

    val handleOpenWith: () -> Unit = {
        coroutineScope.launch {
            val shareUri = withContext(Dispatchers.IO) { resolveSafeExternalViewerUri(context, item) }
            if (shareUri == null) {
                notifyViewerMessage("Unlock or export this file before opening externally")
                return@launch
            }
            runCatching {
                val mime = item.mimeType?.takeIf { it.isNotBlank() }
                    ?: if (item.isVideo) "video/*" else if (isAudioItem) "audio/*" else "image/*"
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(shareUri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(viewIntent, "Open With"))
            }.onFailure {
                notifyViewerMessage("No compatible app found")
            }
        }
    }

    val handleSetAsWallpaper: () -> Unit = {
        coroutineScope.launch {
            val shareUri = withContext(Dispatchers.IO) { resolveSafeExternalViewerUri(context, item) }
            if (shareUri == null) {
                notifyViewerMessage("Unlock this item before setting as wallpaper")
                return@launch
            }
            runCatching {
                val mime = item.mimeType?.takeIf { it.isNotBlank() } ?: "image/*"
                val attachIntent = Intent(Intent.ACTION_ATTACH_DATA).apply {
                    setDataAndType(shareUri, mime)
                    putExtra("mimeType", mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(attachIntent, "Set As"))
            }.onFailure {
                notifyViewerMessage("Unable to open wallpaper chooser")
            }
        }
    }

    val handlePrintImage: () -> Unit = {
        runCatching {
            printViewerImage(context, item)
        }.onFailure {
            notifyViewerMessage("Unable to print image")
        }
    }

    val handleCopyMediaToClipboard: () -> Unit = {
        coroutineScope.launch {
            val shareUri = withContext(Dispatchers.IO) { resolveSafeExternalViewerUri(context, item) }
            if (shareUri == null) {
                notifyViewerMessage("Could not copy encrypted or unavailable media")
                return@launch
            }
            runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, item.name, shareUri))
                notifyViewerMessage("Copied to clipboard")
            }.onFailure {
                notifyViewerMessage("Could not copy media")
            }
        }
    }

    val handleCopyFilePath: () -> Unit = {
        coroutineScope.launch {
            val path = withContext(Dispatchers.IO) { resolveItemFilePath() }
                ?: "${item.relativePath.trimEnd('/')}/${item.name}"
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("File Path", path))
            notifyViewerMessage("Path copied")
        }
    }

    val handleAddHomeShortcut: () -> Unit = {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            notifyViewerMessage("Launcher does not support pinned shortcuts")
        } else {
            runCatching {
                val uri = Uri.parse(item.uri)
                val mime = item.mimeType?.takeIf { it.isNotBlank() }
                    ?: if (item.isVideo) "video/*" else "image/*"
                val launchIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    setPackage(context.packageName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val shortcut = ShortcutInfoCompat.Builder(context, "media_${item.id}_${item.uri.hashCode()}")
                    .setShortLabel(item.name.substringBeforeLast('.').ifBlank { item.name }.take(24))
                    .setLongLabel(item.name)
                    .setIcon(IconCompat.createWithResource(context, context.applicationInfo.icon))
                    .setIntent(launchIntent)
                    .build()
                ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
                notifyViewerMessage("Shortcut requested")
            }.onFailure {
                notifyViewerMessage("Could not create shortcut")
            }
        }
    }

    // "More" options modal bottom sheet (2-tile-per-row Title Case style)
    if (showMore) {
        ViewerMoreBottomSheet(
            itemName = item.name,
            isBin = isBin,
            isHidden = isHidden,
            isArchived = isArchived,
            isVideo = item.isVideo,
            isAudio = isAudioItem,
            isStoryMode = isStoryMode,
            onToggleBin = {
                if (isBin) {
                    onToggleBin()
                } else {
                    confirmMoveToBin = true
                }
            },
            onToggleHide = onToggleHide,
            onToggleArchive = onToggleArchive,
            onMove = onAddTo,
            onDeletePermanently = if (isBin && onDeletePermanently != null) { { confirmPermanentDelete = true } } else null,
            onShowDetails = { if (!showDetails) onToggleDetails() },
            onRename = if (!isBin && !isRemoteStream) { { showRenameDialog = true } } else null,
            onMoveToFolder = if (!isBin && !isRemoteStream) { { folderTransferIsMove = true } } else null,
            onCopyToFolder = if (!isBin && !isRemoteStream) { { folderTransferIsMove = false } } else null,
            onRevealInFiles = if (onRevealInFiles != null && !isRemoteStream) {
                {
                    coroutineScope.launch {
                        val path = withContext(Dispatchers.IO) { resolveItemFilePath() }
                        if (!path.isNullOrBlank()) {
                            onRevealInFiles(path)
                        } else {
                            notifyViewerMessage("File path unavailable")
                        }
                    }
                }
            } else null,
            onConvertCompress = if (!item.isVideo && !isAudioItem && !isBin) onConvertCompress else null,
            onSetAsWallpaper = if (!item.isVideo && !isAudioItem) handleSetAsWallpaper else null,
            onPrint = if (!item.isVideo && !isAudioItem) handlePrintImage else null,
            onOpenWith = handleOpenWith,
            onCopyMedia = handleCopyMediaToClipboard,
            onCopyPath = handleCopyFilePath,
            onAddShortcut = if (!isBin && !isRemoteStream) handleAddHomeShortcut else null,
            onOpenMap = if (!isRemoteStream) onOpenMap else null,
            onDismiss = { showMore = false }
        )
    }

    if (showRenameDialog) {
        ViewerRenameDialog(
            currentName = item.name,
            onConfirm = { newName ->
                showRenameDialog = false
                coroutineScope.launch {
                    val srcPath = withContext(Dispatchers.IO) { resolveItemFilePath() }
                    if (srcPath.isNullOrBlank()) {
                        notifyViewerMessage("File path unavailable for rename")
                        return@launch
                    }
                    val result = withContext(Dispatchers.IO) {
                        FileExplorerEngine.rename(srcPath, newName)
                    }
                    if (result.affectedPaths.isNotEmpty()) {
                        FileExplorerEngine.notifyMediaScanner(context, result.affectedPaths)
                    }
                    if (result.successCount > 0) {
                        onRefreshMedia?.invoke()
                    }
                    notifyViewerMessage(result.message)
                }
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    val pendingIsMove = folderTransferIsMove
    if (pendingIsMove != null) {
        val rootDirPath = remember { Environment.getExternalStorageDirectory().absolutePath }
        val deviceFolderOptions = remember(items) {
            val defaults = listOf("DCIM/Camera", "Pictures", "Movies", "Download")
            (items.map { it.relativePath.trimEnd('/') }.filter { it.isNotBlank() } + defaults)
                .distinct()
                .sorted()
        }
        ViewerDeviceFolderPickerSheet(
            title = if (pendingIsMove) "Move To Folder" else "Copy To Folder",
            folderPaths = deviceFolderOptions,
            rootDirPath = rootDirPath,
            onSelectFolder = { targetDirPath ->
                folderTransferIsMove = null
                coroutineScope.launch {
                    val srcPath = withContext(Dispatchers.IO) { resolveItemFilePath() }
                    if (srcPath.isNullOrBlank()) {
                        notifyViewerMessage("File path unavailable")
                        return@launch
                    }
                    val op = if (pendingIsMove) ClipboardOperation.MOVE else ClipboardOperation.COPY
                    val result = withContext(Dispatchers.IO) {
                        val destDir = File(targetDirPath)
                        if (!destDir.exists()) destDir.mkdirs()
                        FileExplorerEngine.pasteClipboardSuspend(
                            clipboard = FileClipboard(op, listOf(srcPath)),
                            destinationDirPath = targetDirPath,
                            defaultPolicy = ConflictPolicy.RENAME
                        )
                    }
                    if (result.affectedPaths.isNotEmpty()) {
                        FileExplorerEngine.notifyMediaScanner(context, result.affectedPaths)
                    }
                    if (result.successCount > 0) {
                        onRefreshMedia?.invoke()
                    }
                    notifyViewerMessage(result.message)
                }
            },
            onDismiss = { folderTransferIsMove = null }
        )
    }

    // Confirmation dialog for moving to Bin
    if (confirmMoveToBin) {
        AlertDialog(
            onDismissRequest = { confirmMoveToBin = false },
            icon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) },
            title = { Text("Move to Bin?") },
            text = { Text("Move \"${item.name}\" to the device Bin? You can restore it later from the Bin.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmMoveToBin = false
                        onToggleBin()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Text("Move to Bin")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmMoveToBin = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    // Confirmation dialog for permanent delete
    if (confirmPermanentDelete) {
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = false },
            icon = { Icon(Icons.Outlined.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) },
            title = { Text("Delete permanently?") },
            text = { Text("Permanently delete \"${item.name}\" from this device? This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmPermanentDelete = false
                        onDeletePermanently?.invoke()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPermanentDelete = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}

/**
 * Individual media page supporting pinch-to-zoom, pan while zoomed,
 * double-tap to zoom in/reset, and vertical upward/downward gestures when unzoomed.
 */
@Composable
private fun ZoomableMediaItem(
    item: MediaItem,
    isCurrentPage: Boolean,
    isVideo: Boolean,
    isAudio: Boolean = false,
    videoState: ViewerVideoState?,
    touchSlop: Float,
    minFlingVelocity: Float,
    onToggleControls: () -> Unit,
    onLongPress: () -> Unit,
    onSwipeUp: () -> Unit,
    onSwipeDownDelta: (Float) -> Unit,
    onSwipeDownRelease: (Float) -> Unit,
    onZoomChanged: (Boolean) -> Unit,
    isStoryMode: Boolean = false,
    onStoryTapLeft: () -> Unit = {},
    onStoryTapRight: () -> Unit = {},
    onStoryHoldingChanged: (Boolean) -> Unit = {},
    transitionProgressProvider: () -> Float = { 1f },
    targetBounds: androidx.compose.ui.geometry.Rect? = null,
    dismissOffsetYProvider: () -> Float = { 0f },
    isVideoSurfaceReady: Boolean = true,
    textSelectionBoxes: List<com.amresalehin.emregallery.intelligence.ocr.OcrTextBox> = emptyList(),
    selectedTextBoxIndices: Set<Int> = emptySet(),
    isTextSelectionActive: Boolean = false,
    onToggleTextBox: (Int) -> Unit = {},
    onSelectTextBox: (Int) -> Unit = {},
    faceOverlayFaces: List<ViewerOverlayFace> = emptyList(),
    faceOverlayImageDims: Pair<Int, Int> = Pair(0, 0),
    isFaceOverlayActive: Boolean = false,
    onTapFace: (ViewerOverlayFace) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    var scale by remember(item.uri) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.uri) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.uri) { mutableFloatStateOf(0f) }

    val orientedInitialDims = remember(item.uri, item.width, item.height, item.orientationDegrees) {
        displayOrientedVideoDimensions(item.width, item.height, item.orientationDegrees)
    }
    var intrinsicWidth by remember(item.uri) { mutableIntStateOf(orientedInitialDims.first) }
    var intrinsicHeight by remember(item.uri) { mutableIntStateOf(orientedInitialDims.second) }

    // Keep video posters on the same cached MediaStore thumbnail used by the grid.
    // Decoding an independent video frame here can make the poster change before LibVLC's first frame.
    val context = LocalContext.current
    val isGif = remember(item.uri, item.name, item.mimeType, item.isVideo) {
        shouldUseAnimatedViewer(item)
    }
    var isGifPlaybackReady by remember(item.uri, isGif) { mutableStateOf(false) }
    val cacheVersion = remember(item.uri, item.dateModifiedSeconds, item.sizeBytes, item.durationMillis, item.isVideo) {
        ThumbnailUtils.thumbnailVersionToken(item)
    }
    val imageRequest = remember(item.uri, isVideo, isGif, cacheVersion, context) {
        if (isGif && !isVideo) {
            // Instant zero-latency placeholder from the grid thumbnail cache while ViewerGifPlayer decodes.
            ThumbnailUtils.buildThumbnailRequest(context, item.uri, cacheVersion = cacheVersion)
        } else {
            ThumbnailUtils.buildViewerRequest(context, item.uri, isVideo, isGif = false, cacheVersion = cacheVersion)
        }
    }

    // Reset zoom when navigating away from this page or switching to audio-only mode
    LaunchedEffect(isCurrentPage, videoState?.isAudioOnly) {
        if (!isCurrentPage || videoState?.isAudioOnly == true) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
            onZoomChanged(false)
        }
    }

    val isZoomed by remember { derivedStateOf { scale > 1.05f } }
    LaunchedEffect(isZoomed) {
        onZoomChanged(isZoomed)
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val containerWidth = constraints.maxWidth.toFloat()
        val containerHeight = constraints.maxHeight.toFloat()
        val imgWForBounds = intrinsicWidth.toFloat()
        val imgHForBounds = intrinsicHeight.toFloat()
        val imageAspectForBounds = if (imgWForBounds > 0f && imgHForBounds > 0f) {
            imgWForBounds / imgHForBounds
        } else if (targetBounds != null && targetBounds.width > 0f && targetBounds.height > 0f) {
            targetBounds.width / targetBounds.height
        } else if (containerHeight > 0f) {
            containerWidth / containerHeight
        } else {
            1f
        }
        val containerAspectForBounds = if (containerHeight > 0f) containerWidth / containerHeight else 1f
        val fittedWForBounds = if (containerWidth > 0f && containerHeight > 0f) {
            if (imageAspectForBounds >= containerAspectForBounds) containerWidth else containerHeight * imageAspectForBounds
        } else containerWidth
        val fittedHForBounds = if (containerWidth > 0f && containerHeight > 0f) {
            if (imageAspectForBounds >= containerAspectForBounds) {
                if (imageAspectForBounds > 0f) containerWidth / imageAspectForBounds else containerHeight
            } else containerHeight
        } else containerHeight
        val latestVideoState = rememberUpdatedState(videoState)
        val latestContainerWidth = rememberUpdatedState(containerWidth)
        val latestContainerHeight = rememberUpdatedState(containerHeight)
        val latestFittedW = rememberUpdatedState(fittedWForBounds)
        val latestFittedH = rememberUpdatedState(fittedHForBounds)
        val latestIsStoryMode = rememberUpdatedState(isStoryMode)
        val latestTouchSlop = rememberUpdatedState(touchSlop)
        val latestMinFlingVelocity = rememberUpdatedState(minFlingVelocity)
        val latestOnToggleControls = rememberUpdatedState(onToggleControls)
        val latestOnLongPress = rememberUpdatedState(onLongPress)
        val latestOnSwipeUp = rememberUpdatedState(onSwipeUp)
        val latestOnSwipeDownDelta = rememberUpdatedState(onSwipeDownDelta)
        val latestOnSwipeDownRelease = rememberUpdatedState(onSwipeDownRelease)
        val latestOnStoryTapLeft = rememberUpdatedState(onStoryTapLeft)
        val latestOnStoryTapRight = rememberUpdatedState(onStoryTapRight)
        val latestOnStoryHoldingChanged = rememberUpdatedState(onStoryHoldingChanged)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(item.uri, isVideo) {
                    var lastTapTime = 0L
                    var lastTapPos = Offset.Zero
                    var lastTapSeekDirection = 0
                    var activeZoomAnimJob: Job? = null
                    val seekTapSequence = VideoSeekTapSequence()

                    coroutineScope {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            activeZoomAnimJob?.cancel()
                            activeZoomAnimJob = null
                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)

                            var isPinching = false
                            var isVerticalSwipe = false
                            var isHorizontalBrowse = false
                            var consumedByChild = false
                            var swipeDirection = 0 // 1 = down (dismiss), -1 = up (drawer)
                            var totalMovementX = 0f
                            var totalMovementY = 0f
                            var longPressTriggered = false
                            var speedBoostStarted = false

                            val longPressJob = launch {
                                delay(if (latestIsStoryMode.value) 180L else 500L)
                                if (!isPinching && !consumedByChild && scale <= 1.02f) {
                                    val activeVideoState = latestVideoState.value
                                    if (latestIsStoryMode.value) {
                                        latestOnStoryHoldingChanged.value(true)
                                    } else if (isVideo && activeVideoState != null) {
                                        // Hold anywhere on the video for temporary 2× playback speed.
                                        longPressTriggered = true
                                        speedBoostStarted = true
                                        activeVideoState.updatePlaybackSpeed(2f)
                                    } else {
                                        longPressTriggered = true
                                        latestOnLongPress.value()
                                    }
                                }
                            }

                            try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pointerCount = event.changes.size
                                val width = latestContainerWidth.value
                                val height = latestContainerHeight.value
                                val activeTouchSlop = latestTouchSlop.value

                                val canZoom = !isAudio && !(isVideo && latestVideoState.value?.isAudioOnly == true)
                                if (pointerCount >= 2 && canZoom) {
                                    isPinching = true
                                    longPressJob.cancel()

                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val centroid = event.calculateCentroid()

                                    val oldScale = scale
                                    val newScale = (oldScale * zoomChange).coerceIn(1f, 4.5f)

                                    if (oldScale > 0f) {
                                        val scaleRatio = newScale / oldScale
                                        val focalX = centroid.x - width / 2f
                                        val focalY = centroid.y - height / 2f
                                        val newOffsetX = (offsetX - focalX) * scaleRatio + focalX + panChange.x
                                        val newOffsetY = (offsetY - focalY) * scaleRatio + focalY + panChange.y

                                        val maxX = ((latestFittedW.value * newScale - width) / 2f).coerceAtLeast(0f)
                                        val maxY = ((latestFittedH.value * newScale - height) / 2f).coerceAtLeast(0f)

                                        scale = newScale
                                        offsetX = newOffsetX.coerceIn(-maxX, maxX)
                                        offsetY = newOffsetY.coerceIn(-maxY, maxY)
                                    }

                                    event.changes.forEach { it.consume() }
                                } else if (pointerCount == 1) {
                                    val change = event.changes.first()
                                    if (change.isConsumed) {
                                        consumedByChild = true
                                        longPressJob.cancel()
                                        break
                                    }
                                    if (!change.pressed) break

                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    val posChange = change.positionChange()
                                    totalMovementX += abs(posChange.x)
                                    totalMovementY += abs(posChange.y)

                                    if (totalMovementX > activeTouchSlop || totalMovementY > activeTouchSlop) {
                                        longPressJob.cancel()
                                        if (latestIsStoryMode.value) latestOnStoryHoldingChanged.value(false)
                                    }

                                    if (scale > 1.02f && canZoom) {
                                        // Zero-Tolerance Zoom Lock:
                                        // If underlying media is zoomed in beyond 1.0x scale, disable all sheet gestures.
                                        // All drag touches must strictly belong to media panning.
                                        val maxX = ((latestFittedW.value * scale - width) / 2f).coerceAtLeast(0f)
                                        val maxY = ((latestFittedH.value * scale - height) / 2f).coerceAtLeast(0f)

                                        offsetX = (offsetX + posChange.x).coerceIn(-maxX, maxX)
                                        offsetY = (offsetY + posChange.y).coerceIn(-maxY, maxY)
                                        change.consume()
                                    } else {
                                        // Directional Slop Disambiguation:
                                        // If |dx| > |dy|, yield control to horizontal pager browsing.
                                        // Lock into vertical sheet manipulation only when |dy| > |dx|.
                                        if (!isVerticalSwipe && !isHorizontalBrowse) {
                                            val dist = kotlin.math.hypot(totalMovementX, totalMovementY)
                                            if (dist > activeTouchSlop) {
                                                if (totalMovementX >= totalMovementY) {
                                                    isHorizontalBrowse = true
                                                } else {
                                                    isVerticalSwipe = true
                                                    swipeDirection = if (posChange.y < 0) -1 else 1
                                                }
                                            }
                                        }

                                        if (isVerticalSwipe) {
                                            change.consume()
                                            if (swipeDirection > 0) {
                                                latestOnSwipeDownDelta.value(posChange.y)
                                            }
                                        }
                                    }
                                } else {
                                    break
                                }
                            }
                            } finally {
                                longPressJob.cancel()
                                if (speedBoostStarted) {
                                    // Always restore normal speed on release, cancellation, or gesture disposal.
                                    latestVideoState.value?.updatePlaybackSpeed(1f)
                                }
                                if (latestIsStoryMode.value) latestOnStoryHoldingChanged.value(false)
                            }

                            val width = latestContainerWidth.value
                            val height = latestContainerHeight.value
                            val activeTouchSlop = latestTouchSlop.value
                            val activeMinFlingVelocity = latestMinFlingVelocity.value
                            val velocityY = velocityTracker.calculateVelocity().y
                            if (isVerticalSwipe && !consumedByChild) {
                                if (swipeDirection < 0) {
                                    if (velocityY < -activeMinFlingVelocity || totalMovementY > activeTouchSlop * 2f) {
                                        latestOnSwipeUp.value()
                                    }
                                } else {
                                    latestOnSwipeDownRelease.value(velocityY)
                                }
                            } else if (isVerticalSwipe && consumedByChild && swipeDirection > 0) {
                                latestOnSwipeDownRelease.value(0f)
                            } else if (!isPinching && !consumedByChild && !longPressTriggered && totalMovementX < activeTouchSlop && totalMovementY < activeTouchSlop) {
                                if (latestIsStoryMode.value) {
                                    if (down.position.x < width * 0.30f) {
                                        latestOnStoryTapLeft.value()
                                    } else {
                                        latestOnStoryTapRight.value()
                                    }
                                } else {
                                    val now = down.uptimeMillis
                                    val activeVideoState = latestVideoState.value
                                    if (isVideo && activeVideoState != null) {
                                        val tapSeekDirection = videoTapSeekDirection(
                                            positionX = down.position.x,
                                            containerWidth = width
                                        )

                                        // After the initial double-tap, each additional tap on
                                        // that same side immediately adds another 10 seconds.
                                        val accumulatedSeekMs = seekTapSequence.addTap(tapSeekDirection, now)
                                        if (accumulatedSeekMs != null) {
                                            activeVideoState.seekBy(
                                                deltaMs = tapSeekDirection * 10_000L,
                                                feedbackAmountMs = accumulatedSeekMs
                                            )
                                            lastTapTime = 0L
                                            lastTapSeekDirection = 0
                                        } else {
                                            val isDoubleTap = lastTapTime > 0L &&
                                                now - lastTapTime < 280L &&
                                                lastTapSeekDirection == tapSeekDirection &&
                                                (down.position - lastTapPos).getDistance() < activeTouchSlop * 3f
                                            if (isDoubleTap) {
                                                lastTapTime = 0L
                                                lastTapSeekDirection = 0
                                                if (tapSeekDirection != 0) {
                                                    val initialSeekMs = seekTapSequence.start(tapSeekDirection, now)
                                                    activeVideoState.seekBy(
                                                        deltaMs = tapSeekDirection * 10_000L,
                                                        feedbackAmountMs = initialSeekMs
                                                    )
                                                } else {
                                                    activeVideoState.togglePlayPause()
                                                }
                                            } else {
                                                lastTapTime = now
                                                lastTapPos = down.position
                                                lastTapSeekDirection = tapSeekDirection
                                                launch {
                                                    delay(280L)
                                                    if (lastTapTime == now) {
                                                        lastTapTime = 0L
                                                        lastTapSeekDirection = 0
                                                        latestOnToggleControls.value()
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        val isDoubleTap = lastTapTime > 0L &&
                                            now - lastTapTime < 280L &&
                                            (down.position - lastTapPos).getDistance() < activeTouchSlop * 3f
                                        if (isDoubleTap) {
                                            lastTapTime = 0L
                                            lastTapSeekDirection = 0
                                            if (scale > 1.2f) {
                                                activeZoomAnimJob?.cancel()
                                                activeZoomAnimJob = launch {
                                                    val startScale = scale
                                                    val startX = offsetX
                                                    val startY = offsetY
                                                    animate(0f, 1f, animationSpec = tween(200)) { fraction, _ ->
                                                        scale = startScale + (1f - startScale) * fraction
                                                        offsetX = startX * (1f - fraction)
                                                        offsetY = startY * (1f - fraction)
                                                    }
                                                }
                                            } else {
                                                activeZoomAnimJob?.cancel()
                                                activeZoomAnimJob = launch {
                                                    val targetScale = 2.5f
                                                    val focalX = down.position.x - width / 2f
                                                    val focalY = down.position.y - height / 2f
                                                    val maxX = ((latestFittedW.value * targetScale - width) / 2f).coerceAtLeast(0f)
                                                    val maxY = ((latestFittedH.value * targetScale - height) / 2f).coerceAtLeast(0f)
                                                    val targetOffsetX = (-focalX * (targetScale - 1f)).coerceIn(-maxX, maxX)
                                                    val targetOffsetY = (-focalY * (targetScale - 1f)).coerceIn(-maxY, maxY)

                                                    val startScale = scale
                                                    val startX = offsetX
                                                    val startY = offsetY
                                                    animate(0f, 1f, animationSpec = tween(220)) { fraction, _ ->
                                                        scale = startScale + (targetScale - startScale) * fraction
                                                        offsetX = startX + (targetOffsetX - startX) * fraction
                                                        offsetY = startY + (targetOffsetY - startY) * fraction
                                                    }
                                                }
                                            }
                                        } else {
                                            lastTapTime = now
                                            lastTapPos = down.position
                                            launch {
                                                delay(280L)
                                                if (lastTapTime == now) {
                                                    lastTapTime = 0L
                                                    latestOnToggleControls.value()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val imgW = intrinsicWidth.toFloat()
            val imgH = intrinsicHeight.toFloat()
            val imageAspect = if (imgW > 0f && imgH > 0f) {
                imgW / imgH
            } else if (targetBounds != null && targetBounds.width > 0f && targetBounds.height > 0f) {
                targetBounds.width / targetBounds.height
            } else if (containerHeight > 0f) {
                containerWidth / containerHeight
            } else {
                1f
            }
            val containerAspect = if (containerHeight > 0f) containerWidth / containerHeight else 1f

            val fittedW: Float
            val fittedH: Float
            if (containerWidth > 0f && containerHeight > 0f) {
                if (imageAspect >= containerAspect) {
                    fittedW = containerWidth
                    fittedH = if (imageAspect > 0f) containerWidth / imageAspect else containerHeight
                } else {
                    fittedH = containerHeight
                    fittedW = containerHeight * imageAspect
                }
            } else {
                fittedW = 0f
                fittedH = 0f
            }

            val fittedWidthDp = if (fittedW > 0f) with(density) { fittedW.toDp() } else 0.dp
            val fittedHeightDp = if (fittedH > 0f) with(density) { fittedH.toDp() } else 0.dp

            // Outer container for user pinch-to-zoom and pan gestures
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    },
                contentAlignment = Alignment.Center
            ) {
                // Keep the same aspect-fit geometry in fullscreen. The enclosing
                // display can rotate, but the video itself must never be stretched.
                val fittedModifier = when {
                    fittedW > 0f && fittedH > 0f -> Modifier.size(fittedWidthDp, fittedHeightDp)
                    else -> Modifier.fillMaxSize()
                }

                // Inner fitted container executing uniform shared-element scale, position, and crop to thumbnail
                Box(
                    modifier = fittedModifier
                        .graphicsLayer {
                            val p = transitionProgressProvider().coerceIn(0f, 1f)
                            val currentDismissY = dismissOffsetYProvider()
                            if (p >= 0.999f && currentDismissY == 0f) {
                                translationX = 0f
                                translationY = 0f
                                scaleX = 1f
                                scaleY = 1f
                                alpha = 1f
                                clip = false
                                return@graphicsLayer
                            }
                            val bounds = if (isCurrentPage) targetBounds else null

                            if (bounds != null && fittedW > 0f && fittedH > 0f && containerWidth > 0f && containerHeight > 0f) {
                                val thumbW = bounds.width
                                val thumbH = bounds.height
                                val thumbCenterX = bounds.left + thumbW / 2f
                                val thumbCenterY = bounds.top + thumbH / 2f
                                val screenCenterX = containerWidth / 2f
                                val screenCenterY = containerHeight / 2f

                                // Calculate uniform scale to cover the target thumbnail without aspect ratio distortion
                                val sx = thumbW / fittedW
                                val sy = thumbH / fittedH
                                val targetScale = maxOf(sx, sy).coerceIn(0.001f, 10f)

                                val currentScale = targetScale + (1f - targetScale) * p

                                // Translate center to target thumbnail center
                                val destTransX = thumbCenterX - screenCenterX
                                val destTransY = thumbCenterY - screenCenterY
                                val currentTransX = destTransX * (1f - p)
                                val currentTransY = destTransY * (1f - p) + currentDismissY * p

                                // Physical clip window on screen interpolating from fitted size down to thumbnail bounds
                                val currentPhysClipW = thumbW + (fittedW - thumbW) * p
                                val currentPhysClipH = thumbH + (fittedH - thumbH) * p

                                // Local unscaled clip window within this Box
                                val localClipW = (currentPhysClipW / currentScale).coerceIn(1f, fittedW)
                                val localClipH = (currentPhysClipH / currentScale).coerceIn(1f, fittedH)

                                // Local corner radius scaling to exactly 10.dp on screen at p = 0
                                val targetLocalCornerRadiusPx = 10.dp.toPx() / targetScale
                                val currentLocalCornerRadiusPx = targetLocalCornerRadiusPx * (1f - p)

                                val clipLeft = (fittedW - localClipW) / 2f
                                val clipTop = (fittedH - localClipH) / 2f
                                val clipRect = androidx.compose.ui.geometry.Rect(
                                    left = clipLeft,
                                    top = clipTop,
                                    right = clipLeft + localClipW,
                                    bottom = clipTop + localClipH
                                )

                                translationX = currentTransX
                                translationY = currentTransY
                                scaleX = currentScale
                                scaleY = currentScale

                                clip = p < 0.999f
                                shape = SharedElementClipShape(clipRect, currentLocalCornerRadiusPx)
                            } else {
                                val currentScale = 0.85f + 0.15f * p
                                val exitY = if (currentDismissY > 0f) {
                                    currentDismissY + (1f - p) * (containerHeight * 0.35f)
                                } else {
                                    0f
                                }
                                translationX = 0f
                                translationY = exitY
                                scaleX = currentScale
                                scaleY = currentScale
                                alpha = if (isCurrentPage) p.coerceIn(0f, 1f) else if (p < 0.99f) 0f else 1f
                                clip = p < 0.999f
                                shape = RoundedCornerShape(((1f - p) * 16f).dp)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (isAudio) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier.padding(horizontal = 32.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    tonalElevation = 4.dp,
                                    modifier = Modifier.size(120.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Audiotrack,
                                            contentDescription = item.name,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(56.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 2
                                )
                            }
                        }
                    } else {
                        // Audio-only mode deliberately has no full-screen thumbnail layer.
                        // The disc below keeps its own sharp copy of the same thumbnail.
                        if (isVideo && videoState?.isAudioOnly == true) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                SpinningAudioDisc(
                                    imageRequest = imageRequest,
                                    isPlaying = videoState.isPlaying,
                                    contentDescription = item.name,
                                    modifier = Modifier.size(208.dp)
                                )
                            }
                        } else {
                            if (!isGif || !isGifPlaybackReady) {
                                AsyncImage(
                                    model = imageRequest,
                                    contentDescription = item.name,
                                    onSuccess = { state ->
                                        val d = state.result.drawable
                                        val w = if (d.intrinsicWidth > 0) d.intrinsicWidth.toFloat() else state.painter.intrinsicSize.width
                                        val h = if (d.intrinsicHeight > 0) d.intrinsicHeight.toFloat() else state.painter.intrinsicSize.height
                                        if (w > 0f && h > 0f && !w.isNaN() && !h.isNaN()) {
                                            intrinsicWidth = w.roundToInt()
                                            intrinsicHeight = h.roundToInt()
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Fit
                                )
                            }

                            if (isTextSelectionActive && !isVideo && textSelectionBoxes.isNotEmpty()) {
                                ViewerTextSelectionOverlay(
                                    boxes = textSelectionBoxes,
                                    selectedIndices = selectedTextBoxIndices,
                                    intrinsicWidth = intrinsicWidth,
                                    intrinsicHeight = intrinsicHeight,
                                    onToggleBox = onToggleTextBox,
                                    onSelectBox = onSelectTextBox,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            if (isFaceOverlayActive && !isVideo && faceOverlayFaces.isNotEmpty()) {
                                ViewerFaceBoxesOverlay(
                                    faces = faceOverlayFaces,
                                    imageWidth = faceOverlayImageDims.first,
                                    imageHeight = faceOverlayImageDims.second,
                                    onTapFace = onTapFace,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            if (isGif && !isVideo) {
                                ViewerGifPlayer(
                                    uri = item.uri,
                                    contentDescription = item.name,
                                    isCurrentPage = isCurrentPage,
                                    onIntrinsicSize = { w, h ->
                                        intrinsicWidth = w
                                        intrinsicHeight = h
                                    },
                                    onPlaybackReady = { ready ->
                                        isGifPlaybackReady = ready
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            // Mount video surface only after the enter transition settles so SurfaceView
                            // creation and compositing never stutter or tear the opening/closing animation.
                            if (isVideo && videoState != null && isVideoSurfaceReady) {
                                VideoPlayerSurface(videoState = videoState)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Rotating audio artwork for a video switched to audio-only playback.
 * The existing cached video thumbnail is reused; rotation pauses in place with playback.
 */
@Composable
private fun SpinningAudioDisc(
    imageRequest: ImageRequest,
    isPlaying: Boolean,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val rotation = remember { Animatable(0f) }

    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            while (isActive) {
                rotation.animateTo(
                    targetValue = rotation.value + 360f,
                    animationSpec = tween(durationMillis = 6_500, easing = LinearEasing)
                )
                // Keep the value bounded without changing its visible angle.
                rotation.snapTo(rotation.value % 360f)
            }
        }
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                rotationZ = rotation.value
                shadowElevation = 14.dp.toPx()
                shape = CircleShape
                clip = true
            }
            .background(Color(0xFF111318), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
        )

        // Subtle concentric grooves and rim make the circular thumbnail read as a disc.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val diameter = size.minDimension
            val stroke = 1.dp.toPx()
            listOf(0.46f, 0.39f, 0.31f).forEach { radiusFraction ->
                drawCircle(
                    color = Color.Black.copy(alpha = 0.20f),
                    radius = diameter * radiusFraction,
                    style = Stroke(width = stroke)
                )
            }
            drawCircle(
                color = Color.White.copy(alpha = 0.26f),
                radius = diameter / 2f - stroke,
                style = Stroke(width = 1.5.dp.toPx())
            )
        }

        // Centre spindle / hub.
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(Color(0xFF24262B).copy(alpha = 0.96f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.62f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(Color(0xFFD7D9DE), CircleShape)
            )
        }
    }
}

/**
 * Continuously interpolates image scale factors from cover/crop at the thumbnail end
 * of the shared-element transition to contain/fit at the fullscreen end.
 */
internal fun transitionContentScale(progress: Float): ContentScale {
    val fraction = progress.coerceIn(0f, 1f)
    return object : ContentScale {
        override fun computeScaleFactor(
            srcSize: androidx.compose.ui.geometry.Size,
            dstSize: androidx.compose.ui.geometry.Size
        ): ScaleFactor {
            val crop = ContentScale.Crop.computeScaleFactor(srcSize, dstSize)
            val fit = ContentScale.Fit.computeScaleFactor(srcSize, dstSize)
            return ScaleFactor(
                scaleX = crop.scaleX + (fit.scaleX - crop.scaleX) * fraction,
                scaleY = crop.scaleY + (fit.scaleY - crop.scaleY) * fraction
            )
        }
    }
}

private class SharedElementClipShape(
    private val clipRect: androidx.compose.ui.geometry.Rect,
    private val cornerRadiusPx: Float
) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        return androidx.compose.ui.graphics.Outline.Rounded(
            androidx.compose.ui.geometry.RoundRect(
                rect = clipRect,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadiusPx)
            )
        )
    }
}

private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

private fun resolveSafeExternalViewerUri(context: Context, item: MediaItem): Uri? {
    val parsed = runCatching { Uri.parse(item.uri) }.getOrNull() ?: return null
    if (com.amresalehin.emregallery.core.storage.VaultCrypto.isVaultUri(context, parsed)) {
        return null
    }
    return if (parsed.scheme.equals("file", ignoreCase = true) || parsed.scheme.isNullOrBlank()) {
        val path = if (parsed.scheme.isNullOrBlank()) item.uri else parsed.path
        val file = path?.let(::File)?.takeIf { it.exists() } ?: return null
        com.amresalehin.emregallery.files.explorer.FileExplorerHardening.safeGetShareableUri(context, file)
    } else {
        parsed
    }
}

private fun shareMediaItem(context: Context, item: MediaItem) {
    val shareUri = resolveSafeExternalViewerUri(context, item)
    if (shareUri == null) {
        Toast.makeText(context, "Unlock or export this file before sharing", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = item.mimeType ?: com.amresalehin.emregallery.core.media.MediaClassifier.resolveLocalMediaMimeType(item.name.ifBlank { item.uri }).mimeType
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                "Share media"
            )
        )
    }.onFailure {
        Toast.makeText(context, "Unable to share this item", Toast.LENGTH_SHORT).show()
    }
}

private suspend fun shareRemoteStreamMediaItem(context: Context, item: MediaItem) {
    val cachedFile = withContext(Dispatchers.IO) {
        runCatching {
            val appContext = context.applicationContext ?: context
            val shareDir = java.io.File(appContext.cacheDir, "rclone/open_cache/share").apply { mkdirs() }
            // Prune stale cached share files older than 24h to keep cache bounded.
            val cutoffMs = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            shareDir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoffMs) runCatching { f.delete() }
            }
            val safeName = item.name.replace(Regex("""[/\\:*?"<>|]"""), "_").ifBlank { "shared_media" }
            val outFile = java.io.File(shareDir, safeName)
            val tmpFile = java.io.File(shareDir, "$safeName.part")
            if (tmpFile.exists()) tmpFile.delete()
            val conn = (java.net.URL(item.uri).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 120_000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                conn.inputStream.use { input ->
                    tmpFile.outputStream().use { output -> input.copyTo(output, 32 * 1024) }
                }
            } finally {
                conn.disconnect()
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            outFile
        }.getOrNull()
    }
    if (cachedFile == null) {
        Toast.makeText(context, "Could not download remote media for sharing", Toast.LENGTH_SHORT).show()
        return
    }

    val shareUri = com.amresalehin.emregallery.files.explorer.FileExplorerHardening.safeGetShareableUri(context, cachedFile)
    if (shareUri == null) {
        Toast.makeText(context, "Could not prepare shareable link", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = item.mimeType ?: com.amresalehin.emregallery.core.media.MediaClassifier.resolveLocalMediaMimeType(item.name.ifBlank { cachedFile.name }).mimeType
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                "Share media"
            )
        )
    }.onFailure {
        Toast.makeText(context, "Unable to share this item", Toast.LENGTH_SHORT).show()
    }
}


private fun resolveViewerAbsolutePath(context: Context, item: MediaItem): String? {
    val uri = runCatching { Uri.parse(item.uri) }.getOrNull()
    if (uri != null && uri.scheme == "file") {
        val p = uri.path
        if (!p.isNullOrBlank() && File(p).exists()) return p
    }
    if (uri != null && uri.scheme == "content") {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (idx >= 0) {
                        val path = cursor.getString(idx)
                        if (!path.isNullOrBlank() && File(path).exists()) return path
                    }
                }
            }
        }
    }
    val fallback = File(
        Environment.getExternalStorageDirectory(),
        "${item.relativePath.trimEnd('/')}/${item.name}"
    )
    return if (fallback.exists()) fallback.absolutePath else null
}

private fun printViewerImage(context: Context, item: MediaItem) {
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
    val appContext = context.applicationContext ?: context
    val uri = Uri.parse(item.uri)
    val jobName = item.name.ifBlank { "Image" }
    val adapter = object : PrintDocumentAdapter() {
        private var pdfDoc: PrintedPdfDocument? = null

        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: android.os.Bundle?
        ) {
            pdfDoc?.close()
            pdfDoc = null
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            pdfDoc = PrintedPdfDocument(context, newAttributes)
            val info = PrintDocumentInfo.Builder("$jobName.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO)
                .setPageCount(1)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback
        ) {
            val doc = pdfDoc ?: run {
                callback.onWriteFailed("Print document unavailable")
                return
            }
            pdfDoc = null
            val worker = Thread {
                var bitmap: android.graphics.Bitmap? = null
                try {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onWriteCancelled()
                        return@Thread
                    }
                    bitmap = runCatching {
                        FaceImageDecoder.decodeOrientedImage(appContext, uri, maxDimension = 2400)?.bitmap
                    }.getOrNull()
                    val decoded = bitmap
                    if (decoded == null) {
                        callback.onWriteFailed("Could not decode image")
                        return@Thread
                    }
                    val page = doc.startPage(0)
                    val canvas = page.canvas
                    val scale = minOf(
                        canvas.width.toFloat() / decoded.width.coerceAtLeast(1),
                        canvas.height.toFloat() / decoded.height.coerceAtLeast(1)
                    )
                    val drawW = decoded.width * scale
                    val drawH = decoded.height * scale
                    val left = (canvas.width - drawW) / 2f
                    val top = (canvas.height - drawH) / 2f
                    val dst = android.graphics.RectF(left, top, left + drawW, top + drawH)
                    canvas.drawBitmap(decoded, null, dst, null)
                    doc.finishPage(page)
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onWriteCancelled()
                        return@Thread
                    }
                    FileOutputStream(destination.fileDescriptor).use { out ->
                        doc.writeTo(out)
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message ?: "Print failed")
                } finally {
                    bitmap?.recycle()
                    runCatching { doc.close() }
                }
            }
            worker.isDaemon = true
            worker.start()
        }

        override fun onFinish() {
            pdfDoc?.close()
            pdfDoc = null
        }
    }
    printManager.print(jobName, adapter, PrintAttributes.Builder().build())
}
