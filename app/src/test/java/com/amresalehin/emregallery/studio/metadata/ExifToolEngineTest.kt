package com.amresalehin.emregallery.studio.metadata

import com.amresalehin.emregallery.core.catalog.MediaItem
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExifToolEngineTest {

    @Test
    fun parseCommandHandlesEditorialCameraExposureAndRawTags() {
        val plan = ExifToolEngine.parseCommand(
            """exiftool -Artist="Amre Salehin" -Copyright="© 2026 Amre" -Make=Fujifilm -Model="X-T5" -ISO=800 -FNumber=1.4 -ExposureTime=1/250 -XMP:Rating=5 -XMP:Subject+=kolkata,street -CustomExifTag="Hello" -Software="""
        )
        assertTrue(plan.isValid)
        assertTrue(plan.warnings.isEmpty())
        assertEquals("Amre Salehin", plan.patch.author)
        assertEquals("© 2026 Amre", plan.patch.copyright)
        assertEquals("Fujifilm", plan.patch.make)
        assertEquals("X-T5", plan.patch.model)
        assertEquals(800, plan.patch.iso)
        assertEquals(1.4, plan.patch.aperture!!, 0.001)
        assertEquals(0.004, plan.patch.shutterSeconds!!, 0.0001)
        assertEquals(5, plan.patch.rating)
        assertEquals(listOf("kolkata", "street"), plan.patch.keywordsAdd)
        assertEquals("Hello", plan.patch.rawExifTags["CustomExifTag"])
        assertEquals("", plan.patch.software)
    }

    @Test
    fun parseCommandHandlesStripWithPreservationAndDateShifts() {
        val stripPlan = ExifToolEngine.parseCommand("-all= -TagsFromFile @ -Orientation -Copyright")
        assertTrue(stripPlan.isValid)
        assertTrue(stripPlan.patch.stripAllMetadata)
        assertTrue(stripPlan.patch.preserveOrientationOnStrip)
        assertTrue(stripPlan.patch.preserveCopyrightOnStrip)

        val shiftPlan = ExifToolEngine.parseCommand("-AllDates+=0:0:1 5:30:0 -gps:all=")
        assertTrue(shiftPlan.isValid)
        assertTrue(shiftPlan.patch.clearGps)
        val expectedShiftMs = ((24L + 5L) * 60L + 30L) * 60_000L
        assertEquals(expectedShiftMs, shiftPlan.patch.shiftCaptureDateMillis)

        val negShiftPlan = ExifToolEngine.parseCommand("-DateTimeOriginal-=2h 15m")
        assertEquals(-(2L * 60L + 15L) * 60_000L, negShiftPlan.patch.shiftCaptureDateMillis)
    }

    @Test
    fun parseCommandHandlesFilenameAndFileModifyDateDirectives() {
        val fnPlan = ExifToolEngine.parseCommand("-DateTimeOriginal<Filename")
        assertTrue(fnPlan.isValid)
        assertTrue(fnPlan.parseDateFromFilename)

        val mtimePlan = ExifToolEngine.parseCommand("-FileModifyDate<DateTimeOriginal")
        assertTrue(mtimePlan.isValid)
        assertTrue(mtimePlan.patch.syncFileMtimeToExif)

        val revPlan = ExifToolEngine.parseCommand("-DateTimeOriginal<FileModifyDate")
        assertTrue(revPlan.isValid)
        assertTrue(revPlan.patch.syncExifFromFileMtime)
    }

    @Test
    fun parseDateFromFilenameSupportsCommonCameraPatterns() {
        val ts1 = ExifToolEngine.parseDateFromFilename("IMG_20240512_183045.jpg")
        assertNotNull(ts1)
        assertTrue(ExifToolEngine.formatExifDate(ts1!!).startsWith("2024:05:12 18:30:45"))

        val ts2 = ExifToolEngine.parseDateFromFilename("VID-20240512-WA0001.mp4")
        assertNotNull(ts2)
        assertTrue(ExifToolEngine.formatExifDate(ts2!!).startsWith("2024:05:12"))

        val ts3 = ExifToolEngine.parseDateFromFilename("2026-12-16 09.15.20.png")
        assertNotNull(ts3)
        assertTrue(ExifToolEngine.formatExifDate(ts3!!).startsWith("2026:12:16 09:15:20"))

        assertNull(ExifToolEngine.parseDateFromFilename("random_wallpaper.jpg"))
    }

    @Test
    fun gpxTrackParserAndLinearInterpolationWorkCorrectly() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <trk><trkseg>
                <trkpt lat="22.5000" lon="88.3000"><ele>10.0</ele><time>2026-12-16T10:00:00Z</time></trkpt>
                <trkpt lat="22.6000" lon="88.4000"><ele>20.0</ele><time>2026-12-16T10:10:00Z</time></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()

        val track = ExifToolEngine.parseGpxTrack(gpx)
        assertEquals(2, track.size)

        val midpoint = Instant.parse("2026-12-16T10:05:00Z").toEpochMilli()
        val match = ExifToolEngine.matchTimestampToGpx(midpoint, track, maxGapSeconds = 600L)
        assertNotNull(match)
        assertEquals(22.55, match!!.first.latitude, 0.0001)
        assertEquals(88.35, match.first.longitude, 0.0001)
        assertEquals(15.0, match.first.elevationMeters!!, 0.01)

        val tooFar = Instant.parse("2026-12-16T14:00:00Z").toEpochMilli()
        assertNull(ExifToolEngine.matchTimestampToGpx(tooFar, track, maxGapSeconds = 600L))
    }

    @Test
    fun jsonAndCsvExportsProduceValidOutput() {
        val item = MediaItem(
            id = 1L,
            uri = "content://media/external/images/media/1",
            name = "IMG_001.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = 1700000000L,
            dateTakenMillis = 1700000000000L,
            sizeBytes = 2048000L,
            width = 4000,
            height = 3000,
            relativePath = "DCIM/Camera/",
            isVideo = false
        )
        val meta = UnifiedMediaMetadata(
            mediaUri = item.uri,
            make = "Fujifilm",
            model = "X-T5",
            title = "Howrah, \"Sunset\"",
            author = "Amre Salehin",
            latitude = 22.5851,
            longitude = 88.3468,
            keywords = listOf("kolkata", "sunset")
        )

        val json = ExifToolEngine.exportMetadataToJson(listOf(item to meta), includeGroupNames = true)
        val arr = JSONArray(json)
        assertEquals(1, arr.length())
        val obj = arr.getJSONObject(0)
        assertEquals("DCIM/Camera/IMG_001.jpg", obj.getString("SourceFile"))
        assertEquals("Fujifilm", obj.getString("EXIF:Make"))

        val csv = ExifToolEngine.exportMetadataToCsv(listOf(item to meta))
        assertTrue(csv.contains("SourceFile,FileName"))
        assertTrue(csv.contains("\"Howrah, \"\"Sunset\"\"\""))
        assertTrue(csv.contains("kolkata; sunset"))
    }

    @Test
    fun xmpCodecRoundTripsCustomProperties() {
        val xml = XmpCodec.serializeXmp(
            title = "Custom Test",
            customProperties = mapOf(
                "photoshop:Headline" to "Monsoon Evening",
                "emre:Project" to "Archive2026"
            )
        )
        val parsed = XmpCodec.parseXmp(xml)
        assertTrue(parsed.present)
        assertEquals("Custom Test", parsed.title)
        assertEquals("Monsoon Evening", parsed.rawProperties["photoshop:Headline"])
        assertEquals("Archive2026", parsed.rawProperties["emre:Project"])
    }
}
