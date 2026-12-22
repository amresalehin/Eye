package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.EstimatedPhotoLocation
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import com.amresalehin.emregallery.data.TrajectoryAnchor
import com.amresalehin.emregallery.data.TrajectoryEstimationOptions
import com.amresalehin.emregallery.data.TrajectoryLocationEstimator
import com.amresalehin.emregallery.data.TrajectoryQuery
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.util.GeoPoint
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrajectoryLocationEstimatorTest {

    private fun sampleMedia(
        id: Long,
        uri: String,
        dateTakenMillis: Long = 1_770_000_000_000L,
        dateModifiedSeconds: Long = 1_770_000_000L
    ) = MediaItem(
        id = id,
        uri = uri,
        name = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = dateModifiedSeconds,
        dateTakenMillis = dateTakenMillis,
        sizeBytes = 1024L,
        width = 4000,
        height = 3000,
        relativePath = "DCIM/Camera",
        isVideo = false,
        dateModifiedSeconds = dateModifiedSeconds
    )

    @Test
    fun serializesQueriesAnchorsAndOptionsCleanly() {
        val queriesJson = TrajectoryLocationEstimator.buildQueriesJson(
            listOf(TrajectoryQuery(id = "content://media/1", timestampMs = 1_770_000_100_000L))
        )
        val qArr = JSONArray(queriesJson)
        assertEquals(1, qArr.length())
        assertEquals("content://media/1", qArr.getJSONObject(0).getString("id"))
        assertEquals(1_770_000_100_000L, qArr.getJSONObject(0).getLong("timestampMs"))

        val anchorsJson = TrajectoryLocationEstimator.buildAnchorsJson(
            listOf(
                TrajectoryAnchor(
                    timestampMs = 1_770_000_000_000L,
                    latitude = 22.5280,
                    longitude = 88.3650,
                    accuracyMeters = 12.0,
                    source = "exif_anchor"
                )
            )
        )
        val aObj = JSONArray(anchorsJson).getJSONObject(0)
        assertEquals(22.5280, aObj.getDouble("lat"), 1e-6)
        assertEquals(88.3650, aObj.getDouble("lon"), 1e-6)
        assertEquals(12.0, aObj.getDouble("accuracyMeters"), 1e-6)

        val opts = JSONObject(
            TrajectoryLocationEstimator.buildOptionsJson(
                TrajectoryEstimationOptions(
                    maxGapSeconds = 3600.0,
                    maxExtrapolationSeconds = 900.0,
                    processNoiseAccelVar = 0.25,
                    maxAccuracyMeters = 500.0
                )
            )
        )
        assertEquals(3600.0, opts.getDouble("maxGapSeconds"), 1e-6)
        assertEquals(500.0, opts.getDouble("maxAccuracyMeters"), 1e-6)
    }

    @Test
    fun parsesBackupSummaryEstimationReportAndPolylines() {
        val summary = TrajectoryLocationEstimator.parseBackupSummary(
            """
            {
              "success": true,
              "format": "android_timeline_json",
              "rawObservationCount": 420,
              "cleanObservationCount": 412,
              "visitCount": 18,
              "earliestTimestampMs": 1700000000000,
              "latestTimestampMs": 1770000000000
            }
            """.trimIndent()
        )
        assertTrue(summary.success)
        assertEquals("android_timeline_json", summary.format)
        assertEquals(412, summary.cleanObservationCount)
        assertEquals(18, summary.visitCount)
        assertNull(summary.error)

        val report = TrajectoryLocationEstimator.parseEstimationReport(
            """
            {
              "success": true,
              "format": "android_timeline_json",
              "observationCount": 412,
              "anchorCount": 5,
              "visitCount": 18,
              "segmentCount": 6,
              "queryCount": 2,
              "matchedCount": 2,
              "estimates": [
                {
                  "id": "content://media/10",
                  "latitude": 22.5281,
                  "longitude": 88.3652,
                  "accuracyMeters": 18.5,
                  "nearestGapSeconds": 45.0,
                  "confidence": "high",
                  "source": "rts_interpolated"
                },
                {
                  "id": "content://media/11",
                  "latitude": 22.5410,
                  "longitude": 88.3700,
                  "accuracyMeters": 620.0,
                  "nearestGapSeconds": 1800.0,
                  "confidence": "low",
                  "source": "rts_interpolated"
                }
              ]
            }
            """.trimIndent()
        )
        assertTrue(report.success)
        assertEquals(2, report.estimates.size)
        assertEquals("high", report.estimates[0].confidence)

        val filtered = TrajectoryLocationEstimator.filterApplicableEstimates(
            estimates = report.estimates,
            maxAccuracyMeters = 250.0
        )
        assertEquals(1, filtered.size)
        assertEquals("content://media/10", filtered[0].id)

        val polylines = TrajectoryLocationEstimator.parsePolylinesReport(
            """
            {
              "success": true,
              "format": "takeout_records_json",
              "segmentCount": 1,
              "segments": [
                {
                  "startTimestampMs": 1770000000000,
                  "endTimestampMs": 1770000600000,
                  "pointCount": 2,
                  "points": [
                    {"lat": 22.5280, "lon": 88.3650, "timestampMs": 1770000000000},
                    {"lat": 22.5330, "lon": 88.3650, "timestampMs": 1770000600000}
                  ]
                }
              ]
            }
            """.trimIndent()
        )
        assertTrue(polylines.success)
        assertEquals(1, polylines.segments.size)
        assertEquals(2, polylines.segments[0].points.size)
    }

    @Test
    fun splitsMediaIntoExifAnchorsAndUnlocatedQueriesIgnoringNullIsland() {
        val located = sampleMedia(1L, "content://media/1", dateTakenMillis = 1_770_000_000_000L)
        val unlocated = sampleMedia(2L, "content://media/2", dateTakenMillis = 1_770_000_060_000L)
        val nullIsland = sampleMedia(3L, "content://media/3", dateTakenMillis = 1_770_000_120_000L)

        val cache = mapOf(
            located.uri to PhotoMapLocationCache.CachedLocation(GeoPoint(22.5280, 88.3650)),
            unlocated.uri to PhotoMapLocationCache.CachedLocation(null),
            nullIsland.uri to PhotoMapLocationCache.CachedLocation(GeoPoint(0.0, 0.0))
        )

        val anchors = TrajectoryLocationEstimator.buildAnchorsFromMediaAndCache(
            listOf(located, unlocated, nullIsland),
            cache
        )
        assertEquals(1, anchors.size)
        assertEquals(22.5280, anchors[0].latitude, 1e-6)

        val queries = TrajectoryLocationEstimator.buildQueriesForUnlocatedMedia(
            listOf(located, unlocated, nullIsland),
            cache
        )
        assertEquals(2, queries.size)
        assertEquals(listOf("content://media/2", "content://media/3"), queries.map { it.id })
    }

    @Test
    fun handlesMalformedJsonGracefully() {
        val summary = TrajectoryLocationEstimator.parseBackupSummary("{not-valid-json")
        assertFalse(summary.success)
        assertTrue(!summary.error.isNullOrBlank())

        val report = TrajectoryLocationEstimator.parseEstimationReport("not-json")
        assertFalse(report.success)
        assertTrue(report.estimates.isEmpty())
    }

    @Test
    fun captureTimestampIgnoresFileTimeUnlessExplicitlyAllowed() {
        val downloadWithoutExif = sampleMedia(
            id = 99L,
            uri = "content://media/99",
            dateTakenMillis = 0L,
            dateModifiedSeconds = 1_770_000_500L
        )
        assertNull(
            TrajectoryLocationEstimator.resolveCaptureTimestampMs(
                downloadWithoutExif,
                allowFileTimeFallback = false
            )
        )
        assertEquals(
            1_770_000_500_000L,
            TrajectoryLocationEstimator.resolveCaptureTimestampMs(
                downloadWithoutExif,
                allowFileTimeFallback = true
            )
        )
    }

    @Test
    fun estimatedCachedLocationsAreExcludedFromExifAnchors() {
        val realItem = sampleMedia(10L, "content://media/10", dateTakenMillis = 1_770_000_000_000L)
        val estimatedItem = sampleMedia(11L, "content://media/11", dateTakenMillis = 1_770_000_060_000L)
        val cache = mapOf(
            realItem.uri to PhotoMapLocationCache.CachedLocation(
                point = GeoPoint(22.5280, 88.3650),
                source = PhotoMapLocationCache.SOURCE_EXIF,
                accuracyMeters = 8.0
            ),
            estimatedItem.uri to PhotoMapLocationCache.CachedLocation(
                point = GeoPoint(22.5300, 88.3650),
                source = "estimated_visit_lock",
                accuracyMeters = 120.0
            )
        )
        val anchors = TrajectoryLocationEstimator.buildAnchorsFromMediaAndCache(
            listOf(realItem, estimatedItem),
            cache
        )
        assertEquals(1, anchors.size)
        assertEquals(8.0, anchors[0].accuracyMeters, 1e-6)
    }
}
