package com.amresalehin.emre.gallery.map

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Offline personal Journey query & Q&A engine over imported Google Maps Timeline / GPX data.
 *
 * Powers AI assistant Q&A ("Where was I on March 12?", "How many times did I visit Tokyo?",
 * "What flights did I take in 2025?", "Summarize my Timeline journey") without relying on
 * external servers or blindly stamping photo metadata.
 */
object TimelineJourneyQueryEngine {

    private const val MIN_VALID_EPOCH_MS = 946_684_800_000L // 2000-01-01T00:00:00Z
    private const val DEFAULT_LIMIT = 15
    private const val MAX_LIMIT = 50

    private data class CachedJourneyIndex(
        val key: Int,
        val enrichedVisits: List<EnrichedVisit>,
        val sortedSegments: List<ReconstructedTrajectorySegment>
    )

    @Volatile
    private var cachedIndex: CachedJourneyIndex? = null

    data class QueryResult(
        val hasTimelineData: Boolean,
        val matchedCount: Int,
        val summaryMarkdown: String
    )

    /**
     * Queries the user's active imported Timeline / GPX journey stored in [TimelineImportManager].
     */
    fun query(
        context: Context,
        query: String? = null,
        date: String? = null,
        startDate: String? = null,
        endDate: String? = null,
        mode: String = "auto",
        limit: Int = DEFAULT_LIMIT,
        timeZone: TimeZone = TimeZone.getDefault()
    ): QueryResult {
        val appCtx = context.applicationContext
        TimelineImportManager.ensureRestoredBlocking(appCtx)
        val state = TimelineImportManager.state.value
        val visits = state.trajectoryVisits
        val segments = state.trajectorySegments
        if (visits.isEmpty() && segments.isEmpty()) {
            return QueryResult(
                hasTimelineData = false,
                matchedCount = 0,
                summaryMarkdown = "No imported Google Maps Timeline or GPX journey is currently loaded. " +
                    "Import a Timeline backup or GPX track in Map -> Timeline to enable Journey search and Q&A."
            )
        }
        val customPlaces = runCatching {
            CustomPlaceStore.getInstance(appCtx).getPlaces()
        }.getOrDefault(emptyList())

        return queryFromData(
            visits = visits,
            segments = segments,
            customPlaces = customPlaces,
            sourceLabel = state.fileName,
            query = query,
            date = date,
            startDate = startDate,
            endDate = endDate,
            mode = mode,
            limit = limit,
            timeZone = timeZone
        )
    }

    /**
     * Pure, deterministic query entry point over [visits], [segments], and [customPlaces].
     */
    fun queryFromData(
        visits: List<ReconstructedTimelineVisit>,
        segments: List<ReconstructedTrajectorySegment>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        sourceLabel: String? = null,
        query: String? = null,
        date: String? = null,
        startDate: String? = null,
        endDate: String? = null,
        mode: String = "auto",
        limit: Int = DEFAULT_LIMIT,
        timeZone: TimeZone = TimeZone.getDefault()
    ): QueryResult {
        if (visits.isEmpty() && segments.isEmpty()) {
            return QueryResult(
                hasTimelineData = false,
                matchedCount = 0,
                summaryMarkdown = "No Timeline journey visits or trip segments available."
            )
        }

        val safeLimit = limit.coerceIn(1, MAX_LIMIT)
        val normalizedQuery = query?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedDate = date?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedStart = startDate?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedEnd = endDate?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedMode = when (mode.trim().lowercase(Locale.US)) {
            "date", "day", "range", "itinerary" -> "date"
            "search", "place", "find" -> "search"
            "top_places", "top", "frequent", "places" -> "top_places"
            "trips", "flights", "travel" -> "trips"
            "summary", "overview", "stats" -> "summary"
            else -> when {
                normalizedDate != null || normalizedStart != null || normalizedEnd != null -> "date"
                normalizedQuery != null -> "search"
                else -> "summary"
            }
        }

        val cacheKey = (visits.size * 31 + segments.size) * 31 +
            (customPlaces.size * 17 + timeZone.id.hashCode()) * 31 +
            (visits.firstOrNull()?.startTimestampMs?.hashCode() ?: 0) +
            (visits.lastOrNull()?.endTimestampMs?.hashCode() ?: 0)
        val existing = cachedIndex
        val (enrichedVisits, sortedSegments) = if (existing != null && existing.key == cacheKey) {
            existing.enrichedVisits to existing.sortedSegments
        } else {
            val builtVisits = visits
                .filter { it.startTimestampMs >= MIN_VALID_EPOCH_MS }
                .sortedBy { it.startTimestampMs }
                .map { v ->
                    val savedPlace = customPlaces
                        .filter { it.contains(v.latitude, v.longitude) }
                        .minByOrNull { it.estimatedAreaSquareMeters() }
                    val geoName = runCatching {
                        OfflineGeoNamesIndex.nearestPlace(v.latitude, v.longitude)?.displayName
                    }.getOrNull()
                    val title = resolveVisitTitle(v, savedPlace, geoName)
                    EnrichedVisit(
                        visit = v,
                        title = title,
                        savedPlaceName = savedPlace?.name,
                        geoPlaceName = geoName,
                        dayKey = formatDayKey(v.startTimestampMs, timeZone),
                        mgrs = runCatching { GeoPhysicsVerifier.formatMgrs(v.latitude, v.longitude) }.getOrNull()
                    )
                }
            val builtSegments = segments
                .filter { it.startTimestampMs >= MIN_VALID_EPOCH_MS }
                .sortedBy { it.startTimestampMs }
            cachedIndex = CachedJourneyIndex(cacheKey, builtVisits, builtSegments)
            builtVisits to builtSegments
        }

        return when (resolvedMode) {
            "date" -> handleDateQuery(
                visits = enrichedVisits,
                segments = sortedSegments,
                date = normalizedDate,
                startDate = normalizedStart,
                endDate = normalizedEnd,
                filterQuery = normalizedQuery,
                limit = safeLimit,
                timeZone = timeZone
            )
            "search" -> handleSearchQuery(
                visits = enrichedVisits,
                segments = sortedSegments,
                query = normalizedQuery.orEmpty(),
                limit = safeLimit,
                timeZone = timeZone
            )
            "top_places" -> handleTopPlacesQuery(
                visits = enrichedVisits,
                filterQuery = normalizedQuery,
                limit = safeLimit
            )
            "trips" -> handleTripsQuery(
                segments = sortedSegments,
                filterQuery = normalizedQuery,
                limit = safeLimit,
                timeZone = timeZone
            )
            else -> handleSummaryQuery(
                visits = enrichedVisits,
                segments = sortedSegments,
                sourceLabel = sourceLabel,
                timeZone = timeZone
            )
        }
    }

    private data class EnrichedVisit(
        val visit: ReconstructedTimelineVisit,
        val title: String,
        val savedPlaceName: String?,
        val geoPlaceName: String?,
        val dayKey: String,
        val mgrs: String?
    )

    private fun resolveVisitTitle(
        visit: ReconstructedTimelineVisit,
        savedPlace: CustomMapPlace?,
        geoName: String?
    ): String {
        val rawPlace = visit.placeName?.trim()?.takeIf { it.isNotEmpty() }
        val semantic = visit.semanticType?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("UNKNOWN", ignoreCase = true)
        }
        return when {
            savedPlace != null -> savedPlace.name
            rawPlace != null -> rawPlace
            semantic != null && geoName != null -> "${formatSemanticLabel(semantic)} ($geoName)"
            semantic != null -> formatSemanticLabel(semantic)
            geoName != null -> geoName
            else -> String.format(Locale.US, "%.4f, %.4f", visit.latitude, visit.longitude)
        }
    }

    private fun handleDateQuery(
        visits: List<EnrichedVisit>,
        segments: List<ReconstructedTrajectorySegment>,
        date: String?,
        startDate: String?,
        endDate: String?,
        filterQuery: String?,
        limit: Int,
        timeZone: TimeZone
    ): QueryResult {
        val rangeStart = date ?: startDate
        val rangeEnd = date ?: endDate ?: startDate
        val rangeBounds = parseDateRangeBoundsMs(rangeStart, rangeEnd, timeZone)
            ?: return QueryResult(
                hasTimelineData = true,
                matchedCount = 0,
                summaryMarkdown = "Invalid date format. Please use YYYY-MM-DD (for example, `2025-07-14`)."
            )
        val (minMs, maxMs) = rangeBounds
        val tokens = tokenizeQuery(filterQuery)

        val matchedVisits = visits.filter { ev ->
            ev.visit.endTimestampMs >= minMs && ev.visit.startTimestampMs <= maxMs &&
                (tokens.isEmpty() || visitMatchesTokens(ev, tokens))
        }
        val matchedSegments = segments.filter { seg ->
            seg.endTimestampMs >= minMs && seg.startTimestampMs <= maxMs &&
                (tokens.isEmpty() || segmentMatchesTokens(seg, tokens))
        }

        val label = if (rangeStart == rangeEnd) rangeStart.orEmpty() else "${rangeStart.orEmpty()} to ${rangeEnd.orEmpty()}"
        if (matchedVisits.isEmpty() && matchedSegments.isEmpty()) {
            return QueryResult(
                hasTimelineData = true,
                matchedCount = 0,
                summaryMarkdown = "No recorded Timeline stops or trips found for **$label**."
            )
        }

        val totalDistanceKm = matchedSegments.sumOf { it.distanceMeters } / 1000.0
        val sb = StringBuilder()
        sb.appendLine("### Timeline Journey: $label")
        sb.appendLine(
            "Stops: **${matchedVisits.size}** · Trip legs: **${matchedSegments.size}** · " +
                "Distance: **${formatDistanceKm(totalDistanceKm)}**"
        )
        sb.appendLine()

        // Chronological interleaved itinerary of stops and trip legs
        val events = ArrayList<Pair<Long, String>>(matchedVisits.size + matchedSegments.size)
        for (ev in matchedVisits) {
            val timeWindow = "${formatLocalTime(ev.visit.startTimestampMs, timeZone)}–${formatLocalTime(ev.visit.endTimestampMs, timeZone)}"
            val dwell = formatDuration(ev.visit.durationMs)
            val extras = buildList {
                if (ev.geoPlaceName != null && !ev.title.contains(ev.geoPlaceName, ignoreCase = true)) {
                    add(ev.geoPlaceName)
                }
                ev.mgrs?.let { add("MGRS $it") }
            }.joinToString(" · ")
            val suffix = if (extras.isNotEmpty()) " ($extras)" else ""
            events.add(
                ev.visit.startTimestampMs to
                    "- **${ev.dayKey} $timeWindow** — Stop at **${ev.title}** ($dwell)$suffix"
            )
        }
        for (seg in matchedSegments) {
            val timeWindow = "${formatLocalTime(seg.startTimestampMs, timeZone)}–${formatLocalTime(seg.endTimestampMs, timeZone)}"
            val modeLabel = formatActivityMode(seg.activityMode)
            val dist = formatDistanceKm(seg.distanceMeters / 1000.0)
            val dur = formatDuration(seg.durationMs)
            val day = formatDayKey(seg.startTimestampMs, timeZone)
            events.add(
                seg.startTimestampMs to
                    "- **$day $timeWindow** — $modeLabel · $dist ($dur)"
            )
        }

        val sortedEvents = events.sortedBy { it.first }
        sortedEvents.take(limit).forEach { sb.appendLine(it.second) }
        if (sortedEvents.size > limit) {
            sb.appendLine("…and ${sortedEvents.size - limit} more entries in this range.")
        }

        return QueryResult(
            hasTimelineData = true,
            matchedCount = sortedEvents.size,
            summaryMarkdown = sb.toString().trim()
        )
    }

    private fun handleSearchQuery(
        visits: List<EnrichedVisit>,
        segments: List<ReconstructedTrajectorySegment>,
        query: String,
        limit: Int,
        timeZone: TimeZone
    ): QueryResult {
        val tokens = tokenizeQuery(query)
        if (tokens.isEmpty()) {
            return handleSummaryQuery(visits, segments, null, timeZone)
        }

        val matchedVisits = visits.filter { visitMatchesTokens(it, tokens) }
        val matchedSegments = segments.filter { segmentMatchesTokens(it, tokens) }

        if (matchedVisits.isEmpty() && matchedSegments.isEmpty()) {
            return QueryResult(
                hasTimelineData = true,
                matchedCount = 0,
                summaryMarkdown = "No Timeline stops or trips matched \"$query\"."
            )
        }

        val sb = StringBuilder()
        sb.appendLine("### Timeline Matches for \"$query\"")
        val totalDwellMs = matchedVisits.sumOf { it.visit.durationMs }
        val totalDistKm = matchedSegments.sumOf { it.distanceMeters } / 1000.0
        sb.appendLine(
            "Matching stops: **${matchedVisits.size}** (${formatDuration(totalDwellMs)} total dwell) · " +
                "Matching trip legs: **${matchedSegments.size}** (${formatDistanceKm(totalDistKm)})"
        )
        sb.appendLine()

        if (matchedVisits.isNotEmpty()) {
            sb.appendLine("**Stops (most recent first):**")
            matchedVisits.sortedByDescending { it.visit.startTimestampMs }.take(limit).forEach { ev ->
                val timeWindow = "${formatLocalTime(ev.visit.startTimestampMs, timeZone)}–${formatLocalTime(ev.visit.endTimestampMs, timeZone)}"
                val dwell = formatDuration(ev.visit.durationMs)
                sb.appendLine("- **${ev.dayKey} $timeWindow** — **${ev.title}** ($dwell)")
            }
            if (matchedVisits.size > limit) {
                sb.appendLine("…and ${matchedVisits.size - limit} earlier stops.")
            }
        }

        if (matchedSegments.isNotEmpty()) {
            if (matchedVisits.isNotEmpty()) sb.appendLine()
            sb.appendLine("**Trips (most recent first):**")
            matchedSegments.sortedByDescending { it.startTimestampMs }.take(limit).forEach { seg ->
                val day = formatDayKey(seg.startTimestampMs, timeZone)
                val timeWindow = "${formatLocalTime(seg.startTimestampMs, timeZone)}–${formatLocalTime(seg.endTimestampMs, timeZone)}"
                val modeLabel = formatActivityMode(seg.activityMode)
                sb.appendLine(
                    "- **$day $timeWindow** — $modeLabel · ${formatDistanceKm(seg.distanceMeters / 1000.0)} (${formatDuration(seg.durationMs)})"
                )
            }
            if (matchedSegments.size > limit) {
                sb.appendLine("…and ${matchedSegments.size - limit} earlier trip legs.")
            }
        }

        return QueryResult(
            hasTimelineData = true,
            matchedCount = matchedVisits.size + matchedSegments.size,
            summaryMarkdown = sb.toString().trim()
        )
    }

    private fun handleTopPlacesQuery(
        visits: List<EnrichedVisit>,
        filterQuery: String?,
        limit: Int
    ): QueryResult {
        val tokens = tokenizeQuery(filterQuery)
        val filtered = if (tokens.isEmpty()) visits else visits.filter { visitMatchesTokens(it, tokens) }
        if (filtered.isEmpty()) {
            return QueryResult(
                hasTimelineData = true,
                matchedCount = 0,
                summaryMarkdown = "No visited places found in Timeline."
            )
        }

        val grouped = filtered.groupBy { it.title }
            .entries
            .map { (name, list) ->
                val totalDwell = list.sumOf { it.visit.durationMs }
                val firstDay = list.minOf { it.dayKey }
                val lastDay = list.maxOf { it.dayKey }
                TopPlaceStats(
                    name = name,
                    visitCount = list.size,
                    totalDwellMs = totalDwell,
                    firstDay = firstDay,
                    lastDay = lastDay
                )
            }
            .sortedWith(
                compareByDescending<TopPlaceStats> { it.visitCount }
                    .thenByDescending { it.totalDwellMs }
            )

        val sb = StringBuilder()
        sb.appendLine("### Most Visited Places in Your Timeline")
        grouped.take(limit).forEachIndexed { idx, place ->
            val span = if (place.firstDay == place.lastDay) place.firstDay else "${place.firstDay} to ${place.lastDay}"
            sb.appendLine(
                "${idx + 1}. **${place.name}** — ${place.visitCount} visit${if (place.visitCount == 1) "" else "s"} · " +
                    "${formatDuration(place.totalDwellMs)} total ($span)"
            )
        }
        return QueryResult(
            hasTimelineData = true,
            matchedCount = grouped.size,
            summaryMarkdown = sb.toString().trim()
        )
    }

    private data class TopPlaceStats(
        val name: String,
        val visitCount: Int,
        val totalDwellMs: Long,
        val firstDay: String,
        val lastDay: String
    )

    private fun handleTripsQuery(
        segments: List<ReconstructedTrajectorySegment>,
        filterQuery: String?,
        limit: Int,
        timeZone: TimeZone
    ): QueryResult {
        val tokens = tokenizeQuery(filterQuery)
        val filtered = if (tokens.isEmpty()) segments else segments.filter { segmentMatchesTokens(it, tokens) }
        if (filtered.isEmpty()) {
            return QueryResult(
                hasTimelineData = true,
                matchedCount = 0,
                summaryMarkdown = "No matching trip legs found in Timeline."
            )
        }

        val flights = filtered.filter { isFlightSegment(it) }
        val totalDistKm = filtered.sumOf { it.distanceMeters } / 1000.0
        val sb = StringBuilder()
        sb.appendLine("### Timeline Trips & Travel Legs")
        sb.appendLine(
            "Total legs: **${filtered.size}** · Flights: **${flights.size}** · " +
                "Total distance: **${formatDistanceKm(totalDistKm)}**"
        )
        sb.appendLine()
        filtered.sortedByDescending { it.distanceMeters }.take(limit).forEach { seg ->
            val day = formatDayKey(seg.startTimestampMs, timeZone)
            val timeWindow = "${formatLocalTime(seg.startTimestampMs, timeZone)}–${formatLocalTime(seg.endTimestampMs, timeZone)}"
            val modeLabel = formatActivityMode(seg.activityMode)
            sb.appendLine(
                "- **$day $timeWindow** — $modeLabel · **${formatDistanceKm(seg.distanceMeters / 1000.0)}** (${formatDuration(seg.durationMs)})"
            )
        }
        return QueryResult(
            hasTimelineData = true,
            matchedCount = filtered.size,
            summaryMarkdown = sb.toString().trim()
        )
    }

    private fun handleSummaryQuery(
        visits: List<EnrichedVisit>,
        segments: List<ReconstructedTrajectorySegment>,
        sourceLabel: String?,
        timeZone: TimeZone
    ): QueryResult {
        val allTimes = buildList {
            visits.forEach { add(it.visit.startTimestampMs); add(it.visit.endTimestampMs) }
            segments.forEach { add(it.startTimestampMs); add(it.endTimestampMs) }
        }
        val minTs = allTimes.minOrNull() ?: 0L
        val maxTs = allTimes.maxOrNull() ?: 0L
        val dayKeys = HashSet<String>()
        visits.forEach { dayKeys.add(it.dayKey) }
        segments.forEach { dayKeys.add(formatDayKey(it.startTimestampMs, timeZone)) }

        val totalDistKm = segments.sumOf { it.distanceMeters } / 1000.0
        val flightsCount = segments.count { isFlightSegment(it) }
        val topPlaces = visits.groupBy { it.title }
            .entries
            .sortedByDescending { it.value.size }
            .take(5)

        val sb = StringBuilder()
        sb.appendLine("### Personal Timeline Journey Summary")
        if (!sourceLabel.isNullOrBlank()) {
            sb.appendLine("Source: `$sourceLabel`")
        }
        if (minTs >= MIN_VALID_EPOCH_MS && maxTs >= MIN_VALID_EPOCH_MS) {
            sb.appendLine("Date span: **${formatDayKey(minTs, timeZone)}** to **${formatDayKey(maxTs, timeZone)}** (${dayKeys.size} active days)")
        }
        sb.appendLine(
            "Recorded stops: **${visits.size}** · Trip legs: **${segments.size}** · " +
                "Flights: **$flightsCount** · Total distance: **${formatDistanceKm(totalDistKm)}**"
        )
        if (topPlaces.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("**Top visited places:**")
            topPlaces.forEach { (name, list) ->
                sb.appendLine("- **$name** (${list.size} visits · ${formatDuration(list.sumOf { it.visit.durationMs })})")
            }
        }
        return QueryResult(
            hasTimelineData = true,
            matchedCount = visits.size + segments.size,
            summaryMarkdown = sb.toString().trim()
        )
    }

    private fun tokenizeQuery(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lowercase(Locale.US)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }
    }

    private fun visitMatchesTokens(ev: EnrichedVisit, tokens: List<String>): Boolean {
        val haystack = buildString {
            append(ev.title.lowercase(Locale.US))
            ev.savedPlaceName?.let { append(' ').append(it.lowercase(Locale.US)) }
            ev.geoPlaceName?.let { append(' ').append(it.lowercase(Locale.US)) }
            ev.visit.placeName?.let { append(' ').append(it.lowercase(Locale.US)) }
            ev.visit.semanticType?.let { append(' ').append(it.lowercase(Locale.US)) }
            append(' ').append(ev.dayKey)
        }
        return tokens.all { token -> haystack.contains(token) }
    }

    private fun segmentMatchesTokens(seg: ReconstructedTrajectorySegment, tokens: List<String>): Boolean {
        val modeRaw = seg.activityMode.orEmpty().lowercase(Locale.US)
        val modeLabel = formatActivityMode(seg.activityMode).lowercase(Locale.US)
        val haystack = buildString {
            append(modeRaw).append(' ').append(modeLabel)
            if (isFlightSegment(seg)) append(" flight flying air plane")
        }
        return tokens.all { token -> haystack.contains(token) }
    }

    private fun isFlightSegment(seg: ReconstructedTrajectorySegment): Boolean {
        val mode = seg.activityMode.orEmpty().uppercase(Locale.US)
        if (mode.contains("FLY") || mode.contains("AIR") || mode.contains("FLIGHT")) return true
        val avgSpeed = seg.avgSpeedMps ?: return false
        return avgSpeed >= 80.0 && seg.distanceMeters >= 50_000.0
    }

    private fun parseDateRangeBoundsMs(
        startDate: String?,
        endDate: String?,
        timeZone: TimeZone
    ): Pair<Long, Long>? {
        val s = startDate ?: return null
        val e = endDate ?: s
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            isLenient = false
            this.timeZone = timeZone
        }
        val startParsed = runCatching { fmt.parse(s)?.time }.getOrNull() ?: return null
        val endParsed = runCatching { fmt.parse(e)?.time }.getOrNull() ?: return null
        val dayMs = 86_400_000L
        return if (startParsed <= endParsed) {
            startParsed to (endParsed + dayMs - 1L)
        } else {
            endParsed to (startParsed + dayMs - 1L)
        }
    }

    private fun formatDayKey(epochMs: Long, timeZone: TimeZone): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            this.timeZone = timeZone
        }
        return fmt.format(Date(epochMs))
    }

    private fun formatLocalTime(epochMs: Long, timeZone: TimeZone): String {
        val fmt = SimpleDateFormat("HH:mm", Locale.US).apply {
            this.timeZone = timeZone
        }
        return fmt.format(Date(epochMs))
    }

    private fun formatDuration(durationMs: Long): String {
        val totalMin = (durationMs / 60_000L).coerceAtLeast(1L)
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return when {
            hours >= 24L -> "${hours / 24L}d ${hours % 24L}h"
            hours > 0L && mins > 0L -> "${hours}h ${mins}m"
            hours > 0L -> "${hours}h"
            else -> "${mins}m"
        }
    }

    private fun formatDistanceKm(km: Double): String = when {
        km < 1.0 -> "${(km * 1000.0).roundToInt()} m"
        km < 10.0 -> String.format(Locale.US, "%.1f km", km)
        else -> "${km.roundToInt()} km"
    }

    private fun formatSemanticLabel(raw: String): String =
        raw.replace('_', ' ')
            .lowercase(Locale.US)
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.titlecase(Locale.US) } }

    private fun formatActivityMode(raw: String?): String {
        if (raw.isNullOrBlank()) return "Travel"
        return when (raw.uppercase(Locale.US)) {
            "IN_PASSENGER_VEHICLE", "DRIVING" -> "Driving"
            "WALKING", "ON_FOOT" -> "Walking"
            "CYCLING", "ON_BICYCLE" -> "Cycling"
            "IN_TRAIN", "IN_SUBWAY", "IN_BUS", "TRANSIT" -> "Transit"
            "FLYING", "FLIGHT" -> "Flight"
            else -> formatSemanticLabel(raw)
        }
    }
}
