package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * GPX track parser, timestamp-to-trackpoint linear interpolation, and batch GPX geotagging.
 */
internal object ExifToolGpxGeotagger {

    fun parseGpxTrack(gpxXml: String): List<ExifToolEngine.GpxTrackPoint> {
        if (gpxXml.isBlank()) return emptyList()
        val points = ArrayList<ExifToolEngine.GpxTrackPoint>()
        runCatching {
            val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
            val parser = factory.newPullParser()
            parser.setInput(StringReader(gpxXml))

            var inPoint = false
            var lat: Double? = null
            var lon: Double? = null
            var ele: Double? = null
            var timeMs: Long? = null
            var activeTag = ""

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name.orEmpty().lowercase(Locale.ROOT).substringAfter(':')
                        activeTag = name
                        if (name == "trkpt" || name == "wpt" || name == "rtept") {
                            inPoint = true
                            lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                            lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                            ele = null
                            timeMs = null
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inPoint) {
                            val text = parser.text?.trim().orEmpty()
                            if (text.isNotEmpty()) {
                                when (activeTag) {
                                    "ele" -> ele = text.toDoubleOrNull()
                                    "time" -> timeMs = parseIsoTimestamp(text)
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name.orEmpty().lowercase(Locale.ROOT).substringAfter(':')
                        if (name == "trkpt" || name == "wpt" || name == "rtept") {
                            val la = lat
                            val lo = lon
                            val ts = timeMs
                            if (la != null && lo != null && ts != null && la.isFinite() && lo.isFinite()) {
                                points.add(ExifToolEngine.GpxTrackPoint(la, lo, ele, ts))
                            }
                            inPoint = false
                        }
                        activeTag = ""
                    }
                }
                event = parser.next()
            }
        }
        return points.sortedBy { it.timeMillis }
    }

    private fun parseIsoTimestamp(iso: String): Long? {
        return runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()
            ?: runCatching {
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.parse(iso, Instant::from).toEpochMilli()
            }.getOrNull()
    }

    /**
     * Interpolates a [GpxTrackPoint] for [photoTimeMillis] along a sorted [track] within [maxGapSeconds].
     */
    fun matchTimestampToGpx(
        photoTimeMillis: Long,
        track: List<ExifToolEngine.GpxTrackPoint>,
        maxGapSeconds: Long = 3600L,
        clockOffsetSeconds: Long = 0L
    ): Pair<ExifToolEngine.GpxTrackPoint, Long>? {
        if (track.isEmpty() || photoTimeMillis <= 0L) return null
        val targetMs = photoTimeMillis + clockOffsetSeconds * 1000L
        val maxGapMs = maxGapSeconds.coerceAtLeast(1L) * 1000L

        var idx = track.binarySearchBy(targetMs) { it.timeMillis }
        if (idx >= 0) {
            return track[idx] to 0L
        }
        val insertPos = -(idx + 1)
        val before = track.getOrNull(insertPos - 1)
        val after = track.getOrNull(insertPos)

        if (before != null && after != null) {
            val span = after.timeMillis - before.timeMillis
            val distBefore = abs(targetMs - before.timeMillis)
            val distAfter = abs(after.timeMillis - targetMs)
            val nearestDist = minOf(distBefore, distAfter)
            if (nearestDist > maxGapMs) return null
            if (span <= 0L) return before to (nearestDist / 1000L)
            val t = (targetMs - before.timeMillis).toDouble() / span.toDouble()
            val interpLat = before.latitude + (after.latitude - before.latitude) * t
            val interpLon = before.longitude + (after.longitude - before.longitude) * t
            val interpEle = if (before.elevationMeters != null && after.elevationMeters != null) {
                before.elevationMeters + (after.elevationMeters - before.elevationMeters) * t
            } else {
                before.elevationMeters ?: after.elevationMeters
            }
            return ExifToolEngine.GpxTrackPoint(interpLat, interpLon, interpEle, targetMs) to (nearestDist / 1000L)
        }

        val nearest = before ?: after ?: return null
        val dist = abs(targetMs - nearest.timeMillis)
        return if (dist <= maxGapMs) nearest to (dist / 1000L) else null
    }

    suspend fun applyGpxGeotag(
        context: Context,
        items: List<MediaItem>,
        track: List<ExifToolEngine.GpxTrackPoint>,
        maxGapSeconds: Long = 3600L,
        clockOffsetSeconds: Long = 0L,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "GPX Geotag (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { idx, item ->
            val fastTs = item.mediaStoreDateTakenMillis?.takeIf { it >= 946_684_800_000L }
                ?: item.dateTakenMillis.takeIf { it >= 946_684_800_000L }
            val ts = fastTs
                ?: UnifiedMetadataExtractor.extract(context, item, includeAllTags = false).captureDateMillis
                ?: 0L
            val match = matchTimestampToGpx(ts, track, maxGapSeconds, clockOffsetSeconds)
            if (match != null) {
                val pt = match.first
                val patch = MetadataEditPatch(
                    setLatitude = pt.latitude,
                    setLongitude = pt.longitude,
                    setAltitudeMeters = pt.elevationMeters,
                    writeMode = writeMode
                )
                when (val out = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true)) {
                    is MetadataWriteOutcome.Success -> ok++
                    is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                    is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                    is MetadataWriteOutcome.Failure -> fail++
                }
            }
            onProgress?.invoke(idx + 1, items.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, items.size, ok, fail, c2pa, needsPerm, summary)
    }
}
