package com.amresalehin.emregallery.intelligence.semantic

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.amresalehin.emregallery.core.media.ClusterColorExtractor
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.core.ui.EmreMicIcon
import com.amresalehin.emregallery.core.ui.rememberVoiceInputController
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emregallery.gallery.home.buildGroupedFastScrollSections
import com.amresalehin.emregallery.gallery.home.buildGroupedGridSortPreviewSections
import com.amresalehin.emregallery.gallery.home.groupMediaBy
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emregallery.pkm.vault.InAppMarkdownNoteDialog
import com.amresalehin.emregallery.pkm.vault.isInAppEditableTextFile

private const val MIN_SAFE_SCALE = 1e-3f
private const val MAX_PITCH_RAD = 1.48f
private const val MAX_FLING_ANGULAR_VEL = 9.0f
private const val CONSTELLATION_CAMERA_PREFS = "constellation_camera_state"

private data class SavedConstellationView(
    val scale: Float = 1f,
    val yawRad: Float = 0f,
    val pitchRad: Float = 0f
)

private fun loadSavedConstellationView(context: Context): SavedConstellationView = runCatching {
    val prefs = context.applicationContext.getSharedPreferences(CONSTELLATION_CAMERA_PREFS, Context.MODE_PRIVATE)
    val scale = prefs.getFloat("scale", 1f).takeIf { it.isFinite() && it >= MIN_SAFE_SCALE } ?: 1f
    val yaw = prefs.getFloat("yaw_rad", 0f).takeIf { it.isFinite() } ?: 0f
    val pitch = (prefs.getFloat("pitch_rad", 0f).takeIf { it.isFinite() } ?: 0f).coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)
    SavedConstellationView(scale, yaw, pitch)
}.getOrDefault(SavedConstellationView())

private fun saveConstellationView(context: Context, view: SavedConstellationView) {
    runCatching {
        context.applicationContext.getSharedPreferences(CONSTELLATION_CAMERA_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putFloat("scale", if (view.scale.isFinite()) view.scale.coerceAtLeast(MIN_SAFE_SCALE) else 1f)
            .putFloat("yaw_rad", if (view.yawRad.isFinite()) view.yawRad else 0f)
            .putFloat("pitch_rad", if (view.pitchRad.isFinite()) view.pitchRad.coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD) else 0f)
            .apply()
    }
}

private val CONSTELLATION_GROUP_BY_OPTIONS = listOf(
    "none" to "None",
    "day" to "Day",
    "month" to "Month",
    "year" to "Year",
    "folder" to "Folder",
    "initial" to "A–Z"
)

private fun loadSavedConstellationGroupBy(context: Context): String = runCatching {
    val prefs = context.applicationContext.getSharedPreferences(CONSTELLATION_CAMERA_PREFS, Context.MODE_PRIVATE)
    val saved = prefs.getString("drawer_group_by", "none") ?: "none"
    if (CONSTELLATION_GROUP_BY_OPTIONS.any { it.first == saved }) saved else "none"
}.getOrDefault("none")

private fun saveConstellationGroupBy(context: Context, groupBy: String) {
    runCatching {
        context.applicationContext.getSharedPreferences(CONSTELLATION_CAMERA_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("drawer_group_by", groupBy)
            .apply()
    }
}

@Suppress("DEPRECATION")
private fun getDisplayRotation(context: Context): Int = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.display?.rotation ?: Surface.ROTATION_0
    } else {
        (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation
            ?: Surface.ROTATION_0
    }
}.getOrDefault(Surface.ROTATION_0)

private const val EMBEDDING_ZOOM_STEP = 1.35f
private const val MAX_RENDERED_THUMBNAIL_NODES = 36
private const val MAX_RENDERED_NODES_3D = 600
private const val MAX_RENDERED_EDGES_PER_FRAME = 400

private val CLUSTER_ACCENT_PALETTE = listOf(
    Color(0xFF7C6CF0),
    Color(0xFFE06CA8),
    Color(0xFF4CA7E8),
    Color(0xFF3FB98F),
    Color(0xFFF2A45E),
    Color(0xFFBA73E8),
    Color(0xFF56B7C6),
    Color(0xFFE87872),
    Color(0xFF8AB85C),
    Color(0xFFD88DC8)
)

private fun clusterAccentColor(clusterId: Int): Color =
    CLUSTER_ACCENT_PALETTE[(clusterId.coerceAtLeast(0)) % CLUSTER_ACCENT_PALETTE.size]

/**
 * Reusable primitive-array holder for zero-allocation 60fps 3D projection.
 */
private class Projection3DBuffers(capacity: Int) {
    val xs = FloatArray(capacity)
    val ys = FloatArray(capacity)
    val zs = FloatArray(capacity)
    val camX = FloatArray(capacity)
    val camY = FloatArray(capacity)
    val screenX = FloatArray(capacity)
    val screenY = FloatArray(capacity)
    val depth = FloatArray(capacity)
    val scale = FloatArray(capacity)
    val visible = BooleanArray(capacity)
}

/**
 * Screen-space collision culler for the 3D thumbnail layer.
 * Keeps up to [maxCount] non-overlapping thumbnails in priority order and tracks
 * hidden sibling counts per visible thumbnail for compact "+N" stack badges.
 */
private inline fun <T> declutterScreenThumbnails(
    candidates: List<T>,
    maxCount: Int,
    spacingFactor: Float,
    focusedUri: String?,
    uriOf: (T) -> String,
    screenXOf: (T) -> Float,
    screenYOf: (T) -> Float,
    radiusPxOf: (T) -> Float
): Pair<List<T>, Map<String, Int>> {
    val accepted = ArrayList<T>(min(candidates.size, maxCount))
    val accX = FloatArray(maxCount)
    val accY = FloatArray(maxCount)
    val accR = FloatArray(maxCount)
    val accUris = Array(maxCount) { "" }
    val hiddenCounts = HashMap<String, Int>(32)

    for (item in candidates) {
        val uri = uriOf(item)
        val sx = screenXOf(item)
        val sy = screenYOf(item)
        val rPx = radiusPxOf(item)
        var occludedBy = -1
        if (uri != focusedUri) {
            for (a in 0 until accepted.size) {
                val dx = sx - accX[a]
                val dy = sy - accY[a]
                val minDist = (rPx + accR[a]) * spacingFactor
                if (dx * dx + dy * dy < minDist * minDist) {
                    occludedBy = a
                    break
                }
            }
        }
        if (occludedBy >= 0) {
            val host = accUris[occludedBy]
            hiddenCounts[host] = (hiddenCounts[host] ?: 0) + 1
        } else if (accepted.size < maxCount) {
            val slot = accepted.size
            accepted.add(item)
            accX[slot] = sx
            accY[slot] = sy
            accR[slot] = rPx
            accUris[slot] = uri
        }
    }
    return accepted to hiddenCounts
}

/**
 * 3D Visual Embedding Space screen built for small to 50k-200k+ photo libraries.
 *
 * Uses zero-allocation batch 3D projection inside a 360° celestial dome so orbiting and zooming
 * stay locked at 60fps regardless of library size.
 */
@Composable
fun ConstellationScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    viewModel: ConstellationViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val mediaByUri = remember(media) { media.associateBy { it.uri } }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    DisposableEffect(viewModel) {
        viewModel.setScreenActive(true)
        onDispose { viewModel.setScreenActive(false) }
    }

    LaunchedEffect(media) {
        viewModel.syncVisibleMedia(media)
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var dynamicClusterColors by remember { mutableStateOf<Map<Int, Color>>(emptyMap()) }
    LaunchedEffect(uiState.clusters) {
        if (uiState.clusters.isEmpty()) {
            dynamicClusterColors = emptyMap()
        } else {
            dynamicClusterColors = ClusterColorExtractor.extractClusterColors(
                context = context,
                clusters = uiState.clusters,
                fallbackForCluster = ::clusterAccentColor
            )
        }
    }

    val initialView = remember(context) { loadSavedConstellationView(context) }
    var selectedClusterId by remember { mutableStateOf<Int?>(null) }
    var focusedUri by remember { mutableStateOf<String?>(null) }
    val safeInitScale = if (initialView.scale.isFinite()) initialView.scale.coerceIn(0.45f, 8f) else 1f
    val safeInitYaw = if (initialView.yawRad.isFinite()) initialView.yawRad else 0f
    val safeInitPitch = if (initialView.pitchRad.isFinite()) {
        initialView.pitchRad.coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)
    } else 0f
    val scaleAnim = remember { Animatable(safeInitScale) }
    val yawAnim = remember { Animatable(safeInitYaw) }
    val pitchAnim = remember {
        Animatable(safeInitPitch).apply {
            updateBounds(lowerBound = -MAX_PITCH_RAD, upperBound = MAX_PITCH_RAD)
        }
    }
    val scale = scaleAnim.value
    val yawRad = yawAnim.value
    val pitchRad = pitchAnim.value
    var cameraAnimJob by remember { mutableStateOf<Job?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var graphExpanded by remember { mutableStateOf(false) }
    var drawerExpanded by remember { mutableStateOf(false) }
    var gyroEnabled by remember { mutableStateOf(false) }
    var isUserTouchingCanvas by remember { mutableStateOf(false) }
    var drawerGroupBy by remember(context) { mutableStateOf(loadSavedConstellationGroupBy(context)) }

    fun cancelCameraAnimations() {
        cameraAnimJob?.cancel()
        cameraAnimJob = null
    }

    fun orbitSensitivity(): Float {
        val fovZoom = EmbeddingGraphEngine.dollyFovZoomForScale(scaleAnim.value)
        return (0.0048f / fovZoom).coerceIn(0.0008f, 0.0062f)
    }

    fun animateCamera3D(
        targetYaw: Float? = null,
        targetPitch: Float? = null,
        targetScale: Float? = null,
        durationMs: Int = 360
    ) {
        cancelCameraAnimations()
        val spec = tween<Float>(durationMs, easing = FastOutSlowInEasing)
        cameraAnimJob = scope.launch {
            if (targetYaw != null) {
                val currentYaw = yawAnim.value
                val shortestDelta = atan2(sin(targetYaw - currentYaw), cos(targetYaw - currentYaw))
                launch { yawAnim.animateTo(currentYaw + shortestDelta, animationSpec = spec) }
            }
            if (targetPitch != null) {
                val clampedPitch = targetPitch.coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)
                launch { pitchAnim.animateTo(clampedPitch, animationSpec = spec) }
            }
            if (targetScale != null) {
                val safeScale = targetScale.coerceAtLeast(MIN_SAFE_SCALE)
                launch { scaleAnim.animateTo(safeScale, animationSpec = spec) }
            }
        }
    }

    fun animateScale3D(targetScale: Float, durationMs: Int = 260) {
        animateCamera3D(targetScale = targetScale, durationMs = durationMs)
    }

    fun slewToNode3D(node: EmbeddingGraphNode, targetScale: Float? = null) {
        val sx = FloatArray(1); val sy = FloatArray(1); val sz = FloatArray(1)
        EmbeddingGraphEngine.mapToInteriorShell(node.x, node.y, node.z, 0, sx, sy, sz)
        animateCamera3D(
            targetYaw = atan2(sx[0], sz[0]),
            targetPitch = atan2(sy[0], hypot(sx[0], sz[0])),
            targetScale = targetScale
        )
    }

    fun slewToCoordinates3D(x: Float, y: Float, z: Float, targetScale: Float? = null) {
        val sx = FloatArray(1); val sy = FloatArray(1); val sz = FloatArray(1)
        EmbeddingGraphEngine.mapToInteriorShell(x, y, z, 0, sx, sy, sz)
        animateCamera3D(
            targetYaw = atan2(sx[0], sz[0]),
            targetPitch = atan2(sy[0], hypot(sx[0], sz[0])),
            targetScale = targetScale
        )
    }

    var activeKnowledgeNoteFile by remember { mutableStateOf<java.io.File?>(null) }
    var focusedSpatialNodeId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refreshTimeDepthGraph()
        com.amresalehin.emregallery.pkm.vault.ConstellationNavigationEvents.requests.collect { req ->
            if (req != null) {
                viewModel.navigateToTarget(req.targetExpression)
                com.amresalehin.emregallery.pkm.vault.ConstellationNavigationEvents.consume()
            }
        }
    }

    LaunchedEffect(uiState.nodes.isEmpty(), uiState.spatialNodes.isNotEmpty(), uiState.isLoading) {
        if (uiState.nodes.isEmpty() &&
            uiState.spatialNodes.isNotEmpty() &&
            !uiState.isLoading &&
            uiState.layoutMode == ConstellationLayoutMode.VISUAL_SIMILARITY
        ) {
            viewModel.setLayoutMode(ConstellationLayoutMode.TIME_DEPTH_GRAPH)
        }
    }

    LaunchedEffect(uiState.pendingCameraTarget) {
        val target = uiState.pendingCameraTarget ?: return@LaunchedEffect
        slewToCoordinates3D(
            x = target.centerX,
            y = target.centerY,
            z = target.centerZ,
            targetScale = 2.2f
        )
        viewModel.consumePendingCameraTarget()
    }

    fun stepZoom(factor: Float) {
        val target = (scaleAnim.targetValue * factor).coerceAtLeast(MIN_SAFE_SCALE)
        animateScale3D(target, durationMs = 220)
    }

    val latestCameraView by rememberUpdatedState(
        SavedConstellationView(
            scale = scale,
            yawRad = yawRad,
            pitchRad = pitchRad
        )
    )
    LaunchedEffect(scale, yawRad, pitchRad) {
        delay(300L)
        saveConstellationView(context, latestCameraView)
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                saveConstellationView(context, latestCameraView)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            saveConstellationView(context, latestCameraView)
        }
    }

    // Functional gyroscope camera look-around when toggled on in the top bar
    val currentIsUserTouching by rememberUpdatedState(isUserTouchingCanvas)
    val gyroActive = gyroEnabled && !drawerExpanded
    DisposableEffect(gyroActive, context, lifecycleOwner) {
        if (!gyroActive) {
            onDispose { }
        } else {
            val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            if (sensorManager == null || gyroSensor == null) {
                onDispose { }
            } else {
                var lastTimestampNs = 0L
                var listenerActive = false
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        if (event.values == null || event.values.size < 2) return
                        if (currentIsUserTouching) {
                            lastTimestampNs = event.timestamp
                            return
                        }
                        if (lastTimestampNs == 0L) {
                            lastTimestampNs = event.timestamp
                            return
                        }
                        val elapsedNs = event.timestamp - lastTimestampNs
                        // Throttle to ~40Hz max to avoid main-thread recomposition storms on high-rate IMUs
                        if (elapsedNs < 24_000_000L) return
                        val dt = (elapsedNs * 1e-9f).coerceIn(0f, 0.06f)
                        lastTimestampNs = event.timestamp
                        if (dt <= 0f) return

                        val rawX = event.values[0]
                        val rawY = event.values[1]
                        if (!rawX.isFinite() || !rawY.isFinite()) return
                        val (pitchRate, yawRate) = when (getDisplayRotation(context)) {
                            Surface.ROTATION_90 -> -rawY to rawX
                            Surface.ROTATION_180 -> -rawX to -rawY
                            Surface.ROTATION_270 -> rawY to -rawX
                            else -> rawX to rawY
                        }
                        val deadzone = 0.018f
                        val effectiveYaw = if (abs(yawRate) > deadzone) yawRate else 0f
                        val effectivePitch = if (abs(pitchRate) > deadzone) pitchRate else 0f
                        if (effectiveYaw == 0f && effectivePitch == 0f) return

                        val fovZoom = EmbeddingGraphEngine.dollyFovZoomForScale(scaleAnim.value)
                        val gain = (1.15f / fovZoom).coerceIn(0.25f, 1.35f)
                        val dYaw = -effectiveYaw * dt * gain
                        val dPitch = -effectivePitch * dt * gain
                        if (!dYaw.isFinite() || !dPitch.isFinite()) return
                        scope.launch {
                            yawAnim.snapTo(yawAnim.value + dYaw)
                            pitchAnim.snapTo((pitchAnim.value + dPitch).coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD))
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }

                fun startListening() {
                    if (!listenerActive) {
                        lastTimestampNs = 0L
                        sensorManager.registerListener(listener, gyroSensor, SensorManager.SENSOR_DELAY_UI)
                        listenerActive = true
                    }
                }

                fun stopListening() {
                    if (listenerActive) {
                        sensorManager.unregisterListener(listener)
                        listenerActive = false
                    }
                }

                val gyroLifecycleObserver = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> startListening()
                        Lifecycle.Event.ON_PAUSE -> stopListening()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(gyroLifecycleObserver)
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    startListening()
                }

                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(gyroLifecycleObserver)
                    stopListening()
                }
            }
        }
    }

    LaunchedEffect(focusedUri) {
        viewModel.loadSimilarNeighbors(focusedUri)
    }

    BackHandler(
        enabled = graphExpanded || drawerExpanded || focusedUri != null || selectedClusterId != null || uiState.searchQuery.isNotEmpty()
    ) {
        when {
            graphExpanded -> graphExpanded = false
            drawerExpanded -> drawerExpanded = false
            focusedUri != null -> focusedUri = null
            selectedClusterId != null -> {
                selectedClusterId = null
                animateScale3D(1f)
            }
            uiState.searchQuery.isNotEmpty() -> {
                viewModel.updateSearchQuery("", mediaByUri)
                animateScale3D(1f)
            }
        }
    }

    val isFullScreenPanel = graphExpanded || drawerExpanded

    val trimmedQuery = uiState.searchQuery.trim()
    val searchActive = trimmedQuery.isNotEmpty()
    val searchMatchUris = uiState.searchMatchScores.keys

    // Filter nodes by active cluster selection
    val visibleNodes = remember(uiState.nodes, selectedClusterId) {
        val cid = selectedClusterId
        if (cid == null) uiState.nodes else uiState.nodes.filter { it.clusterId == cid }
    }
    val visibleIndexByUri = remember(visibleNodes) {
        val map = HashMap<String, Int>(visibleNodes.size)
        for (i in visibleNodes.indices) map[visibleNodes[i].uri] = i
        map
    }
    val visibleEdges = remember(uiState.edges, visibleIndexByUri) {
        uiState.edges.filter { it.sourceUri in visibleIndexByUri && it.targetUri in visibleIndexByUri }
    }
    val focusedNeighborUriSet = remember(focusedUri, uiState.focusedNeighbors, visibleEdges) {
        val f = focusedUri ?: return@remember emptySet<String>()
        val set = LinkedHashSet<String>()
        set.add(f)
        for (nbr in uiState.focusedNeighbors) set.add(nbr.uri)
        for (edge in visibleEdges) {
            if (edge.sourceUri == f) set.add(edge.targetUri)
            else if (edge.targetUri == f) set.add(edge.sourceUri)
        }
        set
    }

    LaunchedEffect(visibleIndexByUri) {
        if (focusedUri != null && focusedUri !in visibleIndexByUri) {
            focusedUri = null
        }
    }

    fun fitToNodes3D(
        targetNodes: List<EmbeddingGraphNode>,
        anchorNode: EmbeddingGraphNode? = null,
        fitWholeGlobeIfAll: Boolean = false
    ) {
        if (targetNodes.isEmpty()) {
            animateCamera3D(targetYaw = 0f, targetPitch = 0f, targetScale = 1f, durationMs = 380)
            return
        }
        if (targetNodes.size == 1) {
            slewToNode3D(targetNodes.first(), targetScale = 1.65f)
            return
        }

        val count = targetNodes.size
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        val zs = FloatArray(count)
        var sumX = 0f
        var sumY = 0f
        var sumZ = 0f
        for (i in 0 until count) {
            val n = targetNodes[i]
            EmbeddingGraphEngine.mapToInteriorShell(n.x, n.y, n.z, i, xs, ys, zs)
            sumX += xs[i]
            sumY += ys[i]
            sumZ += zs[i]
        }

        val targetYaw: Float
        val targetPitch: Float
        if (fitWholeGlobeIfAll) {
            targetYaw = yawAnim.value
            targetPitch = 0f
        } else {
            val dirLen = hypot(hypot(sumX, sumZ), sumY)
            if (dirLen > 0.08f * count) {
                targetYaw = atan2(sumX, sumZ)
                targetPitch = atan2(sumY, hypot(sumX, sumZ))
            } else if (anchorNode != null) {
                val ax = FloatArray(1); val ay = FloatArray(1); val az = FloatArray(1)
                EmbeddingGraphEngine.mapToInteriorShell(anchorNode.x, anchorNode.y, anchorNode.z, 0, ax, ay, az)
                targetYaw = atan2(ax[0], az[0])
                targetPitch = atan2(ay[0], hypot(ax[0], az[0]))
            } else {
                targetYaw = 0f
                targetPitch = 0f
            }
        }

        val w = canvasSize.width.toFloat().takeIf { it > 1f } ?: 1000f
        val h = canvasSize.height.toFloat().takeIf { it > 1f } ?: 1000f
        val focal = min(w, h) * EmbeddingGraphEngine.INTERIOR_FOCAL_FACTOR
        val maxHalfX = w * 0.5f * 0.80f
        val maxHalfY = h * 0.5f * 0.80f

        val cosY = cos(targetYaw)
        val sinY = sin(targetYaw)
        val cosP = cos(targetPitch)
        val sinP = sin(targetPitch)

        var requiredDolly = Float.NEGATIVE_INFINITY
        for (i in 0 until count) {
            val rx = xs[i] * cosY - zs[i] * sinY
            val rz1 = xs[i] * sinY + zs[i] * cosY
            val ry = ys[i] * cosP - rz1 * sinP
            val rz = ys[i] * sinP + rz1 * cosP

            val minNearDolly = (EmbeddingGraphEngine.INTERIOR_NEAR_PLANE + 0.24f) - rz
            val minXDolly = (abs(rx) * focal / maxHalfX) - rz
            val minYDolly = (abs(ry) * focal / maxHalfY) - rz
            val nodeDolly = max(minNearDolly, max(minXDolly, minYDolly))
            if (nodeDolly > requiredDolly) requiredDolly = nodeDolly
        }

        val clampedDolly = requiredDolly.coerceIn(-0.85f, 3.8f)
        val targetScale = EmbeddingGraphEngine.scaleForDollyDistance(clampedDolly)
        animateCamera3D(
            targetYaw = targetYaw,
            targetPitch = targetPitch,
            targetScale = targetScale,
            durationMs = 420
        )
    }

    var hadClusterSelection by remember { mutableStateOf(false) }
    LaunchedEffect(selectedClusterId) {
        if (selectedClusterId != null) {
            hadClusterSelection = true
            fitToNodes3D(visibleNodes)
        } else if (hadClusterSelection) {
            hadClusterSelection = false
            animateScale3D(1f)
        }
    }
    LaunchedEffect(searchMatchUris) {
        if (searchActive && searchMatchUris.isNotEmpty()) {
            val matchedNodes = visibleNodes.filter { it.uri in searchMatchUris }
            fitToNodes3D(matchedNodes)
        }
    }

    val visibleShellCoords = remember(visibleNodes) {
        val n = visibleNodes.size
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val zs = FloatArray(n)
        for (i in 0 until n) {
            val node = visibleNodes[i]
            EmbeddingGraphEngine.mapToInteriorShell(node.x, node.y, node.z, i, xs, ys, zs)
        }
        Triple(xs, ys, zs)
    }

    var viewportVisibleUris by remember(visibleNodes) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(visibleNodes, visibleShellCoords, yawRad, pitchRad, scale, canvasSize, graphExpanded, isUserTouchingCanvas) {
        if (graphExpanded || isUserTouchingCanvas) return@LaunchedEffect
        if (visibleNodes.isEmpty() || canvasSize.width <= 0 || canvasSize.height <= 0) {
            viewportVisibleUris = null
            return@LaunchedEffect
        }
        if (viewportVisibleUris != null) {
            delay(280L)
        }
        val (xs, ys, zs) = visibleShellCoords
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        val halfW = w * 0.5f
        val halfH = h * 0.5f
        val cosY = cos(yawRad)
        val sinY = sin(yawRad)
        val cosP = cos(pitchRad)
        val sinP = sin(pitchRad)
        val dollyDist = EmbeddingGraphEngine.dollyDistanceForScale(scale)
        val fovZoom = EmbeddingGraphEngine.dollyFovZoomForScale(scale)
        val focal = min(w, h) * EmbeddingGraphEngine.INTERIOR_FOCAL_FACTOR * fovZoom
        val near = EmbeddingGraphEngine.INTERIOR_NEAR_PLANE

        viewportVisibleUris = withContext(Dispatchers.Default) {
            val n = visibleNodes.size
            val matched = ArrayList<Pair<Int, Float>>(min(n, 256))
            var i = 0
            while (i < n) {
                val x = xs[i]
                val y = ys[i]
                val z = zs[i]
                val rx = x * cosY - z * sinY
                val rz1 = x * sinY + z * cosY
                val ry = y * cosP - rz1 * sinP
                val camZ = y * sinP + rz1 * cosP + dollyDist
                if (camZ > near) {
                    val invZ = 1f / camZ
                    val sx = halfW + rx * focal * invZ
                    val sy = halfH + ry * focal * invZ
                    if (sx in 0f..w && sy in 0f..h) {
                        matched.add(i to camZ)
                    }
                }
                i++
            }
            matched.sortBy { it.second }
            val cap = min(matched.size, 240)
            val result = ArrayList<String>(cap)
            for (k in 0 until cap) {
                result.add(visibleNodes[matched[k].first].uri)
            }
            result
        }
    }

    val drawerItems = remember(
        visibleNodes,
        viewportVisibleUris,
        focusedUri,
        focusedSpatialNodeId,
        uiState.focusedGraphNeighbors,
        uiState.focusedNeighbors,
        searchActive,
        uiState.searchMatchScores,
        visibleIndexByUri,
        mediaByUri
    ) {
        val uris: List<String> = when {
            focusedUri != null -> {
                val list = ArrayList<String>(1 + uiState.focusedNeighbors.size)
                list.add(focusedUri!!)
                for (n in uiState.focusedNeighbors) {
                    if (n.uri != focusedUri) list.add(n.uri)
                }
                list
            }
            focusedSpatialNodeId != null && uiState.focusedGraphNeighbors.isNotEmpty() -> {
                uiState.focusedGraphNeighbors
                    .mapNotNull { hit ->
                        val cand = hit.entity.sourceUri.ifBlank { hit.entity.id }
                        if (cand in mediaByUri) cand else null
                    }
                    .distinct()
            }
            searchActive -> {
                uiState.searchMatchScores.entries
                    .sortedByDescending { it.value }
                    .map { it.key }
                    .filter { it in visibleIndexByUri }
            }
            viewportVisibleUris != null -> viewportVisibleUris!!
            else -> visibleNodes.map { it.uri }
        }
        uris.mapNotNull { mediaByUri[it] }
    }

    val similarityBadgeByUri = remember(focusedUri, uiState.focusedNeighbors, searchActive, uiState.searchMatchScores) {
        when {
            focusedUri != null -> uiState.focusedNeighbors.associate { it.uri to it.similarity }
            searchActive -> uiState.searchMatchScores
            else -> emptyMap()
        }
    }

    val pageBackground = MaterialTheme.colorScheme.background
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

    val clusterPills = remember(uiState.clusters) {
        val multi = uiState.clusters.filter { it.memberUris.size >= 2 }
        (if (multi.isNotEmpty()) multi else uiState.clusters)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = !isFullScreenPanel,
                enter = fadeIn(tween(200)) + expandVertically(tween(240)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(220))
            ) {
            EmbeddingGraphTopBar(
                query = uiState.searchQuery,
                isSearching = uiState.isSearching,
                layoutMode = uiState.layoutMode,
                onToggleLayoutMode = {
                    val next = if (uiState.layoutMode == ConstellationLayoutMode.VISUAL_SIMILARITY) {
                        ConstellationLayoutMode.TIME_DEPTH_GRAPH
                    } else {
                        ConstellationLayoutMode.VISUAL_SIMILARITY
                    }
                    viewModel.setLayoutMode(next, focusedUri)
                },
                gyroEnabled = gyroEnabled,
                yawRad = yawRad,
                pitchRad = pitchRad,
                onToggleGyro = {
                    gyroEnabled = !gyroEnabled
                    if (gyroEnabled) cancelCameraAnimations()
                },
                onQueryChange = { viewModel.updateSearchQuery(it, mediaByUri) },
                onClearQuery = {
                    viewModel.updateSearchQuery("", mediaByUri)
                    animateScale3D(1f)
                },
                onSearchSubmit = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                },
                onFitToContainer = {
                    when {
                        focusedUri != null -> {
                            val anchor = visibleIndexByUri[focusedUri]?.let { visibleNodes[it] }
                            val connected = visibleNodes.filter { it.uri in focusedNeighborUriSet }
                            fitToNodes3D(
                                targetNodes = if (connected.isNotEmpty()) connected else listOfNotNull(anchor),
                                anchorNode = anchor
                            )
                        }
                        searchActive && searchMatchUris.isNotEmpty() -> {
                            fitToNodes3D(visibleNodes.filter { it.uri in searchMatchUris })
                        }
                        selectedClusterId != null -> {
                            fitToNodes3D(visibleNodes)
                        }
                        else -> {
                            fitToNodes3D(visibleNodes, fitWholeGlobeIfAll = true)
                        }
                    }
                },
                onBack = onBack
            )
            }

            if (uiState.nodes.isEmpty() && uiState.spatialNodes.isEmpty() && !uiState.isLoading && !uiState.isComputingLayout) {
                EmbeddingEmptyState(
                    modelInstalled = uiState.modelInstalled,
                    profileName = uiState.activeProfile.displayName,
                    isIndexing = uiState.isSemanticIndexing,
                    indexPercent = uiState.semanticIndexPercent,
                    isDownloading = uiState.isModelDownloading,
                    downloadPercent = uiState.modelDownloadPercent,
                    onStartIndexing = { viewModel.startVisualIndexing() },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                )
            } else {
                AnimatedVisibility(
                    visible = !isFullScreenPanel && clusterPills.isNotEmpty(),
                    enter = fadeIn(tween(200)) + expandVertically(tween(240)),
                    exit = fadeOut(tween(150)) + shrinkVertically(tween(220))
                ) {
                    EmbeddingClusterPillsRow(
                        totalPhotos = uiState.nodes.size,
                        clusters = clusterPills,
                        selectedClusterId = selectedClusterId,
                        cardBackground = cardBackground,
                        cardBorder = cardBorder,
                        onSelectCluster = { cid ->
                            focusedUri = null
                            selectedClusterId = if (selectedClusterId == cid) null else cid
                        }
                    )
                }

                if (!drawerExpanded) {
                val effectiveCanvasNodes = remember(visibleNodes, uiState.layoutMode, uiState.spatialNodes) {
                    if (uiState.layoutMode != ConstellationLayoutMode.TIME_DEPTH_GRAPH || uiState.spatialNodes.isEmpty()) {
                        visibleNodes
                    } else {
                        val spatialById = uiState.spatialNodes.associateBy { it.id }
                        visibleNodes.map { node ->
                            val sp = spatialById[node.uri]
                            if (sp != null) node.copy(x = sp.x, y = sp.y, z = sp.z) else node
                        }
                    }
                }
                EmbeddingGraphCanvasCard(
                    nodes = effectiveCanvasNodes,
                    edges = visibleEdges,
                    clusters = if (selectedClusterId == null) uiState.clusters else uiState.clusters.filter { it.id == selectedClusterId },
                    layoutMode = uiState.layoutMode,
                    spatialNodes = uiState.spatialNodes,
                    spatialEdges = uiState.spatialEdges,
                    focusedSpatialNodeId = focusedSpatialNodeId,
                    onSelectSpatialNode = { spatialNode ->
                        val alreadyFocused = focusedSpatialNodeId == spatialNode.id
                        focusedSpatialNodeId = spatialNode.id
                        if (spatialNode.kind == com.amresalehin.emregallery.intelligence.graph.GraphNodeKind.PHOTO) {
                            focusedUri = spatialNode.id
                            viewModel.loadSimilarNeighbors(spatialNode.id)
                        } else {
                            focusedUri = null
                            if (alreadyFocused) {
                                val localPath = com.amresalehin.emregallery.pkm.vault.KnowledgeUri.extractLocalPath(spatialNode.id)
                                val webUrl = com.amresalehin.emregallery.pkm.vault.KnowledgeUri.extractWebUrl(spatialNode.id)
                                when {
                                    !localPath.isNullOrBlank() -> {
                                        val file = java.io.File(localPath)
                                        if (file.exists()) {
                                            if (isInAppEditableTextFile(file)) {
                                                activeKnowledgeNoteFile = file
                                            } else {
                                                runCatching {
                                                    val contentUri = androidx.core.content.FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.fileprovider",
                                                        file
                                                    )
                                                    val viewIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                                                        setDataAndType(contentUri, "*/*")
                                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    context.startActivity(viewIntent)
                                                }
                                            }
                                        }
                                    }
                                    !webUrl.isNullOrBlank() -> {
                                        runCatching {
                                            context.startActivity(
                                                android.content.Intent(
                                                    android.content.Intent.ACTION_VIEW,
                                                    android.net.Uri.parse(webUrl)
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        viewModel.refreshTimeDepthGraph(focusedNodeId = spatialNode.id)
                        slewToCoordinates3D(spatialNode.x, spatialNode.y, spatialNode.z, targetScale = 2.0f)
                    },
                    dynamicClusterColors = dynamicClusterColors,
                    isLoading = uiState.isLoading || uiState.isComputingLayout,
                    focusedUri = focusedUri,
                    focusedNeighborUris = focusedNeighborUriSet,
                    searchActive = searchActive,
                    searchMatchUris = searchMatchUris,
                    scale = scale,
                    yawRad = yawRad,
                    pitchRad = pitchRad,
                    canvasSize = canvasSize,
                    isExpanded = graphExpanded,
                    isCompact = drawerExpanded,
                    onCanvasSizeChanged = { canvasSize = it },
                    onTouchDown = {
                        isUserTouchingCanvas = true
                        cancelCameraAnimations()
                    },
                    onTouchUp = { isUserTouchingCanvas = false },
                    onOrbit3D = { dragX, dragY ->
                        val sensitivity = orbitSensitivity()
                        // Single consistent direct-manipulation direction across all zoom levels (no mid-zoom sign flip).
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            yawAnim.snapTo(yawAnim.value - dragX * sensitivity)
                            pitchAnim.snapTo((pitchAnim.value - dragY * sensitivity).coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD))
                        }
                    },
                    onFling3D = { velX, velY ->
                        val sensitivity = orbitSensitivity()
                        val yawVel = (-velX * sensitivity).coerceIn(-MAX_FLING_ANGULAR_VEL, MAX_FLING_ANGULAR_VEL)
                        val pitchVel = (-velY * sensitivity).coerceIn(-MAX_FLING_ANGULAR_VEL, MAX_FLING_ANGULAR_VEL)
                        if (abs(yawVel) > 0.08f || abs(pitchVel) > 0.08f) {
                            cancelCameraAnimations()
                            val decay = exponentialDecay<Float>(frictionMultiplier = 2.4f)
                            cameraAnimJob = scope.launch {
                                if (abs(yawVel) > 0.08f) {
                                    launch { yawAnim.animateDecay(yawVel, decay) }
                                }
                                if (abs(pitchVel) > 0.08f) {
                                    launch { pitchAnim.animateDecay(pitchVel, decay) }
                                }
                            }
                        }
                    },
                    onZoom3D = { zoom ->
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            scaleAnim.snapTo((scaleAnim.value * zoom).coerceAtLeast(MIN_SAFE_SCALE))
                        }
                    },
                    onTwoFingerTap = {
                        stepZoom(1f / EMBEDDING_ZOOM_STEP)
                    },
                    onTwoFingerDoubleTap = {
                        animateCamera3D(targetYaw = yawAnim.value + PI.toFloat(), targetPitch = 0f, durationMs = 460)
                    },
                    onThreeFingerTap = {
                        focusedUri = null
                        selectedClusterId = null
                        animateCamera3D(targetYaw = 0f, targetPitch = 0f, targetScale = 1f, durationMs = 380)
                    },
                    onDoubleTap = { tap ->
                        if (scaleAnim.value > 1.35f) {
                            animateScale3D(1f, durationMs = 300)
                        } else {
                            val focal = min(canvasSize.width.toFloat(), canvasSize.height.toFloat()) *
                                EmbeddingGraphEngine.INTERIOR_FOCAL_FACTOR * EmbeddingGraphEngine.dollyFovZoomForScale(scaleAnim.value)
                            if (focal > 1f) {
                                val dx = tap.x - canvasSize.width * 0.5f
                                val dy = tap.y - canvasSize.height * 0.5f
                                animateCamera3D(
                                    targetYaw = yawAnim.value + atan2(dx, focal),
                                    targetPitch = pitchAnim.value + atan2(dy, focal),
                                    targetScale = 2.2f,
                                    durationMs = 300
                                )
                            } else {
                                animateScale3D(2.2f, durationMs = 300)
                            }
                        }
                    },
                    onZoomIn = { stepZoom(EMBEDDING_ZOOM_STEP) },
                    onZoomOut = { stepZoom(1f / EMBEDDING_ZOOM_STEP) },
                    onTapPhoto = { uri ->
                        if (focusedUri == uri) {
                            val item = mediaByUri[uri]
                            if (item != null) {
                                onOpenMedia(item, drawerItems.ifEmpty { listOf(item) })
                            }
                        } else {
                            focusedUri = uri
                            val targetScale = if (scaleAnim.value < 1.35f) 1.65f else null
                            visibleIndexByUri[uri]?.let { slewToNode3D(visibleNodes[it], targetScale = targetScale) }
                        }
                    },
                    onTapEmpty = {
                        if (focusedUri != null) {
                            focusedUri = null
                        }
                        if (focusedSpatialNodeId != null) {
                            focusedSpatialNodeId = null
                            viewModel.refreshTimeDepthGraph(focusedNodeId = null)
                        }
                    },
                    onToggleExpanded = {
                        if (graphExpanded) {
                            graphExpanded = false
                        } else {
                            graphExpanded = true
                            drawerExpanded = false
                        }
                    },
                    modifier = Modifier.weight(if (graphExpanded) 1f else 1.35f)
                )
                }

                if (!graphExpanded) {
                EmbeddingMediaDrawerCard(
                    items = drawerItems,
                    focusedItem = focusedUri?.let { mediaByUri[it] },
                    selectedClusterId = selectedClusterId,
                    searchQuery = uiState.searchQuery,
                    isSearching = uiState.isSearching,
                    onQueryChange = { viewModel.updateSearchQuery(it, mediaByUri) },
                    onClearQuery = {
                        viewModel.updateSearchQuery("", mediaByUri)
                        animateScale3D(1f)
                    },
                    onSearchSubmit = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                    },
                    similarityByUri = similarityBadgeByUri,
                    isExpanded = drawerExpanded,
                    groupBy = drawerGroupBy,
                    onGroupByChange = { next ->
                        drawerGroupBy = next
                        saveConstellationGroupBy(context, next)
                    },
                    onSetExpanded = { expand ->
                        drawerExpanded = expand
                        if (expand) graphExpanded = false
                    },
                    onClearFocus = {
                        focusedUri = null
                        if (focusedSpatialNodeId != null) {
                            focusedSpatialNodeId = null
                            viewModel.refreshTimeDepthGraph(focusedNodeId = null)
                        }
                        if (selectedClusterId == null && !searchActive) {
                            animateScale3D(1f)
                        }
                    },
                    onOpenMedia = onOpenMedia,
                    modifier = Modifier.weight(if (drawerExpanded) 1f else 1.0f)
                )
                }
            }
        }
    }

    activeKnowledgeNoteFile?.let { noteFile ->
        InAppMarkdownNoteDialog(
            file = noteFile,
            onDismiss = { activeKnowledgeNoteFile = null },
            onSaved = { viewModel.refreshTimeDepthGraph(focusedSpatialNodeId) }
        )
    }
}

@Composable
private fun EmbeddingGraphTopBar(
    query: String,
    isSearching: Boolean,
    layoutMode: ConstellationLayoutMode,
    onToggleLayoutMode: () -> Unit,
    gyroEnabled: Boolean,
    yawRad: Float,
    pitchRad: Float,
    onToggleGyro: () -> Unit,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSearchSubmit: () -> Unit,
    onFitToContainer: () -> Unit,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("embedding_graph_search_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val voiceController = rememberVoiceInputController(
                    onPartialResult = { partial -> onQueryChange(partial) },
                    onFinalResult = { finalText ->
                        onQueryChange(finalText)
                        if (finalText.isNotBlank()) onSearchSubmit()
                    },
                    onError = {}
                )
                IconButton(
                    onClick = voiceController.toggleListening,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("constellation_search_voice_button")
                ) {
                    if (voiceController.isTranscribing) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(15.dp)
                        )
                    } else {
                        Icon(
                            imageVector = EmreMicIcon,
                            contentDescription = if (voiceController.isListening) "Stop listening" else "Voice search",
                            tint = if (voiceController.isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (isSearching) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(16.dp)
                    )
                } else if (query.isNotEmpty()) {
                    IconButton(
                        onClick = onClearQuery,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                val isTimeMode = layoutMode == ConstellationLayoutMode.TIME_DEPTH_GRAPH
                Surface(
                    shape = CircleShape,
                    color = if (isTimeMode) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .padding(end = 2.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleLayoutMode)
                        .testTag("embedding_graph_mode_toggle")
                ) {
                    Text(
                        text = if (isTimeMode) "Time" else "Visual",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isTimeMode) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                IconButton(
                    onClick = onToggleGyro,
                    modifier = Modifier
                        .size(38.dp)
                        .semantics {
                            contentDescription = if (gyroEnabled) "Disable 3D motion" else "Enable 3D motion"
                        }
                        .testTag("embedding_graph_gyro_button")
                ) {
                    DynamicGyroOrbitalIcon(
                        active = gyroEnabled,
                        yawRad = yawRad,
                        pitchRad = pitchRad,
                        tint = if (gyroEnabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        cutoutColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onFitToContainer,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("embedding_graph_fit_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.FilterCenterFocus,
                        contentDescription = "Fit view",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun DynamicGyroOrbitalIcon(
    active: Boolean,
    yawRad: Float,
    pitchRad: Float,
    tint: Color,
    cutoutColor: Color = Color.Transparent,
    modifier: Modifier = Modifier
) {
    val orbitPhase by if (active) {
        val transition = rememberInfiniteTransition(label = "constellation_gyro_orbit")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "constellation_gyro_phase"
        )
    } else {
        remember { mutableStateOf(0f) }
    }

    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val radius = size.minDimension * 0.42f
        val strokePx = 1.45.dp.toPx()

        // Outer sphere ring
        drawCircle(
            color = tint.copy(alpha = if (active) 0.95f else 0.78f),
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = strokePx)
        )

        // Dynamic 3D-reactive gimbal tilt driven by live camera yaw/pitch
        val yawDeg = ((yawRad * 180f) / PI.toFloat()) % 360f
        val pitchFactor = (0.34f + 0.36f * abs(sin(pitchRad))).coerceIn(0.24f, 0.78f)
        val meridianFactor = (0.34f + 0.36f * abs(cos(yawRad))).coerceIn(0.24f, 0.78f)

        // Tilted equatorial orbit ellipse
        val eqTiltDeg = if (active) -22f + sin(orbitPhase) * 10f + yawDeg * 0.15f else -24f
        val eqRy = radius * pitchFactor
        rotate(degrees = eqTiltDeg, pivot = Offset(cx, cy)) {
            drawOval(
                color = tint.copy(alpha = if (active) 0.88f else 0.58f),
                topLeft = Offset(cx - radius, cy - eqRy),
                size = Size(radius * 2f, eqRy * 2f),
                style = Stroke(width = strokePx * 0.85f)
            )
            if (active) {
                val satX = cx + radius * cos(orbitPhase)
                val satY = cy + eqRy * sin(orbitPhase)
                drawCircle(
                    color = tint,
                    radius = 2.0.dp.toPx(),
                    center = Offset(satX, satY)
                )
            }
        }

        // Cross meridian ellipse
        val merTiltDeg = if (active) 64f + cos(orbitPhase) * 8f - yawDeg * 0.15f else 66f
        val merRx = radius * meridianFactor
        rotate(degrees = merTiltDeg, pivot = Offset(cx, cy)) {
            drawOval(
                color = tint.copy(alpha = if (active) 0.52f else 0.34f),
                topLeft = Offset(cx - merRx, cy - radius),
                size = Size(merRx * 2f, radius * 2f),
                style = Stroke(width = strokePx * 0.75f)
            )
        }

        // Center focal dot
        drawCircle(
            color = tint,
            radius = if (active) 2.1.dp.toPx() else 1.7.dp.toPx(),
            center = Offset(cx, cy)
        )

        // Diagonal disabled slash when gyro is off
        if (!active) {
            val start = Offset(size.width * 0.14f, size.height * 0.14f)
            val end = Offset(size.width * 0.86f, size.height * 0.86f)
            if (cutoutColor != Color.Transparent) {
                val gapOffset = 1.25.dp.toPx()
                drawLine(
                    color = cutoutColor,
                    start = Offset(start.x + gapOffset, start.y - gapOffset),
                    end = Offset(end.x + gapOffset, end.y - gapOffset),
                    strokeWidth = strokePx * 1.4f,
                    cap = StrokeCap.Round
                )
            }
            drawLine(
                color = tint,
                start = start,
                end = end,
                strokeWidth = strokePx * 1.15f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun EmbeddingClusterPillsRow(
    totalPhotos: Int,
    clusters: List<EmbeddingCluster>,
    selectedClusterId: Int?,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onSelectCluster: (Int?) -> Unit
) {
    val context = LocalContext.current
    CenteredScrollablePillRow(
        rowModifier = Modifier.testTag("embedding_cluster_pills_row"),
        spacing = 8.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)
    ) {
        val allSelected = selectedClusterId == null
        Surface(
            onClick = { onSelectCluster(null) },
            shape = CircleShape,
            color = if (allSelected) MaterialTheme.colorScheme.inverseSurface else cardBackground,
            border = if (allSelected) null else cardBorder,
            shadowElevation = 1.dp
        ) {
            Text(
                text = "All",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (allSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp)
            )
        }

        clusters.forEach { cluster ->
            val selected = selectedClusterId == cluster.id
            Surface(
                onClick = { onSelectCluster(cluster.id) },
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.inverseSurface else cardBackground,
                border = if (selected) null else cardBorder,
                shadowElevation = 1.dp
            ) {
                AsyncImage(
                    model = remember(cluster.coverUri, context) {
                        ThumbnailUtils.buildThumbnailRequest(context, cluster.coverUri)
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(3.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                )
            }
        }
    }
}

@Composable
private fun EmbeddingGraphCanvasCard(
    nodes: List<EmbeddingGraphNode>,
    edges: List<EmbeddingGraphEdge>,
    clusters: List<EmbeddingCluster>,
    layoutMode: ConstellationLayoutMode = ConstellationLayoutMode.VISUAL_SIMILARITY,
    spatialNodes: List<com.amresalehin.emregallery.intelligence.graph.SpatialGraphNode> = emptyList(),
    spatialEdges: List<com.amresalehin.emregallery.intelligence.graph.GraphRelation> = emptyList(),
    focusedSpatialNodeId: String? = null,
    onSelectSpatialNode: (com.amresalehin.emregallery.intelligence.graph.SpatialGraphNode) -> Unit = {},
    dynamicClusterColors: Map<Int, Color>,
    isLoading: Boolean,
    focusedUri: String?,
    focusedNeighborUris: Set<String>,
    searchActive: Boolean,
    searchMatchUris: Set<String>,
    scale: Float,
    yawRad: Float,
    pitchRad: Float,
    canvasSize: IntSize,
    isExpanded: Boolean,
    isCompact: Boolean,
    onCanvasSizeChanged: (IntSize) -> Unit,
    onTouchDown: () -> Unit,
    onTouchUp: () -> Unit,
    onOrbit3D: (dragX: Float, dragY: Float) -> Unit,
    onFling3D: (velX: Float, velY: Float) -> Unit,
    onZoom3D: (zoom: Float) -> Unit,
    onTwoFingerTap: () -> Unit,
    onTwoFingerDoubleTap: () -> Unit,
    onThreeFingerTap: () -> Unit,
    onDoubleTap: (Offset) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onTapPhoto: (String) -> Unit,
    onTapEmpty: () -> Unit,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val densityPxPerDp = density.density
    val tapRadiusPx = with(density) { 28.dp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
    val resolveClusterColor: (Int) -> Color = remember(dynamicClusterColors) {
        { cid -> dynamicClusterColors[cid] ?: clusterAccentColor(cid) }
    }

    val hasFocus = focusedUri != null

    // Bounded 3D node subset (<= 900 prioritized nodes so 3D stays 60fps even on 100k+ libraries)
    val nodes3D = remember(nodes, clusters, focusedUri, focusedNeighborUris, searchActive, searchMatchUris) {
        if (nodes.isEmpty()) {
            emptyList()
        } else if (nodes.size <= MAX_RENDERED_NODES_3D) {
            nodes
        } else {
            val coverSet = clusters.mapTo(HashSet(clusters.size)) { it.coverUri }
            nodes.sortedWith(
                compareByDescending<EmbeddingGraphNode> { it.uri == focusedUri }
                    .thenByDescending { hasFocus && it.uri in focusedNeighborUris }
                    .thenByDescending { searchActive && it.uri in searchMatchUris }
                    .thenByDescending { it.uri in coverSet }
                    .thenByDescending { it.degree }
            ).take(MAX_RENDERED_NODES_3D)
        }
    }
    val node3DIndexByUri = remember(nodes3D) {
        val map = HashMap<String, Int>(nodes3D.size)
        for (i in nodes3D.indices) map[nodes3D[i].uri] = i
        map
    }
    // Precomputed 3D cluster nebula centers on the interior globe shell (zero per-frame allocs)
    val clusterNebulae3D = remember(clusters) {
        if (clusters.isEmpty()) {
            Triple(FloatArray(0), FloatArray(0), FloatArray(0)) to (IntArray(0) to IntArray(0))
        } else {
            val multi = clusters.filter { it.memberUris.size >= 2 }
            val cxArr = FloatArray(multi.size)
            val cyArr = FloatArray(multi.size)
            val czArr = FloatArray(multi.size)
            val idArr = IntArray(multi.size)
            val szArr = IntArray(multi.size)
            for (i in multi.indices) {
                val cl = multi[i]
                EmbeddingGraphEngine.mapToInteriorShell(
                    cl.centerX, cl.centerY, cl.centerZ, i, cxArr, cyArr, czArr
                )
                idArr[i] = cl.id
                szArr[i] = cl.memberUris.size
            }
            Triple(cxArr, cyArr, czArr) to (idArr to szArr)
        }
    }

    // Zero-allocation primitive buffers for 360° interior globe projection
    val buffers3D = remember(nodes3D) {
        Projection3DBuffers(nodes3D.size).also { buf ->
            for (i in nodes3D.indices) {
                val n = nodes3D[i]
                EmbeddingGraphEngine.mapToInteriorShell(
                    n.x, n.y, n.z, i, buf.xs, buf.ys, buf.zs
                )
            }
        }
    }
    // Project 3D batch in-place whenever camera angles or zoom change (zero object allocations)
    val projected3DReady = remember(nodes3D, yawRad, pitchRad, scale, canvasSize) {
        if (nodes3D.isEmpty() || canvasSize.width <= 0 || canvasSize.height <= 0) {
            false
        } else {
            EmbeddingGraphEngine.project3DBatch(
                xs = buffers3D.xs,
                ys = buffers3D.ys,
                zs = buffers3D.zs,
                count = nodes3D.size,
                yawRad = yawRad,
                pitchRad = pitchRad,
                canvasWidth = canvasSize.width.toFloat(),
                canvasHeight = canvasSize.height.toFloat(),
                scale = scale,
                outScreenX = buffers3D.screenX,
                outScreenY = buffers3D.screenY,
                outDepth = buffers3D.depth,
                outScale = buffers3D.scale,
                outVisible = buffers3D.visible,
                outCamX = buffers3D.camX,
                outCamY = buffers3D.camY
            )
            true
        }
    }

    // Screen-space decluttered 3D photo thumbnails + hidden stack counts
    val renderedPhotoDecluttered = remember(
        nodes3D,
        projected3DReady,
        yawRad,
        pitchRad,
        scale,
        canvasSize,
        densityPxPerDp,
        focusedUri,
        focusedNeighborUris,
        searchActive,
        searchMatchUris
    ) {
        if (!projected3DReady || canvasSize.width <= 0 || canvasSize.height <= 0) {
            emptyList<EmbeddingGraphNode>() to emptyMap<String, Int>()
        } else {
            val w = canvasSize.width.toFloat()
            val h = canvasSize.height.toFloat()
            val candidates = ArrayList<Int>(min(nodes3D.size, 320))
            for (i in nodes3D.indices) {
                if (!buffers3D.visible[i]) continue
                val sx = buffers3D.screenX[i]
                val sy = buffers3D.screenY[i]
                val baseDp = if (nodes3D[i].uri == focusedUri) 52f else 36f
                val rPx = (baseDp * buffers3D.scale[i]).coerceIn(12f, 120f) * 0.5f * densityPxPerDp + 16f
                if (sx in -rPx..(w + rPx) && sy in -rPx..(h + rPx)) {
                    candidates.add(i)
                }
            }
            candidates.sortWith(
                compareByDescending<Int> { nodes3D[it].uri == focusedUri }
                    .thenByDescending { hasFocus && nodes3D[it].uri in focusedNeighborUris }
                    .thenByDescending { searchActive && nodes3D[it].uri in searchMatchUris }
                    .thenBy { buffers3D.depth[it] } // smaller camZ = closer to viewer
            )

            val (accepted, hiddenCounts) = declutterScreenThumbnails(
                candidates = candidates,
                maxCount = MAX_RENDERED_THUMBNAIL_NODES,
                spacingFactor = 0.58f,
                focusedUri = focusedUri,
                uriOf = { nodes3D[it].uri },
                screenXOf = { buffers3D.screenX[it] },
                screenYOf = { buffers3D.screenY[it] },
                radiusPxOf = { idx ->
                    val baseDp = if (nodes3D[idx].uri == focusedUri) 52f else 36f
                    (baseDp * buffers3D.scale[idx]).coerceIn(12f, 120f) * 0.5f * densityPxPerDp
                }
            )
            // Painter's algorithm: draw farthest first (larger camZ), closest on top
            accepted.sortedByDescending { buffers3D.depth[it] }.map { nodes3D[it] } to hiddenCounts
        }
    }
    val renderedPhotoNodes = renderedPhotoDecluttered.first

    // Bounded edge list for Canvas drawing (never loops over 200k edges per frame)
    val drawnEdges = remember(edges, focusedUri, searchActive, searchMatchUris, node3DIndexByUri) {
        if (edges.isEmpty()) {
            emptyList()
        } else if (hasFocus) {
            edges.filter { it.sourceUri == focusedUri || it.targetUri == focusedUri }
                .take(MAX_RENDERED_EDGES_PER_FRAME)
        } else if (searchActive) {
            edges.filter { it.sourceUri in searchMatchUris && it.targetUri in searchMatchUris }
                .take(MAX_RENDERED_EDGES_PER_FRAME)
        } else {
            edges.asSequence()
                .filter { it.sourceUri in node3DIndexByUri && it.targetUri in node3DIndexByUri }
                .take(MAX_RENDERED_EDGES_PER_FRAME)
                .toList()
        }
    }

    val cardHorizontalPadding by animateDpAsState(
        targetValue = if (isExpanded) 0.dp else 16.dp,
        animationSpec = tween(220),
        label = "graphCardPadH"
    )
    val cardVerticalPadding by animateDpAsState(
        targetValue = if (isExpanded) 0.dp else 6.dp,
        animationSpec = tween(220),
        label = "graphCardPadV"
    )
    val cardCornerRadius by animateDpAsState(
        targetValue = if (isExpanded) 0.dp else 20.dp,
        animationSpec = tween(220),
        label = "graphCardCorner"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = cardHorizontalPadding, vertical = cardVerticalPadding)
            .testTag("embedding_graph_card"),
        shape = RoundedCornerShape(cardCornerRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (isExpanded) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 0.dp else 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(cardCornerRadius))
        ) {
            if (isLoading && nodes.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                }
            } else {
                val currentRenderedPhotoNodes by rememberUpdatedState(renderedPhotoNodes)
                val currentNodes3D by rememberUpdatedState(nodes3D)
                val currentNode3DIndexByUri by rememberUpdatedState(node3DIndexByUri)
                val currentBuffers3D by rememberUpdatedState(buffers3D)
                val currentProjected3DReady by rememberUpdatedState(projected3DReady)
                val currentFocusedUri by rememberUpdatedState(focusedUri)
                val currentCanvasSize by rememberUpdatedState(canvasSize)
                val currentOnTouchDown by rememberUpdatedState(onTouchDown)
                val currentOnTouchUp by rememberUpdatedState(onTouchUp)
                val currentOnOrbit3D by rememberUpdatedState(onOrbit3D)
                val currentOnFling3D by rememberUpdatedState(onFling3D)
                val currentOnZoom3D by rememberUpdatedState(onZoom3D)
                val currentOnTwoFingerTap by rememberUpdatedState(onTwoFingerTap)
                val currentOnTwoFingerDoubleTap by rememberUpdatedState(onTwoFingerDoubleTap)
                val currentOnThreeFingerTap by rememberUpdatedState(onThreeFingerTap)
                val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
                val currentOnTapPhoto by rememberUpdatedState(onTapPhoto)
                val currentOnTapEmpty by rememberUpdatedState(onTapEmpty)
                val dotTapRadiusPx = with(density) { 20.dp.toPx() }
                val tapPadPx = with(density) { 6.dp.toPx() }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged(onCanvasSizeChanged)
                        .pointerInput(Unit) {
                            var lastTwoFingerTapMs = 0L
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                currentOnTouchDown()
                                val downTimeMs = SystemClock.uptimeMillis()
                                val touchSlop = viewConfiguration.touchSlop
                                val velocityTracker = VelocityTracker()
                                var syntheticPanPos = Offset.Zero
                                velocityTracker.addPosition(firstDown.uptimeMillis, syntheticPanPos)

                                var pastTouchSlop = false
                                var maxPointerCount = 1
                                var prevPressedCount = 1
                                var hadMultiTouch = false
                                var zoomAccum = 1f
                                var panAccum = Offset.Zero

                                try {
                                    do {
                                        val event = awaitPointerEvent()
                                        val canceled = event.changes.any { it.isConsumed }
                                        if (canceled) break

                                        val pressedCount = event.changes.count { it.pressed }
                                        if (pressedCount > maxPointerCount) maxPointerCount = pressedCount
                                        if (pressedCount >= 2) hadMultiTouch = true

                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()

                                        var justBrokeSlop = false
                                        if (!pastTouchSlop) {
                                            zoomAccum *= zoomChange
                                            panAccum += panChange
                                            val isMultiTouchZoom = pressedCount >= 2 && abs(1f - zoomAccum) > 0.04f
                                            if (panAccum.getDistance() > touchSlop || isMultiTouchZoom) {
                                                pastTouchSlop = true
                                                justBrokeSlop = true
                                            }
                                        }

                                        if (pastTouchSlop) {
                                            val effectiveZoom = if (justBrokeSlop) zoomAccum else zoomChange
                                            val effectivePan = if (justBrokeSlop) panAccum else panChange

                                            if (pressedCount >= 2) {
                                                if (effectiveZoom != 1f) {
                                                    currentOnZoom3D(effectiveZoom)
                                                }
                                                if (effectivePan != Offset.Zero) {
                                                    currentOnOrbit3D(effectivePan.x, effectivePan.y)
                                                }
                                            } else if (pressedCount == 1) {
                                                if (prevPressedCount >= 2) {
                                                    // Avoid centroid-jump jolt when releasing one finger after a pinch
                                                    velocityTracker.resetTracking()
                                                } else if (effectivePan != Offset.Zero) {
                                                    syntheticPanPos += effectivePan
                                                    val ts = event.changes.firstOrNull { it.pressed }?.uptimeMillis
                                                        ?: SystemClock.uptimeMillis()
                                                    velocityTracker.addPosition(ts, syntheticPanPos)
                                                    currentOnOrbit3D(effectivePan.x, effectivePan.y)
                                                }
                                            }
                                            event.changes.forEach { change ->
                                                if (change.pressed) change.consume()
                                            }
                                        } else if (maxPointerCount >= 2 && pressedCount == 0) {
                                            event.changes.forEach { it.consume() }
                                        }
                                        prevPressedCount = pressedCount
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    currentOnTouchUp()
                                }

                                if (pastTouchSlop && !hadMultiTouch) {
                                    val velocity = velocityTracker.calculateVelocity()
                                    currentOnFling3D(velocity.x, velocity.y)
                                }

                                val elapsedMs = SystemClock.uptimeMillis() - downTimeMs
                                if (!pastTouchSlop && maxPointerCount >= 2 && elapsedMs <= 340L) {
                                    val now = SystemClock.uptimeMillis()
                                    if (maxPointerCount >= 3) {
                                        lastTwoFingerTapMs = 0L
                                        currentOnThreeFingerTap()
                                    } else {
                                        if (now - lastTwoFingerTapMs <= viewConfiguration.doubleTapTimeoutMillis) {
                                            lastTwoFingerTapMs = 0L
                                            currentOnTwoFingerDoubleTap()
                                        } else {
                                            lastTwoFingerTapMs = now
                                            currentOnTwoFingerTap()
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = { tap ->
                                    currentOnDoubleTap(tap)
                                },
                                onTap = { tap ->
                                    val cSize = currentCanvasSize
                                    if (cSize.width <= 0 || cSize.height <= 0) return@detectTapGestures
                                    if (!currentProjected3DReady) {
                                        currentOnTapEmpty()
                                        return@detectTapGestures
                                    }
                                    val buf = currentBuffers3D
                                    val idxMap = currentNode3DIndexByUri
                                    val focused = currentFocusedUri
                                    // Front-to-back depth-aware hit test: foreground photos win over occluded ones
                                    for (node in currentRenderedPhotoNodes.asReversed()) {
                                        val i3 = idxMap[node.uri] ?: continue
                                        if (!buf.visible[i3]) continue
                                        val sx = buf.screenX[i3]
                                        val sy = buf.screenY[i3]
                                        val baseDp = if (node.uri == focused) 52f else 36f
                                        val cardHalfPx = (baseDp * buf.scale[i3]).coerceIn(4f, 420f) * 0.5f * densityPxPerDp
                                        val hitRadius = max(cardHalfPx + tapPadPx, tapRadiusPx * 0.85f)
                                        if (hypot(sx - tap.x, sy - tap.y) <= hitRadius) {
                                            currentOnTapPhoto(node.uri)
                                            return@detectTapGestures
                                        }
                                    }
                                    // Fallback: closest visible 3D dot near tap (smaller camZ = closer)
                                    var bestDotUri: String? = null
                                    var bestDepth = Float.POSITIVE_INFINITY
                                    val n3d = currentNodes3D
                                    for (i in n3d.indices) {
                                        if (!buf.visible[i]) continue
                                        val d = hypot(buf.screenX[i] - tap.x, buf.screenY[i] - tap.y)
                                        if (d <= dotTapRadiusPx && buf.depth[i] < bestDepth) {
                                            bestDepth = buf.depth[i]
                                            bestDotUri = n3d[i].uri
                                        }
                                    }
                                    if (bestDotUri != null) currentOnTapPhoto(bestDotUri) else currentOnTapEmpty()
                                }
                            )
                        }
                ) {
                    // Layer 1: 3D Celestial Dome Underlay + Similarity Edges + Background Dots
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f

                        val (coords, meta) = clusterNebulae3D
                        val (cxs, cys, czs) = coords
                        val (cIds, cSizes) = meta
                        with(ConstellationUnderlayRenderer) {
                            drawCelestialDome3D(
                                yawRad = yawRad,
                                pitchRad = pitchRad,
                                scale = scale,
                                clusterCenters3DX = cxs,
                                clusterCenters3DY = cys,
                                clusterCenters3DZ = czs,
                                clusterIds = cIds,
                                clusterSizes = cSizes,
                                outlineColor = outlineColor,
                                onSurfaceColor = onSurfaceColor,
                                onSurfaceVariant = onSurfaceVariantColor,
                                primaryColor = primaryColor,
                                clusterAccent = resolveClusterColor
                            )
                        }

                        val edgeFade = 0.55f
                        if (projected3DReady && drawnEdges.isNotEmpty()) {
                            val focal = min(size.width, size.height) *
                                EmbeddingGraphEngine.INTERIOR_FOCAL_FACTOR * EmbeddingGraphEngine.dollyFovZoomForScale(scale)
                            val near = EmbeddingGraphEngine.INTERIOR_NEAR_PLANE
                            for (edge in drawnEdges) {
                                val i1 = node3DIndexByUri[edge.sourceUri] ?: continue
                                val i2 = node3DIndexByUri[edge.targetUri] ?: continue
                                val z1 = buffers3D.depth[i1]
                                val z2 = buffers3D.depth[i2]
                                var clipped = false
                                var startX = 0f; var startY = 0f; var endX = 0f; var endY = 0f
                                ConstellationUnderlayRenderer.clipAndProjectSegment3D(
                                    buffers3D.camX[i1], buffers3D.camY[i1], z1,
                                    buffers3D.camX[i2], buffers3D.camY[i2], z2,
                                    cx, cy, focal
                                ) { ax, ay, bx, by ->
                                    startX = ax; startY = ay; endX = bx; endY = by; clipped = true
                                }
                                if (!clipped) continue
                                if ((startX < -80f && endX < -80f) || (startX > size.width + 80f && endX > size.width + 80f) ||
                                    (startY < -80f && endY < -80f) || (startY > size.height + 80f && endY > size.height + 80f)
                                ) continue

                                val avgZ = (max(z1, near) + max(z2, near)) * 0.5f
                                val depthFactor = (1.15f - (avgZ - 0.4f) * 0.45f).coerceIn(0.28f, 1.15f)
                                val isFocusedEdge = hasFocus && (edge.sourceUri == focusedUri || edge.targetUri == focusedUri)
                                val isSearchEdge = searchActive && edge.sourceUri in searchMatchUris && edge.targetUri in searchMatchUris
                                val alpha = when {
                                    isFocusedEdge -> 0.82f
                                    hasFocus -> 0.04f
                                    isSearchEdge -> 0.65f
                                    searchActive -> 0.05f
                                    else -> (0.14f + (edge.similarity - 0.5f).coerceIn(0f, 0.5f) * 0.45f) * depthFactor
                                }
                                drawLine(
                                    color = (if (isFocusedEdge || isSearchEdge) primaryColor else outlineColor)
                                        .copy(alpha = (alpha * edgeFade).coerceIn(0f, 1f)),
                                    start = Offset(startX, startY),
                                    end = Offset(endX, endY),
                                    strokeWidth = if (isFocusedEdge) (1.6f + edge.similarity * 2.0f) else 1.1f
                                )
                            }
                        }

                        // Background dots (bounded <= 900 in 3D)
                        if (projected3DReady) {
                            for (i in nodes3D.indices) {
                                if (!buffers3D.visible[i]) continue
                                val sx = buffers3D.screenX[i]
                                val sy = buffers3D.screenY[i]
                                if (sx < -16f || sx > size.width + 16f || sy < -16f || sy > size.height + 16f) continue
                                val node = nodes3D[i]
                                val dimmed = (hasFocus && node.uri !in focusedNeighborUris) ||
                                    (searchActive && node.uri !in searchMatchUris)
                                val alpha = (0.90f - (buffers3D.depth[i] - 0.35f) * 0.45f).coerceIn(0.20f, 0.90f)
                                drawCircle(
                                    color = resolveClusterColor(node.clusterId).copy(alpha = if (dimmed) 0.12f else alpha),
                                    radius = (3.2f * buffers3D.scale[i]).coerceIn(1.8f, 7.5f),
                                    center = Offset(sx, sy)
                                )
                            }
                        }
                    }

                    // Layer 2: Individual 3D Photo Thumbnail Nodes
                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                        for (node in renderedPhotoNodes) {
                            val isFocused = node.uri == focusedUri
                            val isHighlighted = isFocused ||
                                (hasFocus && node.uri in focusedNeighborUris) ||
                                (searchActive && node.uri in searchMatchUris)
                            val i3 = node3DIndexByUri[node.uri] ?: continue
                            if (!buffers3D.visible[i3]) continue
                            val sx = buffers3D.screenX[i3]
                            val sy = buffers3D.screenY[i3]
                            if (!sx.isFinite() || !sy.isFinite()) continue
                            val baseDp = if (isFocused) 52f else 36f
                            val rawScale = buffers3D.scale[i3]
                            if (!rawScale.isFinite()) continue
                            val diameterDpVal = (baseDp * rawScale).coerceIn(12f, 120f)
                            val camZ = buffers3D.depth[i3]
                            if (!camZ.isFinite()) continue
                            // Smoothly dissolve right before near-plane so flying past a planet never pops
                            val nearFade = ((camZ - EmbeddingGraphEngine.INTERIOR_NEAR_PLANE) / 0.12f).coerceIn(0f, 1f)
                            val farFade = (1.0f - (camZ - 0.45f) * 0.24f).coerceIn(0.30f, 1f)
                            val depthAlpha = farFade * nearFade
                            val nodeAlpha = when {
                                hasFocus -> (if (isHighlighted) 1f else 0.14f) * nearFade
                                searchActive -> (if (isHighlighted) 1f else 0.14f) * nearFade
                                else -> depthAlpha
                            }

                            val diameterDp = diameterDpVal.dp
                            val radiusPx = with(density) { (diameterDp / 2f).toPx() }
                            val ringColor = if (isFocused) primaryColor else resolveClusterColor(node.clusterId)

                            key("photo_${node.uri}") {
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                x = (sx - radiusPx).roundToInt(),
                                                y = (sy - radiusPx).roundToInt()
                                            )
                                        }
                                        .size(diameterDp)
                                        .graphicsLayer { alpha = nodeAlpha }
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = surfaceColor,
                                        border = BorderStroke(
                                            width = if (isFocused) 2.5.dp else 1.5.dp,
                                            color = if (isFocused || isHighlighted) ringColor else surfaceColor
                                        ),
                                        shadowElevation = if (isFocused) 4.dp else 0.dp,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        AsyncImage(
                                            model = remember(node.uri, context) {
                                                ThumbnailUtils.buildThumbnailRequest(context, node.uri)
                                            },
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Native Material 3 entity pills for non-photo knowledge nodes in Time-Depth mode
                if (layoutMode == ConstellationLayoutMode.TIME_DEPTH_GRAPH &&
                    spatialNodes.isNotEmpty() &&
                    canvasSize.width > 0 &&
                    canvasSize.height > 0
                ) {
                    val spatialProjectedById = remember(spatialNodes, scale, yawRad, pitchRad, canvasSize) {
                        val w = canvasSize.width.toFloat()
                        val h = canvasSize.height.toFloat()
                        val map = HashMap<String, ProjectedPoint3D>(spatialNodes.size)
                        for (sNode in spatialNodes) {
                            val proj = EmbeddingGraphEngine.project3D(
                                x = sNode.x,
                                y = sNode.y,
                                z = sNode.z,
                                yawRad = yawRad,
                                pitchRad = pitchRad,
                                scale = scale,
                                canvasWidth = w,
                                canvasHeight = h
                            )
                            if (proj.visible) map[sNode.id] = proj
                        }
                        map
                    }
                    if (spatialEdges.isNotEmpty()) {
                        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                            var drawn = 0
                            for (edge in spatialEdges) {
                                if (drawn >= 240) break
                                val p1 = spatialProjectedById[edge.sourceId] ?: continue
                                val p2 = spatialProjectedById[edge.targetId] ?: continue
                                val isHighlighted = focusedSpatialNodeId != null &&
                                    (edge.sourceId == focusedSpatialNodeId || edge.targetId == focusedSpatialNodeId)
                                drawLine(
                                    color = if (isHighlighted) primaryColor.copy(alpha = 0.65f)
                                    else outlineColor.copy(alpha = 0.22f),
                                    start = Offset(p1.screenX, p1.screenY),
                                    end = Offset(p2.screenX, p2.screenY),
                                    strokeWidth = if (isHighlighted) 2.2f else 1.1f
                                )
                                drawn++
                            }
                        }
                    }
                    val entityPills = remember(spatialNodes, spatialProjectedById, focusedSpatialNodeId, canvasSize) {
                        val w = canvasSize.width.toFloat()
                        val h = canvasSize.height.toFloat()
                        val candidates = ArrayList<Pair<com.amresalehin.emregallery.intelligence.graph.SpatialGraphNode, ProjectedPoint3D>>()
                        for (sNode in spatialNodes) {
                            if (sNode.kind == com.amresalehin.emregallery.intelligence.graph.GraphNodeKind.PHOTO) continue
                            val proj = spatialProjectedById[sNode.id] ?: continue
                            if (proj.screenX in 24f..(w - 24f) && proj.screenY in 24f..(h - 24f)) {
                                candidates.add(sNode to proj)
                            }
                        }
                        candidates.sortWith(
                            compareByDescending<Pair<com.amresalehin.emregallery.intelligence.graph.SpatialGraphNode, ProjectedPoint3D>> {
                                it.first.id == focusedSpatialNodeId
                            }.thenBy { it.second.depth }
                        )
                        // Screen-space declutter so non-photo pills never stack on top of each other
                        val kept = ArrayList<Pair<com.amresalehin.emregallery.intelligence.graph.SpatialGraphNode, ProjectedPoint3D>>(28)
                        val minDx = 84f * densityPxPerDp
                        val minDy = 30f * densityPxPerDp
                        for (cand in candidates) {
                            if (kept.size >= 28) break
                            val p = cand.second
                            val collides = kept.any { (_, existing) ->
                                abs(p.screenX - existing.screenX) < minDx && abs(p.screenY - existing.screenY) < minDy
                            }
                            if (!collides || cand.first.id == focusedSpatialNodeId) {
                                kept.add(cand)
                            }
                        }
                        kept
                    }
                    for ((sNode, proj) in entityPills) {
                        if (!proj.screenX.isFinite() || !proj.screenY.isFinite()) continue
                        val accent = when (sNode.kind) {
                            com.amresalehin.emregallery.intelligence.graph.GraphNodeKind.PERSON -> MaterialTheme.colorScheme.primary
                            com.amresalehin.emregallery.intelligence.graph.GraphNodeKind.LOCATION -> MaterialTheme.colorScheme.tertiary
                            com.amresalehin.emregallery.intelligence.graph.GraphNodeKind.DATE -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            ),
                            tonalElevation = 2.dp,
                            modifier = Modifier
                                .offset {
                                    androidx.compose.ui.unit.IntOffset(
                                        (proj.screenX - 40f).roundToInt(),
                                        (proj.screenY - 14f).roundToInt()
                                    )
                                }
                                .clip(CircleShape)
                                .clickable { onSelectSpatialNode(sNode) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                )
                                Text(
                                    text = sNode.label.take(18),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }

                // Minimal Top-Right Controls: Expand/Restore, Zoom In, Zoom Out
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .then(if (isExpanded) Modifier.statusBarsPadding() else Modifier)
                        .padding(top = 4.dp, end = 4.dp)
                ) {
                    IconButton(
                        onClick = onToggleExpanded,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("embedding_graph_expand_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = if (isExpanded) "Restore graph" else "Expand graph",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .size(21.dp)
                                .rotate(if (isExpanded) -90f else 90f)
                        )
                    }
                    if (!isCompact) {
                        IconButton(
                            onClick = onZoomIn,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Zoom in",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = onZoomOut,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Remove,
                                contentDescription = "Zoom out",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmbeddingMediaDrawerCard(
    items: List<MediaItem>,
    focusedItem: MediaItem?,
    selectedClusterId: Int?,
    searchQuery: String,
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSearchSubmit: () -> Unit,
    similarityByUri: Map<String, Float>,
    isExpanded: Boolean,
    groupBy: String,
    onGroupByChange: (String) -> Unit,
    onSetExpanded: (Boolean) -> Unit,
    onClearFocus: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val gridState = rememberLazyGridState()
    val scrollScope = rememberCoroutineScope()
    val latestOnSetExpanded by rememberUpdatedState(onSetExpanded)
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var groupMenuExpanded by remember { mutableStateOf(false) }

    val groupedSections = remember(items, groupBy) {
        groupMediaBy(items, groupBy)
    }
    val orderedItems = remember(groupedSections) {
        groupedSections.flatMap { it.items }
    }
    val scrollbarSections = remember(groupedSections) {
        buildGroupedFastScrollSections(
            groupedSections.map { group -> group.dayLabel.ifBlank { null } to group.items.size }
        )
    }
    val scrollbarPreviewSections = remember(groupedSections) {
        buildGroupedGridSortPreviewSections(
            groups = groupedSections.map { group -> group.dayLabel.ifBlank { null } to group.items },
            sortOrder = "date_taken_desc"
        )
    }

    LaunchedEffect(groupBy, focusedItem?.uri, selectedClusterId, searchQuery.trim()) {
        if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
            gridState.scrollToItem(0)
        }
    }

    val drawerPadH by animateDpAsState(
        targetValue = if (isExpanded) 0.dp else 16.dp,
        animationSpec = tween(220),
        label = "drawerCardPadH"
    )
    val drawerPadTop by animateDpAsState(
        targetValue = if (isExpanded) 0.dp else 6.dp,
        animationSpec = tween(220),
        label = "drawerCardPadTop"
    )
    val drawerPadBottom by animateDpAsState(
        targetValue = if (isExpanded) 0.dp else 12.dp,
        animationSpec = tween(220),
        label = "drawerCardPadBottom"
    )
    val drawerCorner by animateDpAsState(
        targetValue = if (isExpanded) 0.dp else 20.dp,
        animationSpec = tween(220),
        label = "drawerCardCorner"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(if (isExpanded) Modifier else Modifier.navigationBarsPadding())
            .padding(start = drawerPadH, end = drawerPadH, top = drawerPadTop, bottom = drawerPadBottom)
            .testTag("embedding_media_drawer_card"),
        shape = RoundedCornerShape(drawerCorner),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (isExpanded) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 0.dp else 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isExpanded) Modifier.statusBarsPadding() else Modifier)
        ) {
            // Drag handle bar (swipe up/down to expand or collapse)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var totalDragY = 0f
                        detectVerticalDragGestures(
                            onDragStart = { totalDragY = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                totalDragY += dragAmount
                            },
                            onDragEnd = {
                                if (totalDragY < -24f) {
                                    latestOnSetExpanded(true)
                                } else if (totalDragY > 24f) {
                                    latestOnSetExpanded(false)
                                }
                            }
                        )
                    }
                    .padding(top = 10.dp, bottom = if (isExpanded) 4.dp else 10.dp)
                    .testTag("embedding_drawer_expand_button")
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f))
                )
            }

            if (isExpanded) {
                // Expanded drawer top search bar with three-dot overflow menu for Group by options
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 4.dp,
                        shadowElevation = 8.dp,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("embedding_drawer_search_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { onSetExpanded(false) },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = "Collapse drawer",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = onQueryChange,
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (isSearching) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .size(16.dp)
                                )
                            } else if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = onClearQuery,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { groupMenuExpanded = true },
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("embedding_drawer_group_by_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.MoreVert,
                                        contentDescription = "Group by options",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                DropdownMenu(
                                    expanded = groupMenuExpanded,
                                    onDismissRequest = { groupMenuExpanded = false }
                                ) {
                                    CONSTELLATION_GROUP_BY_OPTIONS.forEach { (key, label) ->
                                        val selected = groupBy == key
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = label,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                                )
                                            },
                                            trailingIcon = if (selected) {
                                                {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                groupMenuExpanded = false
                                                onGroupByChange(key)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (focusedItem != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 12.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = focusedItem.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Surface(
                            onClick = { onOpenMedia(focusedItem, orderedItems.ifEmpty { items }) },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface
                        ) {
                            Text(
                                text = "Open",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                        IconButton(
                            onClick = onClearFocus,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear focus",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }

            if (items.isEmpty()) {
                Spacer(modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    LazyVerticalGrid(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = gridState,
                        columns = GridCells.Fixed(4),
                        contentPadding = PaddingValues(
                            start = 10.dp,
                            end = 10.dp,
                            bottom = if (isExpanded) 14.dp + navBarBottom else 14.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        groupedSections.forEach { section ->
                            if (section.dayLabel.isNotBlank()) {
                                item(
                                    key = "constellation_header_${section.dayKey}_${section.dayLabel}",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Text(
                                        text = section.dayLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, bottom = 4.dp, start = 2.dp).basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                            items(
                                items = section.items,
                                key = { "${section.dayKey}_${section.dayLabel}_${it.uri}" }
                            ) { item ->
                                val sim = similarityByUri[item.uri]
                                val isFocusedCard = focusedItem?.uri == item.uri
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .pointerInput(item.uri, orderedItems) {
                                            detectTapGestures(
                                                onTap = { onOpenMedia(item, orderedItems) }
                                            )
                                        }
                                ) {
                                    AsyncImage(
                                        model = remember(item.uri, context) {
                                            ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                                        },
                                        contentDescription = item.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (item.isVideo) {
                                        Surface(
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.55f),
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(18.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Outlined.PlayArrow,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (sim != null && !isFocusedCard) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color.Black.copy(alpha = 0.62f),
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(4.dp)
                                        ) {
                                            Text(
                                                text = "${(sim * 100f).roundToInt().coerceIn(1, 99)}%",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HomeFastGridScrollbar(
                        gridState = gridState,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = scrollbarSections,
                        previewSections = scrollbarPreviewSections
                    )

                    val showBackToTop by remember(gridState) {
                        derivedStateOf {
                            gridState.firstVisibleItemIndex > 4 ||
                                gridState.firstVisibleItemScrollOffset > 1200
                        }
                    }
                    CollectionBackToTopButton(
                        visible = showBackToTop,
                        bottomPadding = if (isExpanded) 12.dp + navBarBottom else 12.dp,
                        onClick = {
                            scrollScope.launch {
                                gridState.animateScrollToItem(0)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmbeddingEmptyState(
    modelInstalled: Boolean,
    profileName: String,
    isIndexing: Boolean,
    indexPercent: Int,
    isDownloading: Boolean,
    downloadPercent: Int,
    onStartIndexing: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (isDownloading || isIndexing) {
                    val pct = if (isDownloading) downloadPercent else indexPercent
                    LinearProgressIndicator(
                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Surface(
                        onClick = onStartIndexing,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface
                    ) {
                        Text(
                            text = if (modelInstalled) "Index" else "Download",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}