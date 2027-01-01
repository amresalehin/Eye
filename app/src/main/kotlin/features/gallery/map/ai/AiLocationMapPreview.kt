package com.amresalehin.emre.gallery.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import kotlin.math.cos
import kotlin.math.ln

/**
 * Monochrome Emre-styled OSMDroid overlay that renders calibrated CEP50 (inner) and CEP95 (outer)
 * circular confidence rings plus a center precision reticle around an estimated coordinate.
 */
class ConfidenceRingOverlay(
    private val center: GeoPoint,
    private val cep50Meters: Double,
    private val cep95Meters: Double,
    private val density: Float
) : Overlay() {

    private val cep95FillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(28, 24, 24, 24)
        style = Paint.Style.FILL
    }
    private val cep95StrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(145, 24, 24, 24)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
    }
    private val cep50FillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(45, 24, 24, 24)
        style = Paint.Style.FILL
    }
    private val cep50StrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 24, 24, 24)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }
    private val pinOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val pinInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(18, 18, 18)
        style = Paint.Style.FILL
    }
    private val reusableCenter = Point()

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val proj = mapView.projection ?: return
        proj.toPixels(center, reusableCenter)
        val cx = reusableCenter.x.toFloat()
        val cy = reusableCenter.y.toFloat()

        val metersPerPixel = metersPerPixelAt(center.latitude, mapView.zoomLevelDouble)
        if (metersPerPixel > 0.0) {
            val r95Px = (cep95Meters / metersPerPixel).toFloat().coerceIn(10f * density, 160f * density)
            val r50Px = (cep50Meters / metersPerPixel).toFloat().coerceIn(6f * density, r95Px * 0.92f)

            canvas.drawCircle(cx, cy, r95Px, cep95FillPaint)
            canvas.drawCircle(cx, cy, r95Px, cep95StrokePaint)
            canvas.drawCircle(cx, cy, r50Px, cep50FillPaint)
            canvas.drawCircle(cx, cy, r50Px, cep50StrokePaint)
        }

        // Precision center pin
        canvas.drawCircle(cx, cy, 6.5f * density, pinOuterPaint)
        canvas.drawCircle(cx, cy, 4.2f * density, pinInnerPaint)
    }

    private fun metersPerPixelAt(latitude: Double, zoom: Double): Double {
        val latRad = Math.toRadians(latitude.coerceIn(-85.0, 85.0))
        return 156543.03392 * cos(latRad) / Math.pow(2.0, zoom)
    }
}

/**
 * Live OSMDroid mini-map preview showing the estimated pin with CEP50 and CEP95 confidence rings.
 */
@Composable
fun AiLocationMiniMapPreview(
    estimate: AiLocationEstimate,
    modifier: Modifier = Modifier,
    height: Dp = 156.dp
) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val centerPoint = remember(estimate.latitude, estimate.longitude) {
        GeoPoint(estimate.latitude, estimate.longitude)
    }
    val idealZoom = remember(estimate.cep95Meters) {
        computeZoomForRadiusMeters(estimate.cep95Meters)
    }

    var mapViewRef: MapView? = remember { null }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { mapViewRef?.onPause() }
            runCatching { mapViewRef?.onDetach() }
            mapViewRef = null
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(16.dp))
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    MapView(ctx).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                        isTilesScaledToDpi = true
                        controller.setZoom(idealZoom)
                        controller.setCenter(centerPoint)
                        overlays.add(
                            ConfidenceRingOverlay(
                                center = centerPoint,
                                cep50Meters = estimate.cep50Meters,
                                cep95Meters = estimate.cep95Meters,
                                density = density
                            )
                        )
                        mapViewRef = this
                    }
                },
                update = { mapView ->
                    mapView.overlays.clear()
                    mapView.overlays.add(
                        ConfidenceRingOverlay(
                            center = centerPoint,
                            cep50Meters = estimate.cep50Meters,
                            cep95Meters = estimate.cep95Meters,
                            density = density
                        )
                    )
                    mapView.controller.setZoom(idealZoom)
                    mapView.controller.setCenter(centerPoint)
                    mapView.invalidate()
                },
                modifier = Modifier.fillMaxSize()
            )

            // Monochrome legend pill for CEP50 / CEP95 rings
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
            ) {
                Text(
                    text = "CEP50 ${estimate.formatAccuracy()} · ${estimate.formatCep95()}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

internal fun computeZoomForRadiusMeters(radiusMeters: Double): Double {
    val safeRadius = radiusMeters.coerceIn(30.0, 50_000.0)
    // Target ring diameter spanning ~55% of a 156dp tall preview
    val zoom = 16.5 - ln(safeRadius / 60.0) / ln(2.0)
    return zoom.coerceIn(8.5, 17.5)
}
