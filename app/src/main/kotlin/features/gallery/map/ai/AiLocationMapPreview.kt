package com.amresalehin.emre.gallery.map

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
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
 * Monochrome Emre-styled OSMDroid overlay that renders calibrated 95% Error Ellipse
 * (true oriented semi-major / semi-minor axes when anisotropic covariance is present),
 * inner CEP50 envelope, and a center precision crosshair reticle.
 */
class ConfidenceRingOverlay(
    private val center: GeoPoint,
    private val cep50Meters: Double,
    private val cep95Meters: Double,
    private val density: Float,
    private val errorEllipse95: ErrorEllipse95? = null
) : Overlay() {

    private val cep95FillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(26, 24, 24, 24)
        style = Paint.Style.FILL
    }
    private val cep95StrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 24, 24, 24)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
    }
    private val cep50FillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(44, 24, 24, 24)
        style = Paint.Style.FILL
    }
    private val cep50StrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 24, 24, 24)
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * density
    }
    private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 18, 18, 18)
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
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
    private val reusableOval = RectF()

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val proj = mapView.projection ?: return
        proj.toPixels(center, reusableCenter)
        val cx = reusableCenter.x.toFloat()
        val cy = reusableCenter.y.toFloat()

        val metersPerPixel = metersPerPixelAt(center.latitude, mapView.zoomLevelDouble)
        if (metersPerPixel > 0.0) {
            val ellipse = errorEllipse95
            if (ellipse != null && ellipse.eccentricityRatio < 0.96) {
                val maj95Px = (ellipse.semiMajorMeters / metersPerPixel).toFloat().coerceIn(10f * density, 160f * density)
                val min95Px = (ellipse.semiMinorMeters / metersPerPixel).toFloat().coerceIn(7f * density, maj95Px)
                val ratio50 = (cep50Meters / cep95Meters.coerceAtLeast(1.0)).toFloat().coerceIn(0.35f, 0.85f)
                val maj50Px = (maj95Px * ratio50).coerceAtLeast(6f * density)
                val min50Px = (min95Px * ratio50).coerceAtLeast(4.5f * density)

                // Orientation is azimuth clockwise from North; drawOval vertical axis = semi-major
                canvas.save()
                canvas.rotate(ellipse.orientationDeg.toFloat(), cx, cy)
                reusableOval.set(cx - min95Px, cy - maj95Px, cx + min95Px, cy + maj95Px)
                canvas.drawOval(reusableOval, cep95FillPaint)
                canvas.drawOval(reusableOval, cep95StrokePaint)
                reusableOval.set(cx - min50Px, cy - maj50Px, cx + min50Px, cy + maj50Px)
                canvas.drawOval(reusableOval, cep50FillPaint)
                canvas.drawOval(reusableOval, cep50StrokePaint)
                canvas.restore()
            } else {
                val r95Px = (cep95Meters / metersPerPixel).toFloat().coerceIn(10f * density, 160f * density)
                val r50Px = (cep50Meters / metersPerPixel).toFloat().coerceIn(6f * density, r95Px * 0.92f)
                canvas.drawCircle(cx, cy, r95Px, cep95FillPaint)
                canvas.drawCircle(cx, cy, r95Px, cep95StrokePaint)
                canvas.drawCircle(cx, cy, r50Px, cep50FillPaint)
                canvas.drawCircle(cx, cy, r50Px, cep50StrokePaint)
            }
        }

        // Precision center crosshair reticle + pin
        val arm = 10f * density
        val gap = 4.5f * density
        canvas.drawLine(cx - arm, cy, cx - gap, cy, reticlePaint)
        canvas.drawLine(cx + gap, cy, cx + arm, cy, reticlePaint)
        canvas.drawLine(cx, cy - arm, cx, cy - gap, reticlePaint)
        canvas.drawLine(cx, cy + gap, cx, cy + arm, reticlePaint)
        canvas.drawCircle(cx, cy, 5.5f * density, pinOuterPaint)
        canvas.drawCircle(cx, cy, 3.4f * density, pinInnerPaint)
    }

    private fun metersPerPixelAt(latitude: Double, zoom: Double): Double {
        val latRad = Math.toRadians(latitude.coerceIn(-85.0, 85.0))
        return 156543.03392 * cos(latRad) / Math.pow(2.0, zoom)
    }
}

/**
 * Live OSMDroid mini-map preview showing the estimated pin with true 95% Error Ellipse / CEP50
 * rings, crosshair reticle, and tap-to-copy MGRS grid pill.
 */
@Composable
fun AiLocationMiniMapPreview(
    estimate: AiLocationEstimate,
    modifier: Modifier = Modifier,
    height: Dp = 156.dp,
    onExpandMap: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val density = context.resources.displayMetrics.density
    val centerPoint = remember(estimate.latitude, estimate.longitude) {
        GeoPoint(estimate.latitude, estimate.longitude)
    }
    val idealZoom = remember(estimate.cep95Meters) {
        computeZoomForRadiusMeters(estimate.cep95Meters)
    }
    val mgrsLabel = remember(estimate.latitude, estimate.longitude, estimate.mgrsCoordinate) {
        estimate.formatMgrs()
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
                                density = density,
                                errorEllipse95 = estimate.errorEllipse95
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
                            density = density,
                            errorEllipse95 = estimate.errorEllipse95
                        )
                    )
                    mapView.controller.setZoom(idealZoom)
                    mapView.controller.setCenter(centerPoint)
                    mapView.invalidate()
                },
                modifier = Modifier.fillMaxSize()
            )

            // Monochrome MGRS grid pill (tap to copy MGRS + WGS-84)
            Surface(
                onClick = {
                    val coordText = "$mgrsLabel (${String.format(java.util.Locale.US, "%.6f, %.6f", estimate.latitude, estimate.longitude)})"
                    clipboard.setText(AnnotatedString(coordText))
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Text(
                    text = "MGRS $mgrsLabel",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            // Monochrome legend pill for CEP50 / 95% Error Ellipse
            val legendText = remember(estimate.cep50Meters, estimate.cep95Meters, estimate.errorEllipse95) {
                val ell = estimate.errorEllipse95
                if (ell != null && ell.eccentricityRatio < 0.94) {
                    "CEP50 ${estimate.formatAccuracy()} · 95% ${ell.formatCompact()}"
                } else {
                    "CEP50 ${estimate.formatAccuracy()} · ${estimate.formatCep95()}"
                }
            }
            Surface(
                onClick = { onExpandMap?.invoke() },
                enabled = onExpandMap != null,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
            ) {
                Text(
                    text = legendText,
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
