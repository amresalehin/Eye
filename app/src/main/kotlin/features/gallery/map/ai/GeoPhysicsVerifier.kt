package com.amresalehin.emre.gallery.map

import android.content.Context
import android.location.Address
import android.location.Geocoder
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Coarse lighting classification reported by EXIF brightness or Vision AI.
 */
enum class SceneLighting {
    DAYLIGHT,
    GOLDEN_HOUR,
    TWILIGHT,
    NIGHT,
    INDOOR_OR_UNKNOWN;

    companion object {
        fun fromRaw(raw: String?): SceneLighting {
            val s = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when {
                s.contains("day") || s.contains("sunny") || s.contains("overcast") || s.contains("bright") -> DAYLIGHT
                s.contains("golden") || s.contains("sunrise") || s.contains("sunset") -> GOLDEN_HOUR
                s.contains("twilight") || s.contains("dusk") || s.contains("dawn") -> TWILIGHT
                s.contains("night") || s.contains("dark") || s.contains("astro") -> NIGHT
                else -> INDOOR_OR_UNKNOWN
            }
        }
    }
}

/**
 * Result of checking a candidate coordinate against physical laws (solar elevation, shadow azimuth,
 * and kinematic travel cone).
 */
data class PhysicsVerificationResult(
    val solarConsistent: Boolean?,
    val solarElevationDeg: Double?,
    val solarAzimuthDeg: Double? = null,
    val shadowConsistent: Boolean? = null,
    val kinematicConsistent: Boolean?,
    val impliedMaxSpeedMps: Double?,
    val nearestAnchorDistanceMeters: Double?,
    val nearestAnchorGapSeconds: Double?,
    val confidenceMultiplier: Double,
    val auditNotes: List<String>
) {
    val hasHardContradiction: Boolean
        get() = solarConsistent == false || shadowConsistent == false || kinematicConsistent == false
}

/**
 * Military / GEOINT physical & geodesic verification layer:
 * 1. WGS-84 Ellipsoidal Geodesy (local ENU tangent plane via meridional/prime-vertical radii R_M, R_N).
 * 2. Military Grid Reference System (MGRS / UTM) standards-compliant encoder.
 * 3. NOAA Solar Position Algorithm (SPA) with Bennett atmospheric refraction + shadow-azimuth verification.
 * 4. Kinematic Travel Cone — verifies physical reachability from verified EXIF & Timeline GPS anchors.
 * 5. Multi-Point Burst Multipath & Spoofing Filter — strips 1–3 point GPS teleport glitches & null/quantized mocks.
 * 6. Camera Clock-Drift & Timezone-Offset Auto-Detector — calibrates secondary camera clocks against Timeline GPS.
 * 7. Region-Bounded Geocoding — disambiguates duplicate place names using the user's travel cone.
 */
object GeoPhysicsVerifier {

    // WGS-84 Reference Ellipsoid Constants
    private const val WGS84_A = 6378137.0
    private const val WGS84_F = 1.0 / 298.257223563
    private const val WGS84_E2 = 2.0 * WGS84_F - WGS84_F * WGS84_F
    private const val WGS84_EP2 = WGS84_E2 / (1.0 - WGS84_E2)
    private const val UTM_K0 = 0.9996

    // Max realistic commercial aviation cruise + ground transfer margin (~980 km/h)
    private const val MAX_COMMERCIAL_FLIGHT_MPS = 275.0
    // Max realistic ground travel (fast car / high-speed rail) for short windows (< 90 min)
    private const val MAX_SHORT_WINDOW_MPS = 65.0
    // Buffer distance (meters) for GPS accuracy & airport/city tolerance
    private const val KINEMATIC_BASE_BUFFER_METERS = 5_000.0

    private const val MGRS_LAT_BANDS = "CDEFGHJKLMNPQRSTUVWX"
    private const val MGRS_SET_1_COLS = "ABCDEFGH"
    private const val MGRS_SET_2_COLS = "JKLMNPQR"
    private const val MGRS_SET_3_COLS = "STUVWXYZ"
    private const val MGRS_ODD_ROWS = "ABCDEFGHJKLMNPQRSTUV"
    private const val MGRS_EVEN_ROWS = "FGHJKLMNPQRSTUVABCDE"

    /**
     * Converts `(lat, lon)` to local WGS-84 East-North (meters) relative to `(refLat, refLon)`
     * using exact meridional radius R_M(phi) and prime-vertical radius R_N(phi).
     */
    fun latLonToEnuMeters(
        refLat: Double,
        refLon: Double,
        lat: Double,
        lon: Double
    ): Pair<Double, Double> {
        val phi = Math.toRadians(refLat.coerceIn(-89.9, 89.9))
        val sinPhi = sin(phi)
        val cosPhi = cos(phi)
        val denom = sqrt(1.0 - WGS84_E2 * sinPhi * sinPhi)
        val rn = WGS84_A / denom
        val rm = WGS84_A * (1.0 - WGS84_E2) / (denom * denom * denom)

        val dLatRad = Math.toRadians(lat - refLat)
        var dLonDeg = lon - refLon
        if (dLonDeg > 180.0) dLonDeg -= 360.0
        if (dLonDeg < -180.0) dLonDeg += 360.0
        val dLonRad = Math.toRadians(dLonDeg)

        val eastM = dLonRad * rn * cosPhi
        val northM = dLatRad * rm
        return eastM to northM
    }

    /**
     * Inverse WGS-84 local ENU tangent-plane projection back to `(lat, lon)`.
     */
    fun enuMetersToLatLon(
        refLat: Double,
        refLon: Double,
        eastMeters: Double,
        northMeters: Double
    ): Pair<Double, Double> {
        val phi = Math.toRadians(refLat.coerceIn(-89.9, 89.9))
        val sinPhi = sin(phi)
        val cosPhi = cos(phi).coerceAtLeast(1e-6)
        val denom = sqrt(1.0 - WGS84_E2 * sinPhi * sinPhi)
        val rn = WGS84_A / denom
        val rm = WGS84_A * (1.0 - WGS84_E2) / (denom * denom * denom)

        val lat = (refLat + Math.toDegrees(northMeters / rm)).coerceIn(-90.0, 90.0)
        var lon = refLon + Math.toDegrees(eastMeters / (rn * cosPhi))
        while (lon > 180.0) lon -= 360.0
        while (lon < -180.0) lon += 360.0
        return lat to lon
    }

    /**
     * Encodes WGS-84 `(latitude, longitude)` into a standards-compliant Military Grid Reference
     * System (MGRS) string (e.g. `45Q YE 37842 12951` for 1-meter precision).
     * Handles UTM zones 1–60, latitude bands C–X, and Norway/Svalbard special zone widths.
     */
    fun formatMgrs(
        latitude: Double,
        longitude: Double,
        precisionDigits: Int = 5
    ): String {
        if (!latitude.isFinite() || !longitude.isFinite() || latitude !in -80.0..84.0) {
            return String.format(Locale.US, "UPS %.5f, %.5f", latitude, longitude)
        }
        val prec = precisionDigits.coerceIn(1, 5)
        var lonNorm = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        if (lonNorm == 180.0) lonNorm = -180.0

        var zone = (floor((lonNorm + 180.0) / 6.0).toInt() + 1).coerceIn(1, 60)
        // Norway special zone 32V
        if (latitude in 56.0..<64.0 && lonNorm in 3.0..<12.0) {
            zone = 32
        }
        // Svalbard special zones 31X, 33X, 35X, 37X
        if (latitude in 72.0..<84.0) {
            zone = when {
                lonNorm in 0.0..<9.0 -> 31
                lonNorm in 9.0..<21.0 -> 33
                lonNorm in 21.0..<33.0 -> 35
                lonNorm in 33.0..<42.0 -> 37
                else -> zone
            }
        }

        val bandIdx = floor((latitude + 80.0) / 8.0).toInt().coerceIn(0, MGRS_LAT_BANDS.lastIndex)
        val latBand = MGRS_LAT_BANDS[bandIdx]

        // Transverse Mercator projection to UTM Easting / Northing
        val phi = Math.toRadians(latitude)
        val lonOriginDeg = (zone - 1) * 6.0 - 180.0 + 3.0
        val lam = Math.toRadians(lonNorm - lonOriginDeg)
        val sinPhi = sin(phi)
        val cosPhi = cos(phi)
        val tanPhi = tan(phi)

        val n = WGS84_A / sqrt(1.0 - WGS84_E2 * sinPhi * sinPhi)
        val t = tanPhi * tanPhi
        val c = WGS84_EP2 * cosPhi * cosPhi
        val aTerm = cosPhi * lam

        val e2 = WGS84_E2
        val e4 = e2 * e2
        val e6 = e4 * e2
        val m = WGS84_A * (
            (1.0 - e2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * phi -
                (3.0 * e2 / 8.0 + 3.0 * e4 / 32.0 + 45.0 * e6 / 1024.0) * sin(2.0 * phi) +
                (15.0 * e4 / 256.0 + 45.0 * e6 / 1024.0) * sin(4.0 * phi) -
                (35.0 * e6 / 3072.0) * sin(6.0 * phi)
            )

        val a2 = aTerm * aTerm
        val a3 = a2 * aTerm
        val a4 = a2 * a2
        val a5 = a4 * aTerm
        val a6 = a4 * a2

        val easting = UTM_K0 * n * (
            aTerm +
                (1.0 - t + c) * a3 / 6.0 +
                (5.0 - 18.0 * t + t * t + 72.0 * c - 58.0 * WGS84_EP2) * a5 / 120.0
            ) + 500_000.0

        var northing = UTM_K0 * (
            m + n * tanPhi * (
                a2 / 2.0 +
                    (5.0 - t + 9.0 * c + 4.0 * c * c) * a4 / 24.0 +
                    (61.0 - 58.0 * t + t * t + 600.0 * c - 330.0 * WGS84_EP2) * a6 / 720.0
                )
            )
        if (latitude < 0.0) northing += 10_000_000.0

        // 100 km grid square lettering
        val colSet = when ((zone - 1) % 3) {
            0 -> MGRS_SET_1_COLS
            1 -> MGRS_SET_2_COLS
            else -> MGRS_SET_3_COLS
        }
        val e100k = (floor(easting / 100_000.0).toInt() - 1).coerceIn(0, 7)
        val colChar = colSet[e100k]

        val rowSet = if (zone % 2 == 1) MGRS_ODD_ROWS else MGRS_EVEN_ROWS
        val n100k = ((floor(northing / 100_000.0).toLong() % 20L + 20L) % 20L).toInt()
        val rowChar = rowSet[n100k]

        val divisor = 10.0.pow(5 - prec)
        val eRem = floor((easting % 100_000.0) / divisor).toInt().coerceIn(0, 10.0.pow(prec).toInt() - 1)
        val nRem = floor((northing % 100_000.0) / divisor).toInt().coerceIn(0, 10.0.pow(prec).toInt() - 1)
        val fmt = "%0${prec}d"
        return String.format(Locale.US, "%02d%c %c%c $fmt $fmt", zone, latBand, colChar, rowChar, eRem, nRem)
    }

    /**
     * Computes exact apparent solar elevation and azimuth (degrees) at [latitude], [longitude]
     * for [epochMillis] (UTC) using the NOAA solar position equations with Bennett atmospheric
     * refraction correction near the horizon.
     */
    fun computeSolarPosition(
        latitude: Double,
        longitude: Double,
        epochMillis: Long
    ): Pair<Double, Double> {
        // Zero-allocation UTC calendar decomposition (Howard Hinnant civil-from-days algorithm)
        val epochSec = Math.floorDiv(epochMillis, 1000L)
        val secOfDay = Math.floorMod(epochSec, 86_400L)
        val z = Math.floorDiv(epochSec, 86_400L) + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = (z - era * 146_097L).toInt()
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val yBase = yoe + (era * 400L).toInt()
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = mp + (if (mp < 10) 3 else -9)
        val year = yBase + (if (month <= 2) 1 else 0)
        val hourUtc = secOfDay / 3600.0

        // Julian Day
        var y = year
        var m = month
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = y / 100
        val b = 2 - a + (a / 4)
        val jd = floor(365.25 * (y + 4716)) +
            floor(30.6001 * (m + 1)) +
            day + (hourUtc / 24.0) + b - 1524.5

        val jc = (jd - 2451545.0) / 36525.0

        // Geometric Mean Longitude & Anomaly of the Sun (deg)
        val geomMeanLon = (280.46646 + jc * (36000.76983 + jc * 0.0003032)) % 360.0
        val geomMeanAnom = 357.52911 + jc * (35999.05029 - 0.0001537 * jc)
        val anomRad = Math.toRadians(geomMeanAnom)

        // Sun Eq of Ctr & True Longitude
        val sunEqCtr = sin(anomRad) * (1.914602 - jc * (0.004817 + 0.000014 * jc)) +
            sin(2.0 * anomRad) * (0.019993 - 0.000101 * jc) +
            sin(3.0 * anomRad) * 0.000289
        val sunTrueLon = geomMeanLon + sunEqCtr

        // Apparent Longitude & Obliquity
        val omega = 125.04 - 1934.136 * jc
        val sunAppLon = sunTrueLon - 0.00569 - 0.00478 * sin(Math.toRadians(omega))
        val meanObliq = 23.0 + (26.0 + ((21.448 - jc * (46.815 + jc * (0.00059 - jc * 0.001813)))) / 60.0) / 60.0
        val obliqCorr = meanObliq + 0.00256 * cos(Math.toRadians(omega))

        // Solar Declination
        val declinRad = asin(sin(Math.toRadians(obliqCorr)) * sin(Math.toRadians(sunAppLon)))

        // Equation of Time (minutes)
        val eccent = 0.016708634 - jc * (0.000042037 + 0.0000001267 * jc)
        val varY = tan(Math.toRadians(obliqCorr / 2.0)).let { it * it }
        val lonRad = Math.toRadians(geomMeanLon)
        val eqOfTime = 4.0 * Math.toDegrees(
            varY * sin(2.0 * lonRad) -
                2.0 * eccent * sin(anomRad) +
                4.0 * eccent * varY * sin(anomRad) * cos(2.0 * lonRad) -
                0.5 * varY * varY * sin(4.0 * lonRad) -
                1.25 * eccent * eccent * sin(2.0 * anomRad)
        )

        // True Solar Time & Hour Angle
        val trueSolarTime = ((hourUtc * 60.0) + eqOfTime + 4.0 * longitude).let {
            ((it % 1440.0) + 1440.0) % 1440.0
        }
        val hourAngleDeg = if (trueSolarTime / 4.0 < 0.0) {
            trueSolarTime / 4.0 + 180.0
        } else {
            trueSolarTime / 4.0 - 180.0
        }

        val latRad = Math.toRadians(latitude)
        val haRad = Math.toRadians(hourAngleDeg)
        val cosZenith = (sin(latRad) * sin(declinRad) + cos(latRad) * cos(declinRad) * cos(haRad))
            .coerceIn(-1.0, 1.0)
        val zenithDeg = Math.toDegrees(kotlin.math.acos(cosZenith))
        val geometricElevDeg = 90.0 - zenithDeg

        // Bennett atmospheric refraction correction (degrees) for sun above -1°
        val refractionDeg = if (geometricElevDeg > -1.0) {
            val h = geometricElevDeg.coerceAtLeast(-0.5)
            val arg = Math.toRadians(h + 10.3 / (h + 5.11))
            (1.02 / tan(arg)) / 60.0
        } else {
            0.0
        }
        val elevationDeg = geometricElevDeg + refractionDeg

        val sinZenith = sin(Math.toRadians(zenithDeg)).coerceAtLeast(1e-6)
        val cosAz = ((sin(latRad) * cosZenith - sin(declinRad)) / (cos(latRad).coerceAtLeast(1e-6) * sinZenith))
            .coerceIn(-1.0, 1.0)
        val azBase = Math.toDegrees(kotlin.math.acos(cosAz))
        val azimuthDeg = if (hourAngleDeg > 0.0) {
            (azBase + 180.0) % 360.0
        } else {
            (540.0 - azBase) % 360.0
        }

        return elevationDeg to azimuthDeg
    }

    /**
     * Verifies an observed shadow bearing (degrees clockwise from True North) against the
     * predicted solar shadow azimuth `(sunAzimuth + 180) % 360`.
     * Returns `Pair(consistent, angularErrorDeg)`.
     */
    fun verifyShadowAzimuth(
        solarAzimuthDeg: Double,
        observedShadowAzimuthDeg: Double,
        maxAllowedErrorDeg: Double = 70.0
    ): Pair<Boolean, Double> {
        val predictedShadow = (solarAzimuthDeg + 180.0) % 360.0
        val observed = ((observedShadowAzimuthDeg % 360.0) + 360.0) % 360.0
        val diff = abs(predictedShadow - observed)
        val angularError = min(diff, 360.0 - diff)
        return (angularError <= maxAllowedErrorDeg) to angularError
    }

    /**
     * Multi-point burst multipath & GPS spoofing filter:
     * 1. Rejects Null Island `(0,0)` and exact integer-degree quantized mock coordinates.
     * 2. Strips 1 to 3 consecutive multipath/teleport burst points that jump > 2 km away from
     *    both bracketing clean anchors at > 150 m/s while the bracketing anchors remain close (< 800 m).
     */
    fun filterMultipathSpikes(
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>
    ): List<AiLocationSignalExtractors.RealAnchorRecord> {
        if (sortedAnchors.isEmpty()) return sortedAnchors
        val sanitized = sortedAnchors.filter { a ->
            val validCoords = a.latitude.isFinite() && a.longitude.isFinite() &&
                a.latitude in -90.0..90.0 && a.longitude in -180.0..180.0 &&
                !(abs(a.latitude) < 1e-4 && abs(a.longitude) < 1e-4)
            // Reject blatant mock coordinates quantized to exact whole degrees (e.g. 37.0, -122.0)
            val isQuantizedMock = abs(a.latitude - floor(a.latitude)) < 1e-7 &&
                abs(a.longitude - floor(a.longitude)) < 1e-7 &&
                a.accuracyMeters > 10.0
            validCoords && !isQuantizedMock
        }
        if (sanitized.size < 3) return sanitized

        val cleaned = ArrayList<AiLocationSignalExtractors.RealAnchorRecord>(sanitized.size)
        cleaned.add(sanitized.first())

        var i = 1
        while (i < sanitized.lastIndex) {
            val prev = cleaned.last()
            val curr = sanitized[i]
            val dtPrev = max(1.0, (curr.timestampMs - prev.timestampMs) / 1000.0)
            val dPrev = CustomMapPlace.haversineMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)

            var burstLengthToSkip = 0
            if (dPrev > 2_000.0 && (dPrev / dtPrev) > 150.0) {
                // Check burst sizes k = 1, 2, 3 for recovery back near `prev`
                val maxK = min(3, sanitized.lastIndex - i)
                for (k in 1..maxK) {
                    val recovery = sanitized[i + k]
                    val lastInBurst = sanitized[i + k - 1]
                    val dtNext = max(1.0, (recovery.timestampMs - lastInBurst.timestampMs) / 1000.0)
                    val dNext = CustomMapPlace.haversineMeters(
                        lastInBurst.latitude, lastInBurst.longitude, recovery.latitude, recovery.longitude
                    )
                    val dSpan = CustomMapPlace.haversineMeters(
                        prev.latitude, prev.longitude, recovery.latitude, recovery.longitude
                    )
                    if (dNext > 2_000.0 && (dNext / dtNext) > 150.0 && dSpan < 800.0) {
                        burstLengthToSkip = k
                        break
                    }
                }
            }

            if (burstLengthToSkip > 0) {
                i += burstLengthToSkip
            } else {
                cleaned.add(curr)
                i += 1
            }
        }
        if (cleaned.lastOrNull() !== sanitized.last()) {
            cleaned.add(sanitized.last())
        }
        return cleaned
    }

    /**
     * Auto-calibrates systematic clock drift or wrong timezone offset for a specific camera
     * (e.g., DSLR set to UTC instead of IST +05:30, or 1-hour DST skew) by comparing its
     * geotagged photos against a reference GPS stream (such as imported Google Timeline).
     *
     * Returns the signed offset in milliseconds to ADD to raw timestamps from this camera
     * (`correctedTs = rawTs + offsetMs`), or `0L` if no high-confidence systematic skew exists.
     */
    fun detectCameraClockOffsetMs(
        cameraAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        referenceAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        spatialMatchRadiusMeters: Double = 350.0,
        minMatchingPairs: Int = 3
    ): Long {
        if (cameraAnchors.size < minMatchingPairs || referenceAnchors.isEmpty()) return 0L

        // Candidate half-hour timezone shifts from -12h to +12h (plus 0 for fine drift)
        val candidateShiftMs = (-24..24).map { it * 30L * 60_000L }
        var bestShiftMs = 0L
        var bestMatchedResiduals = emptyList<Long>()
        var bestScore = -1.0

        for (shift in candidateShiftMs) {
            val residuals = ArrayList<Long>()
            for (cam in cameraAnchors) {
                val shiftedTs = cam.timestampMs + shift
                // Binary search nearest reference anchor in time
                var lo = 0
                var hi = referenceAnchors.size
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (referenceAnchors[mid].timestampMs < shiftedTs) lo = mid + 1 else hi = mid
                }
                val nearest = listOfNotNull(
                    if (lo > 0) referenceAnchors[lo - 1] else null,
                    if (lo < referenceAnchors.size) referenceAnchors[lo] else null
                ).minByOrNull { abs(it.timestampMs - shiftedTs) } ?: continue

                val dtMs = nearest.timestampMs - shiftedTs
                if (abs(dtMs) > 12L * 60_000L) continue
                val distM = CustomMapPlace.haversineMeters(
                    cam.latitude, cam.longitude, nearest.latitude, nearest.longitude
                )
                if (distM <= spatialMatchRadiusMeters) {
                    residuals.add(shift + dtMs)
                }
            }
            if (residuals.size >= minMatchingPairs) {
                val sorted = residuals.sorted()
                val median = sorted[sorted.size / 2]
                val mad = sorted.map { abs(it - median) }.sorted()[sorted.size / 2]
                // Require tight internal consistency (MAD <= 3 minutes)
                if (mad <= 180_000L) {
                    val score = residuals.size.toDouble() - (mad / 180_000.0) * 0.5
                    if (score > bestScore) {
                        bestScore = score
                        bestShiftMs = median
                        bestMatchedResiduals = residuals
                    }
                }
            }
        }

        if (bestMatchedResiduals.size < minMatchingPairs) return 0L
        // Ignore trivial clock jitter under 90 seconds
        return if (abs(bestShiftMs) >= 90_000L) bestShiftMs else 0L
    }

    /**
     * Verifies a candidate `(lat, lon)` against:
     * 1. Solar Elevation physics (with atmospheric refraction),
     * 2. Shadow Azimuth physics (when observed shadow bearing is available), and
     * 3. Kinematic Travel Cone against the nearest preceding & following verified GPS anchors.
     */
    fun verifyCandidatePhysics(
        latitude: Double,
        longitude: Double,
        targetTimestampMs: Long?,
        sceneLighting: SceneLighting,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        observedShadowAzimuthDeg: Double? = null
    ): PhysicsVerificationResult {
        val notes = ArrayList<String>(4)
        var multiplier = 1.0

        // 1. Solar Elevation & Shadow Azimuth Verification
        var solarConsistent: Boolean? = null
        var solarElev: Double? = null
        var solarAz: Double? = null
        var shadowConsistent: Boolean? = null

        if (targetTimestampMs != null && targetTimestampMs >= 946_684_800_000L &&
            (sceneLighting != SceneLighting.INDOOR_OR_UNKNOWN || observedShadowAzimuthDeg != null)
        ) {
            val (elev, az) = computeSolarPosition(latitude, longitude, targetTimestampMs)
            solarElev = elev
            solarAz = az
            when (sceneLighting) {
                SceneLighting.DAYLIGHT -> {
                    if (elev < -12.0) {
                        solarConsistent = false
                        multiplier *= 0.25
                        notes.add("Solar contradiction: daylight scene at ${elev.toInt()}° sun")
                    } else if (elev >= 0.0) {
                        solarConsistent = true
                        multiplier *= 1.04
                        notes.add("Daylight verified (${elev.toInt()}° sun)")
                    }
                }
                SceneLighting.NIGHT -> {
                    if (elev > 10.0) {
                        solarConsistent = false
                        multiplier *= 0.25
                        notes.add("Solar contradiction: night scene at +${elev.toInt()}° sun")
                    } else if (elev <= -6.0) {
                        solarConsistent = true
                        multiplier *= 1.04
                        notes.add("Night verified (${elev.toInt()}° sun)")
                    }
                }
                SceneLighting.GOLDEN_HOUR, SceneLighting.TWILIGHT -> {
                    if (elev < -22.0 || elev > 35.0) {
                        solarConsistent = false
                        multiplier *= 0.45
                        notes.add("Twilight mismatch (${elev.toInt()}° sun)")
                    } else {
                        solarConsistent = true
                        notes.add("Sun angle verified")
                    }
                }
                SceneLighting.INDOOR_OR_UNKNOWN -> Unit
            }

            // Shadow bearing verification when sun is reasonably above the horizon (> 5° and < 75°)
            if (observedShadowAzimuthDeg != null && elev in 5.0..75.0) {
                val (ok, errDeg) = verifyShadowAzimuth(az, observedShadowAzimuthDeg)
                shadowConsistent = ok
                if (ok) {
                    multiplier *= 1.05
                    notes.add("Shadow azimuth verified (±${errDeg.toInt()}°)")
                } else {
                    multiplier *= 0.28
                    notes.add("Shadow azimuth contradiction (${errDeg.toInt()}° off)")
                }
            }
        }

        // 2. Kinematic Travel Cone Verification (against nearest prev & next real GPS anchors)
        var kinematicConsistent: Boolean? = null
        var worstSpeedMps: Double? = null
        var nearestDistM: Double? = null
        var nearestGapSec: Double? = null

        if (targetTimestampMs != null && targetTimestampMs >= 946_684_800_000L && sortedAnchors.isNotEmpty()) {
            var lo = 0
            var hi = sortedAnchors.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (sortedAnchors[mid].timestampMs < targetTimestampMs) lo = mid + 1 else hi = mid
            }
            val neighbors = listOfNotNull(
                if (lo > 0) sortedAnchors[lo - 1] else null,
                if (lo < sortedAnchors.size) sortedAnchors[lo] else null
            )

            var maxRequiredSpeed = 0.0
            var violated = false

            for (anchor in neighbors) {
                val gapSec = max(1.0, abs(targetTimestampMs - anchor.timestampMs) / 1000.0)
                if (gapSec > 18.0 * 3600.0) continue

                val distM = CustomMapPlace.haversineMeters(
                    anchor.latitude, anchor.longitude, latitude, longitude
                )
                if (nearestGapSec == null || gapSec < nearestGapSec) {
                    nearestGapSec = gapSec
                    nearestDistM = distM
                }

                val effectiveDist = max(0.0, distM - KINEMATIC_BASE_BUFFER_METERS)
                val requiredSpeed = effectiveDist / gapSec
                if (requiredSpeed > maxRequiredSpeed) {
                    maxRequiredSpeed = requiredSpeed
                }

                val speedLimit = if (gapSec <= 5400.0) {
                    if (gapSec >= 2100.0 && distM >= 150_000.0) MAX_COMMERCIAL_FLIGHT_MPS else MAX_SHORT_WINDOW_MPS
                } else {
                    MAX_COMMERCIAL_FLIGHT_MPS
                }

                if (requiredSpeed > speedLimit) {
                    violated = true
                }
            }

            if (nearestGapSec != null) {
                worstSpeedMps = maxRequiredSpeed
                if (violated) {
                    kinematicConsistent = false
                    multiplier *= 0.22
                    val kmh = (maxRequiredSpeed * 3.6).toInt()
                    notes.add("Travel-cone violation (requires $kmh km/h)")
                } else {
                    kinematicConsistent = true
                    if (nearestDistM != null && nearestDistM <= 50_000.0) {
                        multiplier *= 1.06
                    }
                    notes.add("Travel cone verified")
                }
            }
        }

        return PhysicsVerificationResult(
            solarConsistent = solarConsistent,
            solarElevationDeg = solarElev,
            solarAzimuthDeg = solarAz,
            shadowConsistent = shadowConsistent,
            kinematicConsistent = kinematicConsistent,
            impliedMaxSpeedMps = worstSpeedMps,
            nearestAnchorDistanceMeters = nearestDistM,
            nearestAnchorGapSeconds = nearestGapSec,
            confidenceMultiplier = multiplier.coerceIn(0.15, 1.18),
            auditNotes = notes
        )
    }

    /**
     * Disambiguated geocoding: when a coarse reference anchor is known (e.g. within 24 hours),
     * queries up to 5 candidates and prefers the one inside the user's regional bounding box.
     */
    private const val MAX_GEOCODE_CACHE_ENTRIES = 512
    private val geocodeCacheLock = Any()
    private val geocodeCache = object : LinkedHashMap<String, Address?>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Address?>?): Boolean =
            size > MAX_GEOCODE_CACHE_ENTRIES
    }

    fun geocodeWithRegionalPrior(
        context: Context,
        query: String,
        priorLat: Double? = null,
        priorLon: Double? = null,
        priorRadiusDeg: Double = 2.5
    ): Address? {
        if (query.isBlank() || !Geocoder.isPresent()) return null
        val normKey = buildString {
            append(query.trim().lowercase(Locale.ROOT))
            append('|')
            if (priorLat != null && priorLon != null) {
                append((priorLat * 2.0).toInt())
                append(',')
                append((priorLon * 2.0).toInt())
            }
        }
        synchronized(geocodeCacheLock) {
            if (geocodeCache.containsKey(normKey)) {
                return geocodeCache[normKey]
            }
        }
        val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
        if (priorLat != null && priorLon != null && CustomMapPlace.isValidCoordinate(priorLat, priorLon)) {
            val bounded = runCatching {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(
                    query,
                    5,
                    (priorLat - priorRadiusDeg).coerceAtLeast(-89.0),
                    (priorLon - priorRadiusDeg).coerceAtLeast(-179.0),
                    (priorLat + priorRadiusDeg).coerceAtMost(89.0),
                    (priorLon + priorRadiusDeg).coerceAtMost(179.0)
                )
            }.getOrNull()
            val bestBounded = bounded
                ?.filter { CustomMapPlace.isValidCoordinate(it.latitude, it.longitude) }
                ?.minByOrNull { CustomMapPlace.haversineMeters(priorLat, priorLon, it.latitude, it.longitude) }
            if (bestBounded != null) {
                synchronized(geocodeCacheLock) { geocodeCache[normKey] = bestBounded }
                return bestBounded
            }
        }

        val fallback = runCatching {
            @Suppress("DEPRECATION")
            geocoder.getFromLocationName(query, 3)
                ?.filter { CustomMapPlace.isValidCoordinate(it.latitude, it.longitude) }
                ?.let { list ->
                    if (priorLat != null && priorLon != null) {
                        list.minByOrNull { CustomMapPlace.haversineMeters(priorLat, priorLon, it.latitude, it.longitude) }
                    } else {
                        list.firstOrNull()
                    }
                }
        }.getOrNull()
        synchronized(geocodeCacheLock) { geocodeCache[normKey] = fallback }
        return fallback
    }
}
