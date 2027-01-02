package com.amresalehin.emre.gallery.map

import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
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
import com.amresalehin.emre.R
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.views.overlay.MapEventsOverlay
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
import com.amresalehin.emre.search.FuzzySearchMatcher
import com.amresalehin.emre.metadata.MetadataWriteMode
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior

enum class PhotoMapTab {
    EXPLORE,
    PLACES,
    TIMELINE,
    AI_ESTIMATE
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
    hasTimelineBackgroundActivity: Boolean = false,
    hasAiEstimationBackgroundActivity: Boolean = false,
    onFitTimelineOverlay: () -> Unit = {},
    onFitAiOverlay: () -> Unit = {},
    showAiEstimatedOnMap: Boolean = true,
    onToggleShowAiEstimated: () -> Unit = {},
    aiEstimatedPinCount: Int = 0,
    showTimelineEstimatedOnMap: Boolean = true,
    onToggleShowTimelineEstimated: () -> Unit = {},
    timelineEstimatedPinCount: Int = 0,
    showTimelinePathOnMap: Boolean = true,
    onToggleShowTimelinePath: () -> Unit = {},
    hasTimelinePath: Boolean = false,
    isEditingCustomPlace: Boolean = false,
    editingPlaceTitle: String = "New place",
    onCancelEditPlace: () -> Unit = {},
    onFitEditingPlace: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Non-overlapping Row so Explore / Places / Timeline never collide on compact widths.
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            onClick = if (isEditingCustomPlace) onCancelEditPlace else onBack,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
                .size(40.dp)
                .testTag(if (isEditingCustomPlace) "custom_place_editor_close_button" else "photo_map_back_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isEditingCustomPlace) Icons.Outlined.Close else Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = if (isEditingCustomPlace) "Cancel place editor" else "Back",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center
        ) {
            if (isEditingCustomPlace) {
                Text(
                    text = editingPlaceTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("custom_place_editor_title").basicMarquee(iterations = Int.MAX_VALUE)
                )
            } else {
                // Centered Tab Switcher Pill (Explore / Places / Timeline)
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("photo_map_tab_switcher")
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        listOf(
                            PhotoMapTab.EXPLORE to "Explore",
                            PhotoMapTab.PLACES to "Places",
                            PhotoMapTab.TIMELINE to "Timeline",
                            PhotoMapTab.AI_ESTIMATE to "AI"
                        ).forEach { (tab, label) ->
                            val isSelected = selectedTab == tab
                            val showDot = !isSelected && (
                                (tab == PhotoMapTab.TIMELINE && hasTimelineBackgroundActivity) ||
                                    (tab == PhotoMapTab.AI_ESTIMATE && hasAiEstimationBackgroundActivity)
                            )
                            Surface(
                                onClick = { onSelectTab(tab) },
                                shape = CircleShape,
                                color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .widthIn(min = 44.dp)
                                    .testTag("photo_map_tab_${label.lowercase(Locale.ROOT)}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    if (showDot) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary)
                                                .testTag("photo_map_${label.lowercase(Locale.ROOT)}_activity_dot")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box {
                Surface(
                    onClick = onOpenLayerMenu,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (mapLayer == "Satellite") Icons.Default.SatelliteAlt else Icons.Default.Layers,
                            contentDescription = "Map layer: $mapLayer",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                DropdownMenu(expanded = showMapLayerMenu, onDismissRequest = onDismissLayerMenu) {
                    DropdownMenuItem(
                        text = { Text("Standard map") },
                        leadingIcon = { Icon(Icons.Default.Map, contentDescription = null) },
                        trailingIcon = { if (mapLayer == "Standard") Icon(Icons.Outlined.Check, contentDescription = "Selected") },
                        onClick = { onSelectLayer("Standard") }
                    )
                    DropdownMenuItem(
                        text = { Text("Satellite") },
                        leadingIcon = { Icon(Icons.Default.SatelliteAlt, contentDescription = null) },
                        trailingIcon = { if (mapLayer == "Satellite") Icon(Icons.Outlined.Check, contentDescription = "Selected") },
                        onClick = { onSelectLayer("Satellite") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (aiEstimatedPinCount > 0) "AI estimated ($aiEstimatedPinCount)" else "AI estimated",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                            )
                        },
                        leadingIcon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                        trailingIcon = {
                            if (showAiEstimatedOnMap) Icon(Icons.Outlined.Check, contentDescription = "Visible")
                        },
                        onClick = onToggleShowAiEstimated
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (timelineEstimatedPinCount > 0) "Timeline estimated ($timelineEstimatedPinCount)" else "Timeline estimated",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                            )
                        },
                        leadingIcon = { Icon(Icons.Outlined.History, contentDescription = null) },
                        trailingIcon = {
                            if (showTimelineEstimatedOnMap) Icon(Icons.Outlined.Check, contentDescription = "Visible")
                        },
                        onClick = onToggleShowTimelineEstimated
                    )
                    DropdownMenuItem(
                        text = { Text("Timeline path") },
                        leadingIcon = { Icon(Icons.Outlined.LocationOn, contentDescription = null) },
                        trailingIcon = {
                            if (showTimelinePathOnMap) Icon(Icons.Outlined.Check, contentDescription = "Visible")
                        },
                        enabled = hasTimelinePath,
                        onClick = onToggleShowTimelinePath
                    )
                }
            }

            val isTimelineFit = !isEditingCustomPlace && selectedTab == PhotoMapTab.TIMELINE
            val isAiFit = !isEditingCustomPlace && selectedTab == PhotoMapTab.AI_ESTIMATE
            Surface(
                onClick = when {
                    isEditingCustomPlace -> onFitEditingPlace
                    isTimelineFit -> onFitTimelineOverlay
                    isAiFit -> onFitAiOverlay
                    else -> onFitAllPhotos
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(36.dp)
                    .then(
                        when {
                            isTimelineFit -> Modifier.testTag("photo_map_timeline_fit_button")
                            isAiFit -> Modifier.testTag("photo_map_ai_fit_button")
                            else -> Modifier
                        }
                    )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.FilterCenterFocus,
                        contentDescription = when {
                            isEditingCustomPlace -> "Fit place radius on map"
                            isTimelineFit -> "Fit timeline on map"
                            isAiFit -> "Fit AI estimates on map"
                            else -> "Fit all media"
                        },
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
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
    isPickingPlaceLocation: Boolean = false,
    onMapCenterChanged: (GeoPoint) -> Unit = {},
    onMapUserTouch: () -> Unit = {},
    onMapSingleTap: (GeoPoint) -> Boolean = { false },
    onMapLongPress: (GeoPoint) -> Boolean = { false },
    onQuickAddPlace: (() -> Unit)? = null,
    hasActiveTrajectoryOverlay: Boolean = false,
    onToggleTimelinePath: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val latestOnMapReady = rememberUpdatedState(onMapReady)
    val latestOnBoundsChanged = rememberUpdatedState(onBoundsChanged)
    val latestOnMapCenterChanged = rememberUpdatedState(onMapCenterChanged)
    val latestOnMapUserTouch = rememberUpdatedState(onMapUserTouch)
    val latestOnMapSingleTap = rememberUpdatedState(onMapSingleTap)
    val latestOnMapLongPress = rememberUpdatedState(onMapLongPress)
    val heatmapPoints = remember(locatedMedia) { locatedMedia.map { it.second } }
    val heatmapOverlay = remember { PhotoHeatmapOverlay() }
    val mapEventsOverlay = remember {
        MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean =
                latestOnMapSingleTap.value(p)

            override fun longPressHelper(p: GeoPoint): Boolean =
                latestOnMapLongPress.value(p)
        })
    }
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
                    com.amresalehin.emre.core.storage.AppStorageCleanupManager.configureBoundedMapTileCache(ctx)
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

                        setOnTouchListener { _, event ->
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                                latestOnMapUserTouch.value()
                            }
                            false
                        }
                        overlays.add(mapEventsOverlay)

                        addMapListener(object : MapListener {
                            override fun onScroll(event: ScrollEvent?): Boolean {
                                latestOnBoundsChanged.value(calculateMapBounds(this@apply, ctx))
                                val center = this@apply.mapCenter
                                if (center.latitude.isFinite() && center.longitude.isFinite()) {
                                    latestOnMapCenterChanged.value(GeoPoint(center.latitude, center.longitude))
                                }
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
                            imageVector = Icons.Outlined.Add,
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

            if (isPickingPlaceLocation) {
                // Non-touch-blocking center crosshair + pin so the user sees the exact place center
                // while dragging or tapping the map.
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .testTag("custom_place_center_pin"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                    )
                    Icon(
                        imageVector = Icons.Filled.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .offset(y = (-17).dp)
                            .size(34.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
                    shadowElevation = 3.dp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .testTag("custom_place_map_hint")
                ) {
                    Text(
                        text = "Drag map or tap to place",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            } else {
                if (onToggleTimelinePath != null || onQuickAddPlace != null) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 10.dp)
                    ) {
                        if (onToggleTimelinePath != null) {
                            Surface(
                                onClick = onToggleTimelinePath,
                                shape = CircleShape,
                                color = if (hasActiveTrajectoryOverlay) {
                                    MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.94f)
                                } else {
                                    MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                                },
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("map_timeline_path_toggle_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (hasActiveTrajectoryOverlay) Icons.Filled.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = if (hasActiveTrajectoryOverlay) "Hide timeline path" else "Show timeline path",
                                        tint = if (hasActiveTrajectoryOverlay) {
                                            MaterialTheme.colorScheme.inverseOnSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                        if (onQuickAddPlace != null) {
                            Surface(
                                onClick = onQuickAddPlace,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("map_quick_add_place_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.AddLocationAlt,
                                        contentDescription = "Add custom place on map",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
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
@OptIn(ExperimentalFoundationApi::class)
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
    selectedUris: Set<String> = emptySet(),
    onToggleSelect: (String) -> Unit = {},
    isExpanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    onSetExpanded: (Boolean) -> Unit = {},
    onDragResizeDelta: ((Float) -> Unit)? = null,
    onDragResizeEnd: (() -> Unit)? = null,
    cornerRadius: Dp = 20.dp,
    outerPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val selectionMode = selectedUris.isNotEmpty()
    val latestOnSetExpanded = rememberUpdatedState(onSetExpanded)
    val latestOnDragResizeDelta = rememberUpdatedState(onDragResizeDelta)
    val latestOnDragResizeEnd = rememberUpdatedState(onDragResizeEnd)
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
                                val resizeEnd = latestOnDragResizeEnd.value
                                if (resizeEnd != null) {
                                    resizeEnd()
                                } else if (cumulativeDrag < -dragThresholdPx) {
                                    latestOnSetExpanded.value(true)
                                } else if (cumulativeDrag > dragThresholdPx) {
                                    latestOnSetExpanded.value(false)
                                }
                                cumulativeDrag = 0f
                            },
                            onDragCancel = {
                                latestOnDragResizeEnd.value?.invoke()
                                cumulativeDrag = 0f
                            },
                            onVerticalDrag = { change, dragAmount ->
                                val resizeDelta = latestOnDragResizeDelta.value
                                if (resizeDelta != null) {
                                    change.consume()
                                    resizeDelta(dragAmount)
                                } else {
                                    cumulativeDrag += dragAmount
                                }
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

            }

            androidx.compose.animation.AnimatedVisibility(visible = isExpanded && totalLocatedBeforeFilter > 0) {
                CenteredScrollablePillRow(
                    spacing = 8.dp,
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 10.dp)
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
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = mapGridState,
                        columns = GridCells.Adaptive(minSize = 104.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 10.dp,
                            bottom = if (selectionMode) 88.dp else 10.dp
                        ),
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
                                val isSelected = photo.uri in selectedUris
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(
                                                    width = 2.dp,
                                                    color = MaterialTheme.colorScheme.inverseSurface,
                                                    shape = RoundedCornerShape(12.dp)
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .combinedClickable(
                                            onClick = {
                                                if (selectionMode) {
                                                    onToggleSelect(photo.uri)
                                                } else {
                                                    onPhotoClick(photo, point)
                                                }
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onToggleSelect(photo.uri)
                                            }
                                        )
                                ) {
                                    AsyncImage(
                                        model = remember(photo.uri, photo.dateModifiedSeconds, photo.sizeBytes, photo.durationMillis, photo.isVideo, context) {
                                            ThumbnailUtils.buildThumbnailRequest(
                                                context = context,
                                                uri = photo.uri,
                                                cacheVersion = ThumbnailUtils.thumbnailVersionToken(photo)
                                            )
                                        },
                                        contentDescription = photo.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (isSelected) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = 0.22f))
                                        )
                                    }
                                    if (photo.isVideo) {
                                        Surface(
                                            modifier = Modifier.align(Alignment.Center).size(32.dp),
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.58f)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Outlined.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (selectionMode) {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.inverseSurface
                                            } else {
                                                Color.Black.copy(alpha = 0.35f)
                                            },
                                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(6.dp)
                                                .size(22.dp)
                                        ) {
                                            if (isSelected) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Check,
                                                        contentDescription = "Selected",
                                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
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
                        visible = showMapBackToTop && !selectionMode,
                        onClick = { mapScope.launch { mapGridState.scrollToItem(0) } },
                        bottomPadding = 12.dp
                    )
                }
            }
        }
    }
}

/**
 * Standard 24dp Material-style outlined pentagon icon (2dp stroke) to pair cleanly
 * with `Icons.Filled.RadioButtonUnchecked` (Circle) and `Icons.Filled.CheckBoxOutlineBlank` (Box).
 */
private val PolygonShapeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "PolygonShape",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(12f, 3f)
            lineTo(20.5f, 9.2f)
            lineTo(17.3f, 19.2f)
            lineTo(6.7f, 19.2f)
            lineTo(3.5f, 9.2f)
            close()
        }
    }.build()
}

private fun customPlaceShapeIcon(shape: CustomPlaceShape): ImageVector = when (shape) {
    CustomPlaceShape.CIRCLE -> Icons.Filled.RadioButtonUnchecked
    CustomPlaceShape.BOX -> Icons.Filled.CheckBoxOutlineBlank
    CustomPlaceShape.POLYGON -> PolygonShapeIcon
}

@Composable
private fun MapSectionLabel(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        trailing?.invoke()
    }
}

@Composable
private fun PhotoMapFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val contentColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            modifier = Modifier.padding(
                start = if (leadingIcon != null) 10.dp else 12.dp,
                end = 12.dp
            )
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor
            )
        }
    }
}


private fun isPointInViewportBounds(lat: Double, lon: Double, bounds: BoundingBox): Boolean {
    if (lat > bounds.latNorth || lat < bounds.latSouth) return false
    return if (bounds.lonWest <= bounds.lonEast) {
        lon >= bounds.lonWest && lon <= bounds.lonEast
    } else {
        lon >= bounds.lonWest || lon <= bounds.lonEast
    }
}

private fun isPlaceInViewportBounds(place: MapPlaceItem, bounds: BoundingBox): Boolean {
    if (isPointInViewportBounds(place.latitude, place.longitude, bounds)) return true
    if (place.mediaItems.any { (_, pt) -> isPointInViewportBounds(pt.latitude, pt.longitude, bounds) }) return true
    val customBounds = place.customPlace?.computeBounds() ?: return false
    val latOverlap = customBounds.maxLat >= bounds.latSouth && customBounds.minLat <= bounds.latNorth
    if (!latOverlap) return false
    val viewportCrosses = bounds.lonWest > bounds.lonEast
    return when {
        !customBounds.crossesAntimeridian && !viewportCrosses ->
            customBounds.eastLon >= bounds.lonWest && customBounds.westLon <= bounds.lonEast
        customBounds.crossesAntimeridian && viewportCrosses -> true
        customBounds.crossesAntimeridian ->
            bounds.lonEast >= customBounds.westLon || bounds.lonWest <= customBounds.eastLon
        else ->
            customBounds.eastLon >= bounds.lonWest || customBounds.westLon <= bounds.lonEast
    }
}

@Composable
fun PhotoMapPlacesTabContent(
    customPlaceItems: List<MapPlaceItem>,
    geocodedPlaces: List<MapPlaceItem>,
    visibleBounds: BoundingBox? = null,
    isResolvingPlaces: Boolean,
    focusedCustomPlaceId: String?,
    onAddPlace: () -> Unit,
    onSelectPlace: (MapPlaceItem) -> Unit,
    onEditPlace: (CustomMapPlace) -> Unit,
    onDeletePlace: (CustomMapPlace) -> Unit,
    isExpanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    onSetExpanded: (Boolean) -> Unit = {},
    onDragResizeDelta: ((Float) -> Unit)? = null,
    onDragResizeEnd: (() -> Unit)? = null,
    cornerRadius: Dp = 20.dp,
    outerPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val latestOnSetExpanded = rememberUpdatedState(onSetExpanded)
    val latestOnDragResizeDelta = rememberUpdatedState(onDragResizeDelta)
    val latestOnDragResizeEnd = rememberUpdatedState(onDragResizeEnd)
    val dragThresholdPx = with(density) { 40.dp.toPx() }
    val safeCornerRadius = cornerRadius.coerceAtLeast(0.dp)
    var searchQuery by remember { mutableStateOf("") }
    LaunchedEffect(isExpanded) {
        if (!isExpanded && searchQuery.isNotEmpty()) {
            searchQuery = ""
        }
    }
    val trimmedQuery = if (isExpanded) searchQuery.trim() else ""

    val filteredCustom = remember(customPlaceItems, trimmedQuery, visibleBounds) {
        if (trimmedQuery.isNotEmpty()) {
            customPlaceItems.filter {
                FuzzySearchMatcher.matches(it.name, trimmedQuery) ||
                    it.subtitle.contains(trimmedQuery, ignoreCase = true)
            }
        } else if (visibleBounds != null) {
            customPlaceItems.filter { isPlaceInViewportBounds(it, visibleBounds) }
        } else {
            customPlaceItems
        }
    }
    val filteredGeocoded = remember(geocodedPlaces, trimmedQuery, visibleBounds) {
        if (trimmedQuery.isNotEmpty()) {
            geocodedPlaces.filter {
                FuzzySearchMatcher.matches(it.name, trimmedQuery) ||
                    it.subtitle.contains(trimmedQuery, ignoreCase = true)
            }
        } else if (visibleBounds != null) {
            geocodedPlaces.filter { isPlaceInViewportBounds(it, visibleBounds) }
        } else {
            geocodedPlaces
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
                                val resizeEnd = latestOnDragResizeEnd.value
                                if (resizeEnd != null) {
                                    resizeEnd()
                                } else if (cumulativeDrag < -dragThresholdPx) {
                                    latestOnSetExpanded.value(true)
                                } else if (cumulativeDrag > dragThresholdPx) {
                                    latestOnSetExpanded.value(false)
                                }
                                cumulativeDrag = 0f
                            },
                            onDragCancel = {
                                latestOnDragResizeEnd.value?.invoke()
                                cumulativeDrag = 0f
                            },
                            onVerticalDrag = { change, dragAmount ->
                                val resizeDelta = latestOnDragResizeDelta.value
                                if (resizeDelta != null) {
                                    change.consume()
                                    resizeDelta(dragAmount)
                                } else {
                                    cumulativeDrag += dragAmount
                                }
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

            // Minimalist inline search bar across both custom places and reverse-geocoded places (expanded screen only)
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
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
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
                                    imageVector = Icons.Outlined.LocationOn,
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
                            text = if (trimmedQuery.isNotEmpty()) {
                                "No places matching \"$trimmedQuery\""
                            } else {
                                "No places in this area"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                else -> {
                    val placesGridState = rememberLazyGridState()
                    val placesScope = rememberCoroutineScope()
                    val showPlacesBackToTop by remember(placesGridState) {
                        derivedStateOf {
                            placesGridState.firstVisibleItemIndex > 0 ||
                                placesGridState.firstVisibleItemScrollOffset > 0
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        state = placesGridState,
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (filteredCustom.isNotEmpty()) {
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
                            if (isResolvingPlaces) {
                                item(key = "geocoded_places_resolving", span = { GridItemSpan(2) }) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Resolving places…",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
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
                    CollectionBackToTopButton(
                        visible = showPlacesBackToTop,
                        onClick = { placesScope.launch { placesGridState.scrollToItem(0) } },
                        bottomPadding = 12.dp
                    )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MapPlaceCoverCard(
    place: MapPlaceItem,
    isFocused: Boolean,
    context: Context,
    onClick: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?
) {
    val haptic = LocalHapticFeedback.current
    var menuExpanded by remember { mutableStateOf(false) }
    val hasMenu = onEdit != null || onDelete != null
    val cover = place.coverMedia
    val countLabel = if (place.count == 1) "1 item" else "%,d items".format(Locale.getDefault(), place.count)
    val metaLine = if (place.subtitle.isNotBlank()) "$countLabel · ${place.subtitle}" else countLabel

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isFocused) 1.5.dp else 1.dp,
            color = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.05f)
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (hasMenu) {
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menuExpanded = true
                    }
                } else null
            )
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
                        imageVector = Icons.Outlined.LocationOn,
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

            // Subtle shape indicator badge in top-left corner for custom places
            place.customPlace?.let { custom ->
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.46f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(28.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = customPlaceShapeIcon(custom.effectiveShape),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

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
                                imageVector = Icons.Outlined.MoreVert,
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
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.86f),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
        }
    }
}


/**
 * Inline, map-integrated custom place editor displayed below the live interactive MapView
 * so users can pan, zoom, tap, and see the radius circle update in real time.
 */
@Composable
fun CustomPlaceEditorCard(
    editorState: CustomPlaceEditorState,
    areaLabel: String?,
    matchingItemCount: Int,
    onNameChange: (String) -> Unit,
    onShapeChange: (CustomPlaceShape) -> Unit = {},
    onRadiusChange: (Double) -> Unit,
    onSelectRadiusPreset: (Double) -> Unit,
    onUndoVertex: () -> Unit = {},
    onClearVertices: () -> Unit = {},
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onDelete: (() -> Unit)?,
    cornerRadius: Dp = 20.dp,
    outerPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
    modifier: Modifier = Modifier
) {
    val safeCornerRadius = cornerRadius.coerceAtLeast(0.dp)
    val radiusLabel = formatPlaceRadius(editorState.radiusMeters)
    val sliderFraction = radiusMetersToSliderFraction(editorState.radiusMeters)
    val previewCenter = editorState.center
    val coordsText = String.format(Locale.US, "%.4f, %.4f", previewCenter.latitude, previewCenter.longitude)
    val itemCountLabel = when (matchingItemCount) {
        0 -> "No items"
        1 -> "1 item"
        else -> "%,d items".format(Locale.getDefault(), matchingItemCount)
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(outerPadding)
            .imePadding()
            .testTag("custom_place_editor_card"),
        shape = RoundedCornerShape(safeCornerRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (safeCornerRadius > 0.5.dp) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        } else {
            null
        },
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Card 1: Place name & live location summary
            TimelineSettingsCard(
                title = "Place",
                trailing = {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {
                                liveRegion = LiveRegionMode.Polite
                            }
                            .testTag("custom_place_editor_match_count")
                    ) {
                        Text(
                            text = itemCountLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = areaLabel?.takeIf { it.isNotBlank() } ?: coordsText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    if (!areaLabel.isNullOrBlank()) {
                        Text(
                            text = coordsText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }

                OutlinedTextField(
                    value = editorState.name,
                    onValueChange = onNameChange,
                    placeholder = { Text("Name (e.g. Home, Office)") },
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        disabledContainerColor = MaterialTheme.colorScheme.surface,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                    ),
                    trailingIcon = if (editorState.name.isNotEmpty()) {
                        {
                            IconButton(onClick = { onNameChange("") }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear place name",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    } else null,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (editorState.canSave) onSave() }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_place_name_field")
                )
            }

            // Card 2: Shape selection (centered pill row, short icon-free heading)
            TimelineSettingsCard(title = "Shape") {
                FileToolScrollableChoicePillRow(
                    options = CustomPlaceShape.entries,
                    selectedOption = editorState.shape,
                    labelFor = { shape ->
                        when (shape) {
                            CustomPlaceShape.CIRCLE -> "Circle"
                            CustomPlaceShape.BOX -> "Box"
                            CustomPlaceShape.POLYGON -> "Polygon"
                        }
                    },
                    onSelect = onShapeChange
                )
            }

            // Card 3: Radius (Circle) or Boundary controls (Box / Polygon)
            if (editorState.shape == CustomPlaceShape.CIRCLE) {
                TimelineSettingsCard(
                    title = "Radius",
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = radiusLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .testTag("custom_place_radius_value")
                                )
                            }
                            Surface(
                                onClick = {
                                    onSelectRadiusPreset(
                                        stepCustomPlaceRadius(editorState.radiusMeters, increase = false)
                                    )
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("custom_place_radius_decrease")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Remove,
                                        contentDescription = "Decrease radius",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    onSelectRadiusPreset(
                                        stepCustomPlaceRadius(editorState.radiusMeters, increase = true)
                                    )
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("custom_place_radius_increase")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = "Increase radius",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                ) {
                    Slider(
                        value = sliderFraction,
                        onValueChange = { onRadiusChange(sliderFractionToRadiusMeters(it)) },
                        valueRange = 0f..1f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics {
                                contentDescription = "Place radius, $radiusLabel"
                            }
                            .testTag("custom_place_radius_slider")
                    )

                    FileToolScrollableChoicePillRow(
                        options = CUSTOM_PLACE_RADIUS_PRESETS_METERS,
                        selectedOption = CUSTOM_PLACE_RADIUS_PRESETS_METERS.firstOrNull {
                            abs(editorState.radiusMeters - it) < 1.0
                        },
                        labelFor = { formatPlaceRadius(it) },
                        onSelect = onSelectRadiusPreset
                    )
                }
            } else {
                val vertexCount = editorState.vertices.size
                val validationError = editorState.geometryValidationError
                val previewArea = editorState.toPreviewPlace().rawAreaSquareMeters()
                val statusText = when (editorState.shape) {
                    CustomPlaceShape.BOX -> when {
                        vertexCount == 0 -> "Tap 2 opposite corners on the map"
                        vertexCount == 1 -> "Tap the opposite corner on the map"
                        validationError != null -> validationError
                        else -> "Box ready · ${formatPlaceArea(previewArea)}"
                    }
                    CustomPlaceShape.POLYGON -> when {
                        vertexCount == 0 -> "Tap 3 or more points on the map"
                        vertexCount < 3 -> "$vertexCount of 3+ points placed"
                        validationError != null -> validationError
                        else -> "$vertexCount points · ${formatPlaceArea(previewArea)}"
                    }
                    CustomPlaceShape.CIRCLE -> ""
                }
                TimelineSettingsCard(title = "Boundary") {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (validationError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (editorState.canUndo || vertexCount > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                onClick = onUndoVertex,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .height(36.dp)
                                    .testTag("custom_place_undo_vertex")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Restore,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text("Undo", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            if (vertexCount > 0) {
                                Surface(
                                    onClick = onClearVertices,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .height(36.dp)
                                        .testTag("custom_place_clear_vertices")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text("Clear", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Action buttons (uniform 44.dp CircleShape pills matching Timeline Settings)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (onDelete != null) {
                    OutlinedButton(
                        onClick = onDelete,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .testTag("custom_place_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete place",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                OutlinedButton(
                    onClick = onCancel,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("custom_place_cancel_button")
                ) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Button(
                    onClick = onSave,
                    enabled = editorState.canSave,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("custom_place_save_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Save",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * Material 3 dialog for inspecting an imported Google Maps Timeline JSON backup,
 * choosing an accuracy threshold, previewing matched unlocated media, toggling
 * the reconstructed trajectory path on the map, and batch-writing GPS metadata.
 */
enum class TimelineApplyTarget(
    val chipLabel: String,
    val helperText: String,
    val writeMode: MetadataWriteMode?
) {
    MAP_ONLY(
        chipLabel = "Map only",
        helperText = "Shows estimated pins on this map without modifying any files or sidecars.",
        writeMode = null
    ),
    SIDECAR_ONLY(
        chipLabel = "XMP sidecar",
        helperText = "Writes companion .xmp sidecars only; original media files stay untouched.",
        writeMode = MetadataWriteMode.SIDECAR_ONLY
    ),
    SMART_AUTO(
        chipLabel = "Smart EXIF",
        helperText = "Embeds GPS losslessly when supported, or uses .xmp sidecar otherwise.",
        writeMode = MetadataWriteMode.AUTO
    ),
    EMBEDDED_ONLY(
        chipLabel = "Embedded",
        helperText = "Writes GPS directly into EXIF metadata inside each media file.",
        writeMode = MetadataWriteMode.EMBEDDED_ONLY
    )
}

enum class TimelineMediaScope(val chipLabel: String) {
    ALL("Photos & videos"),
    PHOTOS_ONLY("Photos only")
}

data class TimelineFolderOption(
    val folderPath: String,
    val displayName: String,
    val matchedCount: Int
)

data class TimelineReviewItem(
    val item: MediaItem,
    val estimate: com.amresalehin.emre.gallery.map.EstimatedPhotoLocation,
    val captureTimeMs: Long,
    val placeName: String? = null
)

internal fun normalizeTimelineFolder(relativePath: String): String =
    relativePath.trim().trimEnd('/').ifBlank { "Root" }

private fun formatTimelineLocalDate(epochMs: Long): String {
    if (epochMs <= 0L) return "—"
    return runCatching {
        java.text.SimpleDateFormat("MMM d, yyyy HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(epochMs))
    }.getOrDefault("—")
}

private fun formatClockOffsetLabel(offsetSeconds: Long): String {
    if (offsetSeconds == 0L) return "0 min"
    val sign = if (offsetSeconds > 0) "+" else "−"
    val absSec = kotlin.math.abs(offsetSeconds)
    val hrs = absSec / 3600
    val mins = (absSec % 3600) / 60
    return if (hrs > 0) "${sign}${hrs}h ${mins}m" else "${sign}${mins}m"
}

@Composable
fun TimelineImportDialog(
    fileName: String,
    isLoading: Boolean,
    isApplying: Boolean,
    errorMessage: String?,
    sizeWarning: String? = null,
    summary: TimelineBackupSummary?,
    report: TrajectoryEstimationReport?,
    applicableCount: Int,
    reviewItems: List<TimelineReviewItem> = emptyList(),
    excludedItemIds: Set<String> = emptySet(),
    onToggleReviewItem: (String) -> Unit = {},
    applyTarget: TimelineApplyTarget,
    onSelectApplyTarget: (TimelineApplyTarget) -> Unit,
    embeddedBlockedReason: String? = null,
    folderOptions: List<TimelineFolderOption>,
    selectedFolders: Set<String>,
    onToggleFolder: (String) -> Unit,
    onSelectAllFolders: () -> Unit,
    onClearFolders: () -> Unit,
    mediaScope: TimelineMediaScope,
    hasMatchedVideos: Boolean,
    onSelectMediaScope: (TimelineMediaScope) -> Unit,
    maxAccuracyMeters: Double,
    onSelectMaxAccuracy: (Double) -> Unit,
    useFileTimeFallback: Boolean = false,
    onToggleUseFileTimeFallback: (Boolean) -> Unit = {},
    allowBoundaryExtrapolation: Boolean = false,
    onToggleAllowBoundaryExtrapolation: (Boolean) -> Unit = {},
    manualClockOffsetMinutes: Int? = null,
    onSelectManualClockOffsetMinutes: (Int?) -> Unit = {},
    selectedDeviceTag: String? = null,
    onSelectDeviceTag: (String?) -> Unit = {},
    hasActiveTrajectoryOverlay: Boolean,
    onToggleTrajectoryPath: () -> Unit,
    journeyDays: List<TimelineDaySummary> = emptyList(),
    selectedJourneyDayKey: String? = null,
    onSelectJourneyDayKey: (String?) -> Unit = {},
    selectedJourneySegmentStartMs: Long? = null,
    selectedJourneyVisitStartMs: Long? = null,
    journeyScrubTimestampMs: Long? = null,
    onJourneyScrubTimestampChange: (Long?) -> Unit = {},
    journeyFocusNonce: Int = 0,
    onFocusJourneyVisit: (TimelineJourneyEntry.Visit) -> Unit = {},
    onFocusJourneyTrip: (TimelineJourneyEntry.Trip) -> Unit = {},
    onSaveJourneyVisitAsPlace: (TimelineJourneyEntry.Visit) -> Unit = {},
    activeMapOnlyPinCount: Int,
    onClearMapOnlyPins: () -> Unit,
    statusMessage: String? = null,
    onCancelWork: (() -> Unit)? = null,
    onPickAnotherFile: () -> Unit,
    onApplyEstimates: () -> Unit,
    onDismiss: () -> Unit
) {
    val formatLabel = when (summary?.format ?: report?.format) {
        "android_timeline_json" -> "Android Timeline JSON"
        "ios_timeline_json" -> "iOS Timeline JSON"
        "takeout_records_json" -> "Takeout Records.json"
        "takeout_semantic_json" -> "Takeout Semantic History"
        "takeout_bundle" -> "Takeout Archive"
        GpxTrajectoryAdapter.FORMAT_GPX_TRACK -> "GPX Track"
        else -> "Timeline Backup"
    }

    val isEmbeddedTarget = applyTarget == TimelineApplyTarget.SMART_AUTO ||
        applyTarget == TimelineApplyTarget.EMBEDDED_ONLY
    val isBlockedForTarget = isEmbeddedTarget && !embeddedBlockedReason.isNullOrBlank()

    val confirmLabel = when (applyTarget) {
        TimelineApplyTarget.MAP_ONLY -> "Show $applicableCount on map"
        TimelineApplyTarget.SIDECAR_ONLY -> "Write $applicableCount .xmp"
        TimelineApplyTarget.SMART_AUTO,
        TimelineApplyTarget.EMBEDDED_ONLY -> "Apply to $applicableCount"
    }

    AlertDialog(
        onDismissRequest = { onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Location Estimator",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                if (!isLoading && !isApplying) {
                    TextButton(
                        onClick = onPickAnotherFile,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Change",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!sizeWarning.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = sizeWarning,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                when {
                    isLoading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.5.dp
                            )
                            Text(
                                text = statusMessage ?: "Processing Timeline…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    !errorMessage.isNullOrBlank() -> {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    summary != null && report != null -> {
                        // Backup summary card
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.TravelExplore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = formatLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (summary.earliestTimestampMs > 0L && summary.latestTimestampMs > 0L) {
                                    Text(
                                        text = "${formatTimelineLocalDate(summary.earliestTimestampMs)} – ${formatTimelineLocalDate(summary.latestTimestampMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${summary.cleanObservationCount} GPS fixes · ${summary.visitCount} visits · ${report.anchorCount} EXIF anchors",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (report.appliedClockOffsetSeconds != 0L || report.clockOffsetResidualMeters != null) {
                                    val residualStr = report.clockOffsetResidualMeters?.let { " (residual ${it.toInt()} m)" }.orEmpty()
                                    Text(
                                        text = "Clock offset: ${formatClockOffsetLabel(report.appliedClockOffsetSeconds)}$residualStr",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = if (report.queryCount == 0) {
                                        "No unlocated items"
                                    } else {
                                        "${report.matchedCount}/${report.queryCount} matched"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // Optional device filter when multiple devices exist in the export
                        if (summary.deviceTags.size > 1) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MapSectionLabel(
                                    icon = Icons.Filled.FilterList,
                                    title = "Device filter"
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    PhotoMapFilterChip(
                                        label = "All devices",
                                        selected = selectedDeviceTag == null,
                                        onClick = { onSelectDeviceTag(null) }
                                    )
                                    summary.deviceTags.forEach { tag ->
                                        PhotoMapFilterChip(
                                            label = "Device $tag",
                                            selected = selectedDeviceTag == tag,
                                            onClick = { onSelectDeviceTag(tag) }
                                        )
                                    }
                                }
                            }
                        }

                        // Matching safety & clock controls
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            MapSectionLabel(
                                icon = Icons.Filled.Schedule,
                                title = "Clock & matching"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    null to "Auto clock",
                                    0 to "0m",
                                    -60 to "−1h",
                                    60 to "+1h",
                                    -330 to "−5.5h",
                                    330 to "+5.5h"
                                ).forEach { (mins, label) ->
                                    PhotoMapFilterChip(
                                        label = label,
                                        selected = manualClockOffsetMinutes == mins,
                                        onClick = { onSelectManualClockOffsetMinutes(mins) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PhotoMapFilterChip(
                                    label = "Use file time",
                                    selected = useFileTimeFallback,
                                    onClick = { onToggleUseFileTimeFallback(!useFileTimeFallback) },
                                    leadingIcon = if (useFileTimeFallback) Icons.Outlined.Check else null
                                )
                                PhotoMapFilterChip(
                                    label = "Extrapolate ends",
                                    selected = allowBoundaryExtrapolation,
                                    onClick = { onToggleAllowBoundaryExtrapolation(!allowBoundaryExtrapolation) },
                                    leadingIcon = if (allowBoundaryExtrapolation) Icons.Outlined.Check else null
                                )
                            }
                        }

                        if (report.matchedCount > 0) {
                            // 1. Storage / metadata write mode selector
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                MapSectionLabel(
                                    icon = Icons.Filled.Layers,
                                    title = "Target"
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TimelineApplyTarget.entries.forEach { target ->
                                        val targetIcon = when (target) {
                                            TimelineApplyTarget.MAP_ONLY -> Icons.Filled.Map
                                            TimelineApplyTarget.SIDECAR_ONLY -> Icons.Filled.InsertDriveFile
                                            TimelineApplyTarget.SMART_AUTO -> Icons.Outlined.AutoAwesome
                                            TimelineApplyTarget.EMBEDDED_ONLY -> Icons.Outlined.Photo
                                        }
                                        PhotoMapFilterChip(
                                            label = target.chipLabel,
                                            selected = applyTarget == target,
                                            onClick = { onSelectApplyTarget(target) },
                                            leadingIcon = targetIcon
                                        )
                                    }
                                }

                                if (isBlockedForTarget && !embeddedBlockedReason.isNullOrBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = embeddedBlockedReason,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                            }

                            // 2. Folder multi-select filter
                            if (folderOptions.isNotEmpty()) {
                                val allSelected = selectedFolders.size == folderOptions.size
                                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    MapSectionLabel(
                                        icon = Icons.Outlined.Folder,
                                        title = "Folders (${selectedFolders.size}/${folderOptions.size})",
                                        trailing = {
                                            Text(
                                                text = if (allSelected) "Clear all" else "Select all",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        if (allSelected) onClearFolders() else onSelectAllFolders()
                                                    }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        folderOptions.forEach { folder ->
                                            val isSelected = folder.folderPath in selectedFolders
                                            PhotoMapFilterChip(
                                                label = "${folder.displayName} (${folder.matchedCount})",
                                                selected = isSelected,
                                                onClick = { onToggleFolder(folder.folderPath) },
                                                leadingIcon = if (isSelected) Icons.Outlined.Check else Icons.Outlined.Folder
                                            )
                                        }
                                    }
                                }
                            }

                            // 3. Media scope selector (only when videos are present in matches)
                            if (hasMatchedVideos) {
                                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    MapSectionLabel(
                                        icon = Icons.Filled.PermMedia,
                                        title = "Media scope"
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        TimelineMediaScope.entries.forEach { scope ->
                                            val scopeIcon = when (scope) {
                                                TimelineMediaScope.ALL -> Icons.Filled.PermMedia
                                                TimelineMediaScope.PHOTOS_ONLY -> Icons.Outlined.Photo
                                            }
                                            PhotoMapFilterChip(
                                                label = scope.chipLabel,
                                                selected = mediaScope == scope,
                                                onClick = { onSelectMediaScope(scope) },
                                                leadingIcon = scopeIcon
                                            )
                                        }
                                    }
                                }
                            }

                            // 4. Accuracy threshold
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                MapSectionLabel(
                                    icon = Icons.Filled.FilterCenterFocus,
                                    title = "Max accuracy"
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        50.0 to "50m",
                                        250.0 to "250m",
                                        500.0 to "500m",
                                        1000.0 to "1 km"
                                    ).forEach { (meters, label) ->
                                        val isSelected = abs(maxAccuracyMeters - meters) < 1.0
                                        PhotoMapFilterChip(
                                            label = label,
                                            selected = isSelected,
                                            onClick = { onSelectMaxAccuracy(meters) },
                                            leadingIcon = if (isSelected) Icons.Outlined.Check else null
                                        )
                                    }
                                }
                            }

                            // 5. Interactive per-shot review preview before apply (68% circular radius)
                            if (reviewItems.isNotEmpty()) {
                                val shownRows = reviewItems.take(12)
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    MapSectionLabel(
                                        icon = Icons.Outlined.LocationOn,
                                        title = "Review (${shownRows.size}${if (applicableCount > shownRows.size) " of $applicableCount selected" else " · $applicableCount selected"})"
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            shownRows.forEach { row ->
                                                val isIncluded = row.item.uri !in excludedItemIds
                                                val srcLabel = when (row.estimate.source) {
                                                    "visit_lock" -> "Visit"
                                                    "exif_anchor_near" -> "EXIF"
                                                    "rts_boundary" -> "Boundary"
                                                    else -> "Track"
                                                }
                                                val gapText = if (row.estimate.nearestGapSeconds > 0.0) {
                                                    " · gap ${row.estimate.nearestGapSeconds.toInt()}s"
                                                } else ""
                                                val subLine = buildString {
                                                    append(formatTimelineLocalDate(row.captureTimeMs))
                                                    if (!row.placeName.isNullOrBlank()) {
                                                        append(" · ")
                                                        append(row.placeName)
                                                    }
                                                }
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { onToggleReviewItem(row.item.uri) }
                                                        .padding(vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Checkbox(
                                                        checked = isIncluded,
                                                        onCheckedChange = { onToggleReviewItem(row.item.uri) },
                                                        modifier = Modifier.size(32.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    AsyncImage(
                                                        model = row.item.uri,
                                                        contentDescription = row.item.name,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier
                                                            .size(34.dp)
                                                            .clip(RoundedCornerShape(7.dp))
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = row.item.name,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Medium,
                                                            maxLines = 1,
                                                            softWrap = false,
                                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                        )
                                                        Text(
                                                            text = subLine,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            softWrap = false,
                                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                        )
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(
                                                        text = "$srcLabel · ±${row.estimate.accuracyMeters.toInt()}m (68%)$gapText",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (isIncluded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Map overlay controls
                        OutlinedButton(
                            onClick = onToggleTrajectoryPath,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = if (hasActiveTrajectoryOverlay) Icons.Filled.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (hasActiveTrajectoryOverlay) "Hide path" else "Show path"
                            )
                        }

                        if (activeMapOnlyPinCount > 0) {
                            OutlinedButton(
                                onClick = onClearMapOnlyPins,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteSweep,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Clear $activeMapOnlyPinCount map-only pin(s)")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!isLoading && errorMessage == null && applicableCount > 0) {
                Button(
                    onClick = onApplyEstimates,
                    enabled = !isApplying && !isBlockedForTarget,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) {
                    if (isApplying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.inverseOnSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Applying…")
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(confirmLabel, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (isLoading && onCancelWork != null) {
                TextButton(onClick = onCancelWork) {
                    Text("Cancel", color = MaterialTheme.colorScheme.error)
                }
            } else if (!isLoading) {
                TextButton(onClick = onPickAnotherFile) {
                    Text("Pick file")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isLoading || isApplying) "Background" else "Close")
            }
        }
    )
}

private enum class TimelineSheetSubTab {
    JOURNEY,
    PHOTOS,
    SETTINGS
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoMapTimelineTabContent(
    fileName: String?,
    isLoading: Boolean,
    isApplying: Boolean,
    isReconstructingPolylines: Boolean,
    errorMessage: String?,
    sizeWarning: String? = null,
    summary: TimelineBackupSummary?,
    report: TrajectoryEstimationReport?,
    applicableCount: Int,
    reviewItems: List<TimelineReviewItem> = emptyList(),
    excludedItemIds: Set<String> = emptySet(),
    onOpenPhoto: (MediaItem) -> Unit = {},
    onToggleReviewItem: (String) -> Unit = {},
    selectedUris: Set<String> = emptySet(),
    onToggleSelect: (String) -> Unit = {},
    applyTarget: TimelineApplyTarget,
    onSelectApplyTarget: (TimelineApplyTarget) -> Unit,
    embeddedBlockedReason: String? = null,
    folderOptions: List<TimelineFolderOption>,
    selectedFolders: Set<String>,
    onToggleFolder: (String) -> Unit,
    onSelectAllFolders: () -> Unit,
    onClearFolders: () -> Unit,
    mediaScope: TimelineMediaScope,
    hasMatchedVideos: Boolean,
    onSelectMediaScope: (TimelineMediaScope) -> Unit,
    maxAccuracyMeters: Double,
    onSelectMaxAccuracy: (Double) -> Unit,
    maxGapMinutes: Int = 120,
    onSelectMaxGapMinutes: (Int) -> Unit = {},
    useFileTimeFallback: Boolean = false,
    onToggleUseFileTimeFallback: (Boolean) -> Unit = {},
    allowBoundaryExtrapolation: Boolean = false,
    onToggleAllowBoundaryExtrapolation: (Boolean) -> Unit = {},
    manualClockOffsetMinutes: Int? = null,
    onSelectManualClockOffsetMinutes: (Int?) -> Unit = {},
    selectedDeviceTag: String? = null,
    onSelectDeviceTag: (String?) -> Unit = {},
    hasActiveTrajectoryOverlay: Boolean,
    onToggleTrajectoryPath: () -> Unit,
    journeyDays: List<TimelineDaySummary> = emptyList(),
    selectedJourneyDayKey: String? = null,
    onSelectJourneyDayKey: (String?) -> Unit = {},
    selectedJourneySegmentStartMs: Long? = null,
    selectedJourneyVisitStartMs: Long? = null,
    journeyScrubTimestampMs: Long? = null,
    onJourneyScrubTimestampChange: (Long?) -> Unit = {},
    journeyFocusNonce: Int = 0,
    onFocusJourneyVisit: (TimelineJourneyEntry.Visit) -> Unit = {},
    onFocusJourneyTrip: (TimelineJourneyEntry.Trip) -> Unit = {},
    onSaveJourneyVisitAsPlace: (TimelineJourneyEntry.Visit) -> Unit = {},
    activeMapOnlyPinCount: Int,
    onClearMapOnlyPins: () -> Unit,
    statusMessage: String? = null,
    onCancelWork: (() -> Unit)? = null,
    onPickFile: () -> Unit,
    onPickGpxFile: (() -> Unit)? = null,
    onOpenAiEstimator: (() -> Unit)? = null,
    onApplyEstimates: () -> Unit,
    isExpanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    onSetExpanded: (Boolean) -> Unit = {},
    onDragResizeDelta: ((Float) -> Unit)? = null,
    onDragResizeEnd: (() -> Unit)? = null,
    cornerRadius: Dp = 20.dp,
    outerPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val selectionMode = selectedUris.isNotEmpty()
    val latestOnSetExpanded = rememberUpdatedState(onSetExpanded)
    val latestOnDragResizeDelta = rememberUpdatedState(onDragResizeDelta)
    val latestOnDragResizeEnd = rememberUpdatedState(onDragResizeEnd)
    val dragThresholdPx = with(density) { 40.dp.toPx() }
    val safeCornerRadius = cornerRadius.coerceAtLeast(0.dp)

    val isEmbeddedTarget = applyTarget == TimelineApplyTarget.SMART_AUTO ||
        applyTarget == TimelineApplyTarget.EMBEDDED_ONLY
    val isBlockedForTarget = isEmbeddedTarget && !embeddedBlockedReason.isNullOrBlank()

    val confirmLabel = when (applyTarget) {
        TimelineApplyTarget.MAP_ONLY -> "Show $applicableCount on map"
        TimelineApplyTarget.SIDECAR_ONLY -> "Write $applicableCount .xmp"
        TimelineApplyTarget.SMART_AUTO,
        TimelineApplyTarget.EMBEDDED_ONLY -> "Apply to $applicableCount"
    }

    val hasSessionContent = (summary != null && report != null) || journeyDays.isNotEmpty()
    var activeSubTab by remember(hasSessionContent) {
        mutableStateOf(
            when {
                journeyDays.isNotEmpty() -> TimelineSheetSubTab.JOURNEY
                reviewItems.isNotEmpty() -> TimelineSheetSubTab.PHOTOS
                else -> TimelineSheetSubTab.SETTINGS
            }
        )
    }
    LaunchedEffect(journeyFocusNonce) {
        if (journeyFocusNonce > 0) {
            activeSubTab = TimelineSheetSubTab.JOURNEY
        }
    }

    val photosGridState = rememberLazyGridState()
    val settingsScrollState = rememberScrollState()
    var showSubTabToggle by remember { mutableStateOf(true) }

    // Hide the small Photos | Settings toggle pill when scrolling down; show at top or when scrolling up.
    LaunchedEffect(activeSubTab, photosGridState, settingsScrollState, hasSessionContent) {
        if (!hasSessionContent) {
            showSubTabToggle = true
            return@LaunchedEffect
        }
        if (activeSubTab == TimelineSheetSubTab.JOURNEY) {
            showSubTabToggle = true
            return@LaunchedEffect
        }
        if (activeSubTab == TimelineSheetSubTab.PHOTOS) {
            var prevIndex = photosGridState.firstVisibleItemIndex
            var prevOffset = photosGridState.firstVisibleItemScrollOffset
            androidx.compose.runtime.snapshotFlow {
                photosGridState.firstVisibleItemIndex to photosGridState.firstVisibleItemScrollOffset
            }.collect { (idx, off) ->
                showSubTabToggle = when {
                    idx == 0 && off < 24 -> true
                    idx > prevIndex || (idx == prevIndex && off > prevOffset + 12) -> false
                    idx < prevIndex || (idx == prevIndex && off < prevOffset - 12) -> true
                    else -> showSubTabToggle
                }
                prevIndex = idx
                prevOffset = off
            }
        } else {
            var prevScroll = settingsScrollState.value
            androidx.compose.runtime.snapshotFlow { settingsScrollState.value }.collect { pos ->
                showSubTabToggle = when {
                    pos < 24 -> true
                    pos > prevScroll + 12 -> false
                    pos < prevScroll - 12 -> true
                    else -> showSubTabToggle
                }
                prevScroll = pos
            }
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(outerPadding)
            .testTag("photo_map_timeline_drawer_card"),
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
            // Drag handle matching Explore & Places expandable drawers
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(dragThresholdPx) {
                        var cumulativeDrag = 0f
                        detectVerticalDragGestures(
                            onDragStart = { cumulativeDrag = 0f },
                            onDragEnd = {
                                val resizeEnd = latestOnDragResizeEnd.value
                                if (resizeEnd != null) {
                                    resizeEnd()
                                } else if (cumulativeDrag < -dragThresholdPx) {
                                    latestOnSetExpanded.value(true)
                                } else if (cumulativeDrag > dragThresholdPx) {
                                    latestOnSetExpanded.value(false)
                                }
                                cumulativeDrag = 0f
                            },
                            onDragCancel = {
                                latestOnDragResizeEnd.value?.invoke()
                                cumulativeDrag = 0f
                            },
                            onVerticalDrag = { change, dragAmount ->
                                val resizeDelta = latestOnDragResizeDelta.value
                                if (resizeDelta != null) {
                                    change.consume()
                                    resizeDelta(dragAmount)
                                } else {
                                    cumulativeDrag += dragAmount
                                }
                            }
                        )
                    }
                    .clickable(onClick = onToggleExpand)
                    .padding(top = 8.dp, bottom = 4.dp)
                    .testTag("photo_map_timeline_drawer_handle"),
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

            if (isReconstructingPolylines && !isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = statusMessage ?: "Building path…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            when {
                isLoading -> {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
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
                            text = statusMessage ?: "Processing…",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        if (onCancelWork != null) {
                            Spacer(Modifier.height(12.dp))
                            Surface(
                                onClick = onCancelWork,
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.height(40.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 18.dp)
                                ) {
                                    Text(
                                        text = "Cancel",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                !errorMessage.isNullOrBlank() -> {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Surface(
                            onClick = onPickFile,
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.inverseSurface,
                            modifier = Modifier.height(40.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Pick file",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                )
                            }
                        }
                    }
                }

                !hasSessionContent -> {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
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
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Timeline & GPX",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Import a Google Timeline backup or .gpx track to match photos by time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                onClick = onPickFile,
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.inverseSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .testTag("photo_map_timeline_import_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.FolderOpen,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Timeline",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.inverseOnSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                            Surface(
                                onClick = { (onPickGpxFile ?: onPickFile)() },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .testTag("photo_map_gpx_import_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.LocationOn,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Import GPX",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }
                        if (activeMapOnlyPinCount > 0) {
                            Spacer(Modifier.height(8.dp))
                            Surface(
                                onClick = onClearMapOnlyPins,
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.height(40.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteSweep,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Clear $activeMapOnlyPinCount",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    // Compact Photos | Settings pill toggle that hides smoothly on scroll
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showSubTabToggle,
                        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("photo_map_timeline_subtab_toggle")
                            ) {
                                Row(
                                    modifier = Modifier.padding(3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    listOf(
                                        TimelineSheetSubTab.JOURNEY to if (journeyDays.isNotEmpty()) "Journey (${journeyDays.size}d)" else "Journey",
                                        TimelineSheetSubTab.PHOTOS to if (reviewItems.isNotEmpty()) "Photos (${reviewItems.size})" else "Photos",
                                        TimelineSheetSubTab.SETTINGS to "Settings"
                                    ).forEach { (tab, label) ->
                                        val isSelected = activeSubTab == tab
                                        Surface(
                                            onClick = { activeSubTab = tab },
                                            shape = CircleShape,
                                            color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .testTag("photo_map_timeline_subtab_${tab.name.lowercase(Locale.ROOT)}")
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            ) {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (activeSubTab == TimelineSheetSubTab.JOURNEY) {
                        TimelineJourneyExplorer(
                            days = journeyDays,
                            selectedDayKey = selectedJourneyDayKey,
                            onSelectDayKey = onSelectJourneyDayKey,
                            selectedSegmentStartMs = selectedJourneySegmentStartMs,
                            selectedVisitStartMs = selectedJourneyVisitStartMs,
                            scrubTimestampMs = journeyScrubTimestampMs,
                            onScrubTimestampChange = onJourneyScrubTimestampChange,
                            isReconstructingPolylines = isReconstructingPolylines,
                            hasBackupLoaded = summary != null || !fileName.isNullOrBlank(),
                            onBuildJourney = onToggleTrajectoryPath,
                            onFocusVisit = onFocusJourneyVisit,
                            onFocusTrip = onFocusJourneyTrip,
                            onSaveVisitAsPlace = onSaveJourneyVisitAsPlace,
                            onOpenPhoto = onOpenPhoto,
                            onTopSectionVisibilityChange = { visible ->
                                if (activeSubTab == TimelineSheetSubTab.JOURNEY) {
                                    showSubTabToggle = visible
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        )
                    } else if (activeSubTab == TimelineSheetSubTab.PHOTOS) {
                        if (reviewItems.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (applicableCount > 0 || excludedItemIds.isNotEmpty()) {
                                        "No media in this area"
                                    } else {
                                        "No matched photos"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            val timelineGridScope = rememberCoroutineScope()
                            val showTimelineBackToTop by remember(photosGridState) {
                                derivedStateOf {
                                    photosGridState.firstVisibleItemIndex > 0 ||
                                        photosGridState.firstVisibleItemScrollOffset > 0
                                }
                            }
                            val timelineDayGroups = remember(reviewItems) {
                                val grouped = LinkedHashMap<String, MutableList<TimelineReviewItem>>()
                                reviewItems.sortedByDescending { it.captureTimeMs }.forEach { row ->
                                    val dayLabel = if (row.captureTimeMs > 0L) {
                                        formatTimelineLocalDate(row.captureTimeMs)
                                    } else {
                                        "Unknown date"
                                    }
                                    grouped.getOrPut(dayLabel) { mutableListOf() }.add(row)
                                }
                                grouped.entries.map { it.key to it.value.toList() }
                            }
                            val timelineSections = remember(timelineDayGroups) {
                                var cursor = 0
                                buildList {
                                    timelineDayGroups.forEach { (day, entries) ->
                                        add(FastScrollSection(itemIndex = cursor, label = day))
                                        cursor += 1 + entries.size
                                    }
                                }
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                LazyVerticalGrid(
                                    flingBehavior = rememberGalleryFlingBehavior(),
                                    state = photosGridState,
                                    columns = GridCells.Adaptive(minSize = 104.dp),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = 12.dp,
                                        end = 12.dp,
                                        top = 10.dp,
                                        bottom = if (selectionMode) 88.dp else 10.dp
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    timelineDayGroups.forEach { (day, entries) ->
                                        item(key = "timeline_heading_$day", span = { GridItemSpan(maxLineSpan) }) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    day,
                                                    modifier = Modifier.weight(1f),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                Text(
                                                    "${entries.size}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        items(entries, key = { it.item.uri }) { row ->
                                            val photo = row.item
                                            val isIncluded = photo.uri !in excludedItemIds
                                            val isSelected = photo.uri in selectedUris
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(1f)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .then(
                                                        if (isSelected) {
                                                            Modifier.border(
                                                                width = 2.dp,
                                                                color = MaterialTheme.colorScheme.inverseSurface,
                                                                shape = RoundedCornerShape(12.dp)
                                                            )
                                                        } else {
                                                            Modifier
                                                        }
                                                    )
                                                    .combinedClickable(
                                                        onClick = {
                                                            if (selectionMode) {
                                                                onToggleSelect(photo.uri)
                                                            } else {
                                                                onOpenPhoto(photo)
                                                            }
                                                        },
                                                        onLongClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            onToggleSelect(photo.uri)
                                                        }
                                                    )
                                            ) {
                                                AsyncImage(
                                                    model = remember(
                                                        photo.uri,
                                                        photo.dateModifiedSeconds,
                                                        photo.sizeBytes,
                                                        photo.durationMillis,
                                                        photo.isVideo,
                                                        context
                                                    ) {
                                                        ThumbnailUtils.buildThumbnailRequest(
                                                            context = context,
                                                            uri = photo.uri,
                                                            cacheVersion = ThumbnailUtils.thumbnailVersionToken(photo)
                                                        )
                                                    },
                                                    contentDescription = photo.name,
                                                    contentScale = ContentScale.Crop,
                                                    alpha = if (isIncluded) 1f else 0.42f,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                                if (isSelected) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(Color.Black.copy(alpha = 0.22f))
                                                    )
                                                }
                                                if (photo.isVideo) {
                                                    Surface(
                                                        modifier = Modifier.align(Alignment.Center).size(32.dp),
                                                        shape = CircleShape,
                                                        color = Color.Black.copy(alpha = 0.58f)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Icon(
                                                                Icons.Outlined.PlayArrow,
                                                                contentDescription = "Video",
                                                                tint = Color.White,
                                                                modifier = Modifier.size(22.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                if (selectionMode) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = if (isSelected) {
                                                            MaterialTheme.colorScheme.inverseSurface
                                                        } else {
                                                            Color.Black.copy(alpha = 0.35f)
                                                        },
                                                        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                                                        modifier = Modifier
                                                            .align(Alignment.TopStart)
                                                            .padding(6.dp)
                                                            .size(22.dp)
                                                    ) {
                                                        if (isSelected) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Check,
                                                                    contentDescription = "Selected",
                                                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                                    modifier = Modifier.size(14.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                } else {
                                                    Surface(
                                                        onClick = { onToggleReviewItem(photo.uri) },
                                                        shape = CircleShape,
                                                        color = if (isIncluded) {
                                                            MaterialTheme.colorScheme.inverseSurface
                                                        } else {
                                                            Color.Black.copy(alpha = 0.45f)
                                                        },
                                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)),
                                                        modifier = Modifier
                                                            .align(Alignment.TopEnd)
                                                            .padding(6.dp)
                                                            .size(22.dp)
                                                    ) {
                                                        if (isIncluded) {
                                                            Box(contentAlignment = Alignment.Center) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Check,
                                                                    contentDescription = null,
                                                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                                    modifier = Modifier.size(14.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                HomeFastGridScrollbar(
                                    gridState = photosGridState,
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    sections = timelineSections,
                                    previewSections = timelineSections
                                )
                                CollectionBackToTopButton(
                                    visible = showTimelineBackToTop && !selectionMode,
                                    onClick = { timelineGridScope.launch { photosGridState.scrollToItem(0) } },
                                    bottomPadding = 12.dp
                                )
                            }
                        }
                    } else {
                        // Settings & controls sub-tab: separated minimal cards, text-only headers, centered pills
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(settingsScrollState)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            TimelineSettingsCard(title = "Source") {
                                CenteredScrollablePillRow(
                                    spacing = 8.dp,
                                    outlinedRow = false
                                ) {
                                    PhotoMapFilterChip(
                                        label = fileName?.takeIf { it.isNotBlank() } ?: "Change file",
                                        selected = false,
                                        onClick = onPickFile,
                                        leadingIcon = Icons.Outlined.FolderOpen,
                                        modifier = Modifier.testTag("photo_map_timeline_change_button")
                                    )
                                    PhotoMapFilterChip(
                                        label = if (hasActiveTrajectoryOverlay) "Hide path" else "Show path",
                                        selected = hasActiveTrajectoryOverlay,
                                        onClick = onToggleTrajectoryPath,
                                        leadingIcon = if (hasActiveTrajectoryOverlay) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility
                                    )
                                }
                                if (onCancelWork != null || activeMapOnlyPinCount > 0) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (activeMapOnlyPinCount > 0) {
                                            Surface(
                                                onClick = onClearMapOnlyPins,
                                                enabled = !isApplying,
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(40.dp)
                                                    .testTag("photo_map_timeline_clear_pins_button")
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.Center,
                                                    modifier = Modifier.padding(horizontal = 12.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.DeleteSweep,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(
                                                        text = "Clear pins ($activeMapOnlyPinCount)",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                    )
                                                }
                                            }
                                        }
                                        if (onCancelWork != null) {
                                            Surface(
                                                onClick = onCancelWork,
                                                enabled = !isApplying,
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(40.dp)
                                                    .testTag("photo_map_timeline_delete_button")
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.Center,
                                                    modifier = Modifier.padding(horizontal = 12.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.DeleteOutline,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.error,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(
                                                        text = "Delete Timeline",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.error,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (!sizeWarning.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = sizeWarning,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }

                            if ((report?.matchedCount ?: 0) > 0) {
                                TimelineSettingsCard(title = "Target") {
                                    FileToolScrollableChoicePillRow(
                                        options = TimelineApplyTarget.entries,
                                        selectedOption = applyTarget,
                                        labelFor = { it.chipLabel },
                                        onSelect = onSelectApplyTarget
                                    )
                                    if (isBlockedForTarget && !embeddedBlockedReason.isNullOrBlank()) {
                                        Text(
                                            text = embeddedBlockedReason,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }

                                TimelineSettingsCard(title = "Confidence") {
                                    val accuracyOptions = listOf(50.0, 250.0, 500.0, 1000.0)
                                    FileToolScrollableChoicePillRow(
                                        options = accuracyOptions,
                                        selectedOption = accuracyOptions.firstOrNull { abs(maxAccuracyMeters - it) < 1.0 },
                                        labelFor = { meters ->
                                            when {
                                                meters >= 1000.0 -> "±${(meters / 1000.0).toInt()} km"
                                                else -> "±${meters.toInt()}m"
                                            }
                                        },
                                        onSelect = onSelectMaxAccuracy
                                    )
                                    val gapOptions = listOf(15, 30, 60, 120)
                                    FileToolScrollableChoicePillRow(
                                        options = gapOptions,
                                        selectedOption = maxGapMinutes,
                                        labelFor = { mins ->
                                            if (mins >= 60 && mins % 60 == 0) "≤${mins / 60}h gap" else "≤${mins}m gap"
                                        },
                                        onSelect = onSelectMaxGapMinutes
                                    )
                                }

                                if (folderOptions.isNotEmpty()) {
                                    val allSelected = selectedFolders.size == folderOptions.size
                                    TimelineSettingsCard(
                                        title = "Folders (${selectedFolders.size}/${folderOptions.size})",
                                        trailing = {
                                            Text(
                                                text = if (allSelected) "Clear" else "All",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        if (allSelected) onClearFolders() else onSelectAllFolders()
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(40.dp)
                                        ) {
                                            CenteredScrollablePillRow(
                                                modifier = Modifier.fillMaxSize(),
                                                rowModifier = Modifier.fillMaxHeight(),
                                                spacing = 4.dp,
                                                contentPadding = PaddingValues(3.dp),
                                                outlinedRow = false
                                            ) {
                                                folderOptions.forEach { folder ->
                                                    val isSelected = folder.folderPath in selectedFolders
                                                    Surface(
                                                        onClick = { onToggleFolder(folder.folderPath) },
                                                        shape = CircleShape,
                                                        color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                                        modifier = Modifier.fillMaxHeight()
                                                    ) {
                                                        Box(
                                                            contentAlignment = Alignment.Center,
                                                            modifier = Modifier.padding(horizontal = 12.dp)
                                                        ) {
                                                            Text(
                                                                text = "${folder.displayName} (${folder.matchedCount})",
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                                color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                softWrap = false,
                                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (hasMatchedVideos) {
                                    TimelineSettingsCard(title = "Scope") {
                                        FileToolScrollableChoicePillRow(
                                            options = TimelineMediaScope.entries,
                                            selectedOption = mediaScope,
                                            labelFor = { it.chipLabel },
                                            onSelect = onSelectMediaScope
                                        )
                                    }
                                }
                            }

                            TimelineSettingsCard(title = "Clock") {
                                val offsetOptions: List<Int?> = listOf(null, 0, -60, 60, -330, 330)
                                FileToolScrollableChoicePillRow(
                                    options = offsetOptions,
                                    selectedOption = manualClockOffsetMinutes,
                                    labelFor = { mins ->
                                        when (mins) {
                                            null -> "Auto"
                                            0 -> "0m"
                                            -60 -> "−1h"
                                            60 -> "+1h"
                                            -330 -> "−5.5h"
                                            330 -> "+5.5h"
                                            else -> "${mins}m"
                                        }
                                    },
                                    onSelect = onSelectManualClockOffsetMinutes
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                ) {
                                    CenteredScrollablePillRow(
                                        modifier = Modifier.fillMaxSize(),
                                        rowModifier = Modifier.fillMaxHeight(),
                                        spacing = 4.dp,
                                        contentPadding = PaddingValues(3.dp),
                                        outlinedRow = false
                                    ) {
                                        listOf(
                                            Triple("File time", useFileTimeFallback) { onToggleUseFileTimeFallback(!useFileTimeFallback) },
                                            Triple("Boundary", allowBoundaryExtrapolation) { onToggleAllowBoundaryExtrapolation(!allowBoundaryExtrapolation) }
                                        ).forEach { (label, isSelected, onClick) ->
                                            Surface(
                                                onClick = onClick,
                                                shape = CircleShape,
                                                color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                                                modifier = Modifier.fillMaxHeight()
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(horizontal = 12.dp)
                                                ) {
                                                    Text(
                                                        text = label,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                        color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            val deviceTags = summary?.deviceTags.orEmpty()
                            if (deviceTags.size > 1) {
                                TimelineSettingsCard(title = "Device") {
                                    val deviceOptions: List<String?> = listOf(null) + deviceTags
                                    FileToolScrollableChoicePillRow(
                                        options = deviceOptions,
                                        selectedOption = selectedDeviceTag,
                                        labelFor = { it ?: "All" },
                                        onSelect = onSelectDeviceTag
                                    )
                                }
                            }

                            if (applicableCount > 0 || isApplying) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val canApply = !isApplying && !isBlockedForTarget && applicableCount > 0
                                    Surface(
                                        onClick = onApplyEstimates,
                                        enabled = canApply,
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (canApply || isApplying) {
                                            MaterialTheme.colorScheme.inverseSurface
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .testTag("photo_map_timeline_apply_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier.padding(horizontal = 14.dp)
                                        ) {
                                            val contentTint = if (canApply || isApplying) {
                                                MaterialTheme.colorScheme.inverseOnSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                            if (isApplying) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(15.dp),
                                                    strokeWidth = 2.dp,
                                                    color = contentTint
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = "Applying…",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = contentTint
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = null,
                                                    tint = contentTint,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = confirmLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = contentTint,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineSettingsCard(
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (title != null || trailing != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}
