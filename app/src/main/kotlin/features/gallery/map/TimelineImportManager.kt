package com.amresalehin.emre.gallery.map

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import com.amresalehin.emre.metadata.MetadataWriteMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicBoolean
import com.amresalehin.emre.core.catalog.MediaItem

data class TimelineApplyCompletedEvent(
    val summary: TrajectoryBatchApplySummary,
    val targetLabel: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class TimelineImportSessionState(
    val fileName: String = "",
    val cachePath: String? = null,
    val isLoading: Boolean = false,
    val isApplying: Boolean = false,
    val isReconstructingPolylines: Boolean = false,
    val isSyncingVaultJournals: Boolean = false,
    val vaultJournalStatus: String? = null,
    val statusMessage: String? = null,
    val error: String? = null,
    val sizeWarning: String? = null,
    val summary: TimelineBackupSummary? = null,
    val report: TrajectoryEstimationReport? = null,
    val trajectorySegments: List<ReconstructedTrajectorySegment> = emptyList(),
    val trajectoryVisits: List<ReconstructedTimelineVisit> = emptyList(),
    val mapOnlyPins: List<EstimatedPhotoLocation> = emptyList(),
    val completedPolylineCount: Int? = null,
    val useFileTime: Boolean = false,
    val allowBoundary: Boolean = false,
    val clockOffsetMinutes: Int? = null,
    val selectedDeviceTag: String? = null,
    val includedFolders: Set<String>? = null,
    val completedApplyEvent: TimelineApplyCompletedEvent? = null
) {
    val hasActiveSession: Boolean
        get() = isLoading || isApplying || isReconstructingPolylines ||
            cachePath != null || report != null || summary != null ||
            trajectorySegments.isNotEmpty() || trajectoryVisits.isNotEmpty() ||
            mapOnlyPins.isNotEmpty() || error != null
}

/**
 * Process-scoped background manager for Google Maps Timeline JSON/ZIP imports, estimation,
 * and batch GPS metadata writes.
 *
 * Survives dismissing [com.amresalehin.emre.ui.TimelineImportDialog] and navigating away
 * from [com.amresalehin.emre.ui.PhotoMapScreen] so large backups never block app usage.
 */
object TimelineImportManager {

    private const val MAX_IMPORT_BYTES = 250L * 1024L * 1024L
    private const val WARN_IMPORT_BYTES = 50L * 1024L * 1024L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(TimelineImportSessionState())
    val state: StateFlow<TimelineImportSessionState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var applyJob: Job? = null
    private var polylineJob: Job? = null
    private var vaultSyncJob: Job? = null
    private val restoredOnce = AtomicBoolean(false)
    private val restoreLock = Any()
    private val persistLock = Any()

    private fun sessionDir(appCtx: Context): File =
        File(appCtx.filesDir, "timeline_session").apply { mkdirs() }

    private fun sessionStateFile(appCtx: Context): File =
        File(sessionDir(appCtx), "session_state.json")

    private fun sessionStateBackupFile(appCtx: Context): File =
        File(sessionDir(appCtx), "session_state.json.bak")

    internal fun resetInMemoryForTest() {
        synchronized(restoreLock) {
            activeJob?.cancel()
            activeJob = null
            applyJob?.cancel()
            applyJob = null
            polylineJob?.cancel()
            polylineJob = null
            restoredOnce.set(false)
            _state.value = TimelineImportSessionState()
        }
    }

    fun ensureRestored(context: Context) {
        if (restoredOnce.get()) return
        val appCtx = context.applicationContext
        scope.launch {
            ensureRestoredBlocking(appCtx)
        }
    }

    fun ensureRestoredBlocking(context: Context) {
        if (restoredOnce.get()) return
        val appCtx = context.applicationContext
        synchronized(restoreLock) {
            if (restoredOnce.get()) return
            if (!_state.value.hasActiveSession) {
                val restored = readPersistedSessionWithFallback(appCtx)
                if (restored != null && !_state.value.hasActiveSession) {
                    _state.value = restored
                }
            }
            // Mark restored only AFTER state has been populated so concurrent callers
            // block on restoreLock rather than observing an empty pre-restore state.
            restoredOnce.set(true)
        }
    }

    private fun persistSession(appCtx: Context) {
        val snap = _state.value
        synchronized(persistLock) {
            runCatching {
                val dir = sessionDir(appCtx)
                val target = File(dir, "session_state.json")
                val backup = File(dir, "session_state.json.bak")
                if (!snap.hasActiveSession ||
                    (snap.cachePath == null &&
                        snap.report == null &&
                        snap.summary == null &&
                        snap.trajectorySegments.isEmpty() &&
                        snap.trajectoryVisits.isEmpty() &&
                        snap.mapOnlyPins.isEmpty())
                ) {
                    target.delete()
                    backup.delete()
                    return
                }
                val tmp = File(dir, "session_state.json.tmp")
                JsonWriter(OutputStreamWriter(BufferedOutputStream(tmp.outputStream(), 64 * 1024), Charsets.UTF_8)).use { w ->
                    w.beginObject()
                    w.name("fileName").value(snap.fileName)
                    snap.cachePath?.let { w.name("cachePath").value(it) }
                    snap.sizeWarning?.let { w.name("sizeWarning").value(it) }
                    w.name("useFileTime").value(snap.useFileTime)
                    w.name("allowBoundary").value(snap.allowBoundary)
                    snap.clockOffsetMinutes?.let { w.name("clockOffsetMinutes").value(it.toLong()) }
                    snap.selectedDeviceTag?.let { w.name("selectedDeviceTag").value(it) }
                    snap.summary?.let { s ->
                        w.name("summary").beginObject()
                        w.name("success").value(s.success)
                        w.name("format").value(s.format)
                        w.name("rawObservationCount").value(s.rawObservationCount.toLong())
                        w.name("cleanObservationCount").value(s.cleanObservationCount.toLong())
                        w.name("visitCount").value(s.visitCount.toLong())
                        w.name("earliestTimestampMs").value(s.earliestTimestampMs)
                        w.name("latestTimestampMs").value(s.latestTimestampMs)
                        w.name("deviceTags").beginArray()
                        for (tag in s.deviceTags) w.value(tag)
                        w.endArray()
                        s.error?.let { w.name("error").value(it) }
                        w.endObject()
                    }
                    snap.report?.let { r ->
                        w.name("report").beginObject()
                        w.name("success").value(r.success)
                        w.name("format").value(r.format)
                        w.name("observationCount").value(r.observationCount.toLong())
                        w.name("anchorCount").value(r.anchorCount.toLong())
                        w.name("visitCount").value(r.visitCount.toLong())
                        w.name("segmentCount").value(r.segmentCount.toLong())
                        w.name("queryCount").value(r.queryCount.toLong())
                        w.name("matchedCount").value(r.matchedCount.toLong())
                        w.name("appliedClockOffsetSeconds").value(r.appliedClockOffsetSeconds)
                        r.solvedClockOffsetSeconds?.let { w.name("solvedClockOffsetSeconds").value(it) }
                        r.clockOffsetResidualMeters?.let { w.name("clockOffsetResidualMeters").value(it) }
                        w.name("deviceTags").beginArray()
                        for (tag in r.deviceTags) w.value(tag)
                        w.endArray()
                        r.error?.let { w.name("error").value(it) }
                        w.name("estimates").beginArray()
                        for (e in r.estimates) writeEstimate(w, e)
                        w.endArray()
                        w.endObject()
                    }
                    if (snap.trajectorySegments.isNotEmpty()) {
                        w.name("trajectorySegments").beginArray()
                        for (seg in snap.trajectorySegments) {
                            w.beginObject()
                            w.name("start").value(seg.startTimestampMs)
                            w.name("end").value(seg.endTimestampMs)
                            w.name("count").value(seg.pointCount.toLong())
                            if (seg.distanceMeters > 0.0) {
                                w.name("dist").value(seg.distanceMeters)
                            }
                            seg.avgSpeedMps?.let { w.name("spd").value(it) }
                            seg.maxSpeedMps?.let { w.name("maxSpd").value(it) }
                            seg.elevationGainMeters?.let { w.name("eGain").value(it) }
                            seg.elevationLossMeters?.let { w.name("eLoss").value(it) }
                            seg.activityMode?.let { w.name("mode").value(it) }
                            w.name("points").beginArray()
                            for (pt in seg.points) {
                                w.beginArray()
                                w.value(pt.latitude)
                                w.value(pt.longitude)
                                w.value(pt.timestampMs)
                                w.endArray()
                            }
                            w.endArray()
                            w.endObject()
                        }
                        w.endArray()
                    }
                    if (snap.trajectoryVisits.isNotEmpty()) {
                        w.name("trajectoryVisits").beginArray()
                        for (v in snap.trajectoryVisits) {
                            w.beginObject()
                            w.name("start").value(v.startTimestampMs)
                            w.name("end").value(v.endTimestampMs)
                            w.name("lat").value(v.latitude)
                            w.name("lon").value(v.longitude)
                            w.name("acc").value(v.accuracyMeters)
                            w.name("inf").value(v.isInferred)
                            v.placeId?.let { w.name("pid").value(it) }
                            v.placeName?.let { w.name("name").value(it) }
                            v.semanticType?.let { w.name("sem").value(it) }
                            w.endObject()
                        }
                        w.endArray()
                    }
                    if (snap.mapOnlyPins.isNotEmpty()) {
                        w.name("mapOnlyPins").beginArray()
                        for (pin in snap.mapOnlyPins) writeEstimate(w, pin)
                        w.endArray()
                    }
                    w.endObject()
                }
                if (target.isFile) {
                    runCatching { target.copyTo(backup, overwrite = true) }
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }

    private fun writeEstimate(w: JsonWriter, e: EstimatedPhotoLocation) {
        w.beginObject()
        w.name("id").value(e.id)
        w.name("lat").value(e.latitude)
        w.name("lon").value(e.longitude)
        w.name("acc").value(e.accuracyMeters)
        w.name("gap").value(e.nearestGapSeconds)
        w.name("conf").value(e.confidence)
        w.name("src").value(e.source)
        e.altitudeMeters?.let { w.name("alt").value(it) }
        w.endObject()
    }

    private fun readPersistedSessionWithFallback(appCtx: Context): TimelineImportSessionState? {
        val primary = sessionStateFile(appCtx)
        val backup = sessionStateBackupFile(appCtx)
        val candidates = listOf(primary, backup).filter { it.isFile && it.length() > 0L }
        for (file in candidates) {
            val parsed = runCatching { readPersistedSession(appCtx, file) }.getOrNull()
            if (parsed != null) return parsed
        }
        // Even if session_state.json was lost or corrupted, recover any persisted timeline backup file
        // inside filesDir/timeline_session so the user never loses an imported Timeline across updates.
        val recoveredFile = findLatestSessionImportFile(appCtx) ?: return null
        return TimelineImportSessionState(
            fileName = recoveredFile.name,
            cachePath = recoveredFile.absolutePath
        )
    }

    private fun findLatestSessionImportFile(appCtx: Context): File? =
        sessionDir(appCtx).listFiles()
            ?.filter { it.isFile && it.name.startsWith("timeline_import_") && it.length() > 0L }
            ?.maxByOrNull { it.lastModified() }

    private fun resolveRestoredCachePath(appCtx: Context, rawCachePath: String?): String? {
        val dir = sessionDir(appCtx)
        if (!rawCachePath.isNullOrBlank()) {
            val rawFile = File(rawCachePath)
            if (rawFile.isFile) {
                // Migrate legacy imports stored in cacheDir into filesDir/timeline_session so
                // future APK updates or OS cache sweeps cannot delete the Timeline backup.
                val inCacheDir = runCatching {
                    rawFile.canonicalPath.startsWith(appCtx.cacheDir.canonicalPath)
                }.getOrDefault(false)
                if (inCacheDir) {
                    val migrated = File(dir, rawFile.name)
                    if (!migrated.isFile) {
                        runCatching { rawFile.copyTo(migrated, overwrite = true) }
                    }
                    if (migrated.isFile) return migrated.absolutePath
                }
                return rawFile.absolutePath
            }
            // Handle Android data directory prefix shifts (/data/data/... vs /data/user/0/...).
            val relocated = File(dir, rawFile.name)
            if (relocated.isFile) return relocated.absolutePath
        }
        return findLatestSessionImportFile(appCtx)?.absolutePath
    }

    private fun readPersistedSession(appCtx: Context, file: File): TimelineImportSessionState? {
        if (!file.isFile) return null
        var fileName = ""
        var rawCachePath: String? = null
        var sizeWarning: String? = null
        var useFileTime = false
        var allowBoundary = false
        var clockOffsetMinutes: Int? = null
        var selectedDeviceTag: String? = null
        var summary: TimelineBackupSummary? = null
        var report: TrajectoryEstimationReport? = null
        val segments = mutableListOf<ReconstructedTrajectorySegment>()
        val visits = mutableListOf<ReconstructedTimelineVisit>()
        val mapOnlyPins = mutableListOf<EstimatedPhotoLocation>()

        JsonReader(InputStreamReader(BufferedInputStream(file.inputStream(), 64 * 1024), Charsets.UTF_8)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "fileName" -> fileName = readNullableString(r).orEmpty()
                    "cachePath" -> rawCachePath = readNullableString(r)?.ifBlank { null }
                    "sizeWarning" -> sizeWarning = readNullableString(r)?.ifBlank { null }
                    "useFileTime" -> useFileTime = r.nextBoolean()
                    "allowBoundary" -> allowBoundary = r.nextBoolean()
                    "clockOffsetMinutes" -> clockOffsetMinutes = readNullableInt(r)
                    "selectedDeviceTag" -> selectedDeviceTag = readNullableString(r)?.ifBlank { null }
                    "summary" -> summary = if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else readSummary(r)
                    "report" -> report = if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else readReport(r)
                    "trajectorySegments" -> {
                        if (r.peek() == JsonToken.NULL) {
                            r.nextNull()
                        } else {
                            r.beginArray()
                            while (r.hasNext()) {
                                readTrajectorySegment(r)?.let { segments.add(it) }
                            }
                            r.endArray()
                        }
                    }
                    "trajectoryVisits" -> {
                        if (r.peek() == JsonToken.NULL) {
                            r.nextNull()
                        } else {
                            r.beginArray()
                            while (r.hasNext()) {
                                readTrajectoryVisit(r)?.let { visits.add(it) }
                            }
                            r.endArray()
                        }
                    }
                    "mapOnlyPins" -> {
                        if (r.peek() == JsonToken.NULL) {
                            r.nextNull()
                        } else {
                            r.beginArray()
                            while (r.hasNext()) {
                                readEstimate(r)?.let { mapOnlyPins.add(it) }
                            }
                            r.endArray()
                        }
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
        }

        val validCachePath = resolveRestoredCachePath(appCtx, rawCachePath)
        if (validCachePath == null && summary == null && report == null && segments.isEmpty() && visits.isEmpty() && mapOnlyPins.isEmpty()) {
            return null
        }
        return TimelineImportSessionState(
            fileName = fileName,
            cachePath = validCachePath,
            sizeWarning = sizeWarning,
            summary = summary,
            report = report,
            trajectorySegments = segments,
            trajectoryVisits = visits,
            mapOnlyPins = mapOnlyPins,
            useFileTime = useFileTime,
            allowBoundary = allowBoundary,
            clockOffsetMinutes = clockOffsetMinutes,
            selectedDeviceTag = selectedDeviceTag
        )
    }

    private fun readNullableString(r: JsonReader): String? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextString()

    private fun readNullableInt(r: JsonReader): Int? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextInt()

    private fun readNullableLong(r: JsonReader): Long? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextLong()

    private fun readNullableDouble(r: JsonReader): Double? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextDouble()

    private fun readStringList(r: JsonReader): List<String> {
        if (r.peek() == JsonToken.NULL) {
            r.nextNull()
            return emptyList()
        }
        val list = mutableListOf<String>()
        r.beginArray()
        while (r.hasNext()) {
            readNullableString(r)?.let { list.add(it) }
        }
        r.endArray()
        return list
    }

    private fun readSummary(r: JsonReader): TimelineBackupSummary {
        var success = false
        var format = "unknown"
        var rawObservationCount = 0
        var cleanObservationCount = 0
        var visitCount = 0
        var earliestTimestampMs = 0L
        var latestTimestampMs = 0L
        var deviceTags = emptyList<String>()
        var error: String? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "success" -> success = r.nextBoolean()
                "format" -> format = readNullableString(r) ?: "unknown"
                "rawObservationCount" -> rawObservationCount = r.nextInt()
                "cleanObservationCount" -> cleanObservationCount = r.nextInt()
                "visitCount" -> visitCount = r.nextInt()
                "earliestTimestampMs" -> earliestTimestampMs = r.nextLong()
                "latestTimestampMs" -> latestTimestampMs = r.nextLong()
                "deviceTags" -> deviceTags = readStringList(r)
                "error" -> error = readNullableString(r)?.ifBlank { null }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return TimelineBackupSummary(
            success = success,
            format = format,
            rawObservationCount = rawObservationCount,
            cleanObservationCount = cleanObservationCount,
            visitCount = visitCount,
            earliestTimestampMs = earliestTimestampMs,
            latestTimestampMs = latestTimestampMs,
            deviceTags = deviceTags,
            error = error
        )
    }

    private fun readEstimate(r: JsonReader): EstimatedPhotoLocation? {
        var id = ""
        var lat = 0.0
        var lon = 0.0
        var acc = 0.0
        var gap = 0.0
        var conf = ""
        var src = ""
        var alt: Double? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "id" -> id = readNullableString(r).orEmpty()
                "lat" -> lat = r.nextDouble()
                "lon" -> lon = r.nextDouble()
                "acc" -> acc = r.nextDouble()
                "gap" -> gap = r.nextDouble()
                "conf" -> conf = readNullableString(r).orEmpty()
                "src" -> src = readNullableString(r).orEmpty()
                "alt" -> alt = readNullableDouble(r)
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (id.isBlank()) return null
        return EstimatedPhotoLocation(
            id = id,
            latitude = lat,
            longitude = lon,
            accuracyMeters = acc,
            nearestGapSeconds = gap,
            confidence = conf,
            source = src,
            altitudeMeters = alt
        )
    }

    private fun readReport(r: JsonReader): TrajectoryEstimationReport {
        var success = false
        var format = "unknown"
        var observationCount = 0
        var anchorCount = 0
        var visitCount = 0
        var segmentCount = 0
        var queryCount = 0
        var matchedCount = 0
        var appliedClockOffsetSeconds = 0L
        var solvedClockOffsetSeconds: Long? = null
        var clockOffsetResidualMeters: Double? = null
        var deviceTags = emptyList<String>()
        val estimates = mutableListOf<EstimatedPhotoLocation>()
        var error: String? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "success" -> success = r.nextBoolean()
                "format" -> format = readNullableString(r) ?: "unknown"
                "observationCount" -> observationCount = r.nextInt()
                "anchorCount" -> anchorCount = r.nextInt()
                "visitCount" -> visitCount = r.nextInt()
                "segmentCount" -> segmentCount = r.nextInt()
                "queryCount" -> queryCount = r.nextInt()
                "matchedCount" -> matchedCount = r.nextInt()
                "appliedClockOffsetSeconds" -> appliedClockOffsetSeconds = r.nextLong()
                "solvedClockOffsetSeconds" -> solvedClockOffsetSeconds = readNullableLong(r)
                "clockOffsetResidualMeters" -> clockOffsetResidualMeters = readNullableDouble(r)
                "deviceTags" -> deviceTags = readStringList(r)
                "estimates" -> {
                    if (r.peek() == JsonToken.NULL) {
                        r.nextNull()
                    } else {
                        r.beginArray()
                        while (r.hasNext()) {
                            readEstimate(r)?.let { estimates.add(it) }
                        }
                        r.endArray()
                    }
                }
                "error" -> error = readNullableString(r)?.ifBlank { null }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return TrajectoryEstimationReport(
            success = success,
            format = format,
            observationCount = observationCount,
            anchorCount = anchorCount,
            visitCount = visitCount,
            segmentCount = segmentCount,
            queryCount = queryCount,
            matchedCount = matchedCount,
            appliedClockOffsetSeconds = appliedClockOffsetSeconds,
            solvedClockOffsetSeconds = solvedClockOffsetSeconds,
            clockOffsetResidualMeters = clockOffsetResidualMeters,
            deviceTags = deviceTags,
            estimates = estimates,
            error = error
        )
    }

    private fun readTrajectorySegment(r: JsonReader): ReconstructedTrajectorySegment? {
        var start = 0L
        var end = 0L
        var count = -1
        var dist = 0.0
        var spd: Double? = null
        var maxSpd: Double? = null
        var eGain: Double? = null
        var eLoss: Double? = null
        var mode: String? = null
        val pts = mutableListOf<ReconstructedTrajectoryPoint>()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "start" -> start = r.nextLong()
                "end" -> end = r.nextLong()
                "count" -> count = r.nextInt()
                "dist" -> dist = readNullableDouble(r)?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                "spd" -> spd = readNullableDouble(r)?.takeIf { it.isFinite() && it >= 0.0 }
                "maxSpd" -> maxSpd = readNullableDouble(r)?.takeIf { it.isFinite() && it >= 0.0 }
                "eGain" -> eGain = readNullableDouble(r)?.takeIf { it.isFinite() && it >= 0.0 }
                "eLoss" -> eLoss = readNullableDouble(r)?.takeIf { it.isFinite() && it >= 0.0 }
                "mode" -> mode = readNullableString(r)?.ifBlank { null }
                "points" -> {
                    if (r.peek() == JsonToken.NULL) {
                        r.nextNull()
                    } else {
                        r.beginArray()
                        while (r.hasNext()) {
                            r.beginArray()
                            val lat = if (r.hasNext()) r.nextDouble() else 0.0
                            val lon = if (r.hasNext()) r.nextDouble() else 0.0
                            val ts = if (r.hasNext()) r.nextLong() else 0L
                            while (r.hasNext()) r.skipValue()
                            r.endArray()
                            pts.add(ReconstructedTrajectoryPoint(lat, lon, ts))
                        }
                        r.endArray()
                    }
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (pts.isEmpty()) return null
        return ReconstructedTrajectorySegment(
            startTimestampMs = start,
            endTimestampMs = end,
            pointCount = if (count >= 0) count else pts.size,
            points = pts,
            distanceMeters = dist,
            activityMode = mode,
            avgSpeedMps = spd,
            maxSpeedMps = maxSpd,
            elevationGainMeters = eGain,
            elevationLossMeters = eLoss
        )
    }

    private fun readTrajectoryVisit(r: JsonReader): ReconstructedTimelineVisit? {
        var start = 0L
        var end = 0L
        var lat = Double.NaN
        var lon = Double.NaN
        var acc = 35.0
        var inf = false
        var pid: String? = null
        var name: String? = null
        var sem: String? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "start" -> start = r.nextLong()
                "end" -> end = r.nextLong()
                "lat" -> lat = r.nextDouble()
                "lon" -> lon = r.nextDouble()
                "acc" -> acc = readNullableDouble(r)?.takeIf { it.isFinite() && it > 0.0 } ?: 35.0
                "inf" -> inf = r.nextBoolean()
                "pid" -> pid = readNullableString(r)?.ifBlank { null }
                "name" -> name = readNullableString(r)?.ifBlank { null }
                "sem" -> sem = readNullableString(r)?.ifBlank { null }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (!lat.isFinite() || !lon.isFinite() || end <= start) return null
        return ReconstructedTimelineVisit(
            startTimestampMs = start,
            endTimestampMs = end,
            latitude = lat,
            longitude = lon,
            accuracyMeters = acc,
            isInferred = inf,
            placeId = pid,
            placeName = name,
            semanticType = sem
        )
    }

    fun setMapOnlyPins(context: Context, pins: List<EstimatedPhotoLocation>) {
        val appCtx = context.applicationContext
        _state.update { it.copy(mapOnlyPins = pins) }
        scope.launch { persistSession(appCtx) }
    }

    fun removeMapOnlyPins(context: Context, uris: Set<String>) {
        if (uris.isEmpty()) return
        val appCtx = context.applicationContext
        _state.update { it.copy(mapOnlyPins = it.mapOnlyPins.filter { pin -> pin.id !in uris }) }
        scope.launch { persistSession(appCtx) }
    }

    fun clearMapOnlyPins(context: Context) {
        val appCtx = context.applicationContext
        _state.update { it.copy(mapOnlyPins = emptyList()) }
        scope.launch { persistSession(appCtx) }
    }

    fun setError(message: String?) {
        _state.update { it.copy(error = message) }
    }

    fun consumeCompletedApplyEvent() {
        _state.update { it.copy(completedApplyEvent = null) }
    }

    fun consumeCompletedPolylineEvent() {
        _state.update { it.copy(completedPolylineCount = null) }
    }

    fun clearTrajectorySegments(context: Context? = null) {
        polylineJob?.cancel()
        polylineJob = null
        _state.update {
            it.copy(
                isReconstructingPolylines = false,
                trajectorySegments = emptyList(),
                trajectoryVisits = emptyList(),
                completedPolylineCount = null
            )
        }
        context?.applicationContext?.let { appCtx ->
            scope.launch { persistSession(appCtx) }
        }
    }

    fun reconstructPolylines(
        context: Context,
        media: List<MediaItem>
    ) {
        val snapshot = _state.value
        val path = snapshot.cachePath ?: return
        val deviceTag = snapshot.selectedDeviceTag
        val appCtx = context.applicationContext
        polylineJob?.cancel()
        _state.update {
            it.copy(
                isReconstructingPolylines = true,
                error = null,
                statusMessage = "Building trajectory path…"
            )
        }
        polylineJob = scope.launch {
            try {
                val cached = PhotoMapLocationCache.getInstance(appCtx).loadAll()
                val confirmedAnchors = runCatching {
                    UserConfirmedAnchorStore.getInstance(appCtx).loadAllConfirmed()
                }.getOrDefault(emptyList())
                val anchors = TrajectoryLocationEstimator.buildAnchorsFromMediaAndCache(
                    mediaItems = media,
                    cachedLocations = cached,
                    confirmedAnchors = confirmedAnchors
                )
                val effectiveClockOffset = snapshot.clockOffsetMinutes?.let { it * 60L }
                    ?: snapshot.report?.appliedClockOffsetSeconds?.takeIf { it != 0L }
                val polyReport = TrajectoryLocationEstimator.reconstructPolylines(
                    context = appCtx,
                    timelineFilePath = path,
                    anchors = anchors,
                    deviceTag = deviceTag,
                    clockOffsetSeconds = effectiveClockOffset,
                    autoSolveClockOffset = snapshot.clockOffsetMinutes == null
                )
                if (polyReport.success && (polyReport.segments.isNotEmpty() || polyReport.visits.isNotEmpty())) {
                    _state.update {
                        it.copy(
                            isReconstructingPolylines = false,
                            statusMessage = null,
                            trajectorySegments = polyReport.segments,
                            trajectoryVisits = polyReport.visits,
                            completedPolylineCount = polyReport.segmentCount
                        )
                    }
                    persistSession(appCtx)
                } else {
                    _state.update {
                        it.copy(
                            isReconstructingPolylines = false,
                            statusMessage = null,
                            error = polyReport.error ?: "No trajectory path segments found in this backup."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                _state.update { it.copy(isReconstructingPolylines = false, statusMessage = null) }
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isReconstructingPolylines = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to build trajectory path."
                    )
                }
            }
        }
    }

    fun startImportFromUri(
        context: Context,
        uri: Uri,
        media: List<MediaItem>,
        includedFolders: Set<String>? = _state.value.includedFolders
    ) {
        val appCtx = context.applicationContext
        val defaults = TimelineGeotagSettings.ensureLoaded(appCtx)
        val previousCachePath = _state.value.cachePath
        activeJob?.cancel()
        polylineJob?.cancel()
        polylineJob = null

        restoredOnce.set(true)
        _state.value = TimelineImportSessionState(
            fileName = "Timeline.json",
            isLoading = true,
            statusMessage = "Reading backup file…",
            useFileTime = defaults.useFileTimeFallback,
            allowBoundary = defaults.allowBoundaryExtrapolation
        )

        activeJob = scope.launch {
            try {
                runCatching { TrajectoryLocationEstimator.clearPythonParseCache(appCtx) }

                var displayName = "Timeline.json"
                var fileSizeBytes = -1L
                runCatching {
                    appCtx.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                        null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                                displayName = cursor.getString(nameIdx).ifBlank { displayName }
                            }
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                fileSizeBytes = cursor.getLong(sizeIdx)
                            }
                        }
                    }
                }

                val sizeWarning = if (fileSizeBytes > WARN_IMPORT_BYTES) {
                    "Large backup (${fileSizeBytes / (1024 * 1024)} MB)"
                } else null

                if (fileSizeBytes > MAX_IMPORT_BYTES) {
                    _state.update {
                        it.copy(
                            fileName = displayName,
                            isLoading = false,
                            statusMessage = null,
                            sizeWarning = sizeWarning,
                            error = "File is too large (${fileSizeBytes / (1024 * 1024)} MB). Maximum supported size is 250 MB."
                        )
                    }
                    return@launch
                }

                _state.update {
                    it.copy(
                        fileName = displayName,
                        sizeWarning = sizeWarning,
                        statusMessage = "Copying backup…"
                    )
                }

                val ext = when {
                    displayName.endsWith(".gpx", ignoreCase = true) -> "gpx"
                    displayName.endsWith(".zip", ignoreCase = true) -> "zip"
                    else -> "json"
                }
                val outFile = File(sessionDir(appCtx), "timeline_import_${System.currentTimeMillis()}.$ext")
                var copied = 0L
                appCtx.contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { output ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            copied += read
                            if (copied > MAX_IMPORT_BYTES) {
                                outFile.delete()
                                error("File exceeds 250 MB limit.")
                            }
                            output.write(buf, 0, read)
                        }
                    }
                } ?: error("Unable to open the selected file.")

                val path = outFile.absolutePath
                if (!previousCachePath.isNullOrBlank() && previousCachePath != path) {
                    runCatching { File(previousCachePath).delete() }
                }
                _state.update { it.copy(cachePath = path) }
                persistSession(appCtx)

                runEstimationInternal(
                    appCtx = appCtx,
                    path = path,
                    media = media,
                    useFileTime = defaults.useFileTimeFallback,
                    allowBoundary = defaults.allowBoundaryExtrapolation,
                    manualOffsetMinutes = null,
                    deviceTag = null,
                    includedFolders = includedFolders
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to read selected file."
                    )
                }
            }
        }
    }

    fun rerunEstimation(
        context: Context,
        media: List<MediaItem>,
        useFileTime: Boolean = _state.value.useFileTime,
        allowBoundary: Boolean = _state.value.allowBoundary,
        manualOffsetMinutes: Int? = _state.value.clockOffsetMinutes,
        deviceTag: String? = _state.value.selectedDeviceTag,
        includedFolders: Set<String>? = _state.value.includedFolders
    ) {
        val path = _state.value.cachePath ?: return
        val appCtx = context.applicationContext
        activeJob?.cancel()
        _state.update {
            it.copy(
                isLoading = true,
                error = null,
                useFileTime = useFileTime,
                allowBoundary = allowBoundary,
                clockOffsetMinutes = manualOffsetMinutes,
                selectedDeviceTag = deviceTag,
                includedFolders = includedFolders,
                statusMessage = "Inspecting Timeline backup…"
            )
        }
        activeJob = scope.launch {
            try {
                runEstimationInternal(
                    appCtx = appCtx,
                    path = path,
                    media = media,
                    useFileTime = useFileTime,
                    allowBoundary = allowBoundary,
                    manualOffsetMinutes = manualOffsetMinutes,
                    deviceTag = deviceTag,
                    includedFolders = includedFolders
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to read Timeline backup file."
                    )
                }
            }
        }
    }

    private suspend fun runEstimationInternal(
        appCtx: Context,
        path: String,
        media: List<MediaItem>,
        useFileTime: Boolean,
        allowBoundary: Boolean,
        manualOffsetMinutes: Int?,
        deviceTag: String?,
        includedFolders: Set<String>? = null
    ) {
        val isGpx = path.endsWith(".gpx", ignoreCase = true)
        _state.update { it.copy(statusMessage = if (isGpx) "Reading GPX track…" else "Inspecting Timeline backup…") }
        val summary = TrajectoryLocationEstimator.inspectBackup(
            context = appCtx,
            timelineFilePath = path,
            deviceTag = deviceTag
        )
        _state.update { it.copy(summary = summary) }
        if (!summary.success) {
            _state.update {
                it.copy(
                    isLoading = false,
                    statusMessage = null,
                    error = summary.error ?: "Could not parse Google Maps Timeline backup."
                )
            }
            return
        }

        // Journey-first Timeline architecture: reconstruct interactive trips, stops, and visited
        // places immediately without blindly stamping every unlocated photo by timestamp.
        // Photo location inference is handled by AiLocationEstimationManager, which fuses Timeline
        // as one provenance-weighted signal alongside visual, scene, face, OCR, and EXIF evidence.
        _state.update { it.copy(statusMessage = "Building your Journey…") }
        val polyReport = runCatching {
            val cached = PhotoMapLocationCache.getInstance(appCtx).loadAll()
            val confirmedAnchors = runCatching {
                UserConfirmedAnchorStore.getInstance(appCtx).loadAllConfirmed()
            }.getOrDefault(emptyList())
            val anchors = TrajectoryLocationEstimator.buildAnchorsFromMediaAndCache(
                mediaItems = media,
                cachedLocations = cached,
                confirmedAnchors = confirmedAnchors
            )
            val effectiveClockOffset = manualOffsetMinutes?.let { it * 60L }
            TrajectoryLocationEstimator.reconstructPolylines(
                context = appCtx,
                timelineFilePath = path,
                anchors = anchors,
                deviceTag = deviceTag,
                clockOffsetSeconds = effectiveClockOffset,
                autoSolveClockOffset = manualOffsetMinutes == null
            )
        }.getOrNull()

        val autoSegments = if (polyReport != null && polyReport.success) {
            polyReport.segments
        } else {
            emptyList()
        }
        val autoVisits = if (polyReport != null && polyReport.success) {
            polyReport.visits
        } else {
            emptyList()
        }
        val polyError = when {
            polyReport == null -> "Failed to reconstruct Timeline journey."
            !polyReport.success -> polyReport.error ?: "Failed to reconstruct Timeline journey."
            else -> null
        }

        _state.update {
            it.copy(
                isLoading = false,
                statusMessage = null,
                report = null,
                mapOnlyPins = emptyList(),
                trajectorySegments = autoSegments,
                trajectoryVisits = autoVisits,
                error = polyError
            )
        }
        persistSession(appCtx)
        val aiOpts = AiLocationSettingsStore.load(appCtx)
        if (aiOpts.autoSyncTimelineJournalsToVault && (autoSegments.isNotEmpty() || autoVisits.isNotEmpty())) {
            syncJourneyToVault(appCtx)
        }
    }

    /**
     * Materializes each day of the reconstructed Journey into a Markdown journal file in
     * Emre Vault (`journal/timeline/YYYY-MM-DD.md`) and feeds Knowledge Chunking + Graph.
     */
    fun syncJourneyToVault(
        context: Context
    ) {
        val appCtx = context.applicationContext
        val snap = _state.value
        if (snap.trajectoryVisits.isEmpty() && snap.trajectorySegments.isEmpty()) return
        vaultSyncJob?.cancel()
        vaultSyncJob = scope.launch {
            _state.update {
                it.copy(
                    isSyncingVaultJournals = true,
                    vaultJournalStatus = "Syncing daily Journey journals to Vault…"
                )
            }
            try {
                val aiOpts = AiLocationSettingsStore.load(appCtx)
                val summary = TimelineVaultJournalSync.syncActiveTimelineToVault(
                    context = appCtx,
                    pruneMissingDays = aiOpts.pruneStaleTimelineJournalsOnReplace,
                    onProgress = { done, total, dayKey ->
                        if (done == total || done % 10 == 0) {
                            _state.update {
                                it.copy(vaultJournalStatus = "Syncing Vault journals ($done/$total · $dayKey)…")
                            }
                        }
                    }
                )
                _state.update {
                    it.copy(
                        isSyncingVaultJournals = false,
                        vaultJournalStatus = summary.toCompactStatus()
                    )
                }
            } catch (ce: CancellationException) {
                _state.update { it.copy(isSyncingVaultJournals = false) }
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isSyncingVaultJournals = false,
                        vaultJournalStatus = "Vault sync failed: ${t.message ?: "unknown error"}"
                    )
                }
            }
        }
    }

    fun applyEstimates(
        context: Context,
        mediaByUri: Map<String, MediaItem>,
        estimates: List<EstimatedPhotoLocation>,
        maxAccuracyMeters: Double,
        writeMode: MetadataWriteMode,
        targetLabel: String
    ) {
        if (_state.value.isApplying || estimates.isEmpty()) return
        val appCtx = context.applicationContext
        _state.update {
            it.copy(
                isApplying = true,
                error = null,
                statusMessage = "Applying GPS to ${estimates.size} item(s)…"
            )
        }
        applyJob = scope.launch {
            try {
                val applySummary = TrajectoryLocationEstimator.applyEstimatesToMedia(
                    context = appCtx,
                    mediaByUri = mediaByUri,
                    estimates = estimates,
                    maxAccuracyMeters = maxAccuracyMeters,
                    writeMode = writeMode
                )
                val unresolvedCount = applySummary.needsC2paUris.size +
                    applySummary.needsPermissionUris.size +
                    applySummary.failedReasons.size
                val errMsg = if (unresolvedCount > 0) {
                    "$unresolvedCount item(s) could not be written (${applySummary.needsPermissionUris.size} permission, ${applySummary.needsC2paUris.size} C2PA, ${applySummary.failedReasons.size} failed). Adjust target or retry."
                } else null
                _state.update {
                    it.copy(
                        isApplying = false,
                        statusMessage = null,
                        error = errMsg,
                        completedApplyEvent = TimelineApplyCompletedEvent(
                            summary = applySummary,
                            targetLabel = targetLabel
                        )
                    )
                }
            } catch (ce: CancellationException) {
                _state.update { it.copy(isApplying = false, statusMessage = null) }
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isApplying = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to apply estimated locations."
                    )
                }
            }
        }
    }

    fun cancelAndClear(
        context: Context,
        deleteVaultJournals: Boolean = false
    ) {
        val appCtx = context.applicationContext
        val pathToDelete = _state.value.cachePath
        activeJob?.cancel()
        activeJob = null
        polylineJob?.cancel()
        polylineJob = null
        vaultSyncJob?.cancel()
        vaultSyncJob = null
        if (!_state.value.isApplying) {
            _state.value = TimelineImportSessionState()
            scope.launch {
                if (!pathToDelete.isNullOrBlank()) {
                    runCatching { File(pathToDelete).delete() }
                }
                synchronized(persistLock) {
                    runCatching { sessionStateFile(appCtx).delete() }
                    runCatching {
                        sessionDir(appCtx).listFiles()?.forEach { f ->
                            if (f.isFile && (f.name.startsWith("timeline_import_") || f.name.startsWith("session_state."))) {
                                f.delete()
                            }
                        }
                    }
                }
                runCatching { TrajectoryLocationEstimator.clearPythonParseCache(appCtx) }
                if (deleteVaultJournals) {
                    runCatching { TimelineVaultJournalSync.clearSyncedJournals(appCtx) }
                }
                runCatching {
                    val cache = PhotoMapLocationCache.getInstance(appCtx)
                    val timelineUris = cache.loadAll()
                        .filterValues { entry ->
                            entry.isEstimated && !entry.isAiEstimated
                        }
                        .keys
                    if (timelineUris.isNotEmpty()) {
                        cache.deleteBatch(timelineUris)
                    }
                    PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
                }
            }
        }
    }
}
