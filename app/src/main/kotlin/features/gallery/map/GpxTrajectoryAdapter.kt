package com.amresalehin.emre.gallery.map

import com.amresalehin.emre.batchorganizer.BatchGpxEngine
import java.io.File
import kotlin.math.abs

/**
 * Pure-Kotlin GPX adapter for [TrajectoryLocationEstimator] and [TimelineImportManager].
 *
 * Allows `.gpx` tracks (`<trkpt>`, `<wpt>`, `<rtept>`) to be imported directly from the
 * Photo Map screen with instant timestamp matching, linear interpolation, clock-offset
 * correction, live track polyline rendering, and Map-only / EXIF / XMP geotagging —
 * without requiring the Python runtime.
 */
object GpxTrajectoryAdapter {

    const val FORMAT_GPX_TRACK = "gpx_track"
    private const val MAX_POINTS_PER_POLYLINE_SEGMENT = 1_500
    private const val ENDPOINT_TOLERANCE_MS = 60_000L

    fun isGpxFile(file: File): Boolean {
        if (!file.isFile || !file.canRead()) return false
        if (file.extension.equals("gpx", ignoreCase = true)) return true
        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(512)
                val read = input.read(buf)
                if (read <= 0) return@use false
                val head = String(buf, 0, read, Charsets.UTF_8)
                head.contains("<gpx", ignoreCase = true)
            }
        }.getOrDefault(false)
    }

    fun inspectGpxBackup(file: File): TimelineBackupSummary {
        val points = runCatching { BatchGpxEngine.parseFile(file) }.getOrDefault(emptyList())
        return inspectGpxPoints(points)
    }

    fun inspectGpxPoints(points: List<BatchGpxEngine.GpxPoint>): TimelineBackupSummary {
        if (points.isEmpty()) {
            return TimelineBackupSummary(
                success = false,
                format = FORMAT_GPX_TRACK,
                error = "No timestamped GPS track points (<trkpt>, <wpt>, or <rtept>) found in GPX file."
            )
        }
        val sorted = points.sortedBy { it.epochMillis }
        return TimelineBackupSummary(
            success = true,
            format = FORMAT_GPX_TRACK,
            rawObservationCount = sorted.size,
            cleanObservationCount = sorted.size,
            visitCount = 0,
            earliestTimestampMs = sorted.first().epochMillis,
            latestTimestampMs = sorted.last().epochMillis,
            deviceTags = emptyList()
        )
    }

    fun estimateLocationsFromGpx(
        file: File,
        queries: List<TrajectoryQuery>,
        anchors: List<TrajectoryAnchor> = emptyList(),
        options: TrajectoryEstimationOptions = TrajectoryEstimationOptions()
    ): TrajectoryEstimationReport {
        val points = runCatching { BatchGpxEngine.parseFile(file) }.getOrDefault(emptyList())
        return estimateLocationsFromPoints(
            points = points,
            queries = queries,
            anchors = anchors,
            options = options
        )
    }

    fun estimateLocationsFromPoints(
        points: List<BatchGpxEngine.GpxPoint>,
        queries: List<TrajectoryQuery>,
        anchors: List<TrajectoryAnchor> = emptyList(),
        options: TrajectoryEstimationOptions = TrajectoryEstimationOptions()
    ): TrajectoryEstimationReport {
        if (points.isEmpty()) {
            return TrajectoryEstimationReport(
                success = false,
                format = FORMAT_GPX_TRACK,
                queryCount = queries.size,
                anchorCount = anchors.size,
                error = "No timestamped GPS track points found in GPX file."
            )
        }

        val sorted = points.sortedBy { it.epochMillis }
        val maxGapSec = options.maxGapSeconds.toLong().coerceAtLeast(1L)
        val maxExtrapMs = options.maxExtrapolationSeconds.toLong().coerceAtLeast(0L) * 1_000L
        val clockOffsetSec = options.clockOffsetSeconds ?: 0L
        val earliestMs = sorted.first().epochMillis
        val latestMs = sorted.last().epochMillis
        val segmentCount = countSegments(sorted, maxGapSec * 1_000L)

        val estimates = ArrayList<EstimatedPhotoLocation>(queries.size)
        for (query in queries) {
            val targetMs = query.timestampMs + (clockOffsetSec * 1_000L)
            val outsideBounds = targetMs < earliestMs || targetMs > latestMs
            if (outsideBounds) {
                val boundaryDistMs = if (targetMs < earliestMs) earliestMs - targetMs else targetMs - latestMs
                val allowedBoundaryMs = if (options.allowBoundaryExtrapolation) maxExtrapMs else ENDPOINT_TOLERANCE_MS
                if (boundaryDistMs > allowedBoundaryMs) continue
            }

            val match = BatchGpxEngine.matchTimestamp(
                points = sorted,
                photoEpochMillis = query.timestampMs,
                maxTimeGapSeconds = maxGapSec,
                cameraTimezoneOffsetSeconds = clockOffsetSec,
                interpolate = true
            ) ?: continue

            val (accuracyMeters, confidence) = calibrateConfidence(
                deltaSeconds = match.timeDeltaSeconds,
                interpolated = match.interpolated,
                outsideBounds = outsideBounds
            )
            if (accuracyMeters > options.maxAccuracyMeters) continue

            estimates += EstimatedPhotoLocation(
                id = query.id,
                latitude = match.latitude,
                longitude = match.longitude,
                accuracyMeters = accuracyMeters,
                nearestGapSeconds = match.timeDeltaSeconds.toDouble(),
                confidence = confidence,
                source = if (match.interpolated) "gpx_interpolated" else "gpx_nearest",
                altitudeMeters = match.altitudeMeters
            )
        }

        return TrajectoryEstimationReport(
            success = true,
            format = FORMAT_GPX_TRACK,
            observationCount = sorted.size,
            anchorCount = anchors.size,
            visitCount = 0,
            segmentCount = segmentCount,
            queryCount = queries.size,
            matchedCount = estimates.size,
            appliedClockOffsetSeconds = clockOffsetSec,
            solvedClockOffsetSeconds = null,
            clockOffsetResidualMeters = null,
            deviceTags = emptyList(),
            estimates = estimates
        )
    }

    fun reconstructGpxPolylines(
        file: File,
        startTimestampMs: Long = 0L,
        endTimestampMs: Long = 0L,
        maxGapSeconds: Double = 7200.0
    ): TrajectoryPolylinesReport {
        val points = runCatching { BatchGpxEngine.parseFile(file) }.getOrDefault(emptyList())
        return reconstructPolylinesFromPoints(
            points = points,
            startTimestampMs = startTimestampMs,
            endTimestampMs = endTimestampMs,
            maxGapSeconds = maxGapSeconds
        )
    }

    fun reconstructPolylinesFromPoints(
        points: List<BatchGpxEngine.GpxPoint>,
        startTimestampMs: Long = 0L,
        endTimestampMs: Long = 0L,
        maxGapSeconds: Double = 7200.0
    ): TrajectoryPolylinesReport {
        if (points.isEmpty()) {
            return TrajectoryPolylinesReport(
                success = false,
                format = FORMAT_GPX_TRACK,
                error = "No timestamped GPS track points found in GPX file."
            )
        }

        val filtered = points
            .asSequence()
            .filter { p ->
                (startTimestampMs <= 0L || p.epochMillis >= startTimestampMs) &&
                    (endTimestampMs <= 0L || p.epochMillis <= endTimestampMs)
            }
            .sortedBy { it.epochMillis }
            .toList()

        if (filtered.isEmpty()) {
            return TrajectoryPolylinesReport(
                success = true,
                format = FORMAT_GPX_TRACK,
                segmentCount = 0,
                segments = emptyList()
            )
        }

        val maxGapMs = (maxGapSeconds.coerceAtLeast(60.0) * 1_000.0).toLong()
        val rawSegments = ArrayList<MutableList<BatchGpxEngine.GpxPoint>>()
        var current = mutableListOf(filtered.first())
        for (i in 1 until filtered.size) {
            val prev = filtered[i - 1]
            val pt = filtered[i]
            if (pt.epochMillis - prev.epochMillis > maxGapMs) {
                rawSegments += current
                current = mutableListOf(pt)
            } else {
                current += pt
            }
        }
        rawSegments += current

        val segments = rawSegments.mapNotNull { seg ->
            if (seg.size < 2) return@mapNotNull null
            val sampled = downsampleSegment(seg, MAX_POINTS_PER_POLYLINE_SEGMENT)
            ReconstructedTrajectorySegment(
                startTimestampMs = sampled.first().epochMillis,
                endTimestampMs = sampled.last().epochMillis,
                pointCount = sampled.size,
                points = sampled.map {
                    ReconstructedTrajectoryPoint(
                        latitude = it.latitude,
                        longitude = it.longitude,
                        timestampMs = it.epochMillis
                    )
                }
            )
        }

        return TrajectoryPolylinesReport(
            success = true,
            format = FORMAT_GPX_TRACK,
            segmentCount = segments.size,
            segments = segments
        )
    }

    private fun countSegments(sorted: List<BatchGpxEngine.GpxPoint>, maxGapMs: Long): Int {
        if (sorted.isEmpty()) return 0
        var count = 1
        for (i in 1 until sorted.size) {
            if (abs(sorted[i].epochMillis - sorted[i - 1].epochMillis) > maxGapMs) {
                count++
            }
        }
        return count
    }

    private fun calibrateConfidence(
        deltaSeconds: Long,
        interpolated: Boolean,
        outsideBounds: Boolean
    ): Pair<Double, String> {
        if (outsideBounds) {
            return when {
                deltaSeconds <= 60L -> 35.0 to "high"
                deltaSeconds <= 600L -> 150.0 to "medium"
                else -> 500.0 to "low"
            }
        }
        return when {
            deltaSeconds <= 120L -> (if (interpolated) 15.0 else 10.0) to "high"
            deltaSeconds <= 900L -> (if (interpolated) 60.0 else 120.0) to "medium"
            else -> 400.0 to "low"
        }
    }

    private fun downsampleSegment(
        points: List<BatchGpxEngine.GpxPoint>,
        maxCount: Int
    ): List<BatchGpxEngine.GpxPoint> {
        if (points.size <= maxCount) return points
        val out = ArrayList<BatchGpxEngine.GpxPoint>(maxCount)
        val step = (points.size - 1).toDouble() / (maxCount - 1).toDouble()
        for (i in 0 until maxCount - 1) {
            out += points[(i * step).toInt().coerceIn(0, points.lastIndex)]
        }
        out += points.last()
        return out
    }
}
