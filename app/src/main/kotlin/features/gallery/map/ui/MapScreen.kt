package com.amresalehin.emre.gallery.map

import android.content.Context
import android.location.Geocoder
import android.os.SystemClock
import java.util.Locale
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import android.provider.OpenableColumns
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.metadata.MetadataWriteEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.launch
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import com.amresalehin.emre.core.media.hasMediaLocationPermission
import com.amresalehin.emre.navigation.GalleryFloatingSnackbarHost
import com.amresalehin.emre.navigation.HomeSelectionTopBar
import com.amresalehin.emre.navigation.HomeSelectionToolbar

const val WORLD_VIEW_LAT_NORTH = 85.0511
const val WORLD_VIEW_LAT_SOUTH = -85.0511
const val WORLD_VIEW_LON_WEST = -180.0
const val WORLD_VIEW_LON_EAST = 180.0

const val MIN_MAP_ZOOM = 2.0
const val MAX_MAP_ZOOM = 19.0
const val DEFAULT_WORLD_ZOOM = 2.5
const val SINGLE_PHOTO_ZOOM = 15.0
const val CUSTOM_PLACE_MAX_FIT_ZOOM = 18.0

/** Center of the full-world view used when there is no saved camera. */
val WORLD_VIEW_CENTER = GeoPoint(0.0, 0.0)
val WORLD_VIEW_BOUNDS = BoundingBox(
    WORLD_VIEW_LAT_NORTH,
    WORLD_VIEW_LON_EAST,
    WORLD_VIEW_LAT_SOUTH,
    WORLD_VIEW_LON_WEST
)

private const val PHOTO_MAP_CAMERA_PREFERENCES = "photo_map_camera"
private const val CAMERA_LATITUDE_KEY = "latitude"
private const val CAMERA_LONGITUDE_KEY = "longitude"
private const val CAMERA_ZOOM_KEY = "zoom"

/** A camera snapshot saved independently of the photo-indexing lifecycle. */
internal data class SavedPhotoMapCamera(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double
)

internal fun loadSavedPhotoMapCamera(context: Context): SavedPhotoMapCamera? {
    val preferences = context.getSharedPreferences(
        PHOTO_MAP_CAMERA_PREFERENCES,
        Context.MODE_PRIVATE
    )
    val latitude = preferences.getString(CAMERA_LATITUDE_KEY, null)?.toDoubleOrNull()
        ?: return null
    val longitude = preferences.getString(CAMERA_LONGITUDE_KEY, null)?.toDoubleOrNull()
        ?: return null
    val zoom = preferences.getString(CAMERA_ZOOM_KEY, null)?.toDoubleOrNull()
        ?: return null

    if (!latitude.isFinite() || latitude !in -90.0..90.0) return null
    if (!longitude.isFinite() || longitude !in -180.0..180.0) return null
    if (!zoom.isFinite() || zoom <= 0.0 || zoom > 30.0) return null

    return SavedPhotoMapCamera(latitude, longitude, zoom)
}

internal fun persistPhotoMapCamera(context: Context, map: MapView) {
    runCatching {
        if (map.width <= 0 || map.height <= 0) return

        val center = map.mapCenter
        val zoom = map.zoomLevelDouble
        if (!center.latitude.isFinite() || !center.longitude.isFinite() ||
            !zoom.isFinite() || zoom <= 0.0
        ) return

        context.getSharedPreferences(PHOTO_MAP_CAMERA_PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(CAMERA_LATITUDE_KEY, center.latitude.toString())
            .putString(CAMERA_LONGITUDE_KEY, center.longitude.toString())
            .putString(CAMERA_ZOOM_KEY, zoom.toString())
            .apply()
    }
}

/**
 * Returns the default world overview zoom level.
 */
fun calculateWorldFitZoom(map: MapView): Double = DEFAULT_WORLD_ZOOM

/**
 * Frames the entire world, centered, so any geotagged media is visible at a glance.
 */
fun showWorldView(map: MapView, animated: Boolean = false) {
    map.minZoomLevel = MIN_MAP_ZOOM
    map.maxZoomLevel = MAX_MAP_ZOOM
    if (animated) {
        map.controller.animateTo(WORLD_VIEW_CENTER)
        map.controller.setZoom(DEFAULT_WORLD_ZOOM)
    } else {
        map.controller.setCenter(WORLD_VIEW_CENTER)
        map.controller.setZoom(DEFAULT_WORLD_ZOOM)
    }
    map.invalidate()
}

fun focusSinglePhoto(map: MapView, point: GeoPoint, animated: Boolean = true) {
    if (map.width <= 0 || map.height <= 0) {
        map.post { focusSinglePhoto(map, point, animated) }
        return
    }
    map.minZoomLevel = MIN_MAP_ZOOM
    map.maxZoomLevel = MAX_MAP_ZOOM
    if (animated) map.controller.animateTo(point) else map.controller.setCenter(point)
    map.controller.setZoom(SINGLE_PHOTO_ZOOM)
    map.invalidate()
}

/**
 * Computes the geographic bounding box of a list of coordinates with safety margins,
 * clamped strictly to valid Web Mercator world bounds.
 */
fun computeMediaBoundingBox(points: List<GeoPoint>): BoundingBox? {
    if (points.isEmpty()) return null
    if (points.size == 1) {
        val pt = points.first()
        return BoundingBox(
            (pt.latitude + 0.005).coerceAtMost(WORLD_VIEW_LAT_NORTH),
            (pt.longitude + 0.005).coerceAtMost(WORLD_VIEW_LON_EAST),
            (pt.latitude - 0.005).coerceAtLeast(WORLD_VIEW_LAT_SOUTH),
            (pt.longitude - 0.005).coerceAtLeast(WORLD_VIEW_LON_WEST)
        )
    }
    val north = points.maxOf { it.latitude }
    val south = points.minOf { it.latitude }
    val east = points.maxOf { it.longitude }
    val west = points.minOf { it.longitude }
    val latSpan = north - south
    val lonSpan = kotlin.math.abs(east - west)

    val latMargin = (latSpan * 0.02).coerceAtLeast(0.0001)
    val lonMargin = (lonSpan * 0.02).coerceAtLeast(0.0001)
    return BoundingBox(
        (north + latMargin).coerceAtMost(WORLD_VIEW_LAT_NORTH),
        (east + lonMargin).coerceAtMost(WORLD_VIEW_LON_EAST),
        (south - latMargin).coerceAtLeast(WORLD_VIEW_LAT_SOUTH),
        (west - lonMargin).coerceAtLeast(WORLD_VIEW_LON_WEST)
    )
}

/**
 * Computes a geographic bounding box framing a center and radius with visual margin.
 */
fun computeRadiusBoundingBox(latitude: Double, longitude: Double, radiusMeters: Double): BoundingBox {
    val safeRadius = if (radiusMeters.isFinite()) radiusMeters else 500.0
    val radiusWithMargin = (safeRadius * 1.35).coerceAtLeast(250.0)
    val latDelta = radiusWithMargin / 111_320.0
    val cosLat = kotlin.math.cos(Math.toRadians(latitude)).coerceAtLeast(0.1)
    val lonDelta = (radiusWithMargin / (111_320.0 * cosLat)).coerceAtMost(179.0)
    val normLon = CustomMapPlace.normalizeLongitude(longitude)
    val east = CustomMapPlace.normalizeLongitude(normLon + lonDelta)
    val west = CustomMapPlace.normalizeLongitude(normLon - lonDelta)
    return BoundingBox(
        (latitude + latDelta).coerceAtMost(WORLD_VIEW_LAT_NORTH),
        east,
        (latitude - latDelta).coerceAtLeast(WORLD_VIEW_LAT_SOUTH),
        west
    )
}

/**
 * Computes a geographic bounding box framing a custom place's center and geometry with visual margin,
 * preserving antimeridian crossings (west > east) instead of clamping at ±180°.
 */
fun computeCustomPlaceBoundingBox(place: CustomMapPlace): BoundingBox {
    val bounds = place.computeBounds()
    if (bounds != null) {
        val latSpan = (bounds.maxLat - bounds.minLat).coerceAtLeast(0.0)
        val lonSpan = if (!bounds.crossesAntimeridian) {
            (bounds.eastLon - bounds.westLon).coerceAtLeast(0.0)
        } else {
            ((180.0 - bounds.westLon) + (bounds.eastLon + 180.0)).coerceAtLeast(0.0)
        }
        val latPad = (latSpan * 0.25).coerceAtLeast(0.0015)
        val lonPad = (lonSpan * 0.25).coerceAtLeast(0.0015).coerceAtMost(60.0)
        val east = if (lonSpan + 2.0 * lonPad >= 359.0) {
            WORLD_VIEW_LON_EAST
        } else {
            CustomMapPlace.normalizeLongitude(bounds.eastLon + lonPad)
        }
        val west = if (lonSpan + 2.0 * lonPad >= 359.0) {
            WORLD_VIEW_LON_WEST
        } else {
            CustomMapPlace.normalizeLongitude(bounds.westLon - lonPad)
        }
        return BoundingBox(
            (bounds.maxLat + latPad).coerceAtMost(WORLD_VIEW_LAT_NORTH),
            east,
            (bounds.minLat - latPad).coerceAtLeast(WORLD_VIEW_LAT_SOUTH),
            west
        )
    }
    return computeRadiusBoundingBox(place.latitude, place.longitude, place.radiusMeters)
}

/**
 * Fits the given bounding box on the map with standard edge padding and predictable zoom limits.
 */
fun fitBounds(
    map: MapView,
    bounds: BoundingBox,
    animated: Boolean = true,
    paddingDp: Int = 48,
    maxZoom: Double = SINGLE_PHOTO_ZOOM
) {
    if (map.width <= 0 || map.height <= 0) {
        map.post { fitBounds(map, bounds, animated, paddingDp, maxZoom) }
        return
    }
    val density = map.context.resources.displayMetrics.density
    val standardPaddingPx = (paddingDp * density).toInt()
    val maxPaddingX = (map.width * 0.2f).toInt()
    val maxPaddingY = (map.height * 0.2f).toInt()
    val paddingPx = minOf(standardPaddingPx, maxPaddingX, maxPaddingY).coerceAtLeast(16)

    runCatching {
        map.minZoomLevel = MIN_MAP_ZOOM
        map.maxZoomLevel = MAX_MAP_ZOOM
        map.zoomToBoundingBox(
            bounds,
            animated,
            paddingPx,
            maxZoom.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM),
            null
        )
        map.invalidate()
    }
}

/**
 * Fits a list of coordinates on the map.
 * When empty, falls back to the full world view.
 */
fun fitPointsToMap(
    map: MapView,
    points: List<GeoPoint>,
    animated: Boolean = true,
    paddingDp: Int = 48
) {
    if (points.isEmpty()) {
        showWorldView(map, animated)
        return
    }
    if (points.size == 1) {
        focusSinglePhoto(map, points.first(), animated)
        return
    }
    val bounds = computeMediaBoundingBox(points)
    if (bounds != null) {
        fitBounds(map, bounds, animated, paddingDp)
    } else {
        showWorldView(map, animated)
    }
}

@Composable
fun PhotoMapScreen(
    media: List<MediaItem>,
    focusItem: MediaItem? = null,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onShareSelected: (List<MediaItem>) -> Unit = {},
    onMoveSelectedToLocked: (List<MediaItem>) -> Unit = {},
    onMoveSelectedToBin: (List<MediaItem>) -> Unit = {},
    onAddSelectedToAlbum: (List<MediaItem>) -> Unit = {},
    viewModel: PhotoMapViewModel = viewModel()
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable { mutableStateOf(PhotoMapTab.EXPLORE) }
    val aiBatchState by AiLocationEstimationManager.batchState.collectAsStateWithLifecycle()
    var isDrawerExpanded by rememberSaveable { mutableStateOf(false) }
    var drawerHeightFraction by rememberSaveable { mutableStateOf(0.46f) }
    var isDraggingDrawer by remember { mutableStateOf(false) }
    LaunchedEffect(isDrawerExpanded) {
        if (!isDraggingDrawer) {
            if (isDrawerExpanded && drawerHeightFraction < 0.92f) {
                drawerHeightFraction = 1f
            } else if (!isDrawerExpanded && drawerHeightFraction >= 0.92f) {
                drawerHeightFraction = 0.46f
            }
        }
    }
    var selectedMediaUris by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(selectedTab) {
        if (selectedMediaUris.isNotEmpty()) {
            selectedMediaUris = emptySet()
        }
    }
    LaunchedEffect(media) {
        if (selectedMediaUris.isNotEmpty()) {
            val validUris = media.mapTo(HashSet()) { it.uri }
            val pruned = selectedMediaUris.filterTo(LinkedHashSet()) { it in validUris }
            if (pruned.size != selectedMediaUris.size) {
                selectedMediaUris = pruned
            }
        }
    }

    val locationPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) viewModel.rescanMedia(media)
    }

    val timelineSession by TimelineImportManager.state.collectAsStateWithLifecycle()
    val timelineFileName = timelineSession.fileName
    val timelineCachePath = timelineSession.cachePath
    val timelineLoading = timelineSession.isLoading
    val timelineApplying = timelineSession.isApplying
    val timelineReconstructingPolylines = timelineSession.isReconstructingPolylines
    val timelineError = timelineSession.error
    val timelineSizeWarning = timelineSession.sizeWarning
    val timelineSummary = timelineSession.summary
    val timelineReport = timelineSession.report
    val timelineUseFileTime = timelineSession.useFileTime
    val timelineAllowBoundary = timelineSession.allowBoundary
    val timelineClockOffsetMinutes = timelineSession.clockOffsetMinutes
    val timelineSelectedDeviceTag = timelineSession.selectedDeviceTag
    val trajectorySegments = timelineSession.trajectorySegments
    val trajectoryVisits = timelineSession.trajectoryVisits

    // Map reference is declared before effects that fit trajectory points.
    var mapRef by remember { mutableStateOf<MapView?>(null) }

    LaunchedEffect(context) {
        TimelineGeotagSettings.ensureLoaded(context)
    }
    val timelinePrefs by TimelineGeotagSettings.state.collectAsStateWithLifecycle()
    val timelineMaxAccuracyMeters = timelinePrefs.maxAccuracyMeters
    val timelineApplyTarget = remember(timelinePrefs.applyTargetKey) {
        TimelineApplyTarget.entries.firstOrNull { it.name == timelinePrefs.applyTargetKey }
            ?: TimelineApplyTarget.MAP_ONLY
    }
    var timelineMediaScope by remember { mutableStateOf(TimelineMediaScope.ALL) }
    var timelineSelectedFolders by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hasCustomizedTimelineFolders by remember { mutableStateOf(false) }
    var timelineExcludedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var timelineMaxGapMinutes by rememberSaveable { mutableIntStateOf(120) }
    var timelinePlaceNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var showAiEstimatedOnMap by rememberSaveable { mutableStateOf(true) }
    var showTimelineEstimatedOnMap by rememberSaveable { mutableStateOf(true) }
    var showTimelinePathOnMap by rememberSaveable { mutableStateOf(true) }
    var activeTrajectoryOverlays by remember { mutableStateOf<List<Overlay>>(emptyList()) }
    var activeTimelineScrubOverlays by remember { mutableStateOf<List<Overlay>>(emptyList()) }
    var activeEstimatedOverlays by remember { mutableStateOf<List<Overlay>>(emptyList()) }

    val timelineDaySummaries = remember(trajectorySegments, trajectoryVisits, media, uiState.customPlaces) {
        buildTimelineDaySummaries(
            segments = trajectorySegments,
            visits = trajectoryVisits,
            media = media,
            customPlaces = uiState.customPlaces
        )
    }
    var selectedTimelineDayKey by rememberSaveable { mutableStateOf<String?>(null) }
    var timelineDayInitialized by remember { mutableStateOf(false) }
    var selectedTimelineSegmentStartMs by remember { mutableStateOf<Long?>(null) }
    var selectedTimelineVisitStartMs by remember { mutableStateOf<Long?>(null) }
    var timelineScrubTimestampMs by remember { mutableStateOf<Long?>(null) }
    var timelineJourneyFocusNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(timelineDaySummaries) {
        if (timelineDaySummaries.isEmpty()) {
            timelineDayInitialized = false
            selectedTimelineDayKey = null
            selectedTimelineSegmentStartMs = null
            selectedTimelineVisitStartMs = null
            timelineScrubTimestampMs = null
        } else if (!timelineDayInitialized || (selectedTimelineDayKey != null && timelineDaySummaries.none { it.dayKey == selectedTimelineDayKey })) {
            selectedTimelineDayKey = timelineDaySummaries.last().dayKey
            timelineDayInitialized = true
        }
    }

    val activeTimelineDay = remember(timelineDaySummaries, selectedTimelineDayKey) {
        selectedTimelineDayKey?.let { key -> timelineDaySummaries.firstOrNull { it.dayKey == key } }
    }

    val mediaByUri = remember(media) { media.associateBy { it.uri } }
    val mapOnlyEstimatedMedia = remember(timelineSession.mapOnlyPins, mediaByUri) {
        timelineSession.mapOnlyPins.mapNotNull { est ->
            val item = mediaByUri[est.id] ?: return@mapNotNull null
            item to est.toGeoPoint()
        }
    }

    // Restore persisted Timeline session first, then sweep any orphaned legacy temp files in cacheDir
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            TimelineImportManager.ensureRestoredBlocking(context)
            TrajectoryLocationEstimator.cleanupOrphanedCacheFiles(
                context,
                keepPath = TimelineImportManager.state.value.cachePath
            )
        }
    }

    // Sync matched folder filters once per estimation report (waiting until media is loaded on cold start)
    var syncedFoldersForReport by remember { mutableStateOf<TrajectoryEstimationReport?>(null) }
    LaunchedEffect(timelineReport, mediaByUri.size) {
        val report = timelineReport
        if (report == null) {
            syncedFoldersForReport = null
        } else if (report.success && mediaByUri.isNotEmpty() && syncedFoldersForReport !== report) {
            syncedFoldersForReport = report
            timelineExcludedIds = emptySet()
            timelinePlaceNames = emptyMap()
            if (!hasCustomizedTimelineFolders) {
                val matchedFolders = report.estimates.mapNotNullTo(LinkedHashSet()) { est ->
                    mediaByUri[est.id]?.let { normalizeTimelineFolder(it.relativePath) }
                }
                timelineSelectedFolders = matchedFolders
            }
        }
    }

    // Fit map & notify when background trajectory polyline reconstruction completes
    LaunchedEffect(timelineSession.completedPolylineCount) {
        val segCount = timelineSession.completedPolylineCount ?: return@LaunchedEffect
        TimelineImportManager.consumeCompletedPolylineEvent()
        timelineJourneyFocusNonce += 1
        val focusDay = activeTimelineDay ?: timelineDaySummaries.lastOrNull()
        val focusPoints = if (focusDay != null) {
            focusDay.segments.flatMap { seg -> seg.points.map { it.toGeoPoint() } } +
                focusDay.visits.map { it.toGeoPoint() }
        } else {
            trajectorySegments.flatMap { seg -> seg.points.map { it.toGeoPoint() } } +
                trajectoryVisits.map { it.toGeoPoint() }
        }
        if (focusPoints.isNotEmpty()) {
            mapRef?.let { map -> fitPointsToMap(map, focusPoints, animated = true) }
        }
        val visitNote = if (trajectoryVisits.isNotEmpty()) " & ${trajectoryVisits.size} stop(s)" else ""
        snackbarHostState.showSnackbar(
            message = "Showing $segCount trip(s)$visitNote on map",
            duration = SnackbarDuration.Short
        )
    }

    // Handle background batch GPS apply completion (even if user left the Map screen and came back)
    LaunchedEffect(timelineSession.completedApplyEvent) {
        val completed = timelineSession.completedApplyEvent ?: return@LaunchedEffect
        val applySummary = completed.summary
        TimelineImportManager.consumeCompletedApplyEvent()
        val appliedSet = applySummary.appliedUris.toHashSet()
        val unresolvedCount = applySummary.needsC2paUris.size +
            applySummary.needsPermissionUris.size +
            applySummary.failedReasons.size
        if (appliedSet.isNotEmpty()) {
            TimelineImportManager.removeMapOnlyPins(context, appliedSet)
            viewModel.rescanMedia(media)
        }
        val msg = buildString {
            append("Applied GPS (${completed.targetLabel}) to ${applySummary.appliedCount} item(s)")
            if (applySummary.needsC2paUris.isNotEmpty()) {
                append(" · ${applySummary.needsC2paUris.size} C2PA skipped")
            }
            if (applySummary.needsPermissionUris.isNotEmpty()) {
                append(" · ${applySummary.needsPermissionUris.size} need write permission")
            }
            if (applySummary.failedReasons.isNotEmpty()) {
                append(" · ${applySummary.failedReasons.size} skipped/failed")
            }
        }
        val res = snackbarHostState.showSnackbar(
            message = msg,
            actionLabel = if (applySummary.appliedCount > 0) "Undo" else null,
            duration = SnackbarDuration.Long
        )
        if (res == SnackbarResult.ActionPerformed && applySummary.appliedCount > 0) {
            val reverted = withContext(Dispatchers.IO) {
                MetadataWriteEngine.revertBatch(context, applySummary.batchId, mediaByUri)
            }
            if (reverted > 0) {
                viewModel.rescanMedia(media)
                snackbarHostState.showSnackbar(
                    message = "Reverted GPS on $reverted item(s)",
                    duration = SnackbarDuration.Short
                )
            }
        }
    }

    fun runTimelineEstimation(
        useFileTime: Boolean = timelineUseFileTime,
        allowBoundary: Boolean = timelineAllowBoundary,
        manualOffsetMinutes: Int? = timelineClockOffsetMinutes,
        deviceTag: String? = timelineSelectedDeviceTag,
        includedFolders: Set<String>? = if (hasCustomizedTimelineFolders) timelineSelectedFolders else null
    ) {
        TimelineImportManager.rerunEstimation(
            context = context,
            media = media,
            useFileTime = useFileTime,
            allowBoundary = allowBoundary,
            manualOffsetMinutes = manualOffsetMinutes,
            deviceTag = deviceTag,
            includedFolders = includedFolders
        )
    }

    val timelinePickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        selectedTab = PhotoMapTab.TIMELINE
        TimelineImportManager.startImportFromUri(
            context = context,
            uri = uri,
            media = media,
            includedFolders = if (hasCustomizedTimelineFolders) timelineSelectedFolders else null
        )
    }

    val launchTimelinePicker: () -> Unit = {
        timelinePickerLauncher.launch(
            arrayOf(
                "application/json",
                "application/zip",
                "application/gpx+xml",
                "application/xml",
                "text/xml",
                "text/plain",
                "*/*"
            )
        )
    }

    val launchGpxPicker: () -> Unit = {
        timelinePickerLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*"))
    }

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
            !hasMediaLocationPermission(context)
        ) {
            locationPermLauncher.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }

    val screenDensity = LocalDensity.current.density
    var placeEditor by rememberSaveable(stateSaver = CustomPlaceEditorStateSaver) {
        mutableStateOf<CustomPlaceEditorState?>(null)
    }
    var showDiscardEditorDialog by remember { mutableStateOf(false) }
    var showDeleteTimelineDialog by remember { mutableStateOf(false) }
    var deleteVaultJournalsOnClear by remember { mutableStateOf(true) }
    var editorAreaLabel by remember { mutableStateOf<String?>(null) }
    var activePlaceOverlays by remember { mutableStateOf<List<Overlay>>(emptyList()) }
    // Prevents programmatic map animations from overwriting the editor's pin coordinates;
    // stays latched until the user physically touches the map or animation completes.
    val suppressCameraSyncUntilMs = remember { longArrayOf(0L) }
    val programmaticCameraMove = remember { booleanArrayOf(false) }

    fun suppressCameraSyncFor(durationMs: Long = 1_500L) {
        programmaticCameraMove[0] = true
        suppressCameraSyncUntilMs[0] = SystemClock.uptimeMillis() + durationMs
    }

    fun requestCloseEditor() {
        val current = placeEditor
        if (current != null && current.hasUnsavedChanges) {
            showDiscardEditorDialog = true
        } else {
            placeEditor = null
        }
    }

    // Draw ALL saved custom places (with focused place emphasized), name+count labels,
    // plus the active editor preview and interactive screen-pixel vertex handles.
    val editingPlaceId = placeEditor?.editingPlaceId
    val overlayPlace = placeEditor?.toPreviewPlace()
    val overlayShape = placeEditor?.shape
    val overlayVertices = placeEditor?.vertices.orEmpty()
    val isEditorOverlay = placeEditor != null
    val savedPlaceItems = uiState.customPlaceItems
    val focusedPlaceId = uiState.focusedCustomPlaceId

    LaunchedEffect(
        mapRef,
        selectedTab,
        savedPlaceItems,
        focusedPlaceId,
        editingPlaceId,
        overlayPlace,
        overlayShape,
        overlayVertices,
        isEditorOverlay
    ) {
        val map = mapRef ?: return@LaunchedEffect
        activePlaceOverlays.forEach { map.overlays.remove(it) }
        if (selectedTab == PhotoMapTab.TIMELINE && !isEditorOverlay) {
            activePlaceOverlays = emptyList()
            map.invalidate()
            return@LaunchedEffect
        }
        val createdOverlays = ArrayList<Overlay>()

        fun addPlaceShapeOverlay(
            place: CustomMapPlace,
            shape: CustomPlaceShape,
            verts: List<PlaceVertex>,
            fillColor: Int,
            strokeColor: Int,
            strokeWidth: Float,
            clickable: Boolean
        ) {
            val clickHandler: Polygon.OnClickListener = Polygon.OnClickListener { _, _, _ ->
                if (clickable) {
                    viewModel.openPlaceAlbum(place.id)
                    suppressCameraSyncFor(1_500L)
                    fitBounds(
                        map = map,
                        bounds = computeCustomPlaceBoundingBox(place),
                        animated = true,
                        maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                    )
                    true
                } else {
                    false
                }
            }
            when (shape) {
                CustomPlaceShape.CIRCLE -> {
                    val center = GeoPoint(place.latitude, place.longitude)
                    val polygon = Polygon(map).apply {
                        points = Polygon.pointsAsCircle(center, place.radiusMeters)
                        fillPaint.color = fillColor
                        outlinePaint.color = strokeColor
                        outlinePaint.strokeWidth = strokeWidth
                        title = place.name
                        setOnClickListener(clickHandler)
                    }
                    createdOverlays.add(polygon)
                }
                CustomPlaceShape.BOX -> {
                    if (verts.size >= 2) {
                        val boundary = place.resolvedBoundaryVertices()
                            .map { GeoPoint(it.latitude, it.longitude) }
                        if (boundary.size >= 3) {
                            val polygon = Polygon(map).apply {
                                points = boundary
                                fillPaint.color = fillColor
                                outlinePaint.color = strokeColor
                                outlinePaint.strokeWidth = strokeWidth
                                title = place.name
                                setOnClickListener(clickHandler)
                            }
                            createdOverlays.add(polygon)
                        }
                    }
                }
                CustomPlaceShape.POLYGON -> {
                    if (verts.size >= 3) {
                        val polygon = Polygon(map).apply {
                            points = verts.map { GeoPoint(it.latitude, it.longitude) }
                            fillPaint.color = fillColor
                            outlinePaint.color = strokeColor
                            outlinePaint.strokeWidth = strokeWidth
                            title = place.name
                            setOnClickListener(clickHandler)
                        }
                        createdOverlays.add(polygon)
                    } else if (verts.size == 2) {
                        val line = Polyline(map).apply {
                            setPoints(verts.map { GeoPoint(it.latitude, it.longitude) })
                            outlinePaint.color = strokeColor
                            outlinePaint.strokeWidth = strokeWidth
                            infoWindow = null
                            setOnClickListener { _, _, _ -> false }
                        }
                        createdOverlays.add(line)
                    }
                }
            }
        }

        // 1. Render all saved custom places (unfocused subtle, focused emphasized)
        for (item in savedPlaceItems) {
            val saved = item.customPlace ?: continue
            if (isEditorOverlay && saved.id == editingPlaceId) continue
            val isFocused = saved.id == focusedPlaceId && !isEditorOverlay
            addPlaceShapeOverlay(
                place = saved,
                shape = saved.effectiveShape,
                verts = saved.vertices,
                fillColor = if (isFocused) android.graphics.Color.argb(44, 33, 150, 243) else android.graphics.Color.argb(20, 33, 150, 243),
                strokeColor = if (isFocused) android.graphics.Color.argb(220, 25, 118, 210) else android.graphics.Color.argb(135, 33, 150, 243),
                strokeWidth = if (isFocused) 4.0f else 2.2f,
                clickable = !isEditorOverlay
            )
        }

        // 2. Name + count pill labels for saved places
        val visibleLabelItems = if (isEditorOverlay && editingPlaceId != null) {
            savedPlaceItems.filterNot { it.customPlace?.id == editingPlaceId }
        } else {
            savedPlaceItems
        }
        if (visibleLabelItems.isNotEmpty()) {
            createdOverlays.add(
                CustomPlaceLabelsOverlay(
                    density = screenDensity,
                    items = visibleLabelItems,
                    focusedPlaceId = if (isEditorOverlay) null else focusedPlaceId,
                    interactive = !isEditorOverlay,
                    onTapPlace = { tapped ->
                        viewModel.openPlaceAlbum(tapped.id)
                        suppressCameraSyncFor(1_500L)
                        fitBounds(
                            map = map,
                            bounds = computeCustomPlaceBoundingBox(tapped),
                            animated = true,
                            maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                        )
                    }
                )
            )
        }

        // 3. Active editor preview + interactive screen-pixel vertex handles
        if (isEditorOverlay && overlayPlace != null && overlayShape != null) {
            addPlaceShapeOverlay(
                place = overlayPlace,
                shape = overlayShape,
                verts = overlayVertices,
                fillColor = android.graphics.Color.argb(50, 33, 150, 243),
                strokeColor = android.graphics.Color.argb(240, 25, 118, 210),
                strokeWidth = 4.5f,
                clickable = false
            )

            if (overlayShape != CustomPlaceShape.CIRCLE && overlayVertices.isNotEmpty()) {
                createdOverlays.add(
                    InteractiveVertexHandlesOverlay(
                        density = screenDensity,
                        shape = overlayShape,
                        vertices = overlayVertices,
                        onDragStart = {
                            placeEditor = placeEditor?.let { cur ->
                                cur.copy(undoHistory = cur.pushUndoSnapshot())
                            }
                        },
                        onDragMove = { index, newPt ->
                            placeEditor = placeEditor?.moveVertex(index, newPt, recordUndo = false)
                        },
                        onDragEnd = {},
                        onInsertMidpoint = { afterIndex, newPt ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            placeEditor = placeEditor?.insertPolygonVertex(afterIndex, newPt)
                        },
                        onDeleteVertex = { index ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            placeEditor = placeEditor?.deleteVertex(index)
                        }
                    )
                )
            }
        }

        createdOverlays.forEach { map.overlays.add(it) }
        activePlaceOverlays = createdOverlays
        map.invalidate()
    }

    LaunchedEffect(
        mapRef,
        trajectorySegments,
        trajectoryVisits,
        activeTimelineDay,
        selectedTimelineSegmentStartMs,
        selectedTimelineVisitStartMs,
        showTimelinePathOnMap
    ) {
        val map = mapRef ?: return@LaunchedEffect
        activeTrajectoryOverlays.forEach { map.overlays.remove(it) }
        if (!showTimelinePathOnMap) {
            activeTrajectoryOverlays = emptyList()
            map.invalidate()
            return@LaunchedEffect
        }
        val visibleSegments = activeTimelineDay?.segments ?: trajectorySegments
        val visibleVisits = activeTimelineDay?.visits ?: trajectoryVisits
        val dayKeyBySegStart = timelineDaySummaries.flatMap { day ->
            day.segments.map { it.startTimestampMs to day.dayKey }
        }.toMap()
        val dayKeyByVisitStart = timelineDaySummaries.flatMap { day ->
            day.visits.map { it.startTimestampMs to day.dayKey }
        }.toMap()
        val hasSelection = selectedTimelineSegmentStartMs != null || selectedTimelineVisitStartMs != null
        val createdOverlays = ArrayList<Overlay>()

        visibleSegments.forEach { segment ->
            if (segment.points.size >= 2) {
                // Split polyline at antimeridian (+/-180 deg) crossings so trans-Pacific
                // segments never draw a wrap-around glitch line across the world map.
                val subRuns = ArrayList<MutableList<GeoPoint>>()
                var currentRun = mutableListOf(segment.points.first().toGeoPoint())
                for (idx in 1 until segment.points.size) {
                    val prev = segment.points[idx - 1]
                    val cur = segment.points[idx]
                    if (kotlin.math.abs(cur.longitude - prev.longitude) > 180.0) {
                        if (currentRun.size >= 2) subRuns.add(currentRun)
                        currentRun = mutableListOf(cur.toGeoPoint())
                    } else {
                        currentRun.add(cur.toGeoPoint())
                    }
                }
                if (currentRun.size >= 2) subRuns.add(currentRun)

                val isSelectedSeg = selectedTimelineSegmentStartMs == segment.startTimestampMs
                val baseColor = timelineActivityColorArgb(segment.activityMode)
                val effectiveColor = if (hasSelection && !isSelectedSeg) {
                    android.graphics.Color.argb(
                        115,
                        android.graphics.Color.red(baseColor),
                        android.graphics.Color.green(baseColor),
                        android.graphics.Color.blue(baseColor)
                    )
                } else {
                    baseColor
                }

                subRuns.forEach { runPts ->
                    // Contrast casing halo so routes pop cleanly on both Standard and Satellite imagery
                    val haloLine = Polyline(map).apply {
                        setPoints(runPts)
                        outlinePaint.color = if (hasSelection && !isSelectedSeg) {
                            android.graphics.Color.argb(120, 255, 255, 255)
                        } else {
                            android.graphics.Color.argb(230, 255, 255, 255)
                        }
                        outlinePaint.strokeWidth = if (isSelectedSeg) 16f else 10.5f
                        outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                        outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
                        infoWindow = null
                        setOnClickListener { _, _, _ -> false }
                    }
                    val polyline = Polyline(map).apply {
                        setPoints(runPts)
                        outlinePaint.color = effectiveColor
                        outlinePaint.strokeWidth = if (isSelectedSeg) 11f else 6.5f
                        outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                        outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
                        infoWindow = null
                        setOnClickListener { _, _, _ ->
                            dayKeyBySegStart[segment.startTimestampMs]?.let { selectedTimelineDayKey = it }
                            selectedTimelineSegmentStartMs = segment.startTimestampMs
                            selectedTimelineVisitStartMs = null
                            timelineScrubTimestampMs = null
                            selectedTab = PhotoMapTab.TIMELINE
                            timelineJourneyFocusNonce += 1
                            fitPointsToMap(map, segment.points.map { it.toGeoPoint() }, animated = true)
                            true
                        }
                    }
                    createdOverlays.add(haloLine)
                    createdOverlays.add(polyline)
                }
            }
        }

        // Clickable double-ring Visit stop anchors (outer accuracy envelope + crisp inner pin core)
        visibleVisits.forEach { visit ->
            val isSelectedVisit = selectedTimelineVisitStartMs == visit.startTimestampMs
            val centerPt = visit.toGeoPoint()
            val radiusM = visit.accuracyMeters.coerceIn(22.0, 110.0)
            val onVisitClick: Polygon.OnClickListener = Polygon.OnClickListener { _, _, _ ->
                dayKeyByVisitStart[visit.startTimestampMs]?.let { selectedTimelineDayKey = it }
                selectedTimelineVisitStartMs = visit.startTimestampMs
                selectedTimelineSegmentStartMs = null
                timelineScrubTimestampMs = null
                selectedTab = PhotoMapTab.TIMELINE
                timelineJourneyFocusNonce += 1
                fitBounds(
                    map = map,
                    bounds = computeRadiusBoundingBox(visit.latitude, visit.longitude, radiusM.coerceAtLeast(140.0)),
                    animated = true,
                    maxZoom = 17.5
                )
                true
            }
            val stopRing = Polygon(map).apply {
                points = Polygon.pointsAsCircle(centerPt, radiusM)
                fillPaint.color = if (isSelectedVisit) {
                    android.graphics.Color.argb(95, 26, 115, 232)
                } else if (visit.isInferred) {
                    android.graphics.Color.argb(55, 97, 97, 97)
                } else {
                    android.graphics.Color.argb(65, 24, 24, 24)
                }
                outlinePaint.color = if (isSelectedVisit) {
                    android.graphics.Color.argb(255, 26, 115, 232)
                } else {
                    android.graphics.Color.argb(235, 255, 255, 255)
                }
                outlinePaint.strokeWidth = if (isSelectedVisit) 5f else 3.5f
                infoWindow = null
                setOnClickListener(onVisitClick)
            }
            val stopCore = Polygon(map).apply {
                points = Polygon.pointsAsCircle(centerPt, (radiusM * 0.28).coerceIn(8.0, 24.0))
                fillPaint.color = if (isSelectedVisit) {
                    android.graphics.Color.argb(255, 26, 115, 232)
                } else {
                    android.graphics.Color.argb(245, 28, 28, 28)
                }
                outlinePaint.color = android.graphics.Color.argb(255, 255, 255, 255)
                outlinePaint.strokeWidth = 3f
                infoWindow = null
                setOnClickListener(onVisitClick)
            }
            createdOverlays.add(stopRing)
            createdOverlays.add(stopCore)
        }

        createdOverlays.forEach { map.overlays.add(0, it) }
        activeTrajectoryOverlays = createdOverlays
        map.invalidate()
    }

    // Live interactive scrubber / route replay marker gliding along the active day's IMM-RTS path
    LaunchedEffect(mapRef, activeTimelineDay, timelineScrubTimestampMs, showTimelinePathOnMap) {
        val map = mapRef ?: return@LaunchedEffect
        activeTimelineScrubOverlays.forEach { map.overlays.remove(it) }
        val day = activeTimelineDay
        val ts = timelineScrubTimestampMs
        if (!showTimelinePathOnMap || day == null || ts == null) {
            activeTimelineScrubOverlays = emptyList()
            map.invalidate()
            return@LaunchedEffect
        }
        val playbackPt = interpolateTimelineAtTimestamp(day, ts)
        if (playbackPt == null) {
            activeTimelineScrubOverlays = emptyList()
            map.invalidate()
            return@LaunchedEffect
        }
        val geo = playbackPt.toGeoPoint()
        val halo = Polygon(map).apply {
            points = Polygon.pointsAsCircle(geo, 48.0)
            fillPaint.color = android.graphics.Color.argb(85, 26, 115, 232)
            outlinePaint.color = android.graphics.Color.argb(255, 255, 255, 255)
            outlinePaint.strokeWidth = 4.5f
            infoWindow = null
            setOnClickListener { _, _, _ -> false }
        }
        val core = Polygon(map).apply {
            points = Polygon.pointsAsCircle(geo, 16.0)
            fillPaint.color = android.graphics.Color.argb(255, 26, 115, 232)
            outlinePaint.color = android.graphics.Color.argb(255, 255, 255, 255)
            outlinePaint.strokeWidth = 3f
            infoWindow = null
            setOnClickListener { _, _, _ -> false }
        }
        map.overlays.add(halo)
        map.overlays.add(core)
        activeTimelineScrubOverlays = listOf(halo, core)
        // Keep the live replay marker comfortably inside the current map viewport
        val bb = map.boundingBox
        if (bb != null && !bb.contains(geo)) {
            map.controller.animateTo(geo)
        }
        map.invalidate()
    }

    // Render map-only estimated pins as distinct amber accuracy rings so they are never confused with camera GPS
    LaunchedEffect(mapRef, mapOnlyEstimatedMedia, timelineSession.mapOnlyPins, showTimelineEstimatedOnMap) {
        val map = mapRef ?: return@LaunchedEffect
        activeEstimatedOverlays.forEach { map.overlays.remove(it) }
        if (!showTimelineEstimatedOnMap) {
            activeEstimatedOverlays = emptyList()
            map.invalidate()
            return@LaunchedEffect
        }
        val createdMarkers = ArrayList<Overlay>()
        val pinById = timelineSession.mapOnlyPins.associateBy { it.id }
        mapOnlyEstimatedMedia.forEach { (item, pt) ->
            val estAcc = pinById[item.uri]?.accuracyMeters?.takeIf { it.isFinite() && it > 0.0 }
            val radiusMeters = (estAcc ?: 35.0).coerceIn(18.0, 400.0)
            val accLabel = estAcc?.let { " ±${it.toInt()}m" }.orEmpty()
            val ring = Polygon(map).apply {
                points = Polygon.pointsAsCircle(pt, radiusMeters)
                fillPaint.color = android.graphics.Color.argb(95, 255, 160, 0)
                outlinePaint.color = android.graphics.Color.argb(240, 230, 81, 0)
                outlinePaint.strokeWidth = 3.5f
                title = "${item.name} (Estimated$accLabel)"
                setOnClickListener { _, _, _ -> false }
            }
            createdMarkers.add(ring)
        }
        createdMarkers.forEach { map.overlays.add(it) }
        activeEstimatedOverlays = createdMarkers
        map.invalidate()
    }

    // Resolve a friendly geographic area name for the live editor pin/centroid (debounced while panning).
    LaunchedEffect(placeEditor?.latitude, placeEditor?.longitude, placeEditor?.vertices) {
        val editor = placeEditor
        if (editor == null) {
            editorAreaLabel = null
            return@LaunchedEffect
        }
        delay(150L)
        editorAreaLabel = viewModel.getAreaDisplayName(editor.center)
    }

    val editorMatchingItemCount = remember(
        uiState.filteredLocatedMedia,
        mapOnlyEstimatedMedia,
        placeEditor?.latitude,
        placeEditor?.longitude,
        placeEditor?.radiusMeters,
        placeEditor?.shape,
        placeEditor?.vertices
    ) {
        val editor = placeEditor ?: return@remember 0
        if (!editor.hasValidGeometry) return@remember 0
        val preview = editor.toPreviewPlace()
        countMediaInCustomPlace(uiState.filteredLocatedMedia, preview) +
            countMediaInCustomPlace(mapOnlyEstimatedMedia, preview)
    }

    var lastFocusedUri by remember { mutableStateOf<String?>(null) }

    // Map GPS indexing continues in the background via PhotoMapBackgroundIndexer.
    LaunchedEffect(viewModel, media) {
        viewModel.loadAndScanMedia(media)
    }

    // Re-scan unlocated entries automatically if ACCESS_MEDIA_LOCATION permission changes
    val currentMediaLocationPerm = PhotoMapLocationCache.hasMediaLocationPermission(context)
    LaunchedEffect(currentMediaLocationPerm, media) {
        viewModel.onMediaLocationPermissionChanged(currentMediaLocationPerm, media)
    }

    DisposableEffect(viewModel) {
        onDispose {
            viewModel.stopObserving()
        }
    }

    // A requested photo is an explicit navigation action, so it may move the camera.
    LaunchedEffect(focusItem?.uri, mapRef) {
        val requestedItem = focusItem ?: return@LaunchedEffect
        val map = mapRef ?: return@LaunchedEffect
        if (lastFocusedUri == requestedItem.uri) return@LaunchedEffect

        val point = viewModel.getLocationForMedia(context, requestedItem)
        if (point != null) {
            focusSinglePhoto(map, point, animated = true)
            lastFocusedUri = requestedItem.uri
        } else {
            lastFocusedUri = requestedItem.uri
            snackbarHostState.showSnackbar(
                message = "Cannot focus on \"${requestedItem.name}\": no accessible GPS coordinates found.",
                duration = SnackbarDuration.Short
            )
        }
    }

    // Indexing updates data only. Camera state is saved and restored independently.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> mapRef?.onResume()
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> mapRef?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapRef?.let { map ->
                persistPhotoMapCamera(context, map)
                map.onPause()
                map.onDetach()
            }
            mapRef = null
        }
    }

    val timelineFolderOptions = remember(timelineReport, media, mediaByUri, timelineSession.includedFolders) {
        val estimates = timelineReport?.estimates.orEmpty()
        if (estimates.isEmpty() && media.isEmpty()) return@remember emptyList()
        val counts = LinkedHashMap<String, Int>()
        media.forEach { item ->
            val folder = normalizeTimelineFolder(item.relativePath)
            if (folder !in counts) counts[folder] = 0
        }
        estimates.forEach { est ->
            val item = mediaByUri[est.id] ?: return@forEach
            val folder = normalizeTimelineFolder(item.relativePath)
            counts[folder] = (counts[folder] ?: 0) + 1
        }
        counts.entries
            .filter { it.value > 0 || timelineSession.includedFolders != null }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { (path, count) ->
                TimelineFolderOption(
                    folderPath = path,
                    displayName = path,
                    matchedCount = count
                )
            }
    }

    val timelineHasMatchedVideos = remember(timelineReport, mediaByUri) {
        timelineReport?.estimates.orEmpty().any { est -> mediaByUri[est.id]?.isVideo == true }
    }

    val filteredTimelineEstimates = remember(
        timelineReport,
        timelineMaxAccuracyMeters,
        timelineMaxGapMinutes,
        timelineSelectedFolders,
        timelineMediaScope,
        mediaByUri
    ) {
        val report = timelineReport ?: return@remember emptyList()
        val maxGapSec = timelineMaxGapMinutes * 60.0
        val accuracyFiltered = TrajectoryLocationEstimator.filterApplicableEstimates(
            estimates = report.estimates,
            maxAccuracyMeters = timelineMaxAccuracyMeters
        )
        accuracyFiltered.filter { est ->
            val item = mediaByUri[est.id] ?: return@filter false
            val folderOk = timelineSelectedFolders.contains(normalizeTimelineFolder(item.relativePath))
            val mediaOk = timelineMediaScope == TimelineMediaScope.ALL || !item.isVideo
            val gapOk = est.nearestGapSeconds <= maxGapSec
            folderOk && mediaOk && gapOk
        }
    }

    val selectedTimelineEstimates = remember(filteredTimelineEstimates, timelineExcludedIds) {
        filteredTimelineEstimates.filter { it.id !in timelineExcludedIds }
    }

    // Reverse-geocode all unresolved review items asynchronously in smooth batches of 8
    LaunchedEffect(selectedTab, filteredTimelineEstimates) {
        if (selectedTab != PhotoMapTab.TIMELINE || filteredTimelineEstimates.isEmpty()) return@LaunchedEffect
        val toResolve = filteredTimelineEstimates.filter { it.id !in timelinePlaceNames }
        if (toResolve.isEmpty()) return@LaunchedEffect
        if (!Geocoder.isPresent()) return@LaunchedEffect
        for (chunk in toResolve.chunked(8)) {
            val resolved = withContext(Dispatchers.IO) {
                val geocoder = Geocoder(context, Locale.getDefault())
                val out = LinkedHashMap<String, String>(chunk.size)
                for (est in chunk) {
                    runCatching {
                        @Suppress("DEPRECATION")
                        val addrs = geocoder.getFromLocation(est.latitude, est.longitude, 1)
                        val addr = addrs?.firstOrNull()
                        val label = listOfNotNull(
                            addr?.subLocality,
                            addr?.locality ?: addr?.subAdminArea,
                            addr?.adminArea
                        ).distinct().take(2).joinToString(", ")
                        if (label.isNotBlank()) out[est.id] = label
                    }
                }
                out
            }
            if (resolved.isNotEmpty()) {
                timelinePlaceNames = timelinePlaceNames + resolved
            }
        }
    }

    val displayedLocatedMedia = uiState.filteredLocatedMedia
    val timelineEstimatedLocatedMedia = remember(selectedTimelineEstimates, mediaByUri, mapOnlyEstimatedMedia) {
        val activeEstimates = selectedTimelineEstimates.mapNotNull { est ->
            val item = mediaByUri[est.id] ?: return@mapNotNull null
            item to est.toGeoPoint()
        }
        if (activeEstimates.isNotEmpty()) activeEstimates else mapOnlyEstimatedMedia
    }
    var aiApplyTarget by remember {
        mutableStateOf(
            AiApplyTarget.entries.firstOrNull {
                it.name == AiLocationSettingsStore.loadApplyTargetKey(context)
            } ?: AiApplyTarget.MAP_ONLY
        )
    }
    var aiExcludedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var aiSelectedFolders by remember { mutableStateOf<Set<String>>(emptySet()) }
    var aiFoldersInitialized by remember { mutableStateOf(false) }
    var aiMediaScope by remember { mutableStateOf(TimelineMediaScope.ALL) }
    var aiMinGrade by remember { mutableStateOf<VerificationGrade?>(null) }
    var aiMaxCep95Meters by remember { mutableStateOf<Double?>(null) }

    val rawAiEstimatedLocatedMedia = remember(aiBatchState.estimates, uiState.aiEstimatedMedia, mediaByUri) {
        val merged = LinkedHashMap<String, Pair<MediaItem, GeoPoint>>()
        for (est in aiBatchState.estimates) {
            val item = mediaByUri[est.mediaUri] ?: continue
            merged[est.mediaUri] = item to GeoPoint(est.latitude, est.longitude)
        }
        for ((item, pt) in uiState.aiEstimatedMedia) {
            if (!merged.containsKey(item.uri)) {
                merged[item.uri] = item to pt
            }
        }
        merged.values.toList()
    }
    val aiFolderOptions = remember(rawAiEstimatedLocatedMedia) {
        if (rawAiEstimatedLocatedMedia.isEmpty()) return@remember emptyList()
        val counts = LinkedHashMap<String, Int>()
        rawAiEstimatedLocatedMedia.forEach { (item, _) ->
            val folder = normalizeTimelineFolder(item.relativePath)
            counts[folder] = (counts[folder] ?: 0) + 1
        }
        counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { (path, count) ->
                TimelineFolderOption(
                    folderPath = path,
                    displayName = path,
                    matchedCount = count
                )
            }
    }
    LaunchedEffect(aiFolderOptions) {
        val allPaths = aiFolderOptions.mapTo(LinkedHashSet()) { it.folderPath }
        if (allPaths.isEmpty()) {
            aiSelectedFolders = emptySet()
            aiFoldersInitialized = false
        } else if (!aiFoldersInitialized) {
            aiSelectedFolders = allPaths
            aiFoldersInitialized = true
        } else {
            val retained = aiSelectedFolders.intersect(allPaths)
            aiSelectedFolders = if (retained.isEmpty() && aiSelectedFolders.isNotEmpty()) allPaths else retained
        }
    }
    val aiHasMatchedVideos = remember(rawAiEstimatedLocatedMedia) {
        rawAiEstimatedLocatedMedia.any { (item, _) -> item.isVideo }
    }
    val filteredAiBatchEstimates = remember(
        aiBatchState.estimates,
        mediaByUri,
        aiMinGrade,
        aiMaxCep95Meters,
        aiSelectedFolders,
        aiFolderOptions,
        aiMediaScope
    ) {
        val filterFolders = aiFolderOptions.isNotEmpty()
        aiBatchState.estimates.filter { est ->
            val item = mediaByUri[est.mediaUri] ?: return@filter false
            if (aiMinGrade != null && est.verificationGrade.ordinal > aiMinGrade!!.ordinal) return@filter false
            if (aiMaxCep95Meters != null && est.cep95Meters > aiMaxCep95Meters!!) return@filter false
            if (filterFolders && normalizeTimelineFolder(item.relativePath) !in aiSelectedFolders) return@filter false
            when (aiMediaScope) {
                TimelineMediaScope.ALL -> true
                TimelineMediaScope.PHOTOS_ONLY -> !item.isVideo
            }
        }
    }
    val aiBatchEstimateByUri = remember(aiBatchState.estimates) {
        aiBatchState.estimates.associateBy { it.mediaUri }
    }
    val aiEstimatedLocatedMedia = remember(
        rawAiEstimatedLocatedMedia,
        aiBatchEstimateByUri,
        aiMinGrade,
        aiMaxCep95Meters,
        aiSelectedFolders,
        aiFolderOptions,
        aiMediaScope
    ) {
        val filterFolders = aiFolderOptions.isNotEmpty()
        rawAiEstimatedLocatedMedia.filter { (item, _) ->
            val batchEst = aiBatchEstimateByUri[item.uri]
            if (batchEst != null) {
                if (aiMinGrade != null && batchEst.verificationGrade.ordinal > aiMinGrade!!.ordinal) return@filter false
                if (aiMaxCep95Meters != null && batchEst.cep95Meters > aiMaxCep95Meters!!) return@filter false
            }
            if (filterFolders && normalizeTimelineFolder(item.relativePath) !in aiSelectedFolders) return@filter false
            when (aiMediaScope) {
                TimelineMediaScope.ALL -> true
                TimelineMediaScope.PHOTOS_ONLY -> !item.isVideo
            }
        }
    }
    val visibleAiEstimatedMedia = remember(aiEstimatedLocatedMedia, aiExcludedIds) {
        if (aiExcludedIds.isEmpty()) aiEstimatedLocatedMedia else aiEstimatedLocatedMedia.filterNot { it.first.uri in aiExcludedIds }
    }
    LaunchedEffect(selectedTab, mapRef, aiBatchState.isRunning) {
        if (selectedTab == PhotoMapTab.AI_ESTIMATE && !aiBatchState.isRunning && selectedMediaUris.isEmpty()) {
            val pts = visibleAiEstimatedMedia.map { it.second }
            if (pts.isNotEmpty()) {
                mapRef?.let { map -> fitPointsToMap(map, pts, animated = true) }
            }
        }
    }
    LaunchedEffect(selectedTab, selectedMediaUris, mapRef) {
        if (selectedTab == PhotoMapTab.AI_ESTIMATE && selectedMediaUris.isNotEmpty()) {
            val selectedPts = aiEstimatedLocatedMedia
                .filter { it.first.uri in selectedMediaUris }
                .map { it.second }
            if (selectedPts.isNotEmpty()) {
                if (drawerHeightFraction > 0.65f) {
                    isDrawerExpanded = false
                    drawerHeightFraction = 0.46f
                }
                mapRef?.let { map -> fitPointsToMap(map, selectedPts, animated = true) }
            }
        }
    }
    val viewportAiEstimatedMedia = remember(aiEstimatedLocatedMedia, uiState.visibleBounds) {
        val bounds = uiState.visibleBounds
        if (bounds == null) {
            aiEstimatedLocatedMedia
        } else {
            aiEstimatedLocatedMedia.filter { (_, pt) ->
                pt.latitude <= bounds.latNorth && pt.latitude >= bounds.latSouth &&
                    if (bounds.lonWest <= bounds.lonEast) {
                        pt.longitude >= bounds.lonWest && pt.longitude <= bounds.lonEast
                    } else {
                        pt.longitude >= bounds.lonWest || pt.longitude <= bounds.lonEast
                    }
            }
        }
    }
    val mapLocatedMedia = remember(
        selectedTab,
        placeEditor,
        displayedLocatedMedia,
        timelineEstimatedLocatedMedia,
        mapOnlyEstimatedMedia,
        aiEstimatedLocatedMedia,
        visibleAiEstimatedMedia,
        selectedMediaUris,
        showAiEstimatedOnMap,
        showTimelineEstimatedOnMap
    ) {
        when {
            selectedTab == PhotoMapTab.TIMELINE && placeEditor == null -> {
                if (showTimelineEstimatedOnMap) timelineEstimatedLocatedMedia else displayedLocatedMedia
            }
            selectedTab == PhotoMapTab.AI_ESTIMATE && placeEditor == null -> {
                if (selectedMediaUris.isNotEmpty()) {
                    aiEstimatedLocatedMedia.filter { it.first.uri in selectedMediaUris }
                } else if (showAiEstimatedOnMap) {
                    visibleAiEstimatedMedia
                } else {
                    emptyList()
                }
            }
            else -> {
                if (!showAiEstimatedOnMap && !showTimelineEstimatedOnMap) {
                    displayedLocatedMedia
                } else {
                    val seenUris = displayedLocatedMedia.mapTo(HashSet(displayedLocatedMedia.size)) { it.first.uri }
                    buildList(displayedLocatedMedia.size + mapOnlyEstimatedMedia.size + visibleAiEstimatedMedia.size) {
                        addAll(displayedLocatedMedia)
                        if (showTimelineEstimatedOnMap) {
                            for (pair in mapOnlyEstimatedMedia) {
                                if (seenUris.add(pair.first.uri)) add(pair)
                            }
                        }
                        if (showAiEstimatedOnMap) {
                            for (pair in visibleAiEstimatedMedia) {
                                if (seenUris.add(pair.first.uri)) add(pair)
                            }
                        }
                    }
                }
            }
        }
    }

    val onFitAllPhotos: () -> Unit = {
        viewModel.focusCustomPlace(null)
        mapRef?.let { map ->
            val allPts = mapLocatedMedia.map { it.second }
            fitPointsToMap(map, allPts, animated = true)
        }
    }



    BackHandler(
        enabled = selectedMediaUris.isNotEmpty() ||
            placeEditor != null ||
            uiState.activePlaceAlbumId != null ||
            selectedTab != PhotoMapTab.EXPLORE ||
            isDrawerExpanded
    ) {
        when {
            selectedMediaUris.isNotEmpty() -> selectedMediaUris = emptySet()
            placeEditor != null -> requestCloseEditor()
            uiState.activePlaceAlbumId != null -> viewModel.openPlaceAlbum(null)
            isDrawerExpanded -> isDrawerExpanded = false
            else -> selectedTab = PhotoMapTab.EXPLORE
        }
    }

    val startCreatingPlace: (GeoPoint?) -> Unit = { explicitPoint ->
        isDrawerExpanded = false
        val map = mapRef
        val mapCenter = map?.mapCenter
        val isUnsetNullIsland = mapCenter != null &&
            kotlin.math.abs(mapCenter.latitude) < 1e-4 &&
            kotlin.math.abs(mapCenter.longitude) < 1e-4 &&
            (map.zoomLevelDouble <= DEFAULT_WORLD_ZOOM + 0.5)
        val center = explicitPoint
            ?: mapCenter?.takeIf {
                CustomMapPlace.isValidCoordinate(it.latitude, it.longitude) && !isUnsetNullIsland
            }?.let { GeoPoint(it.latitude, it.longitude) }
            ?: displayedLocatedMedia.firstOrNull()?.second
            ?: uiState.locatedMedia.firstOrNull()?.second
            ?: GeoPoint(22.5726, 88.3639)

        val defaultRadius = 500.0
        placeEditor = CustomPlaceEditorState(
            editingPlaceId = null,
            name = "",
            latitude = center.latitude,
            longitude = center.longitude,
            radiusMeters = defaultRadius
        )
        if (map != null) {
            suppressCameraSyncFor(1_500L)
            if (explicitPoint != null || isUnsetNullIsland || map.zoomLevelDouble < 11.0) {
                fitBounds(
                    map = map,
                    bounds = computeRadiusBoundingBox(center.latitude, center.longitude, defaultRadius),
                    animated = true,
                    maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                )
            }
        }
    }

    val startEditingPlace: (CustomMapPlace) -> Unit = { place ->
        isDrawerExpanded = false
        val labelPt = place.labelPoint()
        placeEditor = CustomPlaceEditorState(
            editingPlaceId = place.id,
            name = place.name,
            latitude = labelPt.latitude,
            longitude = labelPt.longitude,
            radiusMeters = place.radiusMeters,
            shape = place.effectiveShape,
            vertices = place.vertices
        )
        mapRef?.let { map ->
            suppressCameraSyncFor(1_500L)
            fitBounds(
                map = map,
                bounds = computeCustomPlaceBoundingBox(place),
                animated = true,
                maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
            )
        }
    }

    val deleteCustomPlaceWithUndo: (CustomMapPlace) -> Unit = { place ->
        viewModel.deleteCustomPlace(place.id)
        if (placeEditor?.editingPlaceId == place.id) {
            placeEditor = null
        }
        val stackDepth = viewModel.uiState.value.deletedPlacesUndoCount
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val suffix = if (stackDepth > 1) " ($stackDepth in undo)" else ""
            val result = snackbarHostState.showSnackbar(
                message = "Deleted \"${place.name}\"$suffix",
                actionLabel = "Undo",
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) {
                val restored = viewModel.undoLastDeletedCustomPlace()
                if (restored != null) {
                    mapRef?.let { map ->
                        suppressCameraSyncFor(1_500L)
                        fitBounds(
                            map = map,
                            bounds = computeCustomPlaceBoundingBox(restored),
                            animated = true,
                            maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                        )
                    }
                }
            }
        }
    }

    val density = LocalDensity.current
    val targetDrawerFraction = if (placeEditor != null) {
        0.46f
    } else {
        drawerHeightFraction.coerceIn(0.16f, 1f)
    }
    val animatedDrawerFraction by animateFloatAsState(
        targetValue = targetDrawerFraction,
        animationSpec = spring(dampingRatio = 0.95f, stiffness = 460f),
        label = "photo_map_drawer_fraction"
    )
    val liveDrawerFraction = if (isDraggingDrawer && placeEditor == null) {
        targetDrawerFraction
    } else {
        animatedDrawerFraction
    }

    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxHeightPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
            val collapsedDrawerHeight = (maxHeight * 0.46f).coerceAtLeast(220.dp)
            val drawerHeight = if (placeEditor != null) {
                collapsedDrawerHeight
            } else {
                (maxHeight * liveDrawerFraction).coerceIn(112.dp, maxHeight)
            }
            val fullScreenBlend = ((liveDrawerFraction - 0.86f) / 0.14f).coerceIn(0f, 1f)
            val horizontalPadding = lerp(16.dp, 0.dp, fullScreenBlend).coerceAtLeast(0.dp)
            val topPadding = lerp(6.dp, 0.dp, fullScreenBlend).coerceAtLeast(0.dp)
            val bottomPadding = lerp(12.dp, 0.dp, fullScreenBlend).coerceAtLeast(0.dp)
            val cornerRadius = lerp(20.dp, 0.dp, fullScreenBlend).coerceAtLeast(0.dp)
            val onDrawerDragDelta: (Float) -> Unit = { deltaPx ->
                isDraggingDrawer = true
                val next = (drawerHeightFraction - (deltaPx / maxHeightPx)).coerceIn(0.16f, 1f)
                drawerHeightFraction = next
                isDrawerExpanded = next >= 0.92f
            }
            val onDrawerDragEnd: () -> Unit = {
                isDraggingDrawer = false
                val snapped = when {
                    drawerHeightFraction >= 0.92f -> 1f
                    drawerHeightFraction <= 0.21f -> 0.18f
                    else -> drawerHeightFraction
                }
                drawerHeightFraction = snapped
                isDrawerExpanded = snapped >= 0.92f
            }

            Column(Modifier.fillMaxSize()) {
                PhotoMapTopBar(
                    mapLayer = uiState.mapLayer,
                    showMapLayerMenu = uiState.showMapLayerMenu,
                    onBack = onBack,
                    onOpenLayerMenu = { viewModel.setLayerMenuExpanded(true) },
                    onDismissLayerMenu = { viewModel.setLayerMenuExpanded(false) },
                    onSelectLayer = { layer ->
                        viewModel.setMapLayer(layer)
                        mapRef?.let { map ->
                            map.setTileSource(
                                if (layer == "Satellite") PhotoMapTiles.satelliteTileSource()
                                else TileSourceFactory.MAPNIK
                            )
                            map.invalidate()
                        }
                    },
                    onFitAllPhotos = onFitAllPhotos,
                    selectedTab = selectedTab,
                    onSelectTab = { tab ->
                        if (selectedTab != tab) {
                            selectedTab = tab
                            isDrawerExpanded = false
                        }
                    },
                    onAddPlace = { startCreatingPlace(null) },
                    hasTimelineBackgroundActivity = timelineLoading || timelineApplying || timelineReconstructingPolylines,
                    hasAiEstimationBackgroundActivity = aiBatchState.isRunning || aiBatchState.isApplying,
                    onFitTimelineOverlay = {
                        val pts = trajectorySegments.flatMap { seg -> seg.points.map { it.toGeoPoint() } } +
                            timelineEstimatedLocatedMedia.map { it.second }
                        if (pts.isNotEmpty()) {
                            mapRef?.let { map -> fitPointsToMap(map, pts, animated = true) }
                        }
                    },
                    showAiEstimatedOnMap = showAiEstimatedOnMap,
                    onToggleShowAiEstimated = { showAiEstimatedOnMap = !showAiEstimatedOnMap },
                    aiEstimatedPinCount = visibleAiEstimatedMedia.size,
                    showTimelineEstimatedOnMap = showTimelineEstimatedOnMap,
                    onToggleShowTimelineEstimated = { showTimelineEstimatedOnMap = !showTimelineEstimatedOnMap },
                    timelineEstimatedPinCount = timelineEstimatedLocatedMedia.size,
                    showTimelinePathOnMap = showTimelinePathOnMap,
                    onToggleShowTimelinePath = { showTimelinePathOnMap = !showTimelinePathOnMap },
                    hasTimelinePath = trajectorySegments.isNotEmpty() || trajectoryVisits.isNotEmpty(),
                    onFitAiOverlay = {
                        val pts = visibleAiEstimatedMedia.map { it.second }
                        if (pts.isNotEmpty()) {
                            mapRef?.let { map -> fitPointsToMap(map, pts, animated = true) }
                        }
                    },
                    isEditingCustomPlace = placeEditor != null,
                    editingPlaceTitle = if (placeEditor?.isEditing == true) "Edit place" else "New place",
                    onCancelEditPlace = { requestCloseEditor() },
                    onFitEditingPlace = {
                        val editor = placeEditor
                        val map = mapRef
                        if (editor != null && map != null) {
                            suppressCameraSyncFor(1_500L)
                            fitBounds(
                                map = map,
                                bounds = computeCustomPlaceBoundingBox(editor.toPreviewPlace()),
                                animated = true,
                                maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                            )
                        }
                    }
                )

                // Keep PhotoMapViewContainer mounted at its split-view size so the MapView
                // never detaches, reloads tiles, or alters viewportMedia while expanded or on Places.
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.fillMaxSize()) {
                        PhotoMapViewContainer(
                            locatedMedia = mapLocatedMedia,
                            mapLayer = uiState.mapLayer,
                            loading = uiState.loading,
                            scanProgress = uiState.scanProgress,
                            scanTotal = uiState.scanTotal,
                            onMapReady = { map -> mapRef = map },
                            onBoundsChanged = { bounds -> viewModel.updateVisibleMapBounds(bounds) },
                            isPickingPlaceLocation = placeEditor?.shape == CustomPlaceShape.CIRCLE,
                            onMapUserTouch = {
                                programmaticCameraMove[0] = false
                                suppressCameraSyncUntilMs[0] = 0L
                            },
                            onMapCenterChanged = { center ->
                                val current = placeEditor
                                val animating = mapRef?.isAnimating == true
                                if (current != null &&
                                    current.shape == CustomPlaceShape.CIRCLE &&
                                    !programmaticCameraMove[0] &&
                                    !animating &&
                                    SystemClock.uptimeMillis() >= suppressCameraSyncUntilMs[0]
                                ) {
                                    placeEditor = current.copy(
                                        latitude = center.latitude,
                                        longitude = center.longitude
                                    )
                                }
                            },
                            onMapSingleTap = { tappedPoint ->
                                val current = placeEditor
                                if (current != null) {
                                    val pt = PlaceVertex(tappedPoint.latitude, CustomMapPlace.normalizeLongitude(tappedPoint.longitude))
                                    when (current.shape) {
                                        CustomPlaceShape.CIRCLE -> {
                                            placeEditor = current.copy(
                                                latitude = pt.latitude,
                                                longitude = pt.longitude,
                                                undoHistory = current.pushUndoSnapshot()
                                            )
                                            suppressCameraSyncFor(1_500L)
                                            mapRef?.controller?.animateTo(tappedPoint)
                                        }
                                        CustomPlaceShape.BOX -> {
                                            placeEditor = current.applyBoxTap(pt)
                                        }
                                        CustomPlaceShape.POLYGON -> {
                                            placeEditor = current.addPolygonVertex(pt)
                                        }
                                    }
                                    true
                                } else {
                                    false
                                }
                            },
                            onMapLongPress = { pressedPoint ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val current = placeEditor
                                if (current != null) {
                                    val pt = PlaceVertex(pressedPoint.latitude, CustomMapPlace.normalizeLongitude(pressedPoint.longitude))
                                    when (current.shape) {
                                        CustomPlaceShape.CIRCLE -> {
                                            placeEditor = current.copy(
                                                latitude = pt.latitude,
                                                longitude = pt.longitude,
                                                undoHistory = current.pushUndoSnapshot()
                                            )
                                            suppressCameraSyncFor(1_500L)
                                            mapRef?.controller?.animateTo(pressedPoint)
                                        }
                                        CustomPlaceShape.BOX -> {
                                            placeEditor = current.applyBoxTap(pt)
                                        }
                                        CustomPlaceShape.POLYGON -> {
                                            placeEditor = current.addPolygonVertex(pt)
                                        }
                                    }
                                } else {
                                    startCreatingPlace(pressedPoint)
                                }
                                true
                            },
                            onQuickAddPlace = if (placeEditor == null) {
                                { startCreatingPlace(null) }
                            } else {
                                null
                            },
                            hasActiveTrajectoryOverlay = trajectorySegments.isNotEmpty(),
                            onToggleTimelinePath = if (
                                placeEditor == null &&
                                selectedTab == PhotoMapTab.TIMELINE &&
                                (timelineCachePath != null || trajectorySegments.isNotEmpty())
                            ) {
                                {
                                    if (trajectorySegments.isNotEmpty()) {
                                        TimelineImportManager.clearTrajectorySegments(context)
                                    } else if (timelineCachePath != null) {
                                        isDrawerExpanded = false
                                        TimelineImportManager.reconstructPolylines(
                                            context = context,
                                            media = media
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        )

                        val mapBottomSpacerHeight = if (placeEditor != null) {
                            collapsedDrawerHeight
                        } else {
                            drawerHeight.coerceAtMost(collapsedDrawerHeight)
                        }
                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(mapBottomSpacerHeight)
                        )
                    }
                }
            }

            val drawerPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = topPadding,
                bottom = bottomPadding
            )
            val drawerModifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(drawerHeight)

            val activeEditor = placeEditor
            when {
                activeEditor != null -> {
                    val editingExistingPlace = activeEditor.editingPlaceId?.let { id ->
                        uiState.customPlaces.firstOrNull { it.id == id }
                    }
                    CustomPlaceEditorCard(
                        editorState = activeEditor,
                        areaLabel = editorAreaLabel,
                        matchingItemCount = editorMatchingItemCount,
                        onNameChange = { newName ->
                            placeEditor = placeEditor?.copy(name = newName)
                        },
                        onShapeChange = { nextShape ->
                            val current = placeEditor ?: return@CustomPlaceEditorCard
                            placeEditor = current.switchShape(nextShape)
                        },
                        onRadiusChange = { newRadius ->
                            placeEditor = placeEditor?.copy(radiusMeters = newRadius)
                        },
                        onSelectRadiusPreset = { presetRadius ->
                            val updated = placeEditor?.copy(radiusMeters = presetRadius) ?: return@CustomPlaceEditorCard
                            placeEditor = updated
                            mapRef?.let { map ->
                                suppressCameraSyncFor(1_500L)
                                fitBounds(
                                    map = map,
                                    bounds = computeRadiusBoundingBox(
                                        updated.latitude,
                                        updated.longitude,
                                        updated.radiusMeters
                                    ),
                                    animated = true,
                                    maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                                )
                            }
                        },
                        onUndoVertex = {
                            val current = placeEditor ?: return@CustomPlaceEditorCard
                            placeEditor = current.undo()
                        },
                        onClearVertices = {
                            placeEditor = placeEditor?.clearVertices()
                        },
                        onSave = {
                            val current = placeEditor ?: return@CustomPlaceEditorCard
                            val cleanName = current.name.trim()
                            if (cleanName.isEmpty() || !current.hasValidGeometry) return@CustomPlaceEditorCard
                            val saveCenter = current.center
                            val existingId = current.editingPlaceId
                            if (existingId != null) {
                                val updatedPlace = CustomMapPlace(
                                    id = existingId,
                                    name = cleanName,
                                    latitude = saveCenter.latitude,
                                    longitude = saveCenter.longitude,
                                    radiusMeters = current.radiusMeters,
                                    shape = current.shape,
                                    vertices = current.vertices
                                )
                                viewModel.updateCustomPlace(updatedPlace)
                                mapRef?.let { map ->
                                    fitBounds(
                                        map = map,
                                        bounds = computeCustomPlaceBoundingBox(updatedPlace),
                                        animated = true,
                                        maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                                    )
                                }
                                placeEditor = null
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "Updated \"${updatedPlace.name}\"",
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            } else {
                                val created = viewModel.addCustomPlace(
                                    name = cleanName,
                                    latitude = saveCenter.latitude,
                                    longitude = saveCenter.longitude,
                                    radiusMeters = current.radiusMeters,
                                    shape = current.shape,
                                    vertices = current.vertices
                                )
                                mapRef?.let { map ->
                                    fitBounds(
                                        map = map,
                                        bounds = computeCustomPlaceBoundingBox(created),
                                        animated = true,
                                        maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                                    )
                                }
                                placeEditor = null
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "Saved \"${created.name}\"",
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            }
                        },
                        onCancel = { requestCloseEditor() },
                        onDelete = editingExistingPlace?.let { existing ->
                            { deleteCustomPlaceWithUndo(existing) }
                        },
                        cornerRadius = cornerRadius,
                        outerPadding = drawerPadding,
                        modifier = drawerModifier
                    )
                }

                selectedTab == PhotoMapTab.EXPLORE -> {
                    PhotoMapDetailsCard(
                        viewportCount = uiState.drawerMedia.size,
                        locatedTotal = uiState.filteredLocatedMedia.size,
                        totalLocatedBeforeFilter = uiState.locatedMedia.size,
                        loading = uiState.loading,
                        scanProgress = uiState.scanProgress,
                        scanTotal = uiState.scanTotal,
                        dayGroups = uiState.dayGroups,
                        mediaTypeFilter = uiState.mediaTypeFilter,
                        selectedYear = uiState.selectedYear,
                        availableYears = uiState.availableYears,
                        onSelectMediaType = { viewModel.setMediaTypeFilter(it) },
                        onSelectYear = { viewModel.setYearFilter(it) },
                        onClearFilters = { viewModel.clearFilters() },
                        selectedPlaceName = uiState.activePlaceAlbum?.name,
                        onClearSelectedPlace = { viewModel.openPlaceAlbum(null) },
                        onPhotoClick = { photo, _ -> onOpen(photo) },
                        selectedUris = selectedMediaUris,
                        onToggleSelect = { uri ->
                            selectedMediaUris = if (uri in selectedMediaUris) {
                                selectedMediaUris - uri
                            } else {
                                selectedMediaUris + uri
                            }
                        },
                        isExpanded = isDrawerExpanded,
                        onToggleExpand = {
                            if (drawerHeightFraction < 0.30f) {
                                drawerHeightFraction = 0.46f
                                isDrawerExpanded = false
                            } else {
                                val nextExpanded = !isDrawerExpanded
                                isDrawerExpanded = nextExpanded
                                drawerHeightFraction = if (nextExpanded) 1f else 0.46f
                            }
                        },
                        onSetExpanded = { expanded ->
                            isDrawerExpanded = expanded
                            drawerHeightFraction = if (expanded) 1f else 0.46f
                        },
                        onDragResizeDelta = onDrawerDragDelta,
                        onDragResizeEnd = onDrawerDragEnd,
                        cornerRadius = cornerRadius,
                        outerPadding = drawerPadding,
                        modifier = drawerModifier
                    )
                }

                selectedTab == PhotoMapTab.PLACES -> {
                    PhotoMapPlacesTabContent(
                        customPlaceItems = uiState.customPlaceItems,
                        geocodedPlaces = uiState.geocodedPlaces,
                        visibleBounds = uiState.visibleBounds,
                        isResolvingPlaces = uiState.isResolvingPlaces,
                        focusedCustomPlaceId = uiState.focusedCustomPlaceId,
                        onAddPlace = { startCreatingPlace(null) },
                        onSelectPlace = { place ->
                            isDrawerExpanded = false
                            selectedTab = PhotoMapTab.EXPLORE
                            val custom = place.customPlace
                            if (place.isCustom && custom != null) {
                                viewModel.openPlaceAlbum(custom.id)
                                val targetBounds = computeCustomPlaceBoundingBox(custom)
                                viewModel.updateVisibleMapBounds(targetBounds)
                                mapRef?.let { map ->
                                    suppressCameraSyncFor(1_500L)
                                    fitBounds(
                                        map = map,
                                        bounds = targetBounds,
                                        animated = true,
                                        maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                                    )
                                }
                            } else {
                                viewModel.openPlaceAlbum(null)
                                viewModel.focusCustomPlace(null)
                                val points = place.mediaItems.map { it.second }
                                computeMediaBoundingBox(points)?.let { targetBounds ->
                                    viewModel.updateVisibleMapBounds(targetBounds)
                                }
                                mapRef?.let { map ->
                                    if (points.isNotEmpty()) {
                                        fitPointsToMap(map, points, animated = true)
                                    } else {
                                        focusSinglePhoto(map, GeoPoint(place.latitude, place.longitude), animated = true)
                                    }
                                }
                            }
                        },
                        onEditPlace = startEditingPlace,
                        onDeletePlace = deleteCustomPlaceWithUndo,
                        isExpanded = isDrawerExpanded,
                        onToggleExpand = {
                            if (drawerHeightFraction < 0.30f) {
                                drawerHeightFraction = 0.46f
                                isDrawerExpanded = false
                            } else {
                                val nextExpanded = !isDrawerExpanded
                                isDrawerExpanded = nextExpanded
                                drawerHeightFraction = if (nextExpanded) 1f else 0.46f
                            }
                        },
                        onSetExpanded = { expanded ->
                            isDrawerExpanded = expanded
                            drawerHeightFraction = if (expanded) 1f else 0.46f
                        },
                        onDragResizeDelta = onDrawerDragDelta,
                        onDragResizeEnd = onDrawerDragEnd,
                        cornerRadius = cornerRadius,
                        outerPadding = drawerPadding,
                        modifier = drawerModifier
                    )
                }

                selectedTab == PhotoMapTab.TIMELINE -> {
                    val hasMediaLocPerm = PhotoMapLocationCache.hasMediaLocationPermission(context)
                    val embeddedBlockedReason = when {
                        !hasMediaLocPerm -> "Allow media location"
                        uiState.loading -> "Indexing GPS…"
                        else -> null
                    }
                    val visibleBounds = uiState.visibleBounds
                    val reviewItems = remember(
                        filteredTimelineEstimates,
                        visibleBounds,
                        mediaByUri,
                        timelinePlaceNames,
                        timelineUseFileTime
                    ) {
                        val viewportEstimates = if (visibleBounds == null) {
                            filteredTimelineEstimates
                        } else {
                            filteredTimelineEstimates.filter { est ->
                                est.latitude <= visibleBounds.latNorth && est.latitude >= visibleBounds.latSouth &&
                                    if (visibleBounds.lonWest <= visibleBounds.lonEast) {
                                        est.longitude >= visibleBounds.lonWest && est.longitude <= visibleBounds.lonEast
                                    } else {
                                        est.longitude >= visibleBounds.lonWest || est.longitude <= visibleBounds.lonEast
                                    }
                            }
                        }
                        viewportEstimates.mapNotNull { est ->
                            val item = mediaByUri[est.id] ?: return@mapNotNull null
                            TimelineReviewItem(
                                item = item,
                                estimate = est,
                                captureTimeMs = TrajectoryLocationEstimator.resolveCaptureTimestampMs(
                                    item,
                                    allowFileTimeFallback = timelineUseFileTime
                                ) ?: 0L,
                                placeName = timelinePlaceNames[est.id]
                            )
                        }
                    }
                    PhotoMapTimelineTabContent(
                        fileName = timelineFileName.ifBlank { null },
                        isLoading = timelineLoading,
                        isApplying = timelineApplying,
                        isReconstructingPolylines = timelineReconstructingPolylines,
                        errorMessage = timelineError,
                        sizeWarning = timelineSizeWarning,
                        summary = timelineSummary,
                        report = timelineReport,
                        applicableCount = selectedTimelineEstimates.size,
                        reviewItems = reviewItems,
                        excludedItemIds = timelineExcludedIds,
                        onOpenPhoto = onOpen,
                        onToggleReviewItem = { itemId ->
                            timelineExcludedIds = if (itemId in timelineExcludedIds) {
                                timelineExcludedIds - itemId
                            } else {
                                timelineExcludedIds + itemId
                            }
                        },
                        selectedUris = selectedMediaUris,
                        onToggleSelect = { uri ->
                            selectedMediaUris = if (uri in selectedMediaUris) {
                                selectedMediaUris - uri
                            } else {
                                selectedMediaUris + uri
                            }
                        },
                        applyTarget = timelineApplyTarget,
                        onSelectApplyTarget = { TimelineGeotagSettings.setApplyTargetKey(context, it.name) },
                        embeddedBlockedReason = embeddedBlockedReason,
                        folderOptions = timelineFolderOptions,
                        selectedFolders = timelineSelectedFolders,
                        onToggleFolder = { folder ->
                            hasCustomizedTimelineFolders = true
                            val adding = folder !in timelineSelectedFolders
                            val updated = if (adding) {
                                timelineSelectedFolders + folder
                            } else {
                                timelineSelectedFolders - folder
                            }
                            timelineSelectedFolders = updated
                            val lastComputed = timelineSession.includedFolders
                            if (adding && timelineCachePath != null && lastComputed != null && folder !in lastComputed) {
                                runTimelineEstimation(includedFolders = updated)
                            }
                        },
                        onSelectAllFolders = {
                            hasCustomizedTimelineFolders = true
                            val allFolders = timelineFolderOptions.mapTo(LinkedHashSet()) { it.folderPath }
                            timelineSelectedFolders = allFolders
                            if (timelineCachePath != null && timelineSession.includedFolders != null) {
                                runTimelineEstimation(includedFolders = allFolders)
                            }
                        },
                        onClearFolders = {
                            hasCustomizedTimelineFolders = true
                            timelineSelectedFolders = emptySet()
                        },
                        mediaScope = timelineMediaScope,
                        hasMatchedVideos = timelineHasMatchedVideos,
                        onSelectMediaScope = { timelineMediaScope = it },
                        maxAccuracyMeters = timelineMaxAccuracyMeters,
                        onSelectMaxAccuracy = { TimelineGeotagSettings.setMaxAccuracyMeters(context, it) },
                        maxGapMinutes = timelineMaxGapMinutes,
                        onSelectMaxGapMinutes = { timelineMaxGapMinutes = it },
                        useFileTimeFallback = timelineUseFileTime,
                        onToggleUseFileTimeFallback = { enabled ->
                            TimelineGeotagSettings.setUseFileTimeFallback(context, enabled)
                            runTimelineEstimation(useFileTime = enabled)
                        },
                        allowBoundaryExtrapolation = timelineAllowBoundary,
                        onToggleAllowBoundaryExtrapolation = { enabled ->
                            TimelineGeotagSettings.setAllowBoundaryExtrapolation(context, enabled)
                            runTimelineEstimation(allowBoundary = enabled)
                        },
                        manualClockOffsetMinutes = timelineClockOffsetMinutes,
                        onSelectManualClockOffsetMinutes = { mins ->
                            runTimelineEstimation(manualOffsetMinutes = mins)
                        },
                        selectedDeviceTag = timelineSelectedDeviceTag,
                        onSelectDeviceTag = { tag ->
                            runTimelineEstimation(deviceTag = tag)
                        },
                        hasActiveTrajectoryOverlay = trajectorySegments.isNotEmpty() || trajectoryVisits.isNotEmpty(),
                        onToggleTrajectoryPath = {
                            if (trajectorySegments.isNotEmpty() || trajectoryVisits.isNotEmpty()) {
                                TimelineImportManager.clearTrajectorySegments(context)
                            } else if (timelineCachePath != null) {
                                TimelineImportManager.reconstructPolylines(
                                    context = context,
                                    media = media
                                )
                            }
                        },
                        journeyDays = timelineDaySummaries,
                        selectedJourneyDayKey = selectedTimelineDayKey,
                        onSelectJourneyDayKey = { dayKey ->
                            selectedTimelineDayKey = dayKey
                            selectedTimelineSegmentStartMs = null
                            selectedTimelineVisitStartMs = null
                            timelineScrubTimestampMs = null
                            val pts = if (dayKey == null) {
                                trajectorySegments.flatMap { seg -> seg.points.map { it.toGeoPoint() } } +
                                    trajectoryVisits.map { it.toGeoPoint() }
                            } else {
                                val targetDay = timelineDaySummaries.firstOrNull { it.dayKey == dayKey }
                                targetDay?.segments.orEmpty().flatMap { seg -> seg.points.map { it.toGeoPoint() } } +
                                    targetDay?.visits.orEmpty().map { it.toGeoPoint() }
                            }
                            if (pts.isNotEmpty()) {
                                mapRef?.let { map -> fitPointsToMap(map, pts, animated = true) }
                            }
                        },
                        selectedJourneySegmentStartMs = selectedTimelineSegmentStartMs,
                        selectedJourneyVisitStartMs = selectedTimelineVisitStartMs,
                        journeyScrubTimestampMs = timelineScrubTimestampMs,
                        onJourneyScrubTimestampChange = { timelineScrubTimestampMs = it },
                        journeyFocusNonce = timelineJourneyFocusNonce,
                        onFocusJourneyVisit = { visitEntry ->
                            selectedTimelineVisitStartMs = visitEntry.startTimestampMs
                            selectedTimelineSegmentStartMs = null
                            timelineScrubTimestampMs = null
                            val radiusM = visitEntry.visit.accuracyMeters.coerceIn(140.0, 350.0)
                            mapRef?.let { map ->
                                fitBounds(
                                    map = map,
                                    bounds = computeRadiusBoundingBox(
                                        visitEntry.visit.latitude,
                                        visitEntry.visit.longitude,
                                        radiusM
                                    ),
                                    animated = true,
                                    maxZoom = 17.5
                                )
                            }
                        },
                        onFocusJourneyTrip = { tripEntry ->
                            selectedTimelineSegmentStartMs = tripEntry.startTimestampMs
                            selectedTimelineVisitStartMs = null
                            timelineScrubTimestampMs = null
                            val pts = tripEntry.segment.points.map { it.toGeoPoint() }
                            if (pts.isNotEmpty()) {
                                mapRef?.let { map -> fitPointsToMap(map, pts, animated = true) }
                            }
                        },
                        onSaveJourneyVisitAsPlace = { visitEntry ->
                            isDrawerExpanded = false
                            val suggestedName = visitEntry.resolvedTitle
                                .takeIf { it != "Visited Place" && it != "Detected Stop" }
                                .orEmpty()
                            val defaultRadius = visitEntry.visit.accuracyMeters.coerceIn(80.0, 350.0)
                            placeEditor = CustomPlaceEditorState(
                                editingPlaceId = null,
                                name = suggestedName,
                                latitude = visitEntry.visit.latitude,
                                longitude = visitEntry.visit.longitude,
                                radiusMeters = defaultRadius
                            )
                            mapRef?.let { map ->
                                suppressCameraSyncFor(1_500L)
                                fitBounds(
                                    map = map,
                                    bounds = computeRadiusBoundingBox(
                                        visitEntry.visit.latitude,
                                        visitEntry.visit.longitude,
                                        defaultRadius
                                    ),
                                    animated = true,
                                    maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                                )
                            }
                        },
                        activeMapOnlyPinCount = mapOnlyEstimatedMedia.size,
                        onClearMapOnlyPins = {
                            TimelineImportManager.clearMapOnlyPins(context)
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(
                                    message = "Cleared map-only estimated pins",
                                    duration = SnackbarDuration.Short
                                )
                            }
                        },
                        statusMessage = timelineSession.statusMessage,
                        onCancelWork = {
                            if (timelineSession.isLoading) {
                                TimelineImportManager.cancelAndClear(context, deleteVaultJournals = false)
                                selectedTimelineDayKey = null
                                selectedTimelineSegmentStartMs = null
                                selectedTimelineVisitStartMs = null
                                timelineScrubTimestampMs = null
                                timelineExcludedIds = emptySet()
                                viewModel.refreshFromCache()
                            } else {
                                deleteVaultJournalsOnClear = true
                                showDeleteTimelineDialog = true
                            }
                        },
                        onPickFile = { launchTimelinePicker() },
                        onPickGpxFile = { launchGpxPicker() },
                        onOpenAiEstimator = { selectedTab = PhotoMapTab.AI_ESTIMATE },
                        isSyncingVaultJournals = timelineSession.isSyncingVaultJournals,
                        vaultJournalStatus = timelineSession.vaultJournalStatus,
                        onSyncVaultJournals = {
                            TimelineImportManager.syncJourneyToVault(context = context)
                        },
                        onApplyEstimates = {
                            if (timelineApplying || selectedTimelineEstimates.isEmpty()) return@PhotoMapTimelineTabContent
                            val writeMode = timelineApplyTarget.writeMode
                            if (writeMode != null && writeMode != com.amresalehin.emre.metadata.MetadataWriteMode.SIDECAR_ONLY && embeddedBlockedReason != null) {
                                TimelineImportManager.setError(embeddedBlockedReason)
                                return@PhotoMapTimelineTabContent
                            }
                            if (writeMode == null) {
                                val previewPins = selectedTimelineEstimates.mapNotNull { est ->
                                    val item = mediaByUri[est.id] ?: return@mapNotNull null
                                    item to est.toGeoPoint()
                                }
                                TimelineImportManager.setMapOnlyPins(context, selectedTimelineEstimates)
                                isDrawerExpanded = false
                                mapRef?.let { map ->
                                    fitPointsToMap(map, previewPins.map { it.second }, animated = true)
                                }
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "${previewPins.size} pins on map",
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            } else {
                                TimelineImportManager.applyEstimates(
                                    context = context,
                                    mediaByUri = mediaByUri,
                                    estimates = selectedTimelineEstimates,
                                    maxAccuracyMeters = timelineMaxAccuracyMeters,
                                    writeMode = writeMode,
                                    targetLabel = timelineApplyTarget.chipLabel
                                )
                            }
                        },
                        isExpanded = isDrawerExpanded,
                        onToggleExpand = {
                            if (drawerHeightFraction < 0.30f) {
                                drawerHeightFraction = 0.46f
                                isDrawerExpanded = false
                            } else {
                                val nextExpanded = !isDrawerExpanded
                                isDrawerExpanded = nextExpanded
                                drawerHeightFraction = if (nextExpanded) 1f else 0.46f
                            }
                        },
                        onSetExpanded = { expanded ->
                            isDrawerExpanded = expanded
                            drawerHeightFraction = if (expanded) 1f else 0.46f
                        },
                        onDragResizeDelta = onDrawerDragDelta,
                        onDragResizeEnd = onDrawerDragEnd,
                        cornerRadius = cornerRadius,
                        outerPadding = drawerPadding,
                        modifier = drawerModifier
                    )
                }

                selectedTab == PhotoMapTab.AI_ESTIMATE -> {
                    val hasMediaLocPerm = PhotoMapLocationCache.hasMediaLocationPermission(context)
                    val aiEmbeddedBlockedReason = when {
                        !hasMediaLocPerm -> "Allow media location"
                        uiState.loading -> "Indexing GPS…"
                        else -> null
                    }
                    PhotoMapAiEstimationTabContent(
                        mediaItems = media,
                        estimatedMedia = viewportAiEstimatedMedia,
                        totalEstimatedCount = aiEstimatedLocatedMedia.size,
                        unconfirmedEstimatedCount = uiState.unconfirmedAiEstimatedCount,
                        filteredBatchEstimates = filteredAiBatchEstimates,
                        excludedItemIds = aiExcludedIds,
                        onToggleReviewItem = { itemId ->
                            aiExcludedIds = if (itemId in aiExcludedIds) {
                                aiExcludedIds - itemId
                            } else {
                                aiExcludedIds + itemId
                            }
                        },
                        applyTarget = aiApplyTarget,
                        onSelectApplyTarget = { target ->
                            aiApplyTarget = target
                            AiLocationSettingsStore.saveApplyTargetKey(context, target.name)
                        },
                        embeddedBlockedReason = aiEmbeddedBlockedReason,
                        folderOptions = aiFolderOptions,
                        selectedFolders = aiSelectedFolders,
                        onToggleFolder = { folder ->
                            aiSelectedFolders = if (folder in aiSelectedFolders) {
                                aiSelectedFolders - folder
                            } else {
                                aiSelectedFolders + folder
                            }
                        },
                        onSelectAllFolders = {
                            aiSelectedFolders = aiFolderOptions.mapTo(LinkedHashSet()) { it.folderPath }
                        },
                        onClearFolders = {
                            aiSelectedFolders = emptySet()
                        },
                        mediaScope = aiMediaScope,
                        hasMatchedVideos = aiHasMatchedVideos,
                        onSelectMediaScope = { aiMediaScope = it },
                        minVerificationGrade = aiMinGrade,
                        onSelectMinVerificationGrade = { aiMinGrade = it },
                        maxCep95Meters = aiMaxCep95Meters,
                        onSelectMaxCep95Meters = { aiMaxCep95Meters = it },
                        selectedUris = selectedMediaUris,
                        onToggleSelect = { uri ->
                            selectedMediaUris = if (uri in selectedMediaUris) {
                                selectedMediaUris - uri
                            } else {
                                selectedMediaUris + uri
                            }
                        },
                        onOpenPhoto = onOpen,
                        showAiEstimatedOnMap = showAiEstimatedOnMap,
                        onToggleShowAiEstimated = { showAiEstimatedOnMap = !showAiEstimatedOnMap },
                        onClearExcludedItems = { aiExcludedIds = emptySet() },
                        onRefreshMap = { viewModel.refreshFromCache() },
                        onShowOnMap = { explicitPoints ->
                            showAiEstimatedOnMap = true
                            isDrawerExpanded = false
                            val pts = explicitPoints?.takeIf { it.isNotEmpty() } ?: visibleAiEstimatedMedia.map { it.second }
                            if (pts.isNotEmpty()) {
                                mapRef?.let { map ->
                                    fitPointsToMap(map, pts, animated = true)
                                }
                            }
                        },
                        onShowMessage = { msg ->
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(
                                    message = msg,
                                    duration = SnackbarDuration.Short
                                )
                            }
                        },
                        isExpanded = isDrawerExpanded,
                        onToggleExpand = {
                            if (drawerHeightFraction < 0.30f) {
                                drawerHeightFraction = 0.46f
                                isDrawerExpanded = false
                            } else {
                                val nextExpanded = !isDrawerExpanded
                                isDrawerExpanded = nextExpanded
                                drawerHeightFraction = if (nextExpanded) 1f else 0.46f
                            }
                        },
                        onSetExpanded = { expanded ->
                            isDrawerExpanded = expanded
                            drawerHeightFraction = if (expanded) 1f else 0.46f
                        },
                        onDragResizeDelta = onDrawerDragDelta,
                        onDragResizeEnd = onDrawerDragEnd,
                        cornerRadius = cornerRadius,
                        outerPadding = drawerPadding,
                        modifier = drawerModifier
                    )
                }
            }
        }

        if (showDiscardEditorDialog) {
            AlertDialog(
                onDismissRequest = { showDiscardEditorDialog = false },
                title = { Text("Discard changes?") },
                text = { Text("You have unsaved changes to this place. Discard them?") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDiscardEditorDialog = false
                            placeEditor = null
                        }
                    ) {
                        Text("Discard")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDiscardEditorDialog = false }) {
                        Text("Keep editing")
                    }
                }
            )
        }

        if (showDeleteTimelineDialog) {
            AlertDialog(
                onDismissRequest = { showDeleteTimelineDialog = false },
                title = { Text("Delete imported timeline?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("This removes the imported timeline backup and reconstructed map paths.")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { deleteVaultJournalsOnClear = !deleteVaultJournalsOnClear }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = deleteVaultJournalsOnClear,
                                onCheckedChange = { deleteVaultJournalsOnClear = it }
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Also delete generated Vault journals",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "Removes auto-generated Timeline Journey files in journal/timeline/. Custom notes stay untouched.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val wipeJournals = deleteVaultJournalsOnClear
                            showDeleteTimelineDialog = false
                            TimelineImportManager.cancelAndClear(context, deleteVaultJournals = wipeJournals)
                            selectedTimelineDayKey = null
                            selectedTimelineSegmentStartMs = null
                            selectedTimelineVisitStartMs = null
                            timelineScrubTimestampMs = null
                            timelineExcludedIds = emptySet()
                            viewModel.refreshFromCache()
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(
                                    message = if (wipeJournals) {
                                        "Deleted imported timeline and Vault journals"
                                    } else {
                                        "Deleted imported timeline (Vault journals kept)"
                                    },
                                    duration = SnackbarDuration.Short
                                )
                            }
                        }
                    ) {
                        Text("Delete")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteTimelineDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        val selectablePool = remember(selectedTab, uiState.drawerMedia, filteredTimelineEstimates, viewportAiEstimatedMedia, uiState.visibleBounds, mediaByUri) {
            when (selectedTab) {
                PhotoMapTab.EXPLORE -> uiState.drawerMedia.map { it.first }
                PhotoMapTab.TIMELINE -> {
                    val bounds = uiState.visibleBounds
                    val viewportEstimates = if (bounds == null) {
                        filteredTimelineEstimates
                    } else {
                        filteredTimelineEstimates.filter { est ->
                            est.latitude <= bounds.latNorth && est.latitude >= bounds.latSouth &&
                                if (bounds.lonWest <= bounds.lonEast) {
                                    est.longitude >= bounds.lonWest && est.longitude <= bounds.lonEast
                                } else {
                                    est.longitude >= bounds.lonWest || est.longitude <= bounds.lonEast
                                }
                        }
                    }
                    viewportEstimates.mapNotNull { mediaByUri[it.id] }
                }
                PhotoMapTab.AI_ESTIMATE -> viewportAiEstimatedMedia.map { it.first }
                else -> emptyList()
            }
        }
        val selectedItems = remember(selectedMediaUris, mediaByUri) {
            selectedMediaUris.mapNotNull { mediaByUri[it] }
        }
        AnimatedVisibility(
            visible = selectedMediaUris.isNotEmpty(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 2 }
        ) {
            val poolUris = remember(selectablePool) { selectablePool.mapTo(LinkedHashSet()) { it.uri } }
            HomeSelectionTopBar(
                selectedCount = selectedMediaUris.size,
                allSelected = poolUris.isNotEmpty() && selectedMediaUris.containsAll(poolUris),
                onClose = { selectedMediaUris = emptySet() },
                onSelectAllToggle = {
                    selectedMediaUris = if (poolUris.isNotEmpty() && selectedMediaUris.containsAll(poolUris)) {
                        emptySet()
                    } else {
                        poolUris
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = selectedMediaUris.isNotEmpty(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 }
        ) {
            if (selectedTab == PhotoMapTab.AI_ESTIMATE) {
                val allSelectedHidden = selectedMediaUris.isNotEmpty() && selectedMediaUris.all { it in aiExcludedIds }
                AiEstimateSelectionToolbar(
                    allSelectedHidden = allSelectedHidden,
                    onConfirm = {
                        val uris = selectedMediaUris
                        selectedMediaUris = emptySet()
                        coroutineScope.launch {
                            val count = AiLocationEstimationManager.confirmEstimatesByUris(context, uris)
                            viewModel.refreshFromCache()
                            snackbarHostState.showSnackbar(
                                message = if (count > 0) "Confirmed $count AI estimate${if (count == 1) "" else "s"}" else "No AI estimates to confirm",
                                duration = SnackbarDuration.Short
                            )
                        }
                    },
                    onWrong = {
                        val uris = selectedMediaUris
                        selectedMediaUris = emptySet()
                        aiExcludedIds = aiExcludedIds - uris
                        coroutineScope.launch {
                            val count = AiLocationEstimationManager.rejectEstimatesByUris(context, uris)
                            viewModel.refreshFromCache()
                            snackbarHostState.showSnackbar(
                                message = if (count > 0) "Marked $count estimate${if (count == 1) "" else "s"} wrong" else "No AI estimates to mark wrong",
                                duration = SnackbarDuration.Short
                            )
                        }
                    },
                    onDismissEstimate = {
                        val uris = selectedMediaUris
                        selectedMediaUris = emptySet()
                        aiExcludedIds = aiExcludedIds - uris
                        coroutineScope.launch {
                            val count = AiLocationEstimationManager.dismissEstimatesByUris(context, uris)
                            viewModel.refreshFromCache()
                            snackbarHostState.showSnackbar(
                                message = if (count > 0) "Dismissed $count AI estimate${if (count == 1) "" else "s"}" else "No AI estimates to dismiss",
                                duration = SnackbarDuration.Short
                            )
                        }
                    },
                    onToggleHide = {
                        val uris = selectedMediaUris
                        aiExcludedIds = if (allSelectedHidden) {
                            aiExcludedIds - uris
                        } else {
                            aiExcludedIds + uris
                        }
                        selectedMediaUris = emptySet()
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                message = if (allSelectedHidden) {
                                    "Shown ${uris.size} estimate${if (uris.size == 1) "" else "s"} on map"
                                } else {
                                    "Hidden ${uris.size} estimate${if (uris.size == 1) "" else "s"} from map"
                                },
                                duration = SnackbarDuration.Short
                            )
                        }
                    }
                )
            } else {
                HomeSelectionToolbar(
                    onShare = {
                        if (selectedItems.isNotEmpty()) {
                            onShareSelected(selectedItems)
                        }
                    },
                    onMoveToLocked = {
                        val targets = selectedItems
                        selectedMediaUris = emptySet()
                        if (targets.isNotEmpty()) {
                            onMoveSelectedToLocked(targets)
                        }
                    },
                    onMoveToBin = {
                        val targets = selectedItems
                        selectedMediaUris = emptySet()
                        if (targets.isNotEmpty()) {
                            onMoveSelectedToBin(targets)
                        }
                    },
                    onAddToAlbum = {
                        val targets = selectedItems
                        selectedMediaUris = emptySet()
                        if (targets.isNotEmpty()) {
                            onAddSelectedToAlbum(targets)
                        }
                    }
                )
            }
        }



        GalleryFloatingSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
