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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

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
 * Result of checking a candidate coordinate against physical laws (solar elevation + travel speed).
 */
data class PhysicsVerificationResult(
    val solarConsistent: Boolean?,
    val solarElevationDeg: Double?,
    val kinematicConsistent: Boolean?,
    val impliedMaxSpeedMps: Double?,
    val nearestAnchorDistanceMeters: Double?,
    val nearestAnchorGapSeconds: Double?,
    val confidenceMultiplier: Double,
    val auditNotes: List<String>
) {
    val hasHardContradiction: Boolean
        get() = solarConsistent == false || kinematicConsistent == false
}

/**
 * Physical & geodesic verification layer for precision-grade geolocation:
 * 1. NOAA Solar Position Algorithm (SPA) — verifies daylight/night consistency against UTC timestamp.
 * 2. Kinematic Travel Cone — verifies physical reachability from verified EXIF GPS anchors.
 * 3. GPS Multipath Spike Filter — strips single-point teleport glitches from anchor streams.
 * 4. Region-Bounded Geocoding — disambiguates duplicate place names using the user's travel cone.
 */
object GeoPhysicsVerifier {

    // Max realistic commercial aviation cruise + ground transfer margin (~980 km/h)
    private const val MAX_COMMERCIAL_FLIGHT_MPS = 275.0
    // Max realistic ground travel (fast car / high-speed rail) for short windows (< 90 min)
    private const val MAX_SHORT_WINDOW_MPS = 65.0
    // Buffer distance (meters) for GPS accuracy & airport/city tolerance
    private const val KINEMATIC_BASE_BUFFER_METERS = 5_000.0

    /**
     * Computes exact solar elevation and azimuth (degrees) at [latitude], [longitude]
     * for [epochMillis] (UTC) using the NOAA solar position equations (accurate to ~0.01°).
     */
    fun computeSolarPosition(
        latitude: Double,
        longitude: Double,
        epochMillis: Long
    ): Pair<Double, Double> {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = epochMillis
        }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val hourUtc = cal.get(Calendar.HOUR_OF_DAY) +
            cal.get(Calendar.MINUTE) / 60.0 +
            cal.get(Calendar.SECOND) / 3600.0

        // Julian Day
        var y = year
        var m = month
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = y / 100
        val b = 2 - a + (a / 4)
        val jd = kotlin.math.floor(365.25 * (y + 4716)) +
            kotlin.math.floor(30.6001 * (m + 1)) +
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
        val varY = kotlin.math.tan(Math.toRadians(obliqCorr / 2.0)).let { it * it }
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
        val elevationDeg = 90.0 - zenithDeg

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
     * Filters out GPS multipath teleport spikes from a sorted anchor stream:
     * if anchor `i` jumps > 2 km away from BOTH `i-1` and `i+1` at > 150 m/s while `i-1` and `i+1`
     * remain mutually close (< 500 m), anchor `i` is a hardware GPS glitch and is stripped.
     */
    fun filterMultipathSpikes(
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>
    ): List<AiLocationSignalExtractors.RealAnchorRecord> {
        if (sortedAnchors.size < 3) return sortedAnchors
        val cleaned = ArrayList<AiLocationSignalExtractors.RealAnchorRecord>(sortedAnchors.size)
        cleaned.add(sortedAnchors.first())

        for (i in 1 until sortedAnchors.lastIndex) {
            val prev = cleaned.last()
            val curr = sortedAnchors[i]
            val next = sortedAnchors[i + 1]

            val dtPrev = max(1.0, (curr.timestampMs - prev.timestampMs) / 1000.0)
            val dtNext = max(1.0, (next.timestampMs - curr.timestampMs) / 1000.0)
            val dPrev = CustomMapPlace.haversineMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            val dNext = CustomMapPlace.haversineMeters(curr.latitude, curr.longitude, next.latitude, next.longitude)
            val dSpan = CustomMapPlace.haversineMeters(prev.latitude, prev.longitude, next.latitude, next.longitude)

            val isSpike = dPrev > 2_000.0 &&
                dNext > 2_000.0 &&
                dSpan < 500.0 &&
                (dPrev / dtPrev) > 150.0 &&
                (dNext / dtNext) > 150.0

            if (!isSpike) {
                cleaned.add(curr)
            }
        }
        cleaned.add(sortedAnchors.last())
        return cleaned
    }

    /**
     * Verifies a candidate `(lat, lon)` against both:
     * 1. Solar Elevation physics (if UTC timestamp and scene lighting are known), and
     * 2. Kinematic Travel Cone against the nearest preceding & following verified GPS anchors.
     */
    fun verifyCandidatePhysics(
        latitude: Double,
        longitude: Double,
        targetTimestampMs: Long?,
        sceneLighting: SceneLighting,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>
    ): PhysicsVerificationResult {
        val notes = ArrayList<String>(3)
        var multiplier = 1.0

        // 1. Solar Elevation Verification
        var solarConsistent: Boolean? = null
        var solarElev: Double? = null
        if (targetTimestampMs != null && targetTimestampMs >= 946_684_800_000L && sceneLighting != SceneLighting.INDOOR_OR_UNKNOWN) {
            val (elev, _) = computeSolarPosition(latitude, longitude, targetTimestampMs)
            solarElev = elev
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
                // Only enforce kinematic cone within 18 hours (beyond that, intercontinental flights are plausible)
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
                    // Under 90 min: allow flight only if gap >= 35 min and distance >= 150 km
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
            kinematicConsistent = kinematicConsistent,
            impliedMaxSpeedMps = worstSpeedMps,
            nearestAnchorDistanceMeters = nearestDistM,
            nearestAnchorGapSeconds = nearestGapSec,
            confidenceMultiplier = multiplier.coerceIn(0.15, 1.15),
            auditNotes = notes
        )
    }

    /**
     * Disambiguated geocoding: when a coarse reference anchor is known (e.g. within 24 hours),
     * queries up to 5 candidates and prefers the one inside the user's regional bounding box.
     */
    fun geocodeWithRegionalPrior(
        context: Context,
        query: String,
        priorLat: Double? = null,
        priorLon: Double? = null,
        priorRadiusDeg: Double = 2.5
    ): Address? {
        if (query.isBlank() || !Geocoder.isPresent()) return null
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
            if (bestBounded != null) return bestBounded
        }

        return runCatching {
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
    }
}
