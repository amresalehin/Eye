package com.amresalehin.emre.gallery.map

import android.content.Context
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Materializes each day of the user's reconstructed Timeline / GPX Journey into an idempotent
 * Markdown Daily Journal file inside the Emre Vault (`<vaultRoot>/journal/timeline/YYYY-MM-DD.md`).
 *
 * Intentionally does NOT auto-trigger Knowledge Chunking or Connection Graph indexing: once written
 * into the Emre Vault, Emre's existing Vault Knowledge and AI Connection Graph pipelines pick up
 * and index the files under the user's normal indexing controls.
 *
 * Coordinates are decoded into human-readable places (Saved Custom Places -> Timeline Place Name ->
 * cached/Android Geocoder neighborhood & locality -> Offline GeoNames) so daily journals stay
 * clean, readable prose with zero raw lat/lon or MGRS clutter.
 */
object TimelineVaultJournalSync {

    const val JOURNAL_SUBFOLDER = "journal/timeline"
    const val JOURNAL_CATEGORY = "Timeline Journey"
    private const val MIN_VALID_EPOCH_MS = 946_684_800_000L // 2000-01-01T00:00:00Z

    data class SyncSummary(
        val totalDays: Int,
        val writtenFiles: Int,
        val skippedUnchanged: Int,
        val prunedFiles: Int = 0,
        val journalDirectoryPath: String
    ) {
        fun toCompactStatus(): String = when {
            totalDays == 0 -> "No Timeline days to sync"
            writtenFiles == 0 && prunedFiles == 0 -> "Vault up to date ($totalDays daily journals)"
            prunedFiles > 0 ->
                "Saved $writtenFiles daily journal${if (writtenFiles == 1) "" else "s"} to Vault ($prunedFiles old removed)"
            else -> "Saved $writtenFiles daily journal${if (writtenFiles == 1) "" else "s"} to Vault ($totalDays total)"
        }
    }

    private data class DayBucket(
        val dayKey: String,
        val visits: MutableList<ReconstructedTimelineVisit> = mutableListOf(),
        val segments: MutableList<ReconstructedTrajectorySegment> = mutableListOf()
    )

    private data class ResolvedStop(
        val visit: ReconstructedTimelineVisit,
        val title: String,
        val areaLabel: String?
    )

    /**
     * Resolves the Vault directory where daily Timeline Journal `.md` files are stored.
     */
    fun resolveJournalDirectory(
        context: Context,
        vaultRootOverride: File? = null
    ): File {
        val vaultRoot = vaultRootOverride ?: KnowledgeVaultManager.resolveVaultRoot(context)
        return File(vaultRoot, JOURNAL_SUBFOLDER).apply { mkdirs() }
    }

    /**
     * Syncs the active [TimelineImportManager] journey into daily Emre Vault journal `.md` files.
     */
    suspend fun syncActiveTimelineToVault(
        context: Context,
        startDate: String? = null,
        endDate: String? = null,
        vaultRootOverride: File? = null,
        reverseGeocodeStops: Boolean = true,
        pruneMissingDays: Boolean = false,
        onProgress: ((completedDays: Int, totalDays: Int, dayKey: String) -> Unit)? = null
    ): SyncSummary = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        TimelineImportManager.ensureRestoredBlocking(appCtx)
        val state = TimelineImportManager.state.value
        val customPlaces = runCatching {
            CustomPlaceStore.getInstance(appCtx).getPlaces()
        }.getOrDefault(emptyList())

        syncJourneyToVault(
            context = appCtx,
            visits = state.trajectoryVisits,
            segments = state.trajectorySegments,
            customPlaces = customPlaces,
            startDate = startDate,
            endDate = endDate,
            vaultRootOverride = vaultRootOverride,
            reverseGeocodeStops = reverseGeocodeStops,
            pruneMissingDays = pruneMissingDays,
            onProgress = onProgress
        )
    }

    /**
     * Pure-input entry point that materializes [visits] and [segments] into daily `.md` journals
     * in Emre Vault without directly triggering Knowledge or Connection Graph indexing.
     */
    suspend fun syncJourneyToVault(
        context: Context,
        visits: List<ReconstructedTimelineVisit>,
        segments: List<ReconstructedTrajectorySegment>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        startDate: String? = null,
        endDate: String? = null,
        vaultRootOverride: File? = null,
        reverseGeocodeStops: Boolean = true,
        pruneMissingDays: Boolean = false,
        timeZone: TimeZone = TimeZone.getDefault(),
        onProgress: ((completedDays: Int, totalDays: Int, dayKey: String) -> Unit)? = null
    ): SyncSummary = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val journalDir = resolveJournalDirectory(appCtx, vaultRootOverride)
        if (visits.isEmpty() && segments.isEmpty()) {
            return@withContext SyncSummary(
                totalDays = 0,
                writtenFiles = 0,
                skippedUnchanged = 0,
                journalDirectoryPath = journalDir.absolutePath
            )
        }

        // Hydrate persisted geocode buckets once so coordinate decoding is fast and deduplicated.
        runCatching { PlaceLocationResolver.hydrateFromDisk(appCtx) }

        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }
        val timeFormat = SimpleDateFormat("HH:mm", Locale.US).apply { this.timeZone = timeZone }
        val displayDateFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).apply { this.timeZone = timeZone }

        val buckets = LinkedHashMap<String, DayBucket>()
        fun bucketFor(ts: Long): DayBucket? {
            if (ts < MIN_VALID_EPOCH_MS) return null
            val key = dayFormat.format(Date(ts))
            if (!startDate.isNullOrBlank() && key < startDate.trim()) return null
            if (!endDate.isNullOrBlank() && key > endDate.trim()) return null
            return buckets.getOrPut(key) { DayBucket(dayKey = key) }
        }

        for (v in visits) {
            bucketFor(v.startTimestampMs)?.visits?.add(v)
        }
        for (seg in segments) {
            bucketFor(seg.startTimestampMs)?.segments?.add(seg)
        }

        val orderedDays = buckets.values.sortedBy { it.dayKey }
        val totalDays = orderedDays.size
        var writtenFiles = 0
        var skippedUnchanged = 0

        orderedDays.forEachIndexed { idx, bucket ->
            currentCoroutineContext().ensureActive()
            val dayKey = bucket.dayKey
            val sortedVisits = bucket.visits.sortedBy { it.startTimestampMs }
            val sortedSegments = bucket.segments.sortedBy { it.startTimestampMs }
            val resolvedStops = sortedVisits.map { v ->
                resolveStop(
                    context = appCtx,
                    visit = v,
                    customPlaces = customPlaces,
                    reverseGeocode = reverseGeocodeStops
                )
            }

            val dayTitle = "Journey — $dayKey"
            val firstTs = sortedVisits.firstOrNull()?.startTimestampMs
                ?: sortedSegments.firstOrNull()?.startTimestampMs
                ?: MIN_VALID_EPOCH_MS
            val displayDate = displayDateFormat.format(Date(firstTs))

            val totalDistanceKm = sortedSegments.sumOf { it.distanceMeters } / 1000.0
            val flightSegments = sortedSegments.filter { isFlightSegment(it) }
            val topPlaceNames = resolvedStops
                .groupBy { it.title }
                .entries
                .sortedByDescending { it.value.sumOf { s -> s.visit.durationMs } }
                .map { it.key }
                .take(4)

            val summaryLine = buildString {
                append("${resolvedStops.size} stop${if (resolvedStops.size == 1) "" else "s"}")
                append(" · ${sortedSegments.size} trip${if (sortedSegments.size == 1) "" else "s"}")
                if (totalDistanceKm >= 0.1) append(" · ${formatDistanceKm(totalDistanceKm)}")
                if (flightSegments.isNotEmpty()) append(" · ${flightSegments.size} flight${if (flightSegments.size == 1) "" else "s"}")
                if (topPlaceNames.isNotEmpty()) append(" · ${topPlaceNames.joinToString(", ")}")
            }

            val tags = buildList {
                add("timeline")
                add("journey")
                add("journal")
                add("year/${dayKey.take(4)}")
                if (flightSegments.isNotEmpty()) add("flight")
                if (totalDistanceKm >= 100.0) add("travel")
            }.distinct()

            val body = buildDailyJournalMarkdown(
                dayKey = dayKey,
                displayDate = displayDate,
                stops = resolvedStops,
                segments = sortedSegments,
                totalDistanceKm = totalDistanceKm,
                flightCount = flightSegments.size,
                timeFormat = timeFormat
            )

            val targetFile = File(journalDir, "$dayKey.md")
            val existingBody = if (targetFile.exists()) {
                runCatching {
                    KnowledgeVaultManager.parseMarkdownWithFrontmatter(targetFile.readText(), dayTitle).body.trim()
                }.getOrNull()
            } else {
                null
            }

            if (existingBody == body.trim()) {
                skippedUnchanged++
            } else {
                KnowledgeVaultManager.saveMarkdownNote(
                    context = appCtx,
                    title = dayTitle,
                    body = body,
                    tags = tags,
                    subFolder = JOURNAL_SUBFOLDER,
                    vaultRootOverride = vaultRootOverride,
                    summary = summaryLine,
                    category = JOURNAL_CATEGORY,
                    createdIsoOverride = "${dayKey}T00:00:00Z",
                    existingFileOverride = targetFile
                )
                writtenFiles++
            }

            onProgress?.invoke(idx + 1, totalDays, dayKey)
        }

        var prunedFiles = 0
        if (pruneMissingDays && startDate.isNullOrBlank() && endDate.isNullOrBlank()) {
            val activeDayKeys = buckets.keys
            val existingMd = journalDir.listFiles { f -> f.isFile && f.extension.equals("md", ignoreCase = true) }
                ?.toList()
                .orEmpty()
            for (file in existingMd) {
                if (file.nameWithoutExtension in activeDayKeys) continue
                val isGeneratedJournal = runCatching {
                    val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                        rawMarkdown = file.readText(),
                        fallbackTitle = file.nameWithoutExtension
                    )
                    parsed.metadata.category.equals(JOURNAL_CATEGORY, ignoreCase = true)
                }.getOrDefault(false)
                if (isGeneratedJournal && runCatching { file.delete() }.getOrDefault(false)) {
                    prunedFiles++
                }
            }
        }

        SyncSummary(
            totalDays = totalDays,
            writtenFiles = writtenFiles,
            skippedUnchanged = skippedUnchanged,
            prunedFiles = prunedFiles,
            journalDirectoryPath = journalDir.absolutePath
        )
    }

    /**
     * Removes auto-generated daily Timeline journal `.md` files (matching [JOURNAL_CATEGORY] in
     * frontmatter) from the Emre Vault, preserving any user-authored custom notes in that folder.
     */
    suspend fun clearSyncedJournals(
        context: Context,
        vaultRootOverride: File? = null
    ): Int = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val dir = resolveJournalDirectory(appCtx, vaultRootOverride)
        val mdFiles = dir.listFiles { f -> f.isFile && f.extension.equals("md", ignoreCase = true) }
            ?.toList()
            .orEmpty()
        var deleted = 0
        for (file in mdFiles) {
            val isGeneratedJournal = runCatching {
                val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                    rawMarkdown = file.readText(),
                    fallbackTitle = file.nameWithoutExtension
                )
                parsed.metadata.category.equals(JOURNAL_CATEGORY, ignoreCase = true)
            }.getOrDefault(false)
            if (isGeneratedJournal && runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        deleted
    }

    private suspend fun resolveStop(
        context: Context,
        visit: ReconstructedTimelineVisit,
        customPlaces: List<CustomMapPlace>,
        reverseGeocode: Boolean
    ): ResolvedStop {
        val savedPlace = customPlaces
            .filter { it.contains(visit.latitude, visit.longitude) }
            .minByOrNull { it.estimatedAreaSquareMeters() }

        // Decode coordinates via cached/live Geocoder (neighborhood & locality) first, then Offline GeoNames.
        val geocodedPair = runCatching {
            if (reverseGeocode) {
                PlaceLocationResolver.resolveCoordinatePlace(context, visit.latitude, visit.longitude)
            } else {
                val cached = PlaceLocationResolver.getCachedPlaceForPoint(visit.latitude, visit.longitude)
                val sub = PlaceLocationResolver.getCachedSubtitle(visit.latitude, visit.longitude)
                if (cached != null) cached to sub else null
            }
        }.getOrNull()

        val geocodedName = geocodedPair?.first?.takeIf { it.isNotBlank() }
        val geocodedSubtitle = geocodedPair?.second?.takeIf { it.isNotBlank() }
        val offlineGeoName = runCatching {
            OfflineGeoNamesIndex.nearestPlace(visit.latitude, visit.longitude)?.displayName
        }.getOrNull()?.takeIf { it.isNotBlank() }

        val decodedPlace = geocodedName ?: offlineGeoName
        val decodedArea = buildList {
            if (geocodedName != null) add(geocodedName)
            if (geocodedSubtitle != null && (geocodedName == null || !geocodedName.contains(geocodedSubtitle, ignoreCase = true))) {
                add(geocodedSubtitle)
            }
        }.joinToString(", ").takeIf { it.isNotBlank() } ?: offlineGeoName

        val rawPlace = visit.placeName?.trim()?.takeIf { it.isNotEmpty() }
        val semantic = visit.semanticType?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("UNKNOWN", ignoreCase = true)
        }

        val title = when {
            savedPlace != null -> savedPlace.name
            rawPlace != null -> rawPlace
            semantic != null && decodedPlace != null -> "${formatSemanticLabel(semantic)} ($decodedPlace)"
            semantic != null -> formatSemanticLabel(semantic)
            decodedPlace != null -> decodedPlace
            else -> "Unlabeled Stop"
        }

        val areaLabel = decodedArea?.takeIf { area ->
            !title.equals(area, ignoreCase = true) && !title.contains(area, ignoreCase = true)
        }

        return ResolvedStop(
            visit = visit,
            title = title,
            areaLabel = areaLabel
        )
    }

    private fun buildDailyJournalMarkdown(
        dayKey: String,
        displayDate: String,
        stops: List<ResolvedStop>,
        segments: List<ReconstructedTrajectorySegment>,
        totalDistanceKm: Double,
        flightCount: Int,
        timeFormat: SimpleDateFormat
    ): String = buildString {
        appendLine("# Journey — $dayKey ($displayDate)")
        appendLine()
        append("- **Date**: [[$dayKey]]")
        append(" · **Stops**: ${stops.size}")
        append(" · **Trips**: ${segments.size}")
        append(" · **Distance**: ${formatDistanceKm(totalDistanceKm)}")
        if (flightCount > 0) append(" · **Flights**: $flightCount")
        appendLine()
        appendLine()

        appendLine("## Journey Log")
        val chronological = ArrayList<Pair<Long, String>>(stops.size + segments.size)
        for (stop in stops) {
            val startStr = timeFormat.format(Date(stop.visit.startTimestampMs))
            val endStr = timeFormat.format(Date(stop.visit.endTimestampMs))
            val dwell = formatDuration(stop.visit.durationMs)
            val wikiTitle = sanitizeWikiTarget(stop.title)
            val areaSuffix = stop.areaLabel?.let { " — $it" }.orEmpty()
            chronological.add(
                stop.visit.startTimestampMs to
                    "- **$startStr–$endStr** — Stopped at [[$wikiTitle]] ($dwell)$areaSuffix"
            )
        }
        for (seg in segments) {
            val startStr = timeFormat.format(Date(seg.startTimestampMs))
            val endStr = timeFormat.format(Date(seg.endTimestampMs))
            val modeLabel = formatActivityMode(seg.activityMode)
            val dist = formatDistanceKm(seg.distanceMeters / 1000.0)
            val dur = formatDuration(seg.durationMs)
            chronological.add(
                seg.startTimestampMs to
                    "- **$startStr–$endStr** — $modeLabel · $dist ($dur)"
            )
        }
        chronological.sortedBy { it.first }.forEach { appendLine(it.second) }

        if (stops.isNotEmpty()) {
            appendLine()
            appendLine("## Visited Places")
            stops.groupBy { it.title }
                .entries
                .sortedByDescending { it.value.sumOf { s -> s.visit.durationMs } }
                .forEach { (place, entries) ->
                    val wiki = sanitizeWikiTarget(place)
                    val totalDwell = formatDuration(entries.sumOf { it.visit.durationMs })
                    val countNote = if (entries.size > 1) " (${entries.size} visits · $totalDwell)" else " ($totalDwell)"
                    val areaSuffix = entries.firstNotNullOfOrNull { it.areaLabel }?.let { " — $it" }.orEmpty()
                    appendLine("- [[$wiki]]$countNote$areaSuffix")
                }
        }
    }.trim()

    private fun sanitizeWikiTarget(raw: String): String =
        raw.replace("[", "").replace("]", "").replace("|", "-").trim()

    private fun isFlightSegment(seg: ReconstructedTrajectorySegment): Boolean {
        val mode = seg.activityMode.orEmpty().uppercase(Locale.US)
        if (mode.contains("FLY") || mode.contains("AIR") || mode.contains("FLIGHT")) return true
        val avgSpeed = seg.avgSpeedMps ?: return false
        return avgSpeed >= 80.0 && seg.distanceMeters >= 50_000.0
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
