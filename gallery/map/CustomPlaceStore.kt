package com.amresalehin.emregallery.gallery.map

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.*
import com.amresalehin.emregallery.search.FuzzySearchMatcher

enum class CustomPlaceShape {
    CIRCLE,
    BOX,
    POLYGON;

    companion object {
        fun fromStorage(raw: String?): CustomPlaceShape =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CIRCLE
    }
}

data class PlaceVertex(
    val latitude: Double,
    val longitude: Double
)

/**
 * Geographic bounds for a box or polygon, preserving antimeridian crossings
 * ([westLon] > [eastLon] when crossing ±180°).
 */
data class PlaceBounds(
    val minLat: Double,
    val maxLat: Double,
    val westLon: Double,
    val eastLon: Double,
    val crossesAntimeridian: Boolean
)

data class CustomMapPlace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double = CustomPlaceStore.DEFAULT_RADIUS_METERS,
    val shape: CustomPlaceShape = CustomPlaceShape.CIRCLE,
    val vertices: List<PlaceVertex> = emptyList()
) {
    val effectiveShape: CustomPlaceShape
        get() = when (shape) {
            CustomPlaceShape.CIRCLE -> CustomPlaceShape.CIRCLE
            CustomPlaceShape.BOX -> if (vertices.size >= 2) CustomPlaceShape.BOX else CustomPlaceShape.CIRCLE
            CustomPlaceShape.POLYGON -> if (vertices.size >= 3) CustomPlaceShape.POLYGON else CustomPlaceShape.CIRCLE
        }

    /**
     * Computes geographic bounds with shortest-arc longitude wrapping across ±180°.
     */
    fun computeBounds(): PlaceBounds? = when (effectiveShape) {
        CustomPlaceShape.CIRCLE -> null
        CustomPlaceShape.BOX -> computeBoxBounds(vertices)
        CustomPlaceShape.POLYGON -> computePolygonBounds(vertices)
    }

    /**
     * Returns the ordered perimeter vertices for [CustomPlaceShape.BOX] (4 corners)
     * or [CustomPlaceShape.POLYGON] (3+ vertices), or empty for [CustomPlaceShape.CIRCLE].
     */
    fun resolvedBoundaryVertices(): List<PlaceVertex> = when (effectiveShape) {
        CustomPlaceShape.CIRCLE -> emptyList()
        CustomPlaceShape.BOX -> {
            val b = computeBoxBounds(vertices) ?: return emptyList()
            listOf(
                PlaceVertex(b.maxLat, b.westLon),
                PlaceVertex(b.maxLat, b.eastLon),
                PlaceVertex(b.minLat, b.eastLon),
                PlaceVertex(b.minLat, b.westLon)
            )
        }
        CustomPlaceShape.POLYGON -> vertices
    }

    /**
     * Point guaranteed to lie inside (or on) the shape, used for map labels, pins,
     * and reverse-geocoded area subtitles.
     */
    fun labelPoint(): PlaceVertex = when (effectiveShape) {
        CustomPlaceShape.CIRCLE -> PlaceVertex(latitude, longitude)
        CustomPlaceShape.BOX, CustomPlaceShape.POLYGON ->
            computeLabelPoint(vertices, effectiveShape) ?: PlaceVertex(latitude, longitude)
    }

    fun contains(lat: Double, lon: Double): Boolean {
        if (!isValidCoordinate(lat, lon)) return false
        val normLon = normalizeLongitude(lon)
        return when (effectiveShape) {
            CustomPlaceShape.CIRCLE -> {
                if (!isValidCoordinate(latitude, longitude) || !radiusMeters.isFinite() || radiusMeters <= 0.0) {
                    false
                } else {
                    haversineMeters(latitude, longitude, lat, normLon) <= radiusMeters
                }
            }
            CustomPlaceShape.BOX -> {
                val b = computeBoxBounds(vertices) ?: return false
                if (lat < b.minLat - BOUNDARY_EPS_DEG || lat > b.maxLat + BOUNDARY_EPS_DEG) return false
                if (!b.crossesAntimeridian) {
                    normLon in (b.westLon - BOUNDARY_EPS_DEG)..(b.eastLon + BOUNDARY_EPS_DEG)
                } else {
                    normLon >= b.westLon - BOUNDARY_EPS_DEG || normLon <= b.eastLon + BOUNDARY_EPS_DEG
                }
            }
            CustomPlaceShape.POLYGON -> pointInPolygon(lat, normLon, vertices)
        }
    }

    /**
     * Raw geometric area in square meters without artificial clamping.
     * Returns 0.0 for degenerate or invalid shapes.
     */
    fun rawAreaSquareMeters(): Double = when (effectiveShape) {
        CustomPlaceShape.CIRCLE -> {
            if (!radiusMeters.isFinite() || radiusMeters <= 0.0) 0.0
            else PI * radiusMeters * radiusMeters
        }
        CustomPlaceShape.BOX -> {
            val b = computeBoxBounds(vertices) ?: return 0.0
            val midLat = 0.5 * (b.minLat + b.maxLat)
            val heightM = haversineMeters(b.minLat, b.westLon, b.maxLat, b.westLon)
            val lonSpanDeg = if (!b.crossesAntimeridian) {
                (b.eastLon - b.westLon).coerceAtLeast(0.0)
            } else {
                ((180.0 - b.westLon) + (b.eastLon + 180.0)).coerceAtLeast(0.0)
            }
            val widthM = lonSpanDeg * 111_320.0 * cos(Math.toRadians(midLat)).coerceAtLeast(0.01)
            (widthM * heightM).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        }
        CustomPlaceShape.POLYGON -> polygonAreaSquareMeters(vertices)
    }

    /**
     * Approximate footprint area in square meters, used for UI labels and ranking nested places
     * so more specific areas take precedence over broader regions.
     * Degenerate shapes (< MIN_AREA_SQUARE_METERS) return [Double.POSITIVE_INFINITY] so they
     * can never outrank valid places.
     */
    fun estimatedAreaSquareMeters(): Double {
        val raw = rawAreaSquareMeters()
        return if (raw >= CustomPlaceStore.MIN_AREA_SQUARE_METERS && raw.isFinite()) {
            raw
        } else {
            Double.POSITIVE_INFINITY
        }
    }

    /**
     * Returns a user-facing validation error if this place's geometry is invalid, or null if valid.
     */
    fun geometryValidationError(): String? = when (shape) {
        CustomPlaceShape.CIRCLE -> {
            when {
                !isValidCoordinate(latitude, longitude) -> "Invalid center coordinates"
                !radiusMeters.isFinite() || radiusMeters < CustomPlaceStore.MIN_RADIUS_METERS ->
                    "Radius must be at least ${CustomPlaceStore.MIN_RADIUS_METERS.toInt()} m"
                else -> null
            }
        }
        CustomPlaceShape.BOX -> {
            when {
                vertices.size < 2 -> "Tap 2 opposite corners on the map"
                vertices.any { !isValidCoordinate(it.latitude, it.longitude) } -> "Invalid corner coordinates"
                rawAreaSquareMeters() < CustomPlaceStore.MIN_AREA_SQUARE_METERS ->
                    "Area too small (min ${CustomPlaceStore.MIN_AREA_SQUARE_METERS.toInt()} m²)"
                else -> null
            }
        }
        CustomPlaceShape.POLYGON -> {
            when {
                vertices.size < 3 -> "Tap 3 or more points on the map"
                vertices.size > CustomPlaceStore.MAX_POLYGON_VERTICES ->
                    "Maximum ${CustomPlaceStore.MAX_POLYGON_VERTICES} points allowed"
                vertices.any { !isValidCoordinate(it.latitude, it.longitude) } -> "Invalid vertex coordinates"
                hasSelfIntersection(vertices) -> "Polygon edges cannot cross each other"
                rawAreaSquareMeters() < CustomPlaceStore.MIN_AREA_SQUARE_METERS ->
                    "Area too small (min ${CustomPlaceStore.MIN_AREA_SQUARE_METERS.toInt()} m²)"
                else -> null
            }
        }
    }

    fun hasValidGeometry(): Boolean = geometryValidationError() == null

    companion object {
        private const val BOUNDARY_EPS_DEG = 1e-9

        fun isValidCoordinate(lat: Double, lon: Double): Boolean =
            lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

        fun normalizeLongitude(lon: Double): Double {
            if (!lon.isFinite()) return 0.0
            var wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
            if (wrapped == -180.0 && lon > 0.0) wrapped = 180.0
            return wrapped
        }

        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(normalizeLongitude(lon2 - lon1))
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2.0 * r * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        }

        /**
         * Computes box bounds from 2+ corner vertices, automatically taking the shortest
         * longitudinal arc across the antimeridian when corners span > 180° in raw longitude.
         */
        fun computeBoxBounds(vertices: List<PlaceVertex>): PlaceBounds? {
            if (vertices.size < 2) return null
            val valid = vertices.filter { isValidCoordinate(it.latitude, it.longitude) }
            if (valid.size < 2) return null
            val minLat = valid.minOf { it.latitude }
            val maxLat = valid.maxOf { it.latitude }

            if (valid.size == 2) {
                val lon1 = normalizeLongitude(valid[0].longitude)
                val lon2 = normalizeLongitude(valid[1].longitude)
                val rawSpan = abs(lon2 - lon1)
                return if (rawSpan <= 180.0) {
                    PlaceBounds(
                        minLat = minLat,
                        maxLat = maxLat,
                        westLon = min(lon1, lon2),
                        eastLon = max(lon1, lon2),
                        crossesAntimeridian = false
                    )
                } else {
                    // Crosses ±180°: the positive longitude is west, negative longitude is east.
                    PlaceBounds(
                        minLat = minLat,
                        maxLat = maxLat,
                        westLon = max(lon1, lon2),
                        eastLon = min(lon1, lon2),
                        crossesAntimeridian = true
                    )
                }
            }

            // 3+ vertices: find the largest longitudinal gap to determine shortest spanning arc.
            val sortedLons = valid.map { normalizeLongitude(it.longitude) }.sorted()
            var maxGap = -1.0
            var maxGapIdx = sortedLons.lastIndex
            for (i in sortedLons.indices) {
                val next = if (i == sortedLons.lastIndex) sortedLons[0] + 360.0 else sortedLons[i + 1]
                val gap = next - sortedLons[i]
                if (gap > maxGap) {
                    maxGap = gap
                    maxGapIdx = i
                }
            }
            val westLon = sortedLons[(maxGapIdx + 1) % sortedLons.size]
            val eastLon = sortedLons[maxGapIdx]
            val crosses = westLon > eastLon
            return PlaceBounds(
                minLat = minLat,
                maxLat = maxLat,
                westLon = westLon,
                eastLon = eastLon,
                crossesAntimeridian = crosses
            )
        }

        /**
         * Unwraps polygon vertex longitudes into a continuous planar coordinate frame around
         * [refLon] so consecutive edges always take the shortest path across ±180°.
         */
        fun unwrapPolygonLongitudes(polygon: List<PlaceVertex>): Pair<Double, List<PlaceVertex>> {
            if (polygon.isEmpty()) return 0.0 to emptyList()
            val refLon = normalizeLongitude(polygon[0].longitude)
            val unwrapped = ArrayList<PlaceVertex>(polygon.size)
            var prevLon = refLon
            unwrapped.add(PlaceVertex(polygon[0].latitude, prevLon))
            for (i in 1 until polygon.size) {
                val raw = normalizeLongitude(polygon[i].longitude)
                val delta = ((raw - prevLon + 540.0) % 360.0 + 360.0) % 360.0 - 180.0
                val nextLon = prevLon + delta
                unwrapped.add(PlaceVertex(polygon[i].latitude, nextLon))
                prevLon = nextLon
            }
            return refLon to unwrapped
        }

        fun computePolygonBounds(polygon: List<PlaceVertex>): PlaceBounds? {
            if (polygon.size < 3) return null
            val (_, unwrapped) = unwrapPolygonLongitudes(polygon)
            val minLat = unwrapped.minOf { it.latitude }
            val maxLat = unwrapped.maxOf { it.latitude }
            val minLonUnwrapped = unwrapped.minOf { it.longitude }
            val maxLonUnwrapped = unwrapped.maxOf { it.longitude }
            val span = maxLonUnwrapped - minLonUnwrapped
            if (span >= 360.0) {
                return PlaceBounds(minLat, maxLat, -180.0, 180.0, crossesAntimeridian = false)
            }
            val westLon = normalizeLongitude(minLonUnwrapped)
            val eastLon = normalizeLongitude(maxLonUnwrapped)
            val crosses = westLon > eastLon
            return PlaceBounds(
                minLat = minLat,
                maxLat = maxLat,
                westLon = westLon,
                eastLon = eastLon,
                crossesAntimeridian = crosses
            )
        }

        fun computeCentroid(vertices: List<PlaceVertex>): PlaceVertex? {
            if (vertices.isEmpty()) return null
            val (_, unwrapped) = unwrapPolygonLongitudes(vertices)
            val avgLat = unwrapped.sumOf { it.latitude } / unwrapped.size
            val avgLon = normalizeLongitude(unwrapped.sumOf { it.longitude } / unwrapped.size)
            return PlaceVertex(avgLat, avgLon)
        }

        /**
         * Computes a visual label/pin coordinate guaranteed to lie inside the shape:
         * - For BOX: unwrapped geographic midpoint of the box.
         * - For POLYGON: centroid if inside; otherwise pole-of-inaccessibility search inside
         *   the polygon's bounding box so concave shapes (e.g. L-shapes) never place pins in notches.
         */
        fun computeLabelPoint(
            vertices: List<PlaceVertex>,
            shape: CustomPlaceShape = CustomPlaceShape.POLYGON
        ): PlaceVertex? {
            if (vertices.isEmpty()) return null
            if (shape == CustomPlaceShape.BOX && vertices.size >= 2) {
                val b = computeBoxBounds(vertices) ?: return computeCentroid(vertices)
                val midLat = 0.5 * (b.minLat + b.maxLat)
                val midLon = if (!b.crossesAntimeridian) {
                    0.5 * (b.westLon + b.eastLon)
                } else {
                    val span = (180.0 - b.westLon) + (b.eastLon + 180.0)
                    normalizeLongitude(b.westLon + span * 0.5)
                }
                return PlaceVertex(midLat, midLon)
            }

            if (vertices.size < 3) return computeCentroid(vertices)

            val (_, unwrapped) = unwrapPolygonLongitudes(vertices)
            val avgLat = unwrapped.sumOf { it.latitude } / unwrapped.size
            val avgLon = unwrapped.sumOf { it.longitude } / unwrapped.size
            if (pointInUnwrappedPolygon(avgLat, avgLon, unwrapped)) {
                return PlaceVertex(avgLat, normalizeLongitude(avgLon))
            }

            // Concave polygon: search for an interior point maximizing distance to boundary edges
            // (two-stage coarse-to-fine grid refinement — fast and deterministic).
            val minLat = unwrapped.minOf { it.latitude }
            val maxLat = unwrapped.maxOf { it.latitude }
            val minLon = unwrapped.minOf { it.longitude }
            val maxLon = unwrapped.maxOf { it.longitude }
            val latSpan = maxLat - minLat
            val lonSpan = maxLon - minLon
            if (latSpan <= 1e-12 || lonSpan <= 1e-12) {
                return PlaceVertex(avgLat, normalizeLongitude(avgLon))
            }

            var bestLat = unwrapped[0].latitude
            var bestLon = unwrapped[0].longitude
            var bestDist = -1.0

            val coarseSteps = 12
            for (r in 0 until coarseSteps) {
                val y = minLat + (r + 0.5) * latSpan / coarseSteps
                for (c in 0 until coarseSteps) {
                    val x = minLon + (c + 0.5) * lonSpan / coarseSteps
                    if (pointInUnwrappedPolygon(y, x, unwrapped)) {
                        val d = minDistanceToEdgesSq(y, x, unwrapped)
                        if (d > bestDist) {
                            bestDist = d
                            bestLat = y
                            bestLon = x
                        }
                    }
                }
            }

            // Refine around the best coarse cell
            if (bestDist >= 0.0) {
                val cellLat = latSpan / coarseSteps
                val cellLon = lonSpan / coarseSteps
                val fineSteps = 6
                val rMinLat = bestLat - cellLat * 0.6
                val rMinLon = bestLon - cellLon * 0.6
                for (r in 0 until fineSteps) {
                    val y = rMinLat + (r + 0.5) * (cellLat * 1.2) / fineSteps
                    for (c in 0 until fineSteps) {
                        val x = rMinLon + (c + 0.5) * (cellLon * 1.2) / fineSteps
                        if (pointInUnwrappedPolygon(y, x, unwrapped)) {
                            val d = minDistanceToEdgesSq(y, x, unwrapped)
                            if (d > bestDist) {
                                bestDist = d
                                bestLat = y
                                bestLon = x
                            }
                        }
                    }
                }
                return PlaceVertex(bestLat, normalizeLongitude(bestLon))
            }

            return PlaceVertex(avgLat, normalizeLongitude(avgLon))
        }

        private fun minDistanceToEdgesSq(lat: Double, lon: Double, polygon: List<PlaceVertex>): Double {
            var minD = Double.POSITIVE_INFINITY
            for (i in polygon.indices) {
                val a = polygon[i]
                val b = polygon[(i + 1) % polygon.size]
                val d = pointToSegmentDistanceSq(lon, lat, a.longitude, a.latitude, b.longitude, b.latitude)
                if (d < minD) minD = d
            }
            return minD
        }

        private fun pointToSegmentDistanceSq(
            px: Double, py: Double,
            ax: Double, ay: Double,
            bx: Double, by: Double
        ): Double {
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            if (lenSq <= 1e-24) {
                val ex = px - ax
                val ey = py - ay
                return ex * ex + ey * ey
            }
            val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            val projX = ax + t * dx
            val projY = ay + t * dy
            val ex = px - projX
            val ey = py - projY
            return ex * ex + ey * ey
        }

        private fun isPointOnSegment(
            px: Double, py: Double,
            ax: Double, ay: Double,
            bx: Double, by: Double
        ): Boolean {
            return pointToSegmentDistanceSq(px, py, ax, ay, bx, by) <= BOUNDARY_EPS_DEG * BOUNDARY_EPS_DEG
        }

        private fun pointInUnwrappedPolygon(lat: Double, lon: Double, unwrapped: List<PlaceVertex>): Boolean {
            if (unwrapped.size < 3) return false
            var minLat = Double.POSITIVE_INFINITY
            var maxLat = Double.NEGATIVE_INFINITY
            var minLon = Double.POSITIVE_INFINITY
            var maxLon = Double.NEGATIVE_INFINITY
            for (v in unwrapped) {
                if (v.latitude < minLat) minLat = v.latitude
                if (v.latitude > maxLat) maxLat = v.latitude
                if (v.longitude < minLon) minLon = v.longitude
                if (v.longitude > maxLon) maxLon = v.longitude
            }
            if (lat < minLat - BOUNDARY_EPS_DEG || lat > maxLat + BOUNDARY_EPS_DEG ||
                lon < minLon - BOUNDARY_EPS_DEG || lon > maxLon + BOUNDARY_EPS_DEG
            ) {
                return false
            }

            // Explicit edge/vertex check so boundary points are deterministically inside.
            var j = unwrapped.lastIndex
            for (i in unwrapped.indices) {
                val yi = unwrapped[i].latitude
                val xi = unwrapped[i].longitude
                val yj = unwrapped[j].latitude
                val xj = unwrapped[j].longitude
                if (isPointOnSegment(lon, lat, xj, yj, xi, yi)) return true
                j = i
            }

            var inside = false
            j = unwrapped.lastIndex
            for (i in unwrapped.indices) {
                val yi = unwrapped[i].latitude
                val xi = unwrapped[i].longitude
                val yj = unwrapped[j].latitude
                val xj = unwrapped[j].longitude
                val intersects = ((yi > lat) != (yj > lat)) &&
                    (lon < (xj - xi) * (lat - yi) / (yj - yi) + xi)
                if (intersects) inside = !inside
                j = i
            }
            return inside
        }

        /**
         * Antimeridian-safe ray-casting point-in-polygon check with deterministic boundary inclusion.
         */
        fun pointInPolygon(lat: Double, lon: Double, polygon: List<PlaceVertex>): Boolean {
            if (polygon.size < 3 || !isValidCoordinate(lat, lon)) return false
            val (refLon, unwrapped) = unwrapPolygonLongitudes(polygon)
            val normLon = normalizeLongitude(lon)
            // Shift query longitude into the unwrapped polygon's frame (check shifted ±360° if polygon wraps).
            val baseLon = refLon + (((normLon - refLon + 540.0) % 360.0 + 360.0) % 360.0 - 180.0)
            if (pointInUnwrappedPolygon(lat, baseLon, unwrapped)) return true
            if (pointInUnwrappedPolygon(lat, baseLon + 360.0, unwrapped)) return true
            if (pointInUnwrappedPolygon(lat, baseLon - 360.0, unwrapped)) return true
            return false
        }

        /**
         * Returns true if any two non-adjacent edges of the polygon cross each other.
         */
        fun hasSelfIntersection(polygon: List<PlaceVertex>): Boolean {
            val n = polygon.size
            if (n < 4) return false
            val (_, unwrapped) = unwrapPolygonLongitudes(polygon)
            for (i in 0 until n) {
                val a1 = unwrapped[i]
                val a2 = unwrapped[(i + 1) % n]
                for (j in i + 2 until n) {
                    if (i == 0 && j == n - 1) continue
                    val b1 = unwrapped[j]
                    val b2 = unwrapped[(j + 1) % n]
                    if (segmentsIntersect(a1, a2, b1, b2)) return true
                }
            }
            return false
        }

        private fun orientation(p: PlaceVertex, q: PlaceVertex, r: PlaceVertex): Double =
            (q.longitude - p.longitude) * (r.latitude - p.latitude) -
                (q.latitude - p.latitude) * (r.longitude - p.longitude)

        private fun segmentsIntersect(a1: PlaceVertex, a2: PlaceVertex, b1: PlaceVertex, b2: PlaceVertex): Boolean {
            val o1 = orientation(a1, a2, b1)
            val o2 = orientation(a1, a2, b2)
            val o3 = orientation(b1, b2, a1)
            val o4 = orientation(b1, b2, a2)
            if ((o1 > 1e-12 && o2 < -1e-12 || o1 < -1e-12 && o2 > 1e-12) &&
                (o3 > 1e-12 && o4 < -1e-12 || o3 < -1e-12 && o4 > 1e-12)
            ) {
                return true
            }
            return false
        }

        /**
         * Antimeridian-safe Shoelace area in local equirectangular meters around the unwrapped centroid.
         */
        fun polygonAreaSquareMeters(polygon: List<PlaceVertex>): Double {
            if (polygon.size < 3) return 0.0
            val (_, unwrapped) = unwrapPolygonLongitudes(polygon)
            val refLat = unwrapped.sumOf { it.latitude } / unwrapped.size
            val refLon = unwrapped.sumOf { it.longitude } / unwrapped.size
            val cosRef = cos(Math.toRadians(refLat)).coerceAtLeast(0.05)
            val metersPerDegLat = 111_320.0
            val metersPerDegLon = 111_320.0 * cosRef
            var sum = 0.0
            for (i in unwrapped.indices) {
                val p1 = unwrapped[i]
                val p2 = unwrapped[(i + 1) % unwrapped.size]
                val x1 = (p1.longitude - refLon) * metersPerDegLon
                val y1 = (p1.latitude - refLat) * metersPerDegLat
                val x2 = (p2.longitude - refLon) * metersPerDegLon
                val y2 = (p2.latitude - refLat) * metersPerDegLat
                sum += (x1 * y2) - (x2 * y1)
            }
            val area = abs(sum) * 0.5
            return if (area.isFinite()) area else 0.0
        }
    }
}

/**
 * Local-first, thread-safe, durable store for named custom places on the Photo Map (circle, box, or polygon).
 * Uses atomic file writes with a write-ahead backup copy and schema versioning, while transparently
 * migrating legacy SharedPreferences data.
 */
class CustomPlaceStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val storageFile = File(appContext.filesDir, STORAGE_FILE_NAME)
    private val backupFile = File(appContext.filesDir, STORAGE_BACKUP_FILE_NAME)
    private val lock = Any()

    private val _places = MutableStateFlow(loadInitialPlaces())
    val places: StateFlow<List<CustomMapPlace>> = _places.asStateFlow()

    fun getPlaces(): List<CustomMapPlace> = _places.value

    fun getPlaceById(placeId: String): CustomMapPlace? =
        _places.value.firstOrNull { it.id == placeId }

    fun addPlace(
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double = DEFAULT_RADIUS_METERS,
        shape: CustomPlaceShape = CustomPlaceShape.CIRCLE,
        vertices: List<PlaceVertex> = emptyList()
    ): CustomMapPlace = synchronized(lock) {
        val sanitized = sanitizePlace(
            CustomMapPlace(
                name = name,
                latitude = latitude,
                longitude = longitude,
                radiusMeters = radiusMeters,
                shape = shape,
                vertices = vertices
            )
        )
        val updated = _places.value + sanitized
        persistLocked(updated)
        sanitized
    }

    /**
     * Updates an existing place by [CustomMapPlace.id].
     * Returns true if the place existed and was updated; false (no-op) if the id was not found.
     */
    fun updatePlace(updatedPlace: CustomMapPlace): Boolean = synchronized(lock) {
        val current = _places.value
        val idx = current.indexOfFirst { it.id == updatedPlace.id }
        if (idx < 0) return false
        val sanitized = sanitizePlace(updatedPlace, fallbackName = current[idx].name)
        val updated = current.toMutableList().apply { set(idx, sanitized) }
        persistLocked(updated)
        true
    }

    fun restorePlace(place: CustomMapPlace) = synchronized(lock) {
        val sanitized = sanitizePlace(place)
        val existing = _places.value
        val updated = if (existing.any { it.id == sanitized.id }) {
            existing.map { if (it.id == sanitized.id) sanitized else it }
        } else {
            existing + sanitized
        }
        persistLocked(updated)
    }

    fun deletePlace(placeId: String): Boolean = synchronized(lock) {
        val current = _places.value
        val updated = current.filterNot { it.id == placeId }
        if (updated.size == current.size) return false
        persistLocked(updated)
        true
    }

    /**
     * Reloads custom places from disk into the in-memory StateFlow (e.g. after a backup restore).
     */
    fun reloadFromDisk(): List<CustomMapPlace> = synchronized(lock) {
        val reloaded = loadInitialPlaces()
        _places.value = reloaded
        reloaded
    }

    /**
     * Exports all custom places as a schema-versioned JSON string for backups.
     */
    fun exportPlacesJson(): String = synchronized(lock) {
        encodePlacesEnvelope(_places.value)
    }

    /**
     * Returns true if [rawJson] is a valid custom-places backup payload (v2 envelope or legacy array).
     */
    fun isValidBackupJson(rawJson: String): Boolean = decodePlacesJson(rawJson) != null

    /**
     * Restores custom places from a backup JSON payload (either v2 envelope or legacy array).
     * Returns the number of places present after restore, or throws [IllegalArgumentException]
     * if [rawJson] is malformed.
     */
    fun restoreFromBackupJson(rawJson: String, replaceExisting: Boolean): Int = synchronized(lock) {
        val decoded = decodePlacesJson(rawJson)
            ?: throw IllegalArgumentException("Invalid custom places backup JSON.")
        val merged = if (replaceExisting) {
            decoded
        } else {
            val byId = LinkedHashMap<String, CustomMapPlace>()
            for (existing in _places.value) byId[existing.id] = existing
            for (incoming in decoded) byId[incoming.id] = incoming
            byId.values.toList()
        }
        persistLocked(merged)
        merged.size
    }

    fun findMatchingPlace(latitude: Double, longitude: Double): CustomMapPlace? =
        _places.value
            .filter { it.hasValidGeometry() && it.contains(latitude, longitude) }
            .minByOrNull { it.estimatedAreaSquareMeters() }

    fun findAllMatchingPlaces(latitude: Double, longitude: Double): List<CustomMapPlace> =
        _places.value
            .filter { it.hasValidGeometry() && it.contains(latitude, longitude) }
            .sortedBy { it.estimatedAreaSquareMeters() }

    fun searchByName(query: String): List<CustomMapPlace> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return _places.value
            .mapNotNull { place ->
                val score = FuzzySearchMatcher.score(place.name, q)
                if (score > 0 || place.name.contains(q, ignoreCase = true)) {
                    place to maxOf(score, 1)
                } else {
                    null
                }
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun safeRadius(radiusMeters: Double): Double {
        if (!radiusMeters.isFinite()) return DEFAULT_RADIUS_METERS
        return radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
    }

    private fun sanitizePlace(place: CustomMapPlace, fallbackName: String = "Custom Place"): CustomMapPlace {
        val cleanName = place.name.trim().ifBlank { fallbackName }
        val cleanVertices = place.vertices
            .filter { CustomMapPlace.isValidCoordinate(it.latitude, it.longitude) }
            .map { PlaceVertex(it.latitude, CustomMapPlace.normalizeLongitude(it.longitude)) }
            .take(MAX_POLYGON_VERTICES)
        val effective = when (place.shape) {
            CustomPlaceShape.CIRCLE -> CustomPlaceShape.CIRCLE
            CustomPlaceShape.BOX -> if (cleanVertices.size >= 2) CustomPlaceShape.BOX else CustomPlaceShape.CIRCLE
            CustomPlaceShape.POLYGON -> if (cleanVertices.size >= 3) CustomPlaceShape.POLYGON else CustomPlaceShape.CIRCLE
        }
        val storedVertices = when (effective) {
            CustomPlaceShape.CIRCLE -> emptyList()
            CustomPlaceShape.BOX -> {
                val b = CustomMapPlace.computeBoxBounds(cleanVertices)
                if (b != null) {
                    listOf(PlaceVertex(b.minLat, b.westLon), PlaceVertex(b.maxLat, b.eastLon))
                } else {
                    cleanVertices.take(2)
                }
            }
            CustomPlaceShape.POLYGON -> cleanVertices
        }
        val labelPt = if (effective != CustomPlaceShape.CIRCLE) {
            CustomMapPlace.computeLabelPoint(storedVertices, effective)
        } else null
        val safeLat = (labelPt?.latitude ?: place.latitude).takeIf { it.isFinite() }?.coerceIn(-90.0, 90.0) ?: 0.0
        val safeLon = CustomMapPlace.normalizeLongitude(labelPt?.longitude ?: place.longitude)
        return place.copy(
            name = cleanName,
            latitude = safeLat,
            longitude = safeLon,
            radiusMeters = safeRadius(place.radiusMeters),
            shape = effective,
            vertices = storedVertices
        )
    }

    private fun loadInitialPlaces(): List<CustomMapPlace> {
        // 1. Try primary atomic JSON file
        if (storageFile.isFile && storageFile.length() > 0L) {
            val parsed = runCatching { storageFile.readText(Charsets.UTF_8) }
                .getOrNull()
                ?.let { decodePlacesJson(it) }
            if (parsed != null) return parsed
            // Preserve corrupt primary file for forensics instead of silently losing it
            runCatching {
                storageFile.copyTo(File(appContext.filesDir, "custom_places.corrupt.json"), overwrite = true)
            }
        }
        // 2. Fallback to write-ahead backup file
        if (backupFile.isFile && backupFile.length() > 0L) {
            val parsed = runCatching { backupFile.readText(Charsets.UTF_8) }
                .getOrNull()
                ?.let { decodePlacesJson(it) }
            if (parsed != null) return parsed
        }
        // 3. Migrate from legacy SharedPreferences (primary key, then backup key)
        val legacyRaw = prefs.getString(KEY_PLACES_JSON, null)
            ?: prefs.getString(KEY_PLACES_JSON_BACKUP, null)
            ?: return emptyList()
        val migrated = decodePlacesJson(legacyRaw)
        if (migrated != null) {
            runCatching { writeAtomicFile(encodePlacesEnvelope(migrated)) }
            return migrated
        }
        return emptyList()
    }

    private fun decodePlacesJson(raw: String): List<CustomMapPlace>? {
        return runCatching {
            val trimmed = raw.trim()
            val arr = if (trimmed.startsWith("{")) {
                JSONObject(trimmed).optJSONArray("places") ?: JSONArray()
            } else {
                JSONArray(trimmed)
            }
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() }
                    val name = obj.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val lat = obj.optDouble("lat", Double.NaN)
                    val lon = obj.optDouble("lon", Double.NaN)
                    val radius = obj.optDouble("radius", DEFAULT_RADIUS_METERS)
                    val shape = CustomPlaceShape.fromStorage(obj.optString("shape", "CIRCLE"))
                    val verticesArr = obj.optJSONArray("vertices")
                    val vertices = if (verticesArr != null) {
                        buildList(verticesArr.length()) {
                            for (j in 0 until verticesArr.length()) {
                                val v = verticesArr.optJSONObject(j) ?: continue
                                val vLat = v.optDouble("lat", Double.NaN)
                                val vLon = v.optDouble("lon", Double.NaN)
                                if (CustomMapPlace.isValidCoordinate(vLat, vLon)) {
                                    add(PlaceVertex(vLat, CustomMapPlace.normalizeLongitude(vLon)))
                                }
                            }
                        }
                    } else emptyList()

                    if (CustomMapPlace.isValidCoordinate(lat, lon)) {
                        add(
                            sanitizePlace(
                                CustomMapPlace(
                                    id = id,
                                    name = name,
                                    latitude = lat,
                                    longitude = lon,
                                    radiusMeters = safeRadius(radius),
                                    shape = shape,
                                    vertices = vertices
                                ),
                                fallbackName = name
                            )
                        )
                    }
                }
            }
        }.getOrNull()
    }

    private fun encodePlacesEnvelope(list: List<CustomMapPlace>): String {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("lat", p.latitude)
                    put("lon", p.longitude)
                    put("radius", safeRadius(p.radiusMeters))
                    put("shape", p.effectiveShape.name)
                    if (p.vertices.isNotEmpty()) {
                        val vArr = JSONArray()
                        for (v in p.vertices) {
                            vArr.put(
                                JSONObject()
                                    .put("lat", v.latitude)
                                    .put("lon", v.longitude)
                            )
                        }
                        put("vertices", vArr)
                    }
                }
            )
        }
        return JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("places", arr)
            .toString()
    }

    private fun writeAtomicFile(payload: String) {
        val parent = storageFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        // Keep previous good version in backupFile before replacing primary
        if (storageFile.isFile && storageFile.length() > 0L) {
            runCatching { storageFile.copyTo(backupFile, overwrite = true) }
        }
        val tmpFile = File(parent, "$STORAGE_FILE_NAME.tmp")
        tmpFile.writeText(payload, Charsets.UTF_8)
        if (!tmpFile.renameTo(storageFile)) {
            tmpFile.copyTo(storageFile, overwrite = true)
            tmpFile.delete()
        }
    }

    private fun persistLocked(list: List<CustomMapPlace>) {
        val payload = encodePlacesEnvelope(list)
        runCatching { writeAtomicFile(payload) }
        // Mirror synchronously to SharedPreferences backup keys for compatibility
        val prev = prefs.getString(KEY_PLACES_JSON, null)
        prefs.edit().apply {
            if (!prev.isNullOrBlank()) putString(KEY_PLACES_JSON_BACKUP, prev)
            putString(KEY_PLACES_JSON, payload)
        }.commit()
        _places.value = list
    }

    companion object {
        const val MIN_RADIUS_METERS = 50.0
        const val MAX_RADIUS_METERS = 50_000.0
        const val DEFAULT_RADIUS_METERS = 500.0
        const val MIN_AREA_SQUARE_METERS = 100.0
        const val MAX_POLYGON_VERTICES = 64
        const val SCHEMA_VERSION = 2

        private const val PREFS_NAME = "emre_custom_map_places"
        private const val KEY_PLACES_JSON = "places_json"
        private const val KEY_PLACES_JSON_BACKUP = "places_json_backup"
        private const val STORAGE_FILE_NAME = "custom_places.json"
        private const val STORAGE_BACKUP_FILE_NAME = "custom_places.json.bak"

        @Volatile
        private var instance: CustomPlaceStore? = null

        fun getInstance(context: Context): CustomPlaceStore {
            return instance ?: synchronized(this) {
                instance ?: CustomPlaceStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                instance?.reloadFromDisk()
            }
        }
    }
}
