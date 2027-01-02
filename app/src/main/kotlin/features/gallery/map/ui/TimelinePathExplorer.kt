package com.amresalehin.emre.gallery.map

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.delay
import org.osmdroid.util.GeoPoint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chronological entry inside a single day's reconstructed Timeline journey.
 */
sealed interface TimelineJourneyEntry {
    val startTimestampMs: Long
    val endTimestampMs: Long
    val photos: List<MediaItem>

    data class Visit(
        val visit: ReconstructedTimelineVisit,
        val resolvedTitle: String,
        val matchedSavedPlace: CustomMapPlace?,
        val mgrsCoordinate: String?,
        override val photos: List<MediaItem>
    ) : TimelineJourneyEntry {
        override val startTimestampMs: Long get() = visit.startTimestampMs
        override val endTimestampMs: Long get() = visit.endTimestampMs
    }

    data class Trip(
        val segment: ReconstructedTrajectorySegment,
        override val photos: List<MediaItem>
    ) : TimelineJourneyEntry {
        override val startTimestampMs: Long get() = segment.startTimestampMs
        override val endTimestampMs: Long get() = segment.endTimestampMs
    }
}

/**
 * Aggregated single-day Google Maps Timeline summary: visits, trip legs, matched gallery media,
 * distance, moving duration, and searchable metadata.
 */
data class TimelineDaySummary(
    val dayKey: String,
    val displayDate: String,
    val shortDate: String,
    val dayStartMs: Long,
    val dayEndMs: Long,
    val entries: List<TimelineJourneyEntry>,
    val segments: List<ReconstructedTrajectorySegment>,
    val visits: List<ReconstructedTimelineVisit>,
    val totalDistanceMeters: Double,
    val movingDurationMs: Long,
    val stopCount: Int,
    val photoCount: Int,
    val hasFlight: Boolean = false,
    val searchableText: String = ""
)

/**
 * Interpolated position, instantaneous speed, heading bearing, and place status along a day's
 * Timeline at an arbitrary scrub/playback timestamp.
 */
data class TimelinePlaybackPoint(
    val latitude: Double,
    val longitude: Double,
    val timestampMs: Long,
    val speedMps: Double?,
    val bearingDegrees: Double?,
    val activityMode: String?,
    val placeLabel: String?
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)
}

private enum class DayPickerFilter(val label: String) {
    ALL("All"),
    WITH_PHOTOS("Photos"),
    MULTI_STOP("Multi-Stop"),
    FLIGHTS("Flights")
}

/**
 * Distinct Google Maps Timeline color palette by activity mode (ARGB int for osmdroid + Compose).
 */
fun timelineActivityColorArgb(mode: String?): Int {
    val norm = mode?.trim()?.uppercase(Locale.US).orEmpty()
    return when {
        "FLY" in norm || "AIRPLANE" in norm -> android.graphics.Color.argb(235, 2, 136, 209)
        "BUS" in norm || "TRAIN" in norm || "SUBWAY" in norm || "TRAM" in norm || "FERRY" in norm || "TRANSIT" in norm ->
            android.graphics.Color.argb(235, 123, 31, 162)
        "DRIV" in norm || "VEHICLE" in norm || "MOTORCYCL" in norm || "CAR" in norm ->
            android.graphics.Color.argb(235, 26, 115, 232)
        "CYCL" in norm || "BICYCL" in norm ->
            android.graphics.Color.argb(235, 230, 81, 0)
        "WALK" in norm || "FOOT" in norm || "RUN" in norm ->
            android.graphics.Color.argb(235, 15, 157, 88)
        else -> android.graphics.Color.argb(225, 0, 137, 123)
    }
}

fun timelineActivityLabel(mode: String?): String {
    val norm = mode?.trim()?.uppercase(Locale.US).orEmpty()
    return when {
        "FLY" in norm || "AIRPLANE" in norm -> "Flight"
        "TRAIN" in norm -> "Train"
        "SUBWAY" in norm -> "Subway"
        "BUS" in norm -> "Bus"
        "TRAM" in norm -> "Tram"
        "FERRY" in norm -> "Ferry"
        "TRANSIT" in norm -> "Transit"
        "MOTORCYCL" in norm -> "Motorcycle"
        "DRIV" in norm || "VEHICLE" in norm || "CAR" in norm -> "Driving"
        "CYCL" in norm || "BICYCL" in norm -> "Cycling"
        "RUN" in norm -> "Running"
        "WALK" in norm || "FOOT" in norm -> "Walking"
        "STATIONARY" in norm || "STILL" in norm -> "Stationary"
        else -> "Moving"
    }
}

private fun prettifySemanticType(raw: String?): String? {
    val cleaned = raw?.trim()?.uppercase(Locale.US).orEmpty()
    if (cleaned.isEmpty() || cleaned == "UNKNOWN" || cleaned == "TYPE_UNKNOWN") return null
    return when {
        "HOME" in cleaned -> "Home"
        "WORK" in cleaned -> "Work"
        "SEARCHED" in cleaned -> "Searched Place"
        "INFERRED_HOME" in cleaned -> "Home"
        "INFERRED_WORK" in cleaned -> "Work"
        else -> cleaned
            .removePrefix("TYPE_")
            .removePrefix("INFERRED_")
            .replace('_', ' ')
            .lowercase(Locale.US)
            .replaceFirstChar { it.titlecase(Locale.US) }
    }
}

fun formatTimelineDistance(meters: Double): String {
    if (!meters.isFinite() || meters <= 0.0) return "0 m"
    return when {
        meters < 1000.0 -> "${meters.roundToInt()} m"
        meters < 10_000.0 -> String.format(Locale.US, "%.1f km", meters / 1000.0)
        else -> "${(meters / 1000.0).roundToInt()} km"
    }
}

fun formatTimelineDuration(durationMs: Long): String {
    val totalMin = (durationMs / 60_000L).coerceAtLeast(0L)
    val hrs = totalMin / 60L
    val mins = totalMin % 60L
    return when {
        hrs > 0L && mins > 0L -> "${hrs}h ${mins}m"
        hrs > 0L -> "${hrs}h"
        mins > 0L -> "${mins}m"
        durationMs >= 1000L -> "${(durationMs / 1000L)}s"
        else -> "<1m"
    }
}

fun formatTimelineClock(timestampMs: Long): String {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(timestampMs))
}

fun formatTimelineTimeRange(startMs: Long, endMs: Long): String {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return "${fmt.format(Date(startMs))} – ${fmt.format(Date(endMs))}"
}

fun formatTimelineSpeed(mps: Double?): String? {
    if (mps == null || !mps.isFinite() || mps < 0.25) return null
    val kmh = mps * 3.6
    return if (kmh < 10.0) {
        String.format(Locale.US, "%.1f km/h", kmh)
    } else {
        "${kmh.roundToInt()} km/h"
    }
}

fun formatTimelineBearing(deg: Double?): String? {
    if (deg == null || !deg.isFinite()) return null
    val norm = ((deg % 360.0) + 360.0) % 360.0
    val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    val cardinal = dirs[((norm + 22.5) / 45.0).toInt() % 8]
    return String.format(Locale.US, "%s %03d°", cardinal, norm.roundToInt() % 360)
}

private fun haversineMetersQuick(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2.0) * sin(dLon / 2.0)
    return 2.0 * r * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
}

private fun initialBearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dLon = Math.toRadians(lon2 - lon1)
    val y = sin(dLon) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

/**
 * Expands a timestamp span into every local calendar date key (`yyyy-MM-dd`) it overlaps,
 * capped to 14 days so corrupt timestamps cannot explode memory.
 */
private fun expandOverlappingDayKeys(
    startMs: Long,
    endMs: Long,
    keyFmt: SimpleDateFormat
): List<String> {
    if (startMs <= 0L) return emptyList()
    val safeEnd = endMs.coerceAtLeast(startMs)
    val cal = Calendar.getInstance()
    cal.timeInMillis = startMs
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    val keys = ArrayList<String>(2)
    var guard = 0
    while (cal.timeInMillis <= safeEnd && guard < 14) {
        keys.add(keyFmt.format(cal.time))
        cal.add(Calendar.DAY_OF_YEAR, 1)
        guard++
    }
    return keys
}

/**
 * Generates a standards-compliant GPX 1.1 XML document containing the day's verified Visit
 * waypoints (`<wpt>`) and IMM-IRLS-RTS smoothed track legs (`<trk>`).
 */
fun buildDayGpxXml(day: TimelineDaySummary): String {
    val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    return buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<gpx version="1.1" creator="Emre Gallery IMM-RTS Timeline" xmlns="http://www.topografix.com/GPX/1/1">""")
        appendLine("  <metadata>")
        appendLine("    <name>${esc("Emre Timeline - ${day.displayDate}")}</name>")
        appendLine("    <time>${isoFmt.format(Date(day.dayStartMs))}</time>")
        appendLine("  </metadata>")
        for (entry in day.entries) {
            if (entry is TimelineJourneyEntry.Visit) {
                val v = entry.visit
                appendLine(String.format(Locale.US, """  <wpt lat="%.6f" lon="%.6f">""", v.latitude, v.longitude))
                appendLine("    <time>${isoFmt.format(Date(v.startTimestampMs))}</time>")
                appendLine("    <name>${esc(entry.resolvedTitle)}</name>")
                val desc = buildString {
                    append(formatTimelineTimeRange(v.startTimestampMs, v.endTimestampMs))
                    entry.mgrsCoordinate?.let { append(" | MGRS: $it") }
                    append(" | ±${v.accuracyMeters.roundToInt()}m")
                }
                appendLine("    <desc>${esc(desc)}</desc>")
                appendLine("  </wpt>")
            }
        }
        day.segments.forEachIndexed { idx, seg ->
            if (seg.points.size >= 2) {
                appendLine("  <trk>")
                appendLine("    <name>${esc("${timelineActivityLabel(seg.activityMode)} #${idx + 1} (${formatTimelineDistance(seg.distanceMeters)})")}</name>")
                seg.activityMode?.let { appendLine("    <type>${esc(it)}</type>") }
                appendLine("    <trkseg>")
                for (pt in seg.points) {
                    appendLine(String.format(Locale.US, """      <trkpt lat="%.6f" lon="%.6f"><time>%s</time></trkpt>""", pt.latitude, pt.longitude, isoFmt.format(Date(pt.timestampMs))))
                }
                appendLine("    </trkseg>")
                appendLine("  </trk>")
            }
        }
        appendLine("</gpx>")
    }
}

private fun shareDayAsGpx(context: Context, day: TimelineDaySummary) {
    runCatching {
        val gpxDir = File(context.cacheDir, "timeline_exports").apply { mkdirs() }
        val gpxFile = File(gpxDir, "emre_timeline_${day.dayKey}.gpx")
        gpxFile.writeText(buildDayGpxXml(day), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", gpxFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Timeline ${day.displayDate}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Export ${day.shortDate} as GPX"))
    }.onFailure { err ->
        Toast.makeText(context, err.message ?: "Could not export GPX", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Groups reconstructed segments & visits into chronological local-date [TimelineDaySummary] records
 * (preserving overnight / cross-midnight spans), enriches visits with [CustomMapPlace] names and
 * MGRS coordinates, and attaches gallery photos by capture timestamp.
 */
fun buildTimelineDaySummaries(
    segments: List<ReconstructedTrajectorySegment>,
    visits: List<ReconstructedTimelineVisit>,
    media: List<MediaItem>,
    customPlaces: List<CustomMapPlace>
): List<TimelineDaySummary> {
    if (segments.isEmpty() && visits.isEmpty()) return emptyList()

    val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val displayFmt = SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault())
    val shortFmt = SimpleDateFormat("MMM d", Locale.getDefault())

    val segsByDay = LinkedHashMap<String, MutableList<ReconstructedTrajectorySegment>>()
    val visitsByDay = LinkedHashMap<String, MutableList<ReconstructedTimelineVisit>>()

    for (seg in segments) {
        val sTs = seg.startTimestampMs.takeIf { it > 0L } ?: seg.points.firstOrNull()?.timestampMs ?: continue
        val eTs = seg.endTimestampMs.takeIf { it >= sTs } ?: seg.points.lastOrNull()?.timestampMs ?: sTs
        for (key in expandOverlappingDayKeys(sTs, eTs, keyFmt)) {
            segsByDay.getOrPut(key) { mutableListOf() }.add(seg)
        }
    }
    for (v in visits) {
        if (v.startTimestampMs <= 0L) continue
        for (key in expandOverlappingDayKeys(v.startTimestampMs, v.endTimestampMs, keyFmt)) {
            visitsByDay.getOrPut(key) { mutableListOf() }.add(v)
        }
    }

    val allDayKeys = (segsByDay.keys + visitsByDay.keys).toSortedSet()

    // Index media by local date key once so matching is O(N) instead of O(N*Days)
    val mediaByDay = HashMap<String, MutableList<Pair<MediaItem, Long>>>()
    for (item in media) {
        val ts = TrajectoryLocationEstimator.resolveCaptureTimestampMs(item, allowFileTimeFallback = false)
            ?: continue
        val key = keyFmt.format(Date(ts))
        if (key in allDayKeys) {
            mediaByDay.getOrPut(key) { mutableListOf() }.add(item to ts)
        }
    }

    val summaries = ArrayList<TimelineDaySummary>(allDayKeys.size)
    for (dayKey in allDayKeys) {
        val daySegs = segsByDay[dayKey].orEmpty().sortedBy { it.startTimestampMs }
        val dayVisits = visitsByDay[dayKey].orEmpty().sortedBy { it.startTimestampMs }
        val dayPhotos = mediaByDay[dayKey].orEmpty().sortedBy { it.second }
        val claimedUris = HashSet<String>()

        val visitEntries = dayVisits.map { visit ->
            val matchedPlace = customPlaces
                .filter { it.contains(visit.latitude, visit.longitude) }
                .minByOrNull { it.estimatedAreaSquareMeters() }
            val title = matchedPlace?.name
                ?: visit.placeName
                ?: prettifySemanticType(visit.semanticType)
                ?: if (visit.isInferred) "Detected Stop" else "Visited Place"
            val matchedPhotos = dayPhotos
                .filter { (_, ts) -> ts in (visit.startTimestampMs - 60_000L)..(visit.endTimestampMs + 60_000L) }
                .map { it.first }
            matchedPhotos.forEach { claimedUris.add(it.uri) }
            val mgrs = runCatching { GeoPhysicsVerifier.formatMgrs(visit.latitude, visit.longitude) }.getOrNull()
            TimelineJourneyEntry.Visit(
                visit = visit,
                resolvedTitle = title,
                matchedSavedPlace = matchedPlace,
                mgrsCoordinate = mgrs,
                photos = matchedPhotos
            )
        }

        val tripEntries = daySegs.map { seg ->
            val matchedPhotos = dayPhotos
                .filter { (item, ts) ->
                    item.uri !in claimedUris &&
                        ts in (seg.startTimestampMs - 30_000L)..(seg.endTimestampMs + 30_000L)
                }
                .map { it.first }
            matchedPhotos.forEach { claimedUris.add(it.uri) }
            TimelineJourneyEntry.Trip(
                segment = seg,
                photos = matchedPhotos
            )
        }

        val entries = (visitEntries + tripEntries).sortedBy { it.startTimestampMs }
        val parsedDayDate = runCatching { keyFmt.parse(dayKey) }.getOrNull()
        val calStart = Calendar.getInstance().apply {
            if (parsedDayDate != null) time = parsedDayDate
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val calEnd = calStart + 86_400_000L - 1L

        val rawMinStart = entries.minOfOrNull { it.startTimestampMs } ?: calStart
        val rawMaxEnd = entries.maxOfOrNull { it.endTimestampMs } ?: rawMinStart
        val dayStartMs = rawMinStart.coerceIn(calStart, calEnd)
        val dayEndMs = rawMaxEnd.coerceIn(dayStartMs + 1000L, calEnd + 1000L)
        val sampleDate = parsedDayDate ?: Date(dayStartMs)

        val totalDist = daySegs.sumOf { it.distanceMeters.coerceAtLeast(0.0) }
        val movingMs = daySegs.sumOf { it.durationMs }
        val hasFlight = daySegs.any { seg ->
            val m = seg.activityMode?.uppercase(Locale.US).orEmpty()
            "FLY" in m || "AIRPLANE" in m
        }
        val displayDate = displayFmt.format(sampleDate)
        val searchBlob = buildString {
            append(dayKey).append(' ').append(displayDate).append(' ')
            visitEntries.forEach { append(it.resolvedTitle).append(' ') }
            daySegs.forEach { append(timelineActivityLabel(it.activityMode)).append(' ') }
        }.lowercase(Locale.ROOT)

        summaries.add(
            TimelineDaySummary(
                dayKey = dayKey,
                displayDate = displayDate,
                shortDate = shortFmt.format(sampleDate),
                dayStartMs = dayStartMs,
                dayEndMs = dayEndMs,
                entries = entries,
                segments = daySegs,
                visits = dayVisits,
                totalDistanceMeters = totalDist,
                movingDurationMs = movingMs,
                stopCount = dayVisits.size,
                photoCount = claimedUris.size,
                hasFlight = hasFlight,
                searchableText = searchBlob
            )
        )
    }
    return summaries
}

/**
 * Computes the live marker coordinate, instantaneous speed, heading bearing, and status at
 * [timestampMs] along [day].
 */
fun interpolateTimelineAtTimestamp(
    day: TimelineDaySummary,
    timestampMs: Long
): TimelinePlaybackPoint? {
    // 1. Inside a visit?
    for (entry in day.entries) {
        if (entry is TimelineJourneyEntry.Visit &&
            timestampMs in entry.startTimestampMs..entry.endTimestampMs
        ) {
            return TimelinePlaybackPoint(
                latitude = entry.visit.latitude,
                longitude = entry.visit.longitude,
                timestampMs = timestampMs,
                speedMps = 0.0,
                bearingDegrees = null,
                activityMode = "STATIONARY",
                placeLabel = entry.resolvedTitle
            )
        }
    }
    // 2. Inside a trip segment -> interpolate between enclosing smoothed vertices
    for (seg in day.segments) {
        val pts = seg.points
        if (pts.isEmpty()) continue
        if (timestampMs in seg.startTimestampMs..seg.endTimestampMs) {
            if (pts.size == 1) {
                val p = pts.first()
                return TimelinePlaybackPoint(p.latitude, p.longitude, timestampMs, seg.avgSpeedMps, null, seg.activityMode, null)
            }
            var lo = 0
            var hi = pts.lastIndex
            while (lo + 1 < hi) {
                val mid = (lo + hi) ushr 1
                if (pts[mid].timestampMs <= timestampMs) lo = mid else hi = mid
            }
            val a = pts[lo]
            val b = pts[hi]
            val dtMs = (b.timestampMs - a.timestampMs).coerceAtLeast(1L)
            val frac = ((timestampMs - a.timestampMs).toDouble() / dtMs.toDouble()).coerceIn(0.0, 1.0)
            val lat = a.latitude + (b.latitude - a.latitude) * frac
            val lon = if (abs(b.longitude - a.longitude) > 180.0) {
                a.longitude
            } else {
                a.longitude + (b.longitude - a.longitude) * frac
            }
            val stepDist = haversineMetersQuick(a.latitude, a.longitude, b.latitude, b.longitude)
            val instSpeed = (stepDist / (dtMs / 1000.0)).takeIf { it.isFinite() && it <= 350.0 } ?: seg.avgSpeedMps
            val bearing = if (stepDist >= 3.0) {
                initialBearingDegrees(a.latitude, a.longitude, b.latitude, b.longitude)
            } else null
            return TimelinePlaybackPoint(
                latitude = lat,
                longitude = lon,
                timestampMs = timestampMs,
                speedMps = instSpeed,
                bearingDegrees = bearing,
                activityMode = seg.activityMode,
                placeLabel = null
            )
        }
    }
    // 3. Fallback: nearest entry timestamp
    var bestPt: TimelinePlaybackPoint? = null
    var bestGap = Long.MAX_VALUE
    for (entry in day.entries) {
        when (entry) {
            is TimelineJourneyEntry.Visit -> {
                val gap = minOf(abs(timestampMs - entry.startTimestampMs), abs(timestampMs - entry.endTimestampMs))
                if (gap < bestGap) {
                    bestGap = gap
                    bestPt = TimelinePlaybackPoint(
                        latitude = entry.visit.latitude,
                        longitude = entry.visit.longitude,
                        timestampMs = timestampMs,
                        speedMps = 0.0,
                        bearingDegrees = null,
                        activityMode = "STATIONARY",
                        placeLabel = entry.resolvedTitle
                    )
                }
            }
            is TimelineJourneyEntry.Trip -> {
                for (p in entry.segment.points) {
                    val gap = abs(timestampMs - p.timestampMs)
                    if (gap < bestGap) {
                        bestGap = gap
                        bestPt = TimelinePlaybackPoint(
                            latitude = p.latitude,
                            longitude = p.longitude,
                            timestampMs = timestampMs,
                            speedMps = entry.segment.avgSpeedMps,
                            bearingDegrees = null,
                            activityMode = entry.segment.activityMode,
                            placeLabel = null
                        )
                    }
                }
            }
        }
    }
    return bestPt
}

/**
 * Military-grade Emre Style interactive Google Maps Timeline Explorer rendered inside the
 * Timeline sheet's `Journey` sub-tab. Supports Day-by-Day navigation, Searchable/Filterable
 * Day Picker, All Days overview, variable-speed (1x/2x/4x) live route replay with heading & speed
 * telemetry, chronological Visit (with MGRS + Copy Coords + 1-tap Save Place) & Trip (with peak
 * speed & elevation gain/loss) cards, embedded photo strips, and 1-tap GPX 1.1 export.
 */
@Composable
fun TimelineJourneyExplorer(
    days: List<TimelineDaySummary>,
    selectedDayKey: String?,
    onSelectDayKey: (String?) -> Unit,
    selectedSegmentStartMs: Long?,
    selectedVisitStartMs: Long?,
    scrubTimestampMs: Long?,
    onScrubTimestampChange: (Long?) -> Unit,
    isReconstructingPolylines: Boolean,
    hasBackupLoaded: Boolean,
    onBuildJourney: () -> Unit,
    onFocusVisit: (TimelineJourneyEntry.Visit) -> Unit,
    onFocusTrip: (TimelineJourneyEntry.Trip) -> Unit,
    onSaveVisitAsPlace: (TimelineJourneyEntry.Visit) -> Unit,
    onOpenPhoto: (MediaItem) -> Unit,
    onTopSectionVisibilityChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    if (days.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (isReconstructingPolylines) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Reconstructing journey…",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (hasBackupLoaded) "Build your interactive journey" else "No Timeline loaded",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (hasBackupLoaded) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        onClick = onBuildJourney,
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.inverseSurface,
                        modifier = Modifier.height(42.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        ) {
                            Text(
                                text = "Build Journey",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        }
                    }
                }
            }
        }
        return
    }

    val selectedIndex = remember(days, selectedDayKey) {
        if (selectedDayKey == null) -1 else days.indexOfFirst { it.dayKey == selectedDayKey }
    }
    val activeDay = if (selectedIndex in days.indices) days[selectedIndex] else null
    var showDayPickerDialog by remember { mutableStateOf(false) }
    var isPlaying by remember(selectedDayKey) { mutableStateOf(false) }
    var showReplayBar by remember(selectedDayKey) { mutableStateOf(false) }
    var playbackSpeedMult by remember { mutableIntStateOf(1) } // 1x, 2x, 4x
    val listState = rememberLazyListState()
    val allDaysListState = rememberLazyListState()
    var showTopSection by remember(selectedDayKey) { mutableStateOf(true) }
    val latestOnTopVisibilityChange = androidx.compose.runtime.rememberUpdatedState(onTopSectionVisibilityChange)
    val replayBarActive = showReplayBar || isPlaying || scrubTimestampMs != null

    LaunchedEffect(showTopSection, replayBarActive) {
        latestOnTopVisibilityChange.value(showTopSection || replayBarActive)
    }

    LaunchedEffect(selectedDayKey, activeDay == null, listState, allDaysListState) {
        val activeState = if (activeDay != null) listState else allDaysListState
        var prevIndex = activeState.firstVisibleItemIndex
        var prevOffset = activeState.firstVisibleItemScrollOffset
        snapshotFlow {
            activeState.firstVisibleItemIndex to activeState.firstVisibleItemScrollOffset
        }.collect { (idx, off) ->
            showTopSection = when {
                idx == 0 && off < 16 -> true
                idx > prevIndex || (idx == prevIndex && off > prevOffset + 12) -> false
                idx < prevIndex || (idx == prevIndex && off < prevOffset - 12) -> true
                else -> showTopSection
            }
            prevIndex = idx
            prevOffset = off
        }
    }

    // Live route replay loop when Play is active on a single day
    LaunchedEffect(isPlaying, playbackSpeedMult, activeDay?.dayKey) {
        val day = activeDay ?: run {
            isPlaying = false
            return@LaunchedEffect
        }
        if (!isPlaying) return@LaunchedEffect
        val spanMs = (day.dayEndMs - day.dayStartMs).coerceAtLeast(1_000L)
        val baseSteps = 160
        val stepDeltaMs = ((spanMs / baseSteps) * playbackSpeedMult).coerceAtLeast(1_000L)
        var cursor = scrubTimestampMs?.takeIf { it in day.dayStartMs until day.dayEndMs } ?: day.dayStartMs
        while (isPlaying) {
            onScrubTimestampChange(cursor)
            delay(85L)
            cursor += stepDeltaMs
            if (cursor >= day.dayEndMs) {
                onScrubTimestampChange(day.dayEndMs)
                isPlaying = false
            }
        }
    }

    // Auto-scroll timeline card into view when user taps a polyline or visit pin directly on the map
    LaunchedEffect(selectedSegmentStartMs, selectedVisitStartMs, activeDay?.dayKey) {
        val day = activeDay ?: return@LaunchedEffect
        val idx = day.entries.indexOfFirst { entry ->
            (entry is TimelineJourneyEntry.Visit && entry.startTimestampMs == selectedVisitStartMs) ||
                (entry is TimelineJourneyEntry.Trip && entry.startTimestampMs == selectedSegmentStartMs)
        }
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .testTag("timeline_journey_explorer")
    ) {
        // 1. Compact Day Navigator + summary (auto-hides on scroll-down, reappears on scroll-up)
        AnimatedVisibility(
            visible = showTopSection || replayBarActive,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
        Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.weight(1f).height(36.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp)
                ) {
                    val canPrev = activeDay != null && selectedIndex > 0
                    IconButton(
                        onClick = {
                            if (canPrev) {
                                isPlaying = false
                                showReplayBar = false
                                onScrubTimestampChange(null)
                                onSelectDayKey(days[selectedIndex - 1].dayKey)
                            }
                        },
                        enabled = canPrev,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                            contentDescription = "Previous day",
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable { showDayPickerDialog = true }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = activeDay?.displayDate ?: "All ${days.size} Days",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }

                    val canNext = activeDay != null && selectedIndex in 0 until (days.size - 1)
                    IconButton(
                        onClick = {
                            if (canNext) {
                                isPlaying = false
                                showReplayBar = false
                                onScrubTimestampChange(null)
                                onSelectDayKey(days[selectedIndex + 1].dayKey)
                            }
                        },
                        enabled = canNext,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "Next day",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (activeDay != null) {
                val replayActive = showReplayBar || isPlaying || scrubTimestampMs != null
                Surface(
                    onClick = {
                        if (replayActive) {
                            isPlaying = false
                            showReplayBar = false
                            onScrubTimestampChange(null)
                        } else {
                            showReplayBar = true
                            isPlaying = true
                        }
                    },
                    shape = CircleShape,
                    color = if (replayActive) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (replayActive) "Close replay" else "Replay day",
                            tint = if (replayActive) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Surface(
                    onClick = { shareDayAsGpx(context, activeDay) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = "Export GPX",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            val isAllMode = activeDay == null
            Surface(
                onClick = {
                    isPlaying = false
                    showReplayBar = false
                    onScrubTimestampChange(null)
                    onSelectDayKey(if (isAllMode) days.last().dayKey else null)
                },
                shape = CircleShape,
                color = if (isAllMode) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.height(36.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = "All",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isAllMode) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

            val headerSummaryLine = if (activeDay != null) {
                buildString {
                    append(formatTimelineDistance(activeDay.totalDistanceMeters))
                    if (activeDay.movingDurationMs > 0L) {
                        append(" · ")
                        append(formatTimelineDuration(activeDay.movingDurationMs))
                    }
                    append(" · ")
                    append("${activeDay.stopCount} ${if (activeDay.stopCount == 1) "stop" else "stops"}")
                    if (activeDay.photoCount > 0) {
                        append(" · ")
                        append("${activeDay.photoCount} ${if (activeDay.photoCount == 1) "photo" else "photos"}")
                    }
                }
            } else {
                val totalDist = days.sumOf { it.totalDistanceMeters }
                val totalStops = days.sumOf { it.stopCount }
                val totalPhotos = days.sumOf { it.photoCount }
                "${days.size} days · ${formatTimelineDistance(totalDist)} · $totalStops stops · $totalPhotos photos"
            }
            Text(
                text = headerSummaryLine,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
        }

        if (activeDay != null) {

            // 3. On-demand Replay Scrubber (only visible while playing or scrubbing)
            if (showReplayBar || isPlaying || scrubTimestampMs != null) {
                val playbackPoint = remember(activeDay, scrubTimestampMs) {
                    scrubTimestampMs?.let { interpolateTimelineAtTimestamp(activeDay, it) }
                }
                val spanMs = (activeDay.dayEndMs - activeDay.dayStartMs).coerceAtLeast(1_000L)
                val sliderValue = remember(activeDay, scrubTimestampMs) {
                    val ts = scrubTimestampMs ?: activeDay.dayStartMs
                    ((ts - activeDay.dayStartMs).toFloat() / spanMs.toFloat()).coerceIn(0f, 1f)
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Surface(
                                onClick = { isPlaying = !isPlaying },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.inverseSurface,
                                modifier = Modifier.size(28.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    playbackSpeedMult = when (playbackSpeedMult) {
                                        1 -> 2
                                        2 -> 4
                                        else -> 1
                                    }
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = "${playbackSpeedMult}×",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }

                            val statusText = when {
                                playbackPoint == null -> "Scrub timeline"
                                playbackPoint.placeLabel != null ->
                                    "${formatTimelineClock(playbackPoint.timestampMs)} · ${playbackPoint.placeLabel}"
                                else -> buildString {
                                    append(formatTimelineClock(playbackPoint.timestampMs))
                                    append(" · ")
                                    append(timelineActivityLabel(playbackPoint.activityMode))
                                    formatTimelineSpeed(playbackPoint.speedMps)?.let {
                                        append(" · ")
                                        append(it)
                                    }
                                }
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .weight(1f)
                                    .basicMarquee(iterations = Int.MAX_VALUE)
                            )

                            IconButton(
                                onClick = {
                                    isPlaying = false
                                    showReplayBar = false
                                    onScrubTimestampChange(null)
                                },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Close replay",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        Slider(
                            value = sliderValue,
                            onValueChange = { frac ->
                                isPlaying = false
                                val targetTs = activeDay.dayStartMs + (spanMs * frac.toDouble()).toLong()
                                onScrubTimestampChange(targetTs)
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.inverseSurface,
                                activeTrackColor = MaterialTheme.colorScheme.inverseSurface,
                                inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp)
                        )
                    }
                }
            }

            // 4. Chronological Vertical Timeline Rail (Visits + Trips)
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                items(
                    items = activeDay.entries,
                    key = { entry ->
                        when (entry) {
                            is TimelineJourneyEntry.Visit -> "v_${entry.startTimestampMs}_${entry.endTimestampMs}"
                            is TimelineJourneyEntry.Trip -> "t_${entry.startTimestampMs}_${entry.endTimestampMs}"
                        }
                    }
                ) { entry ->
                    when (entry) {
                        is TimelineJourneyEntry.Visit -> {
                            val isSelected = selectedVisitStartMs == entry.startTimestampMs
                            TimelineVisitCard(
                                entry = entry,
                                isSelected = isSelected,
                                onClick = { onFocusVisit(entry) },
                                onSavePlace = { onSaveVisitAsPlace(entry) },
                                onCopyCoords = {
                                    val coordText = buildString {
                                        append(String.format(Locale.US, "%.6f, %.6f", entry.visit.latitude, entry.visit.longitude))
                                        entry.mgrsCoordinate?.let { append(" ($it)") }
                                    }
                                    clipboard.setText(AnnotatedString(coordText))
                                    Toast.makeText(context, "Copied coordinates", Toast.LENGTH_SHORT).show()
                                },
                                onOpenPhoto = onOpenPhoto
                            )
                        }
                        is TimelineJourneyEntry.Trip -> {
                            val isSelected = selectedSegmentStartMs == entry.startTimestampMs
                            TimelineTripCard(
                                entry = entry,
                                isSelected = isSelected,
                                onClick = { onFocusTrip(entry) },
                                onOpenPhoto = onOpenPhoto
                            )
                        }
                    }
                }
            }
        } else {
            // All Days Overview Mode
            LazyColumn(
                state = allDaysListState,
                contentPadding = PaddingValues(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                items(
                    items = days.asReversed(),
                    key = { it.dayKey }
                ) { day ->
                    Surface(
                        onClick = { onSelectDayKey(day.dayKey) },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = day.displayDate,
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "${formatTimelineDistance(day.totalDistanceMeters)} · ${day.stopCount} stop(s) · ${day.photoCount} photo(s)",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = "Open day",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDayPickerDialog) {
        var searchQuery by remember { mutableStateOf("") }
        var activeFilter by remember { mutableStateOf(DayPickerFilter.ALL) }
        val filteredDays = remember(days, searchQuery, activeFilter) {
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            days.asReversed().filter { day ->
                val matchesFilter = when (activeFilter) {
                    DayPickerFilter.ALL -> true
                    DayPickerFilter.WITH_PHOTOS -> day.photoCount > 0
                    DayPickerFilter.MULTI_STOP -> day.stopCount >= 2
                    DayPickerFilter.FLIGHTS -> day.hasFlight
                }
                matchesFilter && (q.isEmpty() || q in day.searchableText)
            }
        }

        AlertDialog(
            onDismissRequest = { showDayPickerDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(
                    text = "Jump to Day (${filteredDays.size}/${days.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        placeholder = { Text("Search place, date, mode…", style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                }
                            }
                        } else null,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        DayPickerFilter.entries.forEach { filter ->
                            val isSel = activeFilter == filter
                            Surface(
                                onClick = { activeFilter = filter },
                                shape = CircleShape,
                                color = if (isSel) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = if (isSel) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = filter.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (isSel) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().height(270.dp)
                    ) {
                        items(items = filteredDays, key = { it.dayKey }) { day ->
                            val isCurrent = day.dayKey == selectedDayKey
                            Surface(
                                onClick = {
                                    isPlaying = false
                                    onScrubTimestampChange(null)
                                    onSelectDayKey(day.dayKey)
                                    showDayPickerDialog = false
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                },
                                border = if (isCurrent) null else BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = day.displayDate,
                                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isCurrent) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${formatTimelineDistance(day.totalDistanceMeters)} · ${day.stopCount} stops · ${day.photoCount} photos",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                            color = if (isCurrent) {
                                                MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.78f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                    if (isCurrent) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Surface(
                    onClick = { showDayPickerDialog = false },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = "Close",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        )
    }
}

@Composable
private fun TimelineStatChip(
    label: String,
    sublabel: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = sublabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun TimelineVisitCard(
    entry: TimelineJourneyEntry.Visit,
    isSelected: Boolean,
    onClick: () -> Unit,
    onSavePlace: () -> Unit,
    onCopyCoords: () -> Unit,
    onOpenPhoto: (MediaItem) -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.inverseSurface
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Place,
                            contentDescription = null,
                            tint = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.resolvedTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "${formatTimelineTimeRange(entry.startTimestampMs, entry.endTimestampMs)} · ${formatTimelineDuration(entry.visit.durationMs)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (entry.matchedSavedPlace == null) {
                    Surface(
                        onClick = onSavePlace,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Save place",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Save",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Saved",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (isSelected) {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val geoLine = buildString {
                        entry.mgrsCoordinate?.let { append(it).append(" · ") }
                        append("±${entry.visit.accuracyMeters.roundToInt()}m")
                        if (entry.visit.isInferred) append(" · Inferred")
                    }
                    Text(
                        text = geoLine,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = onCopyCoords,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "Copy coordinates",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Copy",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (entry.photos.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                TimelinePhotoStrip(photos = entry.photos, onOpenPhoto = onOpenPhoto)
            }
        }
    }
}

@Composable
private fun TimelineTripCard(
    entry: TimelineJourneyEntry.Trip,
    isSelected: Boolean,
    onClick: () -> Unit,
    onOpenPhoto: (MediaItem) -> Unit
) {
    val accentColor = remember(entry.segment.activityMode) {
        Color(timelineActivityColorArgb(entry.segment.activityMode))
    }
    val elevGain = entry.segment.elevationGainMeters?.takeIf { it >= 5.0 }
    val elevLoss = entry.segment.elevationLossMeters?.takeIf { it >= 5.0 }
    val maxSpeedLabel = entry.segment.maxSpeedMps
        ?.takeIf { maxS -> entry.segment.avgSpeedMps == null || maxS > entry.segment.avgSpeedMps * 1.2 }
        ?.let { formatTimelineSpeed(it) }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) accentColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = timelineActivityLabel(entry.segment.activityMode),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "· ${formatTimelineDistance(entry.segment.distanceMeters)}",
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        formatTimelineSpeed(entry.segment.avgSpeedMps)?.let { spd ->
                            Text(
                                text = "· $spd",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val subTelemetry = buildString {
                        append(formatTimelineTimeRange(entry.startTimestampMs, entry.endTimestampMs))
                        append(" · ")
                        append(formatTimelineDuration(entry.segment.durationMs))
                        if (isSelected) {
                            maxSpeedLabel?.let { append(" · max $it") }
                            if (elevGain != null) append(" · +${elevGain.roundToInt()}m")
                            if (elevLoss != null) append("/-${elevLoss.roundToInt()}m")
                        }
                    }
                    Text(
                        text = subTelemetry,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = Icons.Outlined.LocationOn,
                    contentDescription = "Zoom to trip",
                    tint = if (isSelected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            if (entry.photos.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                TimelinePhotoStrip(photos = entry.photos, onOpenPhoto = onOpenPhoto)
            }
        }
    }
}

@Composable
private fun TimelinePhotoStrip(
    photos: List<MediaItem>,
    onOpenPhoto: (MediaItem) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(items = photos.take(24), key = { it.uri }) { item ->
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        width = 0.75.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable { onOpenPhoto(item) }
            ) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        if (photos.size > 24) {
            item(key = "more_photos") {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "+${photos.size - 24}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
