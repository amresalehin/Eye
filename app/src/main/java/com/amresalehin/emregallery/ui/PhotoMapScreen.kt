package com.amresalehin.emregallery.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.amresalehin.emregallery.data.MediaItem
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView

const val WORLD_VIEW_LAT_NORTH = 85.0511
const val WORLD_VIEW_LAT_SOUTH = -85.0511
const val WORLD_VIEW_LON_WEST = -180.0
const val WORLD_VIEW_LON_EAST = 180.0

const val MIN_MAP_ZOOM = 2.0
const val MAX_MAP_ZOOM = 19.0
const val DEFAULT_WORLD_ZOOM = 2.5
const val SINGLE_PHOTO_ZOOM = 15.0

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
 * Fits the given bounding box on the map with standard edge padding and predictable zoom limits.
 */
/**
 * Computes a geographic bounding box framing a custom place's center and radius with visual margin.
 */
fun computeCustomPlaceBoundingBox(place: com.amresalehin.emregallery.data.CustomMapPlace): BoundingBox {
    val radiusWithMargin = (place.radiusMeters * 1.35).coerceAtLeast(250.0)
    val latDelta = radiusWithMargin / 111_320.0
    val cosLat = kotlin.math.cos(Math.toRadians(place.latitude)).coerceAtLeast(0.1)
    val lonDelta = radiusWithMargin / (111_320.0 * cosLat)
    return BoundingBox(
        (place.latitude + latDelta).coerceAtMost(WORLD_VIEW_LAT_NORTH),
        (place.longitude + lonDelta).coerceAtMost(WORLD_VIEW_LON_EAST),
        (place.latitude - latDelta).coerceAtLeast(WORLD_VIEW_LAT_SOUTH),
        (place.longitude - lonDelta).coerceAtLeast(WORLD_VIEW_LON_WEST)
    )
}

fun fitBounds(
    map: MapView,
    bounds: BoundingBox,
    animated: Boolean = true,
    paddingDp: Int = 48
) {
    if (map.width <= 0 || map.height <= 0) {
        map.post { fitBounds(map, bounds, animated, paddingDp) }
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
        map.zoomToBoundingBox(bounds, animated, paddingPx)
        val clampedZoom = map.zoomLevelDouble.coerceIn(MIN_MAP_ZOOM, SINGLE_PHOTO_ZOOM)
        if (map.zoomLevelDouble != clampedZoom) {
            map.controller.setZoom(clampedZoom)
        }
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
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val locationPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) viewModel.rescanMedia(media)
    }

    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
            !hasMediaLocationPermission(context)
        ) {
            locationPermLauncher.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }

    var mapRef by remember { mutableStateOf<MapView?>(null) }
    var showCreatePlaceDialog by remember { mutableStateOf(false) }
    var editingPlace by remember { mutableStateOf<com.amresalehin.emregallery.data.CustomMapPlace?>(null) }
    var pendingPlaceCenter by remember { mutableStateOf<GeoPoint?>(null) }
    var activePlacePolygon by remember { mutableStateOf<org.osmdroid.views.overlay.Polygon?>(null) }

    // Draw a subtle radius circle overlay when navigating to a custom place (visual only; never filters photos).
    LaunchedEffect(mapRef, uiState.focusedCustomPlace) {
        val map = mapRef ?: return@LaunchedEffect
        activePlacePolygon?.let { map.overlays.remove(it) }
        activePlacePolygon = null
        val place = uiState.focusedCustomPlace
        if (place != null) {
            val center = GeoPoint(place.latitude, place.longitude)
            val polygon = org.osmdroid.views.overlay.Polygon(map).apply {
                points = org.osmdroid.views.overlay.Polygon.pointsAsCircle(center, place.radiusMeters)
                fillPaint.color = android.graphics.Color.argb(38, 33, 150, 243)
                outlinePaint.color = android.graphics.Color.argb(200, 33, 150, 243)
                outlinePaint.strokeWidth = 3.5f
                title = place.name
            }
            map.overlays.add(polygon)
            activePlacePolygon = polygon
            map.invalidate()
        } else {
            map.invalidate()
        }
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

    val onFitAllPhotos: () -> Unit = {
        viewModel.focusCustomPlace(null)
        mapRef?.let { map ->
            fitPointsToMap(map, uiState.filteredLocatedMedia.map { it.second }, animated = true)
        }
    }

    var selectedTab by rememberSaveable { mutableStateOf(PhotoMapTab.EXPLORE) }
    var isDrawerExpanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = selectedTab == PhotoMapTab.PLACES || isDrawerExpanded) {
        if (isDrawerExpanded) {
            isDrawerExpanded = false
        } else {
            selectedTab = PhotoMapTab.EXPLORE
        }
    }

    val openAddPlaceDialog: () -> Unit = {
        val center = mapRef?.mapCenter
        pendingPlaceCenter = if (center != null) {
            GeoPoint(center.latitude, center.longitude)
        } else {
            uiState.locatedMedia.firstOrNull()?.second ?: GeoPoint(22.5726, 88.3639)
        }
        editingPlace = null
        showCreatePlaceDialog = true
    }


    val density = LocalDensity.current
    var collapsedDrawerHeightPx by remember { mutableIntStateOf(0) }
    val expansionFraction by animateFloatAsState(
        targetValue = if (isDrawerExpanded) 1f else 0f,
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
                    onAddPlace = openAddPlaceDialog
                )

                // Keep PhotoMapViewContainer mounted at its split-view size so the MapView
                // never detaches, reloads tiles, or alters viewportMedia while expanded or on Places.
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.fillMaxSize()) {
                        PhotoMapViewContainer(
                            locatedMedia = uiState.filteredLocatedMedia,
                            mapLayer = uiState.mapLayer,
                            loading = uiState.loading,
                            scanProgress = uiState.scanProgress,
                            scanTotal = uiState.scanTotal,
                            onMapReady = { map -> mapRef = map },
                            onBoundsChanged = { bounds -> viewModel.updateVisibleMapBounds(bounds) },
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

            if (selectedTab == PhotoMapTab.EXPLORE) {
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
            } else {
                PhotoMapPlacesTabContent(
                    customPlaceItems = uiState.customPlaceItems,
                    geocodedPlaces = uiState.geocodedPlaces,
                    isResolvingPlaces = uiState.isResolvingPlaces,
                    focusedCustomPlaceId = uiState.focusedCustomPlaceId,
                    onAddPlace = openAddPlaceDialog,
                    onSelectPlace = { place ->
                        isDrawerExpanded = false
                        val custom = place.customPlace
                        if (place.isCustom && custom != null) {
                            viewModel.focusCustomPlace(custom.id)
                            mapRef?.let { map ->
                                fitBounds(map, computeCustomPlaceBoundingBox(custom), animated = true)
                            }
                        } else {
                            viewModel.focusCustomPlace(null)
                            mapRef?.let { map ->
                                val points = place.mediaItems.map { it.second }
                                if (points.isNotEmpty()) {
                                    fitPointsToMap(map, points, animated = true)
                                } else {
                                    focusSinglePhoto(map, GeoPoint(place.latitude, place.longitude), animated = true)
                                }
                            }
                        }
                    },
                    onEditPlace = { place ->
                        editingPlace = place
                        pendingPlaceCenter = GeoPoint(place.latitude, place.longitude)
                        showCreatePlaceDialog = true
                    },
                    onDeletePlace = { place ->
                        viewModel.deleteCustomPlace(place.id)
                    },
                    isExpanded = isDrawerExpanded,
                    onToggleExpand = { isDrawerExpanded = !isDrawerExpanded },
                    onSetExpanded = { isDrawerExpanded = it },
                    cornerRadius = cornerRadius,
                    outerPadding = drawerPadding,
                    modifier = drawerModifier
                )
            }
        }

        if (showCreatePlaceDialog) {
            val targetCenter = pendingPlaceCenter ?: GeoPoint(22.5726, 88.3639)
            var placeName by remember(editingPlace, targetCenter) { mutableStateOf(editingPlace?.name.orEmpty()) }
            var radiusMeters by remember(editingPlace) { mutableFloatStateOf((editingPlace?.radiusMeters ?: 500.0).toFloat()) }
            val radiusLabel = if (radiusMeters >= 1000f) {
                String.format(java.util.Locale.US, "%.1f km", radiusMeters / 1000f)
            } else {
                "${radiusMeters.toInt()} m"
            }

            AlertDialog(
                onDismissRequest = { showCreatePlaceDialog = false },
                title = { Text(if (editingPlace == null) "Set custom place" else "Edit custom place") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = placeName,
                            onValueChange = { placeName = it },
                            label = { Text("Place name (e.g. Home, Office)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Center: ${String.format(java.util.Locale.US, "%.4f, %.4f", targetCenter.latitude, targetCenter.longitude)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Radius", style = MaterialTheme.typography.labelMedium)
                                Text(radiusLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = radiusMeters,
                                onValueChange = { radiusMeters = it },
                                valueRange = 100f..10000f
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = placeName.isNotBlank(),
                        onClick = {
                            val existing = editingPlace
                            if (existing != null) {
                                viewModel.updateCustomPlace(
                                    existing.copy(
                                        name = placeName.trim(),
                                        radiusMeters = radiusMeters.toDouble()
                                    )
                                )
                            } else {
                                val created = viewModel.addCustomPlace(
                                    name = placeName.trim(),
                                    latitude = targetCenter.latitude,
                                    longitude = targetCenter.longitude,
                                    radiusMeters = radiusMeters.toDouble()
                                )
                                mapRef?.let { map ->
                                    fitBounds(map, computeCustomPlaceBoundingBox(created), animated = true)
                                }
                            }
                            showCreatePlaceDialog = false
                        }
                    ) {
                        Text("Save")
                    }
                },
                dismissButton = {
                    Row {
                        editingPlace?.let { existing ->
                            TextButton(
                                onClick = {
                                    viewModel.deleteCustomPlace(existing.id)
                                    showCreatePlaceDialog = false
                                }
                            ) {
                                Text("Delete", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        TextButton(onClick = { showCreatePlaceDialog = false }) {
                            Text("Cancel")
                        }
                    }
                }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
        )
    }
}
