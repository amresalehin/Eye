package com.amresalehin.emregallery.ui

import android.content.Context
import android.view.View
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.amresalehin.emregallery.R
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.setValue
import com.amresalehin.emregallery.data.CustomMapPlace
import com.amresalehin.emregallery.data.FuzzySearchMatcher

enum class PhotoMapTab {
    EXPLORE,
    PLACES
}

@Composable
fun PhotoMapTopBar(
    mapLayer: String,
    showMapLayerMenu: Boolean,
    onBack: () -> Unit,
    onOpenLayerMenu: () -> Unit,
    onDismissLayerMenu: () -> Unit,
    onSelectLayer: (String) -> Unit,
    onFitAllPhotos: () -> Unit,
    selectedTab: PhotoMapTab = PhotoMapTab.EXPLORE,
    onSelectTab: (PhotoMapTab) -> Unit = {},
    onAddPlace: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(42.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
            }
        }

        // Centered Tab Switcher Pill (Explore / Places)
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier
                .align(Alignment.Center)
                .height(40.dp)
                .testTag("photo_map_tab_switcher")
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf(
                    PhotoMapTab.EXPLORE to "Explore",
                    PhotoMapTab.PLACES to "Places"
                ).forEach { (tab, label) ->
                    val isSelected = selectedTab == tab
                    Surface(
                        onClick = { onSelectTab(tab) },
                        shape = CircleShape,
                        color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                        modifier = Modifier
                            .fillMaxHeight()
                            .testTag("photo_map_tab_${label.lowercase(Locale.ROOT)}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (selectedTab == PhotoMapTab.EXPLORE) {
                Box {
                    Surface(
                        onClick = onOpenLayerMenu,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (mapLayer == "Satellite") Icons.Default.SatelliteAlt else Icons.Default.Layers,
                                contentDescription = "Map layer: $mapLayer",
                                modifier = Modifier.size(19.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    DropdownMenu(expanded = showMapLayerMenu, onDismissRequest = onDismissLayerMenu) {
                        DropdownMenuItem(
                            text = { Text("Standard map") },
                            leadingIcon = { Icon(Icons.Default.Map, contentDescription = null) },
                            trailingIcon = { if (mapLayer == "Standard") Icon(Icons.Default.Check, contentDescription = "Selected") },
                            onClick = { onSelectLayer("Standard") }
                        )
                        DropdownMenuItem(
                            text = { Text("Satellite") },
                            leadingIcon = { Icon(Icons.Default.SatelliteAlt, contentDescription = null) },
                            trailingIcon = { if (mapLayer == "Satellite") Icon(Icons.Default.Check, contentDescription = "Selected") },
                            onClick = { onSelectLayer("Satellite") }
                        )
                    }
                }

                Surface(
                    onClick = onFitAllPhotos,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.FilterCenterFocus, contentDescription = "Fit all media", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            } else {
                Surface(
                    onClick = onAddPlace,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .size(38.dp)
                        .testTag("photo_map_top_add_place_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.AddLocationAlt,
                            contentDescription = "Add place",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    }
                }
            }
        }
    }
}

/**
 * Container for the interactive map and its heatmap overlay.
 */
@Composable
fun PhotoMapViewContainer(
    locatedMedia: List<Pair<MediaItem, GeoPoint>>,
    mapLayer: String,
    loading: Boolean,
    scanProgress: Int,
    scanTotal: Int,
    onMapReady: (MapView) -> Unit,
    onBoundsChanged: (BoundingBox?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val latestOnMapReady = rememberUpdatedState(onMapReady)
    val latestOnBoundsChanged = rememberUpdatedState(onBoundsChanged)
    val heatmapPoints = remember(locatedMedia) { locatedMedia.map { it.second } }
    val heatmapOverlay = remember { PhotoHeatmapOverlay() }
    val mapInstance = remember { mutableStateOf<MapView?>(null) }

    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("photo_map_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp))) {
            AndroidView(
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)),
                factory = { ctx ->
                    Configuration.getInstance().userAgentValue = ctx.packageName
                    val savedCamera = loadSavedPhotoMapCamera(ctx)
                    MapView(ctx).apply {
                        var cameraInitialized = false
                        val cameraSaveRunnable = Runnable {
                            if (cameraInitialized) persistPhotoMapCamera(ctx, this@apply)
                        }
                        fun scheduleCameraPersistence() {
                            removeCallbacks(cameraSaveRunnable)
                            postDelayed(cameraSaveRunnable, 350L)
                        }

                        clipToOutline = true
                        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                        setTileSource(if (mapLayer == "Satellite") PhotoMapTiles.satelliteTileSource() else TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        setBuiltInZoomControls(false)
                        setVerticalMapRepetitionEnabled(false)
                        setHorizontalMapRepetitionEnabled(false)
                        setScrollableAreaLimitDouble(BoundingBox(85.0511, 180.0, -85.0511, -180.0))
                        minZoomLevel = MIN_MAP_ZOOM
                        maxZoomLevel = MAX_MAP_ZOOM
                        controller.setZoom(savedCamera?.zoom ?: DEFAULT_WORLD_ZOOM)
                        controller.setCenter(savedCamera?.let { GeoPoint(it.latitude, it.longitude) } ?: WORLD_VIEW_CENTER)

                        // Initialize the camera once after measurement. Indexing never reframes it.
                        addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                            val newW = right - left
                            val newH = bottom - top
                            if (newW > 0 && newH > 0 && !cameraInitialized) {
                                minZoomLevel = MIN_MAP_ZOOM
                                maxZoomLevel = MAX_MAP_ZOOM
                                if (savedCamera != null) {
                                    controller.setCenter(GeoPoint(savedCamera.latitude, savedCamera.longitude))
                                    controller.setZoom(savedCamera.zoom.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM))
                                } else {
                                    controller.setCenter(WORLD_VIEW_CENTER)
                                    controller.setZoom(DEFAULT_WORLD_ZOOM)
                                }
                                cameraInitialized = true
                                mapInstance.value = this
                                latestOnMapReady.value(this)
                                latestOnBoundsChanged.value(calculateMapBounds(this, ctx))
                                invalidate()
                            }
                        }

                        addMapListener(object : MapListener {
                            override fun onScroll(event: ScrollEvent?): Boolean {
                                latestOnBoundsChanged.value(calculateMapBounds(this@apply, ctx))
                                if (cameraInitialized) scheduleCameraPersistence()
                                return true
                            }
                            override fun onZoom(event: ZoomEvent?): Boolean {
                                latestOnBoundsChanged.value(calculateMapBounds(this@apply, ctx))
                                if (cameraInitialized) scheduleCameraPersistence()
                                return true
                            }
                        })

                        // Flush any pending camera save when the view leaves the screen,
                        // so the last pan/zoom is kept and no late save runs on a detached view.
                        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(v: View) = Unit
                            override fun onViewDetachedFromWindow(v: View) {
                                removeCallbacks(cameraSaveRunnable)
                                if (cameraInitialized) persistPhotoMapCamera(ctx, this@apply)
                            }
                        })
                    }
                },
                update = { map ->
                    mapInstance.value = map
                    // Heatmap stays visible at all times.
                    heatmapOverlay.updatePoints(heatmapPoints)
                    if (!map.overlays.contains(heatmapOverlay)) {
                        map.overlays.add(heatmapOverlay)
                    }

                    // Viewport bounds are emitted by map gestures and initial camera setup.
                    // Do not post another bounds update from every AndroidView recomposition.
                    map.invalidate()
                }
            )

            // Simple, intuitive Zoom In (+) / Zoom Out (−) floating controls
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 12.dp, end = 12.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(2.dp)
                ) {
                    IconButton(
                        onClick = { mapInstance.value?.controller?.zoomIn() },
                        modifier = Modifier.size(38.dp).testTag("map_zoom_in_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Zoom in",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.width(22.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                    IconButton(
                        onClick = { mapInstance.value?.controller?.zoomOut() },
                        modifier = Modifier.size(38.dp).testTag("map_zoom_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = "Zoom out",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 10.dp)
            ) {
                Text("© OpenStreetMap", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }

            if (loading && scanTotal > 0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                        Text("Indexing coordinates ($scanProgress/$scanTotal)", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

fun calculateMapBounds(map: MapView, context: Context): BoundingBox? {
    if (map.width <= 0 || map.height <= 0) return null
    val density = context.resources.displayMetrics.density
    val topPx = (8f * density).toInt().coerceIn(0, map.height - 1)
    val bottomPx = (map.height - 8f * density).toInt().coerceIn(topPx + 1, map.height)
    val northWest = map.projection.fromPixels(0, topPx)
    val southEast = map.projection.fromPixels(map.width, bottomPx)
    val latNorth = maxOf(northWest.latitude, southEast.latitude).coerceIn(-85.0511, 85.0511)
    val latSouth = minOf(northWest.latitude, southEast.latitude).coerceIn(-85.0511, 85.0511)
    val lonWest = northWest.longitude.coerceIn(-180.0, 180.0)
    val lonEast = southEast.longitude.coerceIn(-180.0, 180.0)
    return BoundingBox(latNorth, lonEast, latSouth, lonWest)
}

/**
 * Bottom card displaying photos within the visible viewport, grouped by day.
 */
@Composable
fun PhotoMapDetailsCard(
    viewportCount: Int,
    locatedTotal: Int,
    totalLocatedBeforeFilter: Int = locatedTotal,
    loading: Boolean,
    scanProgress: Int = 0,
    scanTotal: Int = 0,
    dayGroups: List<Pair<String, List<Pair<MediaItem, GeoPoint>>>>,
    mediaTypeFilter: String = "all",
    selectedYear: Int? = null,
    availableYears: List<Int> = emptyList(),
    onSelectMediaType: (String) -> Unit = {},
    onSelectYear: (Int?) -> Unit = {},
    onClearFilters: () -> Unit = {},
    selectedPlaceName: String? = null,
    onClearSelectedPlace: () -> Unit = {},
    onPhotoClick: (MediaItem, GeoPoint) -> Unit,
    isExpanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    onSetExpanded: (Boolean) -> Unit = {},
    cornerRadius: Dp = 20.dp,
    outerPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val latestOnSetExpanded = rememberUpdatedState(onSetExpanded)
    val dragThresholdPx = with(density) { 40.dp.toPx() }
    val hasActiveFilters = mediaTypeFilter != "all" || selectedYear != null

    val safeCornerRadius = cornerRadius.coerceAtLeast(0.dp)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(outerPadding)
            .testTag("photo_map_details_card"),
        shape = RoundedCornerShape(safeCornerRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (safeCornerRadius > 0.5.dp) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        } else {
            null
        },
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 0.dp else 2.dp)
    ) {
        Column(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dragThresholdPx) {
                        var cumulativeDrag = 0f
                        detectVerticalDragGestures(
                            onDragStart = { cumulativeDrag = 0f },
                            onDragEnd = {
                                if (cumulativeDrag < -dragThresholdPx) {
                                    latestOnSetExpanded.value(true)
                                } else if (cumulativeDrag > dragThresholdPx) {
                                    latestOnSetExpanded.value(false)
                                }
                                cumulativeDrag = 0f
                            },
                            onDragCancel = { cumulativeDrag = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                cumulativeDrag += dragAmount
                            }
                        )
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleExpand)
                        .padding(top = 8.dp, bottom = 2.dp)
                        .testTag("photo_map_drawer_handle"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f))
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        when {
                            loading && locatedTotal == 0 -> "Scanning media for locations…"
                            !loading && locatedTotal == 0 -> "No geotagged media"
                            else -> "%,d items in this area".format(Locale.getDefault(), viewportCount)
                        },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (locatedTotal > 0 && viewportCount != locatedTotal) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "of $locatedTotal located",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onToggleExpand,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("photo_map_drawer_expand_button")
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isExpanded) "Exit full screen" else "Expand to full screen",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(visible = isExpanded && totalLocatedBeforeFilter > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("all" to "All", "photos" to "Photos", "videos" to "Videos").forEach { (key, label) ->
                        val selected = mediaTypeFilter == key
                        PhotoMapFilterChip(
                            label = label,
                            selected = selected,
                            onClick = { onSelectMediaType(key) }
                        )
                    }
                    if (availableYears.size > 1) {
                        availableYears.forEach { year ->
                            PhotoMapFilterChip(
                                label = year.toString(),
                                selected = selectedYear == year,
                                onClick = { onSelectYear(year) }
                            )
                        }
                    }
                    if (hasActiveFilters) {
                        PhotoMapFilterChip(
                            label = "Reset",
                            selected = false,
                            onClick = onClearFilters
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            if (loading && totalLocatedBeforeFilter == 0) {
                Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(36.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(16.dp))
                    Text("Scanning media locations…", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (scanTotal > 0) "Reading GPS metadata ($scanProgress of $scanTotal scanned)" else "Scanning your gallery for GPS metadata…",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else if (!loading && totalLocatedBeforeFilter == 0) {
                Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.LocationOff, contentDescription = null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text("No media with GPS data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("None of the images or videos in this gallery contain accessible GPS coordinates.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            } else if (viewportCount == 0) {
                Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (hasActiveFilters) "No matching media in this area" else "No media in this area",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (hasActiveFilters) "Try clearing filters or panning the map." else "Pan or zoom out to see media.",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                val mapGridState = rememberLazyGridState()
                val mapScope = rememberCoroutineScope()
                val showMapBackToTop by remember(mapGridState) {
                    derivedStateOf {
                        mapGridState.firstVisibleItemIndex > 0 ||
                            mapGridState.firstVisibleItemScrollOffset > 0
                    }
                }
                val mapSections = remember(dayGroups) {
                    var cursor = 0
                    buildList {
                        dayGroups.forEach { (day, entries) ->
                            add(FastScrollSection(itemIndex = cursor, label = day))
                            cursor += 1 + entries.size
                        }
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        state = mapGridState,
                        columns = GridCells.Adaptive(minSize = 104.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        dayGroups.forEach { (day, entries) ->
                            item(key = "heading_$day", span = { GridItemSpan(maxLineSpan) }) {
                                Row(
                                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(day, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                    Text("${entries.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            items(entries, key = { it.first.uri }) { (photo, point) ->
                                Box(
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onPhotoClick(photo, point) }
                                ) {
                                    AsyncImage(
                                        model = remember(photo.uri, context) {
                                            ThumbnailUtils.buildThumbnailRequest(context, photo.uri)
                                        },
                                        contentDescription = photo.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (photo.isVideo) {
                                        Surface(
                                            modifier = Modifier.align(Alignment.Center).size(32.dp),
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.58f)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Default.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HomeFastGridScrollbar(
                        gridState = mapGridState,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = mapSections,
                        previewSections = mapSections
                    )
                    CollectionBackToTopButton(
                        visible = showMapBackToTop,
                        onClick = { mapScope.launch { mapGridState.animateScrollToItem(0) } },
                        bottomPadding = 12.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoMapFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .height(32.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}


@Composable
fun PhotoMapPlacesTabContent(
    customPlaceItems: List<MapPlaceItem>,
    geocodedPlaces: List<MapPlaceItem>,
    isResolvingPlaces: Boolean,
    focusedCustomPlaceId: String?,
    onAddPlace: () -> Unit,
    onSelectPlace: (MapPlaceItem) -> Unit,
    onEditPlace: (CustomMapPlace) -> Unit,
    onDeletePlace: (CustomMapPlace) -> Unit,
    isExpanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    onSetExpanded: (Boolean) -> Unit = {},
    cornerRadius: Dp = 20.dp,
    outerPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val latestOnSetExpanded = rememberUpdatedState(onSetExpanded)
    val dragThresholdPx = with(density) { 40.dp.toPx() }
    val safeCornerRadius = cornerRadius.coerceAtLeast(0.dp)
    var searchQuery by remember { mutableStateOf("") }
    LaunchedEffect(isExpanded) {
        if (!isExpanded && searchQuery.isNotEmpty()) {
            searchQuery = ""
        }
    }
    val trimmedQuery = if (isExpanded) searchQuery.trim() else ""

    val filteredCustom = remember(customPlaceItems, trimmedQuery) {
        if (trimmedQuery.isEmpty()) customPlaceItems
        else customPlaceItems.filter {
            FuzzySearchMatcher.matches(it.name, trimmedQuery) ||
                it.subtitle.contains(trimmedQuery, ignoreCase = true)
        }
    }
    val filteredGeocoded = remember(geocodedPlaces, trimmedQuery) {
        if (trimmedQuery.isEmpty()) geocodedPlaces
        else geocodedPlaces.filter {
            FuzzySearchMatcher.matches(it.name, trimmedQuery) ||
                it.subtitle.contains(trimmedQuery, ignoreCase = true)
        }
    }

    val hasAnyPlaces = customPlaceItems.isNotEmpty() || geocodedPlaces.isNotEmpty()
    val hasFilteredResults = filteredCustom.isNotEmpty() || filteredGeocoded.isNotEmpty()

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(outerPadding)
            .testTag("photo_map_places_drawer_card"),
        shape = RoundedCornerShape(safeCornerRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (safeCornerRadius > 0.5.dp) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        } else {
            null
        },
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 0.dp else 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dragThresholdPx) {
                        var cumulativeDrag = 0f
                        detectVerticalDragGestures(
                            onDragStart = { cumulativeDrag = 0f },
                            onDragEnd = {
                                if (cumulativeDrag < -dragThresholdPx) {
                                    latestOnSetExpanded.value(true)
                                } else if (cumulativeDrag > dragThresholdPx) {
                                    latestOnSetExpanded.value(false)
                                }
                                cumulativeDrag = 0f
                            },
                            onDragCancel = { cumulativeDrag = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                cumulativeDrag += dragAmount
                            }
                        )
                    }
                    .clickable(onClick = onToggleExpand)
                    .padding(top = 8.dp, bottom = 4.dp)
                    .testTag("photo_map_places_drawer_handle"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f))
                )
            }

            // Ente-style inline search bar across both custom places and reverse-geocoded places (expanded screen only)
            androidx.compose.animation.AnimatedVisibility(visible = isExpanded && hasAnyPlaces) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "Search places",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("photo_map_places_search_field")
                )
            }

            when {
                !hasAnyPlaces && isResolvingPlaces -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 2.5.dp
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Discovering places…",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                !hasAnyPlaces -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(64.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "No places found yet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Reverse-geocoded locations from your geotagged media and your custom places will appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(20.dp))
                        Surface(
                            onClick = onAddPlace,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface,
                            modifier = Modifier.testTag("photo_map_empty_add_place_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddLocationAlt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Add Place",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                )
                            }
                        }
                    }
                }

                !hasFilteredResults -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No places matching \"$trimmedQuery\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (filteredCustom.isNotEmpty()) {
                            item(key = "custom_places_header", span = { GridItemSpan(2) }) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Custom Places (${filteredCustom.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Surface(
                                        onClick = onAddPlace,
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AddLocationAlt,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Add Place",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.inverseOnSurface
                                            )
                                        }
                                    }
                                }
                            }

                            items(filteredCustom, key = { it.id }) { place ->
                                MapPlaceCoverCard(
                                    place = place,
                                    isFocused = place.customPlace?.id != null && place.customPlace.id == focusedCustomPlaceId,
                                    context = context,
                                    onClick = { onSelectPlace(place) },
                                    onEdit = place.customPlace?.let { cp -> { onEditPlace(cp) } },
                                    onDelete = place.customPlace?.let { cp -> { onDeletePlace(cp) } }
                                )
                            }
                        }

                        if (filteredGeocoded.isNotEmpty() || isResolvingPlaces) {
                            item(key = "geocoded_places_header", span = { GridItemSpan(2) }) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            top = if (filteredCustom.isNotEmpty()) 8.dp else 4.dp,
                                            bottom = 2.dp
                                        ),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = if (filteredGeocoded.isEmpty()) "Places" else "Places (${filteredGeocoded.size})",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (isResolvingPlaces) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp
                                            )
                                        }
                                    }
                                    if (filteredCustom.isEmpty() && trimmedQuery.isEmpty()) {
                                        Surface(
                                            onClick = onAddPlace,
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.inverseSurface
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.AddLocationAlt,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = "Add Place",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            items(filteredGeocoded, key = { it.id }) { place ->
                                MapPlaceCoverCard(
                                    place = place,
                                    isFocused = false,
                                    context = context,
                                    onClick = { onSelectPlace(place) },
                                    onEdit = null,
                                    onDelete = null
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapPlaceCoverCard(
    place: MapPlaceItem,
    isFocused: Boolean,
    context: Context,
    onClick: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val cover = place.coverMedia
    val countLabel = if (place.count == 1) "1 item" else "%,d items".format(Locale.getDefault(), place.count)
    val metaLine = if (place.subtitle.isNotBlank()) "$countLabel · ${place.subtitle}" else countLabel

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isFocused) 1.5.dp else 1.dp,
            color = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.05f)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (cover != null) {
                AsyncImage(
                    model = remember(cover.uri, context) {
                        ThumbnailUtils.buildThumbnailRequest(context, cover.uri, 320, 320)
                    },
                    contentDescription = place.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            // Bottom gradient scrim for legible place title & item count
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.55f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = if (cover != null) 0.74f else 0.45f)
                            )
                        )
                    )
            )

            // Custom place edit/delete menu in top-right corner
            if (onEdit != null && onDelete != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Surface(
                        onClick = { menuExpanded = true },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.42f),
                        modifier = Modifier.size(30.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Options for ${place.name}",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Edit place") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    text = place.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.86f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
