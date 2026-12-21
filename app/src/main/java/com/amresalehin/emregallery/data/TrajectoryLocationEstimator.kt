package com.amresalehin.emregallery.data

import android.content.Context
import com.amresalehin.emregallery.metadata.MetadataEditPatch
import com.amresalehin.emregallery.metadata.MetadataUndoStore
import com.amresalehin.emregallery.metadata.MetadataWriteEngine
import com.amresalehin.emregallery.metadata.MetadataWriteMode
import com.amresalehin.emregallery.metadata.MetadataWriteOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.io.File

/**
 * Summary metadata returned when inspecting a Google Maps Timeline JSON backup
 * (`Timeline.json`, iOS `location-history.json`, Takeout `Records.json`, or legacy Semantic History).
 */
data class TimelineBackupSummary(
    val success: Boolean,
    val format: String = "unknown",
    val rawObservationCount: Int = 0,
    val cleanObservationCount: Int = 0,
    val visitCount: Int = 0,
    val earliestTimestampMs: Long = 0L,
    val latestTimestampMs: Long = 0L,
    val error: String? = null
)

/**
 * Known GPS anchor observation (e.g. an already geotagged photo from [PhotoMapLocationCache])
 * fused alongside sparse Google Maps Timeline points during RTS Kalman smoothing.
 */
data class TrajectoryAnchor(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double = 15.0,
    val source: String = "exif_anchor"
)

/**
 * Timestamp query for an unlocated media item whose coordinates should be estimated.
 */
data class TrajectoryQuery(
    val id: String,
    val timestampMs: Long
)

/**
 * Tuning parameters for the 4-state Constant-Velocity heteroscedastic RTS Kalman smoother.
 */
data class TrajectoryEstimationOptions(
    val maxGapSeconds: Double = 7200.0,
    val maxExtrapolationSeconds: Double = 1800.0,
    val processNoiseAccelVar: Double = 0.05,
    val maxAccuracyMeters: Double = 1500.0
)

/**
 * Estimated geographic coordinate for a single media item.
 */
data class EstimatedPhotoLocation(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val nearestGapSeconds: Double,
    val confidence: String,
    val source: String
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)
}

/**
 * Result of running trajectory reconstruction & timestamp estimation over a set of queries.
 */
data class TrajectoryEstimationReport(
    val success: Boolean,
    val format: String = "unknown",
    val observationCount: Int = 0,
    val anchorCount: Int = 0,
    val visitCount: Int = 0,
    val segmentCount: Int = 0,
    val queryCount: Int = 0,
    val matchedCount: Int = 0,
    val estimates: List<EstimatedPhotoLocation> = emptyList(),
    val error: String? = null
)

/**
 * Single point on a reconstructed, RDP-simplified trajectory polyline.
 */
data class ReconstructedTrajectoryPoint(
    val latitude: Double,
    val longitude: Double,
    val timestampMs: Long
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)
}

/**
 * Continuous smoothed trajectory segment suitable for rendering as an osmdroid Polyline.
 */
data class ReconstructedTrajectorySegment(
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val pointCount: Int,
    val points: List<ReconstructedTrajectoryPoint>
)

/**
 * Result of reconstructing simplified trajectory polylines from a Timeline backup.
 */
data class TrajectoryPolylinesReport(
    val success: Boolean,
    val format: String = "unknown",
    val segmentCount: Int = 0,
    val segments: List<ReconstructedTrajectorySegment> = emptyList(),
    val error: String? = null
)

/**
 * Aggregate result of writing estimated GPS coordinates back into media metadata via [MetadataWriteEngine].
 */
data class TrajectoryBatchApplySummary(
    val batchId: String,
    val appliedCount: Int,
    val skippedLowConfidenceCount: Int,
    val skippedMissingMediaCount: Int,
    val needsPermissionUris: List<String>,
    val needsC2paUris: List<String>,
    val failedReasons: Map<String, String>
)

/**
 * Chaquopy bridge + batch EXIF integration for `trajectory_reconstructor.py`.
 *
 * Combines Google Maps Timeline JSON backups with existing geotagged media anchors from
 * [PhotoMapLocationCache] to reconstruct continuous trajectories via a pure-Python
 * heteroscedastic RTS Kalman smoother and backfill missing photo/video GPS metadata.
 */
object TrajectoryLocationEstimator {

    private const val PYTHON_MODULE = "trajectory_reconstructor"
    private const val MIN_VALID_EPOCH_MS = 946_684_800_000L // 2000-01-01T00:00:00Z

    /**
     * Resolves the best capture timestamp in epoch milliseconds for [item], or `null`
     * if no plausible timestamp is available.
     */
    fun resolveCaptureTimestampMs(item: MediaItem): Long? {
        val candidates = listOfNotNull(
            item.dateTakenMillis.takeIf { it >= MIN_VALID_EPOCH_MS },
            item.mediaStoreDateTakenMillis?.takeIf { it >= MIN_VALID_EPOCH_MS },
            (item.dateModifiedSeconds * 1000L).takeIf { it >= MIN_VALID_EPOCH_MS },
            (item.dateAddedSeconds * 1000L).takeIf { it >= MIN_VALID_EPOCH_MS }
        )
        return candidates.firstOrNull()
    }

    /**
     * Extracts high-accuracy EXIF GPS anchors from media items that already have cached coordinates.
     */
    fun buildAnchorsFromMediaAndCache(
        mediaItems: Collection<MediaItem>,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
        defaultAccuracyMeters: Double = 15.0
    ): List<TrajectoryAnchor> {
        val anchors = ArrayList<TrajectoryAnchor>()
        for (item in mediaItems) {
            val point = cachedLocations[item.uri]?.point ?: continue
            val lat = point.latitude
            val lon = point.longitude
            if (!lat.isFinite() || !lon.isFinite()) continue
            if (lat == 0.0 && lon == 0.0) continue
            val ts = resolveCaptureTimestampMs(item) ?: continue
            anchors.add(
                TrajectoryAnchor(
                    timestampMs = ts,
                    latitude = lat,
                    longitude = lon,
                    accuracyMeters = defaultAccuracyMeters,
                    source = "exif_anchor"
                )
            )
        }
        anchors.sortBy { it.timestampMs }
        return anchors
    }

    /**
     * Builds timestamp queries for media items that do not currently have a cached GPS location.
     */
    fun buildQueriesForUnlocatedMedia(
        mediaItems: Collection<MediaItem>,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>
    ): List<TrajectoryQuery> {
        val queries = ArrayList<TrajectoryQuery>()
        for (item in mediaItems) {
            val existing = cachedLocations[item.uri]?.point
            if (existing != null && !(existing.latitude == 0.0 && existing.longitude == 0.0)) {
                continue
            }
            val ts = resolveCaptureTimestampMs(item) ?: continue
            queries.add(TrajectoryQuery(id = item.uri, timestampMs = ts))
        }
        queries.sortBy { it.timestampMs }
        return queries
    }

    /**
     * Filters estimated locations by [maxAccuracyMeters] and optional [allowedConfidenceLevels].
     */
    fun filterApplicableEstimates(
        estimates: List<EstimatedPhotoLocation>,
        maxAccuracyMeters: Double = 250.0,
        allowedConfidenceLevels: Set<String> = setOf("high", "medium", "low")
    ): List<EstimatedPhotoLocation> =
        estimates.filter { est ->
            est.accuracyMeters.isFinite() &&
                est.accuracyMeters <= maxAccuracyMeters &&
                est.confidence in allowedConfidenceLevels
        }

    fun buildQueriesJson(queries: List<TrajectoryQuery>): String {
        val array = JSONArray()
        for (q in queries) {
            array.put(
                JSONObject()
                    .put("id", q.id)
                    .put("timestampMs", q.timestampMs)
            )
        }
        return array.toString()
    }

    fun buildAnchorsJson(anchors: List<TrajectoryAnchor>): String {
        val array = JSONArray()
        for (a in anchors) {
            array.put(
                JSONObject()
                    .put("timestampMs", a.timestampMs)
                    .put("lat", a.latitude)
                    .put("lon", a.longitude)
                    .put("accuracyMeters", a.accuracyMeters)
                    .put("source", a.source)
            )
        }
        return array.toString()
    }

    fun buildOptionsJson(options: TrajectoryEstimationOptions): String =
        JSONObject()
            .put("maxGapSeconds", options.maxGapSeconds)
            .put("maxExtrapolationSeconds", options.maxExtrapolationSeconds)
            .put("processNoiseAccelVar", options.processNoiseAccelVar)
            .put("maxAccuracyMeters", options.maxAccuracyMeters)
            .toString()

    fun parseBackupSummary(rawJson: String): TimelineBackupSummary {
        return runCatching {
            val obj = JSONObject(rawJson)
            TimelineBackupSummary(
                success = obj.optBoolean("success", false),
                format = obj.optString("format", "unknown"),
                rawObservationCount = obj.optInt("rawObservationCount", 0),
                cleanObservationCount = obj.optInt("cleanObservationCount", 0),
                visitCount = obj.optInt("visitCount", 0),
                earliestTimestampMs = obj.optLong("earliestTimestampMs", 0L),
                latestTimestampMs = obj.optLong("latestTimestampMs", 0L),
                error = obj.optString("error", "").takeIf { it.isNotEmpty() }
            )
        }.getOrElse { err ->
            TimelineBackupSummary(
                success = false,
                error = err.message ?: "Failed to parse backup summary JSON."
            )
        }
    }

    fun parseEstimationReport(rawJson: String): TrajectoryEstimationReport {
        return runCatching {
            val obj = JSONObject(rawJson)
            val estArr = obj.optJSONArray("estimates")
            val estimates = ArrayList<EstimatedPhotoLocation>(estArr?.length() ?: 0)
            if (estArr != null) {
                for (i in 0 until estArr.length()) {
                    val item = estArr.optJSONObject(i) ?: continue
                    val id = item.optString("id", "")
                    if (id.isEmpty()) continue
                    val lat = item.optDouble("latitude", Double.NaN)
                    val lon = item.optDouble("longitude", Double.NaN)
                    if (!lat.isFinite() || !lon.isFinite()) continue
                    estimates.add(
                        EstimatedPhotoLocation(
                            id = id,
                            latitude = lat,
                            longitude = lon,
                            accuracyMeters = item.optDouble("accuracyMeters", 9999.0),
                            nearestGapSeconds = item.optDouble("nearestGapSeconds", 0.0),
                            confidence = item.optString("confidence", "low"),
                            source = item.optString("source", "rts_interpolated")
                        )
                    )
                }
            }
            TrajectoryEstimationReport(
                success = obj.optBoolean("success", false),
                format = obj.optString("format", "unknown"),
                observationCount = obj.optInt("observationCount", 0),
                anchorCount = obj.optInt("anchorCount", 0),
                visitCount = obj.optInt("visitCount", 0),
                segmentCount = obj.optInt("segmentCount", 0),
                queryCount = obj.optInt("queryCount", 0),
                matchedCount = obj.optInt("matchedCount", estimates.size),
                estimates = estimates,
                error = obj.optString("error", "").takeIf { it.isNotEmpty() }
            )
        }.getOrElse { err ->
            TrajectoryEstimationReport(
                success = false,
                error = err.message ?: "Failed to parse estimation report JSON."
            )
        }
    }

    fun parsePolylinesReport(rawJson: String): TrajectoryPolylinesReport {
        return runCatching {
            val obj = JSONObject(rawJson)
            val segArr = obj.optJSONArray("segments")
            val segments = ArrayList<ReconstructedTrajectorySegment>(segArr?.length() ?: 0)
            if (segArr != null) {
                for (i in 0 until segArr.length()) {
                    val segObj = segArr.optJSONObject(i) ?: continue
                    val ptsArr = segObj.optJSONArray("points")
                    val points = ArrayList<ReconstructedTrajectoryPoint>(ptsArr?.length() ?: 0)
                    if (ptsArr != null) {
                        for (j in 0 until ptsArr.length()) {
                            val pt = ptsArr.optJSONObject(j) ?: continue
                            val lat = pt.optDouble("lat", Double.NaN)
                            val lon = pt.optDouble("lon", Double.NaN)
                            if (!lat.isFinite() || !lon.isFinite()) continue
                            points.add(
                                ReconstructedTrajectoryPoint(
                                    latitude = lat,
                                    longitude = lon,
                                    timestampMs = pt.optLong("timestampMs", 0L)
                                )
                            )
                        }
                    }
                    segments.add(
                        ReconstructedTrajectorySegment(
                            startTimestampMs = segObj.optLong("startTimestampMs", 0L),
                            endTimestampMs = segObj.optLong("endTimestampMs", 0L),
                            pointCount = segObj.optInt("pointCount", points.size),
                            points = points
                        )
                    )
                }
            }
            TrajectoryPolylinesReport(
                success = obj.optBoolean("success", false),
                format = obj.optString("format", "unknown"),
                segmentCount = obj.optInt("segmentCount", segments.size),
                segments = segments,
                error = obj.optString("error", "").takeIf { it.isNotEmpty() }
            )
        }.getOrElse { err ->
            TrajectoryPolylinesReport(
                success = false,
                error = err.message ?: "Failed to parse trajectory polylines JSON."
            )
        }
    }

    private fun ensurePythonStarted(context: Context): String? {
        return runCatching {
            if (!PythonRuntimeBridge.start(context)) {
                "Embedded Python runtime is unavailable in this build."
            } else {
                null
            }
        }.getOrElse { err ->
            err.message ?: "Failed to initialize embedded Python runtime."
        }
    }

    /**
     * Inspects a local Google Maps Timeline JSON backup file without running smoothing.
     */
    suspend fun inspectBackup(
        context: Context,
        timelineFilePath: String
    ): TimelineBackupSummary = withContext(Dispatchers.IO) {
        val file = File(timelineFilePath)
        if (!file.isFile || !file.canRead()) {
            return@withContext TimelineBackupSummary(
                success = false,
                error = "Timeline JSON file is missing or unreadable: $timelineFilePath"
            )
        }
        val pyError = ensurePythonStarted(context)
        if (pyError != null) {
            return@withContext TimelineBackupSummary(success = false, error = pyError)
        }
        runCatching {
            val raw = PythonRuntimeBridge.callModule(
                PYTHON_MODULE,
                "inspect_timeline_json",
                file.absolutePath
            )
            parseBackupSummary(raw)
        }.getOrElse { err ->
            TimelineBackupSummary(
                success = false,
                error = err.message ?: "Failed to inspect Timeline JSON backup."
            )
        }
    }

    /**
     * Estimates locations for arbitrary [queries] using [timelineFilePath] and optional [anchors].
     */
    suspend fun estimateLocationsForQueries(
        context: Context,
        timelineFilePath: String,
        queries: List<TrajectoryQuery>,
        anchors: List<TrajectoryAnchor> = emptyList(),
        options: TrajectoryEstimationOptions = TrajectoryEstimationOptions()
    ): TrajectoryEstimationReport = withContext(Dispatchers.IO) {
        if (queries.isEmpty()) {
            return@withContext TrajectoryEstimationReport(
                success = true,
                queryCount = 0,
                matchedCount = 0,
                estimates = emptyList()
            )
        }
        val file = File(timelineFilePath)
        if (!file.isFile || !file.canRead()) {
            return@withContext TrajectoryEstimationReport(
                success = false,
                queryCount = queries.size,
                error = "Timeline JSON file is missing or unreadable: $timelineFilePath"
            )
        }
        val pyError = ensurePythonStarted(context)
        if (pyError != null) {
            return@withContext TrajectoryEstimationReport(
                success = false,
                queryCount = queries.size,
                error = pyError
            )
        }
        runCatching {
            val raw = PythonRuntimeBridge.callModule(
                PYTHON_MODULE,
                "estimate_locations_for_timestamps",
                file.absolutePath,
                buildQueriesJson(queries),
                buildAnchorsJson(anchors),
                buildOptionsJson(options)
            )
            parseEstimationReport(raw)
        }.getOrElse { err ->
            TrajectoryEstimationReport(
                success = false,
                queryCount = queries.size,
                error = err.message ?: "Failed to estimate locations from Timeline backup."
            )
        }
    }

    /**
     * Automatically loads [PhotoMapLocationCache], treats existing geotagged media in [mediaItems]
     * as high-precision EXIF anchors, and estimates locations for all unlocated items in [mediaItems].
     */
    suspend fun estimateMissingMediaLocations(
        context: Context,
        timelineFilePath: String,
        mediaItems: Collection<MediaItem>,
        options: TrajectoryEstimationOptions = TrajectoryEstimationOptions(),
        extraAnchors: List<TrajectoryAnchor> = emptyList()
    ): TrajectoryEstimationReport = withContext(Dispatchers.IO) {
        val cached = PhotoMapLocationCache.getInstance(context).loadAll()
        val queries = buildQueriesForUnlocatedMedia(mediaItems, cached)
        if (queries.isEmpty()) {
            return@withContext TrajectoryEstimationReport(
                success = true,
                queryCount = 0,
                matchedCount = 0,
                estimates = emptyList()
            )
        }
        val exifAnchors = buildAnchorsFromMediaAndCache(mediaItems, cached)
        val combinedAnchors = if (extraAnchors.isEmpty()) {
            exifAnchors
        } else {
            (exifAnchors + extraAnchors).sortedBy { it.timestampMs }
        }
        estimateLocationsForQueries(
            context = context,
            timelineFilePath = timelineFilePath,
            queries = queries,
            anchors = combinedAnchors,
            options = options
        )
    }

    /**
     * Reconstructs smoothed, RDP-simplified trajectory polylines for Map View rendering.
     */
    suspend fun reconstructPolylines(
        context: Context,
        timelineFilePath: String,
        startTimestampMs: Long = 0L,
        endTimestampMs: Long = 0L,
        anchors: List<TrajectoryAnchor> = emptyList(),
        simplifyEpsilonMeters: Double = 15.0,
        maxGapSeconds: Double = 7200.0
    ): TrajectoryPolylinesReport = withContext(Dispatchers.IO) {
        val file = File(timelineFilePath)
        if (!file.isFile || !file.canRead()) {
            return@withContext TrajectoryPolylinesReport(
                success = false,
                error = "Timeline JSON file is missing or unreadable: $timelineFilePath"
            )
        }
        val pyError = ensurePythonStarted(context)
        if (pyError != null) {
            return@withContext TrajectoryPolylinesReport(success = false, error = pyError)
        }
        runCatching {
            val raw = PythonRuntimeBridge.callModule(
                PYTHON_MODULE,
                "reconstruct_trajectory_polylines",
                file.absolutePath,
                startTimestampMs,
                endTimestampMs,
                buildAnchorsJson(anchors),
                simplifyEpsilonMeters,
                maxGapSeconds
            )
            parsePolylinesReport(raw)
        }.getOrElse { err ->
            TrajectoryPolylinesReport(
                success = false,
                error = err.message ?: "Failed to reconstruct trajectory polylines."
            )
        }
    }

    /**
     * Writes estimated coordinates back into media files/sidecars via [MetadataWriteEngine],
     * grouping the entire batch under a single [MetadataUndoStore] `batchId` so the user
     * can revert all inferred GPS tags in one tap.
     */
    suspend fun applyEstimatesToMedia(
        context: Context,
        mediaByUri: Map<String, MediaItem>,
        estimates: List<EstimatedPhotoLocation>,
        maxAccuracyMeters: Double = 250.0,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        batchSummary: String = "Apply Timeline trajectory GPS estimates"
    ): TrajectoryBatchApplySummary = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        var appliedCount = 0
        var skippedLowConfidenceCount = 0
        var skippedMissingMediaCount = 0
        val needsPermissionUris = ArrayList<String>()
        val needsC2paUris = ArrayList<String>()
        val failedReasons = LinkedHashMap<String, String>()

        for (estimate in estimates) {
            if (!estimate.accuracyMeters.isFinite() || estimate.accuracyMeters > maxAccuracyMeters) {
                skippedLowConfidenceCount++
                continue
            }
            val item = mediaByUri[estimate.id]
            if (item == null) {
                skippedMissingMediaCount++
                continue
            }
            val patch = MetadataEditPatch(
                setLatitude = estimate.latitude,
                setLongitude = estimate.longitude,
                writeMode = writeMode
            )
            when (
                val outcome = MetadataWriteEngine.applyEdit(
                    context = context,
                    item = item,
                    patch = patch,
                    batchId = batchId,
                    batchSummary = batchSummary,
                    recordUndo = true
                )
            ) {
                is MetadataWriteOutcome.Success -> appliedCount++
                is MetadataWriteOutcome.NeedsScopedStoragePermission -> {
                    needsPermissionUris.addAll(outcome.mediaUris)
                }
                is MetadataWriteOutcome.NeedsC2paConfirmation -> {
                    needsC2paUris.add(outcome.mediaUri)
                }
                is MetadataWriteOutcome.Failure -> {
                    failedReasons[outcome.mediaUri] = outcome.reason
                }
            }
        }

        TrajectoryBatchApplySummary(
            batchId = batchId,
            appliedCount = appliedCount,
            skippedLowConfidenceCount = skippedLowConfidenceCount,
            skippedMissingMediaCount = skippedMissingMediaCount,
            needsPermissionUris = needsPermissionUris.distinct(),
            needsC2paUris = needsC2paUris.distinct(),
            failedReasons = failedReasons
        )
    }
}
