package com.amresalehin.emre.gallery.map

import com.amresalehin.emre.batchorganizer.BatchGpxEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxTrajectoryAdapterTest {

    private val sampleGpx = """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" creator="EmreTest">
          <trk>
            <trkseg>
              <trkpt lat="22.5200" lon="88.3600"><ele>10.0</ele><time>2026-06-01T10:00:00Z</time></trkpt>
              <trkpt lat="22.5400" lon="88.3800"><ele>20.0</ele><time>2026-06-01T10:10:00Z</time></trkpt>
              <trkpt lat="22.5800" lon="88.4000"><ele>30.0</ele><time>2026-06-01T14:00:00Z</time></trkpt>
              <trkpt lat="22.5900" lon="88.4100"><ele>35.0</ele><time>2026-06-01T14:05:00Z</time></trkpt>
            </trkseg>
          </trk>
        </gpx>
    """.trimIndent()

    @Test
    fun inspectGpxPoints_reportsObservationCountAndDateSpan() {
        val points = BatchGpxEngine.parseXml(sampleGpx)
        val summary = GpxTrajectoryAdapter.inspectGpxPoints(points)

        assertTrue(summary.success)
        assertEquals(GpxTrajectoryAdapter.FORMAT_GPX_TRACK, summary.format)
        assertEquals(4, summary.cleanObservationCount)
        assertEquals(points.first().epochMillis, summary.earliestTimestampMs)
        assertEquals(points.last().epochMillis, summary.latestTimestampMs)
    }

    @Test
    fun inspectGpxPoints_emptyReturnsError() {
        val summary = GpxTrajectoryAdapter.inspectGpxPoints(emptyList())
        assertFalse(summary.success)
        assertEquals(GpxTrajectoryAdapter.FORMAT_GPX_TRACK, summary.format)
    }

    @Test
    fun estimateLocationsFromPoints_interpolatesMidpointAndRespectsBoundaryFlag() {
        val points = BatchGpxEngine.parseXml(sampleGpx)
        val midpointMs = (points[0].epochMillis + points[1].epochMillis) / 2L
        val afterEndMs = points.last().epochMillis + 10 * 60_000L // +10 min after last point

        val strictReport = GpxTrajectoryAdapter.estimateLocationsFromPoints(
            points = points,
            queries = listOf(
                TrajectoryQuery(id = "mid", timestampMs = midpointMs),
                TrajectoryQuery(id = "after", timestampMs = afterEndMs)
            ),
            options = TrajectoryEstimationOptions(allowBoundaryExtrapolation = false)
        )

        assertTrue(strictReport.success)
        assertEquals(1, strictReport.matchedCount)
        val midEst = strictReport.estimates.single()
        assertEquals("mid", midEst.id)
        assertEquals(22.53, midEst.latitude, 0.0005)
        assertEquals(88.37, midEst.longitude, 0.0005)
        assertEquals(15.0, midEst.altitudeMeters ?: 0.0, 0.1)
        assertEquals("gpx_interpolated", midEst.source)

        val extrapolatedReport = GpxTrajectoryAdapter.estimateLocationsFromPoints(
            points = points,
            queries = listOf(
                TrajectoryQuery(id = "mid", timestampMs = midpointMs),
                TrajectoryQuery(id = "after", timestampMs = afterEndMs)
            ),
            options = TrajectoryEstimationOptions(allowBoundaryExtrapolation = true)
        )
        assertEquals(2, extrapolatedReport.matchedCount)
    }

    @Test
    fun reconstructPolylinesFromPoints_splitsAcrossLargeTimeGap() {
        val points = BatchGpxEngine.parseXml(sampleGpx)
        val report = GpxTrajectoryAdapter.reconstructPolylinesFromPoints(
            points = points,
            maxGapSeconds = 3600.0 // 1 hour -> splits 10:10 to 14:00 into 2 segments
        )

        assertTrue(report.success)
        assertEquals(GpxTrajectoryAdapter.FORMAT_GPX_TRACK, report.format)
        assertEquals(2, report.segmentCount)
        assertEquals(2, report.segments[0].pointCount)
        assertEquals(2, report.segments[1].pointCount)
    }
}
