package com.amresalehin.emregallery.ui

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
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
import com.amresalehin.emregallery.data.CustomMapPlace
import com.amresalehin.emregallery.data.CustomPlaceShape
import com.amresalehin.emregallery.data.PlaceVertex
import android.provider.OpenableColumns
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.ReconstructedTrajectorySegment
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import com.amresalehin.emregallery.data.TimelineBackupSummary
import com.amresalehin.emregallery.data.TrajectoryEstimationOptions
import com.amresalehin.emregallery.data.TrajectoryEstimationReport
import com.amresalehin.emregallery.data.TrajectoryLocationEstimator
import com.amresalehin.emregallery.metadata.MetadataWriteEngine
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
    val radiusWithMargin = (radiusMeters * 1.35).coerceAtLeast(250.0)
    val latDelta = radiusWithMargin / 111_320.0
    val cosLat = kotlin.math.cos(Math.toRadians(latitude)).coerceAtLeast(0.1)
    val lonDelta = radiusWithMargin / (111_320.0 * cosLat)
    return BoundingBox(
        (latitude + latDelta).coerceAtMost(WORLD_VIEW_LAT_NORTH),
        (longitude + lonDelta).coerceAtMost(WORLD_VIEW_LON_EAST),
        (latitude - latDelta).coerceAtLeast(WORLD_VIEW_LAT_SOUTH),
        (longitude - lonDelta).coerceAtLeast(WORLD_VIEW_LON_WEST)
    )
}

/**
 * Computes a geographic bounding box framing a custom place's center and radius with visual margin.
 */
fun computeCustomPlaceBoundingBox(place: CustomMapPlace): BoundingBox {
    val boundary = place.resolvedBoundaryVertices()
    if (boundary.size >= 2) {
        val minLat = boundary.minOf { it.latitude }
        val maxLat = boundary.maxOf { it.latitude }
        val minLon = boundary.minOf { it.longitude }
        val maxLon = boundary.maxOf { it.longitude }
        val latPad = ((maxLat - minLat) * 0.25).coerceAtLeast(0.0015)
        val lonPad = ((maxLon - minLon) * 0.25).coerceAtLeast(0.0015)
        return BoundingBox(
            (maxLat + latPad).coerceAtMost(WORLD_VIEW_LAT_NORTH),
            (maxLon + lonPad).coerceAtMost(WORLD_VIEW_LON_EAST),
            (minLat - latPad).coerceAtLeast(WORLD_VIEW_LAT_SOUTH),
            (minLon - lonPad).coerceAtLeast(WORLD_VIEW_LON_WEST)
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
    viewModel: PhotoMapViewModel = viewModel()
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val locationPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) viewModel.rescanMedia(media)
    }

    var timelineDialogVisible by remember { mutableStateOf(false) }
    var timelineFileName by remember { mutableStateOf("") }
    var timelineCachePath by remember { mutableStateOf<String?>(null) }
    var timelineLoading by remember { mutableStateOf(false) }
    var timelineApplying by remember { mutableStateOf(false) }
    var timelineError by remember { mutableStateOf<String?>(null) }
    var timelineSizeWarning by remember { mutableStateOf<String?>(null) }
    var timelineSummary by remember { mutableStateOf<TimelineBackupSummary?>(null) }
    var timelineReport by remember { mutableStateOf<TrajectoryEstimationReport?>(null) }
    var timelineMaxAccuracyMeters by remember { mutableDoubleStateOf(250.0) }
    var timelineApplyTarget by remember { mutableStateOf(TimelineApplyTarget.MAP_ONLY) }
    var timelineMediaScope by remember { mutableStateOf(TimelineMediaScope.ALL) }
    var timelineSelectedFolders by remember { mutableStateOf<Set<String>>(emptySet()) }
    var timelineUseFileTime by remember { mutableStateOf(false) }
    var timelineAllowBoundary by remember { mutableStateOf(false) }
    var timelineClockOffsetMinutes by remember { mutableStateOf<Int?>(null) }
    var timelineSelectedDeviceTag by remember { mutableStateOf<String?>(null) }
    var timelineImportJob by remember { mutableStateOf<Job?>(null) }
    var mapOnlyEstimatedMedia by remember { mutableStateOf<List<Pair<MediaItem, GeoPoint>>>(emptyList()) }
    var trajectorySegments by remember { mutableStateOf<List<ReconstructedTrajectorySegment>>(emptyList()) }
    var activeTrajectoryOverlays by remember { mutableStateOf<List<Overlay>>(emptyList()) }
    var activeEstimatedOverlays by remember { mutableStateOf<List<Overlay>>(emptyList()) }

    val mediaByUri = remember(media) { media.associateBy { it.uri } }

    fun deleteTimelineCacheFile(path: String? = timelineCachePath) {
        if (!path.isNullOrBlank()) {
            runCatching { File(path).delete() }
        }
        if (path == timelineCachePath) {
            timelineCachePath = null
        }
    }

    fun runTimelineEstimation(
        path: String,
        useFileTime: Boolean = timelineUseFileTime,
        allowBoundary: Boolean = timelineAllowBoundary,
        manualOffsetMinutes: Int? = timelineClockOffsetMinutes,
        deviceTag: String? = timelineSelectedDeviceTag
    ) {
        timelineImportJob?.cancel()
        timelineLoading = true
        timelineError = null
        timelineImportJob = coroutineScope.launch {
            try {
                val summary = TrajectoryLocationEstimator.inspectBackup(
                    context = context,
                    timelineFilePath = path,
                    deviceTag = deviceTag
                )
                timelineSummary = summary
                if (!summary.success) {
                    timelineError = summary.error ?: "Could not parse Google Maps Timeline backup."
                } else {
                    val options = TrajectoryEstimationOptions(
                        allowBoundaryExtrapolation = allowBoundary,
                        clockOffsetSeconds = manualOffsetMinutes?.let { it * 60L },
                        autoSolveClockOffset = manualOffsetMinutes == null,
                        deviceTag = deviceTag,
                        allowFileTimeFallback = useFileTime
                    )
                    // Pass ALL media so existing real geotagged photos become EXIF anchors
                    val report = TrajectoryLocationEstimator.estimateMissingMediaLocations(
                        context = context,
                        timelineFilePath = path,
                        mediaItems = media,
                        options = options
                    )
                    timelineReport = report
                    if (report.success) {
                        val matchedFolders = report.estimates.mapNotNullTo(LinkedHashSet()) { est ->
                            mediaByUri[est.id]?.let { normalizeTimelineFolder(it.relativePath) }
                        }
                        timelineSelectedFolders = matchedFolders
                    } else {
                        timelineError = report.error ?: "Failed to match photos against Timeline history."
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                timelineError = t.message ?: "Failed to read Timeline backup file."
            } finally {
                timelineLoading = false
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            timelineImportJob?.cancel()
            deleteTimelineCacheFile()
        }
    }

    val timelinePickerLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        var displayName = "Timeline.json"
        var fileSizeBytes = -1L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx).ifBlank { displayName }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        fileSizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        val maxImportBytes = 250L * 1024L * 1024L
        val warnImportBytes = 50L * 1024L * 1024L

        timelineImportJob?.cancel()
        deleteTimelineCacheFile()
        timelineFileName = displayName
        timelineDialogVisible = true
        timelineLoading = true
        timelineError = null
        timelineSizeWarning = if (fileSizeBytes > warnImportBytes) {
            "Large backup (${fileSizeBytes / (1024 * 1024)} MB): parsing may take a moment."
        } else null
        timelineSummary = null
        timelineReport = null
        timelineSelectedDeviceTag = null
        timelineClockOffsetMinutes = null

        if (fileSizeBytes > maxImportBytes) {
            timelineLoading = false
            timelineError = "File is too large (${fileSizeBytes / (1024 * 1024)} MB). Maximum supported size is 250 MB."
            return@rememberLauncherForActivityResult
        }

        timelineImportJob = coroutineScope.launch {
            try {
                val ext = if (displayName.endsWith(".zip", ignoreCase = true)) "zip" else "json"
                val cachedFile = withContext(Dispatchers.IO) {
                    val outFile = File(context.cacheDir, "timeline_import_${System.currentTimeMillis()}.$ext")
                    var copied = 0L
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        outFile.outputStream().use { output ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                copied += read
                                if (copied > maxImportBytes) {
                                    outFile.delete()
                                    error("File exceeds 250 MB limit.")
                                }
                                output.write(buf, 0, read)
                            }
                        }
                    } ?: error("Unable to open the selected file.")
                    outFile
                }
                timelineCachePath = cachedFile.absolutePath
                runTimelineEstimation(cachedFile.absolutePath)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                timelineLoading = false
                timelineError = t.message ?: "Failed to read Timeline backup file."
            }
        }
    }

    val launchTimelinePicker: () -> Unit = {
        timelinePickerLauncher.launch(arrayOf("application/json", "application/zip", "text/plain", "*/*"))
    }

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
            !hasMediaLocationPermission(context)
        ) {
            locationPermLauncher.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }

    var mapRef by remember { mutableStateOf<MapView?>(null) }
    var placeEditor by remember { mutableStateOf<CustomPlaceEditorState?>(null) }
    var editorAreaLabel by remember { mutableStateOf<String?>(null) }
    var activePlaceOverlays by remember { mutableStateOf<List<Overlay>>(emptyList()) }
    // Prevents programmatic map animations from overwriting the editor's pin coordinates
    // while keeping manual pan/drag immediately responsive.
    val suppressCameraSyncUntilMs = remember { longArrayOf(0L) }

    fun suppressCameraSyncFor(durationMs: Long = 600L) {
        suppressCameraSyncUntilMs[0] = SystemClock.uptimeMillis() + durationMs
    }

    // Draw the live shape overlay (Circle, Box, or Polygon + vertex handles) either for the
    // active custom place editor or for the currently focused saved custom place.
    val overlayPlace = placeEditor?.toPreviewPlace() ?: uiState.focusedCustomPlace
    val overlayShape = placeEditor?.shape ?: uiState.focusedCustomPlace?.effectiveShape
    val overlayVertices = placeEditor?.vertices ?: uiState.focusedCustomPlace?.vertices.orEmpty()
    val isEditorOverlay = placeEditor != null

    LaunchedEffect(mapRef, overlayPlace, overlayShape, overlayVertices, isEditorOverlay) {
        val map = mapRef ?: return@LaunchedEffect
        activePlaceOverlays.forEach { map.overlays.remove(it) }
        val createdOverlays = ArrayList<Overlay>()

        if (overlayPlace != null && overlayShape != null) {
            val fillColor = if (isEditorOverlay) {
                android.graphics.Color.argb(46, 33, 150, 243)
            } else {
                android.graphics.Color.argb(38, 33, 150, 243)
            }
            val strokeColor = if (isEditorOverlay) {
                android.graphics.Color.argb(235, 33, 150, 243)
            } else {
                android.graphics.Color.argb(200, 33, 150, 243)
            }
            val strokeWidth = if (isEditorOverlay) 4.5f else 3.5f

            when (overlayShape) {
                CustomPlaceShape.CIRCLE -> {
                    val center = GeoPoint(overlayPlace.latitude, overlayPlace.longitude)
                    val polygon = Polygon(map).apply {
                        points = Polygon.pointsAsCircle(center, overlayPlace.radiusMeters)
                        fillPaint.color = fillColor
                        outlinePaint.color = strokeColor
                        outlinePaint.strokeWidth = strokeWidth
                        title = overlayPlace.name
                        setOnClickListener { _, _, _ -> false }
                    }
                    createdOverlays.add(polygon)
                }
                CustomPlaceShape.BOX -> {
                    if (overlayVertices.size >= 2) {
                        val boundary = overlayPlace.resolvedBoundaryVertices()
                            .map { GeoPoint(it.latitude, it.longitude) }
                        val polygon = Polygon(map).apply {
                            points = boundary
                            fillPaint.color = fillColor
                            outlinePaint.color = strokeColor
                            outlinePaint.strokeWidth = strokeWidth
                            title = overlayPlace.name
                            setOnClickListener { _, _, _ -> false }
                        }
                        createdOverlays.add(polygon)
                    }
                }
                CustomPlaceShape.POLYGON -> {
                    if (overlayVertices.size >= 3) {
                        val polygon = Polygon(map).apply {
                            points = overlayVertices.map { GeoPoint(it.latitude, it.longitude) }
                            fillPaint.color = fillColor
                            outlinePaint.color = strokeColor
                            outlinePaint.strokeWidth = strokeWidth
                            title = overlayPlace.name
                            setOnClickListener { _, _, _ -> false }
                        }
                        createdOverlays.add(polygon)
                    } else if (overlayVertices.size == 2) {
                        val line = Polyline(map).apply {
                            setPoints(overlayVertices.map { GeoPoint(it.latitude, it.longitude) })
                            outlinePaint.color = strokeColor
                            outlinePaint.strokeWidth = strokeWidth
                        }
                        createdOverlays.add(line)
                    }
                }
            }

            // Draw subtle vertex dot handles while editing Box or Polygon so each tap is visible
            if (isEditorOverlay && overlayShape != CustomPlaceShape.CIRCLE && overlayVertices.isNotEmpty()) {
                val dotRadiusMeters = (12.0 * (1 shl (18 - map.zoomLevelDouble.toInt().coerceIn(4, 18)))).coerceIn(8.0, 2500.0)
                overlayVertices.forEach { v ->
                    val dot = Polygon(map).apply {
                        points = Polygon.pointsAsCircle(GeoPoint(v.latitude, v.longitude), dotRadiusMeters)
                        fillPaint.color = android.graphics.Color.argb(245, 33, 150, 243)
                        outlinePaint.color = android.graphics.Color.WHITE
                        outlinePaint.strokeWidth = 3f
                        setOnClickListener { _, _, _ -> false }
                    }
                    createdOverlays.add(dot)
                }
            }
        }

        createdOverlays.forEach { map.overlays.add(it) }
        activePlaceOverlays = createdOverlays
        map.invalidate()
    }

    LaunchedEffect(mapRef, trajectorySegments) {
        val map = mapRef ?: return@LaunchedEffect
        activeTrajectoryOverlays.forEach { map.overlays.remove(it) }
        val createdPolylines = ArrayList<Overlay>()
        trajectorySegments.forEach { segment ->
            if (segment.points.size >= 2) {
                val polyline = Polyline(map).apply {
                    setPoints(segment.points.map { it.toGeoPoint() })
                    outlinePaint.color = android.graphics.Color.argb(210, 0, 150, 136)
                    outlinePaint.strokeWidth = 6f
                }
                createdPolylines.add(polyline)
            }
        }
        createdPolylines.forEach { map.overlays.add(0, it) }
        activeTrajectoryOverlays = createdPolylines
        map.invalidate()
    }

    // Render map-only estimated pins as distinct amber markers so they are never confused with camera GPS
    LaunchedEffect(mapRef, mapOnlyEstimatedMedia) {
        val map = mapRef ?: return@LaunchedEffect
        activeEstimatedOverlays.forEach { map.overlays.remove(it) }
        val createdMarkers = ArrayList<Overlay>()
        val radiusMeters = 35.0
        mapOnlyEstimatedMedia.forEach { (item, pt) ->
            val ring = Polygon(map).apply {
                points = Polygon.pointsAsCircle(pt, radiusMeters)
                fillPaint.color = android.graphics.Color.argb(95, 255, 160, 0)
                outlinePaint.color = android.graphics.Color.argb(240, 230, 81, 0)
                outlinePaint.strokeWidth = 3.5f
                title = "${item.name} (Estimated)"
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
        uiState.locatedMedia,
        placeEditor?.latitude,
        placeEditor?.longitude,
        placeEditor?.radiusMeters,
        placeEditor?.shape,
        placeEditor?.vertices
    ) {
        val editor = placeEditor ?: return@remember 0
        if (!editor.hasValidGeometry) return@remember 0
        countMediaInCustomPlace(
            locatedMedia = uiState.locatedMedia,
            place = editor.toPreviewPlace()
        )
    }

    var lastFocusedUri by remember { mutableStateOf<String?>(null) }

    // Map GPS indexing continues in the background via PhotoMapBackgroundIndexer.
    LaunchedEffect(viewModel, media) {
        viewModel.loadAndScanMedia(media)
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

    val timelineFolderOptions = remember(timelineReport, mediaByUri) {
        val estimates = timelineReport?.estimates.orEmpty()
        if (estimates.isEmpty()) return@remember emptyList()
        val counts = LinkedHashMap<String, Int>()
        estimates.forEach { est ->
            val item = mediaByUri[est.id] ?: return@forEach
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

    val timelineHasMatchedVideos = remember(timelineReport, mediaByUri) {
        timelineReport?.estimates.orEmpty().any { est -> mediaByUri[est.id]?.isVideo == true }
    }

    val filteredTimelineEstimates = remember(
        timelineReport,
        timelineMaxAccuracyMeters,
        timelineSelectedFolders,
        timelineMediaScope,
        mediaByUri
    ) {
        val report = timelineReport ?: return@remember emptyList()
        val accuracyFiltered = TrajectoryLocationEstimator.filterApplicableEstimates(
            estimates = report.estimates,
            maxAccuracyMeters = timelineMaxAccuracyMeters
        )
        accuracyFiltered.filter { est ->
            val item = mediaByUri[est.id] ?: return@filter false
            val folderOk = timelineSelectedFolders.contains(normalizeTimelineFolder(item.relativePath))
            val mediaOk = timelineMediaScope == TimelineMediaScope.ALL || !item.isVideo
            folderOk && mediaOk
        }
    }

    val displayedLocatedMedia = uiState.filteredLocatedMedia

    val onFitAllPhotos: () -> Unit = {
        viewModel.focusCustomPlace(null)
        mapRef?.let { map ->
            val allPts = displayedLocatedMedia.map { it.second } + mapOnlyEstimatedMedia.map { it.second }
            fitPointsToMap(map, allPts, animated = true)
        }
    }

    var selectedTab by rememberSaveable { mutableStateOf(PhotoMapTab.EXPLORE) }
    var isDrawerExpanded by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = placeEditor != null || selectedTab == PhotoMapTab.PLACES || isDrawerExpanded) {
        when {
            placeEditor != null -> placeEditor = null
            isDrawerExpanded -> isDrawerExpanded = false
            else -> selectedTab = PhotoMapTab.EXPLORE
        }
    }

    val startCreatingPlace: (GeoPoint?) -> Unit = { explicitPoint ->
        isDrawerExpanded = false
        val map = mapRef
        val center = explicitPoint ?: map?.mapCenter?.takeIf {
            it.latitude.isFinite() && it.longitude.isFinite()
        }?.let { GeoPoint(it.latitude, it.longitude) }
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
            suppressCameraSyncFor(650L)
            if (explicitPoint != null || map.zoomLevelDouble < 11.0) {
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
        placeEditor = CustomPlaceEditorState(
            editingPlaceId = place.id,
            name = place.name,
            latitude = place.latitude,
            longitude = place.longitude,
            radiusMeters = place.radiusMeters,
            shape = place.effectiveShape,
            vertices = place.vertices
        )
        mapRef?.let { map ->
            suppressCameraSyncFor(650L)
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
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = "Deleted \"${place.name}\"",
                actionLabel = "Undo",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.restoreCustomPlace(place)
                mapRef?.let { map ->
                    fitBounds(
                        map = map,
                        bounds = computeCustomPlaceBoundingBox(place),
                        animated = true,
                        maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                    )
                }
            }
        }
    }

    val density = LocalDensity.current
    var collapsedDrawerHeightPx by remember { mutableIntStateOf(0) }
    val effectiveExpanded = isDrawerExpanded && placeEditor == null
    val expansionFraction by animateFloatAsState(
        targetValue = if (effectiveExpanded) 1f else 0f,
        animationSpec = spring(dampingRatio = 1f, stiffness = 420f),
        label = "photo_map_drawer_expansion"
    )

    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val collapsedDrawerHeight = with(density) {
                if (collapsedDrawerHeightPx > 0) collapsedDrawerHeightPx.toDp()
                else (maxHeight * 0.46f).coerceAtLeast(220.dp)
            }
            val clampedExpansion = expansionFraction.coerceIn(0f, 1f)
            val drawerHeight = lerp(collapsedDrawerHeight, maxHeight, clampedExpansion).coerceAtLeast(0.dp)
            val horizontalPadding = lerp(16.dp, 0.dp, clampedExpansion).coerceAtLeast(0.dp)
            val topPadding = lerp(6.dp, 0.dp, clampedExpansion).coerceAtLeast(0.dp)
            val bottomPadding = lerp(12.dp, 0.dp, clampedExpansion).coerceAtLeast(0.dp)
            val cornerRadius = lerp(20.dp, 0.dp, clampedExpansion).coerceAtLeast(0.dp)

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
                    onImportTimeline = {
                        if (timelineCachePath != null && (timelineSummary != null || timelineReport != null)) {
                            timelineDialogVisible = true
                        } else {
                            launchTimelinePicker()
                        }
                    },
                    isEditingCustomPlace = placeEditor != null,
                    editingPlaceTitle = if (placeEditor?.isEditing == true) "Edit place" else "New place",
                    onCancelEditPlace = { placeEditor = null },
                    onFitEditingPlace = {
                        val editor = placeEditor
                        val map = mapRef
                        if (editor != null && map != null) {
                            suppressCameraSyncFor(650L)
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
                            locatedMedia = displayedLocatedMedia,
                            mapLayer = uiState.mapLayer,
                            loading = uiState.loading,
                            scanProgress = uiState.scanProgress,
                            scanTotal = uiState.scanTotal,
                            onMapReady = { map -> mapRef = map },
                            onBoundsChanged = { bounds -> viewModel.updateVisibleMapBounds(bounds) },
                            isPickingPlaceLocation = placeEditor?.shape == CustomPlaceShape.CIRCLE,
                            onMapUserTouch = {
                                suppressCameraSyncUntilMs[0] = 0L
                            },
                            onMapCenterChanged = { center ->
                                val current = placeEditor
                                if (current != null &&
                                    current.shape == CustomPlaceShape.CIRCLE &&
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
                                    when (current.shape) {
                                        CustomPlaceShape.CIRCLE -> {
                                            placeEditor = current.copy(
                                                latitude = tappedPoint.latitude,
                                                longitude = tappedPoint.longitude
                                            )
                                            suppressCameraSyncFor(550L)
                                            mapRef?.controller?.animateTo(tappedPoint)
                                        }
                                        CustomPlaceShape.BOX -> {
                                            val pt = PlaceVertex(tappedPoint.latitude, tappedPoint.longitude)
                                            val nextVertices = if (current.vertices.size >= 2) listOf(pt) else current.vertices + pt
                                            val nextCenter = CustomMapPlace.computeCentroid(nextVertices)
                                            placeEditor = current.copy(
                                                vertices = nextVertices,
                                                latitude = nextCenter?.latitude ?: current.latitude,
                                                longitude = nextCenter?.longitude ?: current.longitude
                                            )
                                        }
                                        CustomPlaceShape.POLYGON -> {
                                            val pt = PlaceVertex(tappedPoint.latitude, tappedPoint.longitude)
                                            val nextVertices = current.vertices + pt
                                            val nextCenter = CustomMapPlace.computeCentroid(nextVertices)
                                            placeEditor = current.copy(
                                                vertices = nextVertices,
                                                latitude = nextCenter?.latitude ?: current.latitude,
                                                longitude = nextCenter?.longitude ?: current.longitude
                                            )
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
                                    if (current.shape == CustomPlaceShape.CIRCLE) {
                                        placeEditor = current.copy(
                                            latitude = pressedPoint.latitude,
                                            longitude = pressedPoint.longitude
                                        )
                                        suppressCameraSyncFor(550L)
                                        mapRef?.controller?.animateTo(pressedPoint)
                                    } else {
                                        val pt = PlaceVertex(pressedPoint.latitude, pressedPoint.longitude)
                                        val nextVertices = if (current.shape == CustomPlaceShape.BOX && current.vertices.size >= 2) {
                                            listOf(pt)
                                        } else {
                                            current.vertices + pt
                                        }
                                        val nextCenter = CustomMapPlace.computeCentroid(nextVertices)
                                        placeEditor = current.copy(
                                            vertices = nextVertices,
                                            latitude = nextCenter?.latitude ?: current.latitude,
                                            longitude = nextCenter?.longitude ?: current.longitude
                                        )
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
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        )

                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .onSizeChanged { size ->
                                    if (size.height > 0) collapsedDrawerHeightPx = size.height
                                }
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
                            if (current.shape != nextShape) {
                                val preserved = when (nextShape) {
                                    CustomPlaceShape.CIRCLE -> emptyList()
                                    CustomPlaceShape.BOX -> current.vertices.take(2)
                                    CustomPlaceShape.POLYGON -> current.vertices
                                }
                                placeEditor = current.copy(shape = nextShape, vertices = preserved)
                            }
                        },
                        onRadiusChange = { newRadius ->
                            placeEditor = placeEditor?.copy(radiusMeters = newRadius)
                        },
                        onSelectRadiusPreset = { presetRadius ->
                            val updated = placeEditor?.copy(radiusMeters = presetRadius) ?: return@CustomPlaceEditorCard
                            placeEditor = updated
                            mapRef?.let { map ->
                                suppressCameraSyncFor(550L)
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
                            if (current.vertices.isNotEmpty()) {
                                val nextVertices = current.vertices.dropLast(1)
                                val nextCenter = CustomMapPlace.computeCentroid(nextVertices)
                                placeEditor = current.copy(
                                    vertices = nextVertices,
                                    latitude = nextCenter?.latitude ?: current.latitude,
                                    longitude = nextCenter?.longitude ?: current.longitude
                                )
                            }
                        },
                        onClearVertices = {
                            placeEditor = placeEditor?.copy(vertices = emptyList())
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
                        onCancel = { placeEditor = null },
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
                        viewportCount = uiState.viewportMedia.size,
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
                        onPhotoClick = { photo, _ -> onOpen(photo) },
                        isExpanded = isDrawerExpanded,
                        onToggleExpand = { isDrawerExpanded = !isDrawerExpanded },
                        onSetExpanded = { isDrawerExpanded = it },
                        cornerRadius = cornerRadius,
                        outerPadding = drawerPadding,
                        modifier = drawerModifier
                    )
                }

                else -> {
                    PhotoMapPlacesTabContent(
                        customPlaceItems = uiState.customPlaceItems,
                        geocodedPlaces = uiState.geocodedPlaces,
                        isResolvingPlaces = uiState.isResolvingPlaces,
                        focusedCustomPlaceId = uiState.focusedCustomPlaceId,
                        onAddPlace = { startCreatingPlace(null) },
                        onSelectPlace = { place ->
                            isDrawerExpanded = false
                            selectedTab = PhotoMapTab.EXPLORE
                            val custom = place.customPlace
                            if (place.isCustom && custom != null) {
                                viewModel.focusCustomPlace(custom.id)
                                val targetBounds = computeCustomPlaceBoundingBox(custom)
                                viewModel.updateVisibleMapBounds(targetBounds)
                                mapRef?.let { map ->
                                    fitBounds(
                                        map = map,
                                        bounds = targetBounds,
                                        animated = true,
                                        maxZoom = CUSTOM_PLACE_MAX_FIT_ZOOM
                                    )
                                }
                            } else {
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
                        onToggleExpand = { isDrawerExpanded = !isDrawerExpanded },
                        onSetExpanded = { isDrawerExpanded = it },
                        cornerRadius = cornerRadius,
                        outerPadding = drawerPadding,
                        modifier = drawerModifier
                    )
                }
            }
        }

        if (timelineDialogVisible) {
            val hasMediaLocPerm = PhotoMapLocationCache.hasMediaLocationPermission(context)
            val embeddedBlockedReason = when {
                !hasMediaLocPerm -> "Grant media-location permission before writing embedded EXIF so existing camera GPS is not overwritten."
                uiState.loading -> "Wait for the gallery GPS scan to finish before writing embedded EXIF."
                else -> null
            }
            val reviewItems = remember(filteredTimelineEstimates, mediaByUri) {
                filteredTimelineEstimates.take(25).mapNotNull { est ->
                    val item = mediaByUri[est.id] ?: return@mapNotNull null
                    TimelineReviewItem(
                        item = item,
                        estimate = est,
                        captureTimeMs = TrajectoryLocationEstimator.resolveCaptureTimestampMs(
                            item,
                            allowFileTimeFallback = timelineUseFileTime
                        ) ?: 0L
                    )
                }
            }
            TimelineImportDialog(
                fileName = timelineFileName,
                isLoading = timelineLoading,
                isApplying = timelineApplying,
                errorMessage = timelineError,
                sizeWarning = timelineSizeWarning,
                summary = timelineSummary,
                report = timelineReport,
                applicableCount = filteredTimelineEstimates.size,
                reviewItems = reviewItems,
                applyTarget = timelineApplyTarget,
                onSelectApplyTarget = { timelineApplyTarget = it },
                embeddedBlockedReason = embeddedBlockedReason,
                folderOptions = timelineFolderOptions,
                selectedFolders = timelineSelectedFolders,
                onToggleFolder = { folder ->
                    timelineSelectedFolders = if (folder in timelineSelectedFolders) {
                        timelineSelectedFolders - folder
                    } else {
                        timelineSelectedFolders + folder
                    }
                },
                onSelectAllFolders = {
                    timelineSelectedFolders = timelineFolderOptions.mapTo(LinkedHashSet()) { it.folderPath }
                },
                onClearFolders = {
                    timelineSelectedFolders = emptySet()
                },
                mediaScope = timelineMediaScope,
                hasMatchedVideos = timelineHasMatchedVideos,
                onSelectMediaScope = { timelineMediaScope = it },
                maxAccuracyMeters = timelineMaxAccuracyMeters,
                onSelectMaxAccuracy = { timelineMaxAccuracyMeters = it },
                useFileTimeFallback = timelineUseFileTime,
                onToggleUseFileTimeFallback = { enabled ->
                    timelineUseFileTime = enabled
                    timelineCachePath?.let { runTimelineEstimation(it, useFileTime = enabled) }
                },
                allowBoundaryExtrapolation = timelineAllowBoundary,
                onToggleAllowBoundaryExtrapolation = { enabled ->
                    timelineAllowBoundary = enabled
                    timelineCachePath?.let { runTimelineEstimation(it, allowBoundary = enabled) }
                },
                manualClockOffsetMinutes = timelineClockOffsetMinutes,
                onSelectManualClockOffsetMinutes = { mins ->
                    timelineClockOffsetMinutes = mins
                    timelineCachePath?.let { runTimelineEstimation(it, manualOffsetMinutes = mins) }
                },
                selectedDeviceTag = timelineSelectedDeviceTag,
                onSelectDeviceTag = { tag ->
                    timelineSelectedDeviceTag = tag
                    timelineCachePath?.let { runTimelineEstimation(it, deviceTag = tag) }
                },
                hasActiveTrajectoryOverlay = trajectorySegments.isNotEmpty(),
                onToggleTrajectoryPath = {
                    if (trajectorySegments.isNotEmpty()) {
                        trajectorySegments = emptyList()
                    } else {
                        val path = timelineCachePath ?: return@TimelineImportDialog
                        coroutineScope.launch {
                            val anchors = withContext(Dispatchers.IO) {
                                val cached = PhotoMapLocationCache.getInstance(context).loadAll()
                                TrajectoryLocationEstimator.buildAnchorsFromMediaAndCache(media, cached)
                            }
                            val polyReport = TrajectoryLocationEstimator.reconstructPolylines(
                                context = context,
                                timelineFilePath = path,
                                anchors = anchors,
                                deviceTag = timelineSelectedDeviceTag
                            )
                            if (polyReport.success && polyReport.segments.isNotEmpty()) {
                                trajectorySegments = polyReport.segments
                                val allPoints = polyReport.segments.flatMap { seg ->
                                    seg.points.map { it.toGeoPoint() }
                                }
                                mapRef?.let { map ->
                                    fitPointsToMap(map, allPoints, animated = true)
                                }
                                timelineDialogVisible = false
                                snackbarHostState.showSnackbar(
                                    message = "Showing ${polyReport.segmentCount} trajectory segment(s) on map",
                                    duration = SnackbarDuration.Short
                                )
                            } else {
                                timelineError = polyReport.error ?: "No trajectory path segments found in this backup."
                            }
                        }
                    }
                },
                activeMapOnlyPinCount = mapOnlyEstimatedMedia.size,
                onClearMapOnlyPins = {
                    mapOnlyEstimatedMedia = emptyList()
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(
                            message = "Cleared map-only estimated pins",
                            duration = SnackbarDuration.Short
                        )
                    }
                },
                onPickAnotherFile = { launchTimelinePicker() },
                onApplyEstimates = {
                    if (timelineApplying || filteredTimelineEstimates.isEmpty()) return@TimelineImportDialog
                    val writeMode = timelineApplyTarget.writeMode
                    if (writeMode != null && writeMode != com.amresalehin.emregallery.metadata.MetadataWriteMode.SIDECAR_ONLY && embeddedBlockedReason != null) {
                        timelineError = embeddedBlockedReason
                        return@TimelineImportDialog
                    }
                    if (writeMode == null) {
                        val previewPins = filteredTimelineEstimates.mapNotNull { est ->
                            val item = mediaByUri[est.id] ?: return@mapNotNull null
                            item to est.toGeoPoint()
                        }
                        mapOnlyEstimatedMedia = previewPins
                        timelineDialogVisible = false
                        mapRef?.let { map ->
                            fitPointsToMap(map, previewPins.map { it.second }, animated = true)
                        }
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                message = "Showing ${previewPins.size} estimated item(s) on map (amber rings, no files modified)",
                                duration = SnackbarDuration.Long
                            )
                        }
                    } else {
                        timelineApplying = true
                        coroutineScope.launch {
                            try {
                                val applySummary = TrajectoryLocationEstimator.applyEstimatesToMedia(
                                    context = context,
                                    mediaByUri = mediaByUri,
                                    estimates = filteredTimelineEstimates,
                                    maxAccuracyMeters = timelineMaxAccuracyMeters,
                                    writeMode = writeMode
                                )
                                timelineDialogVisible = false
                                if (applySummary.appliedCount > 0) {
                                    val writtenUris = filteredTimelineEstimates.mapTo(HashSet()) { it.id }
                                    mapOnlyEstimatedMedia = mapOnlyEstimatedMedia.filter { it.first.uri !in writtenUris }
                                    viewModel.rescanMedia(media)
                                }
                                val msg = buildString {
                                    append("Applied GPS (${timelineApplyTarget.chipLabel}) to ${applySummary.appliedCount} item(s)")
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
                            } catch (t: Throwable) {
                                timelineError = t.message ?: "Failed to write estimated GPS metadata."
                            } finally {
                                timelineApplying = false
                            }
                        }
                    }
                },
                onDismiss = {
                    if (!timelineApplying) {
                        timelineImportJob?.cancel()
                        timelineLoading = false
                        timelineDialogVisible = false
                        if (trajectorySegments.isEmpty()) {
                            deleteTimelineCacheFile()
                        }
                    }
                }
            )
        }

        GalleryFloatingSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
