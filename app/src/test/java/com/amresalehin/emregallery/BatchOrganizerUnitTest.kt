package com.amresalehin.emregallery

import com.amresalehin.emregallery.batchorganizer.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatchOrganizerUnitTest {

    @Test
    fun filenameDateParser_handlesWhatsAppPixelTelegramUnixAndCustom() {
        val utc = TimeZone.getTimeZone("UTC")

        val wa = BatchFilenameDateParser.parse("IMG-20240512-WA0005.jpg", timeZone = utc)
        assertNotNull(wa)
        assertEquals("WhatsApp", wa!!.matchedPattern)

        val pxl = BatchFilenameDateParser.parse("PXL_20240512_143022123.jpg", timeZone = utc)
        assertNotNull(pxl)
        assertTrue(pxl!!.hasTimeComponent)
        val cal = Calendar.getInstance(utc).apply { timeInMillis = pxl.epochMillis }
        assertEquals(2024, cal.get(Calendar.YEAR))
        assertEquals(Calendar.MAY, cal.get(Calendar.MONTH))
        assertEquals(12, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(14, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, cal.get(Calendar.MINUTE))
        assertEquals(22, cal.get(Calendar.SECOND))

        val tg = BatchFilenameDateParser.parse("photo_2024-05-12_14-30-22.jpg", timeZone = utc)
        assertNotNull(tg)
        assertEquals("YYYY-MM-DD HH:MM:SS", tg!!.matchedPattern)

        val unixMs = BatchFilenameDateParser.parse("export_1715524222000.png", timeZone = utc)
        assertNotNull(unixMs)
        assertEquals(1715524222000L, unixMs!!.epochMillis)

        val custom = BatchFilenameDateParser.parse(
            fileName = "TRIP_12-05-2024_0930.jpg",
            customRegex = """TRIP_(\d{2}-\d{2}-\d{4}_\d{4})""",
            customDateFormat = "dd-MM-yyyy_HHmm",
            timeZone = utc
        )
        assertNotNull(custom)
        assertTrue(custom!!.matchedPattern.startsWith("Custom"))
    }

    @Test
    fun gpxEngine_interpolatesAndHandlesMissingAltitude() {
        val gpxXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <trk><trkseg>
                <trkpt lat="22.5726" lon="88.3639">
                  <time>2026-05-01T10:00:00Z</time>
                </trkpt>
                <trkpt lat="22.5826" lon="88.3739">
                  <ele>14.0</ele>
                  <time>2026-05-01T10:10:00Z</time>
                </trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()

        val points = BatchGpxEngine.parseXml(gpxXml)
        assertEquals(2, points.size)
        assertNull(points[0].altitudeMeters)
        assertEquals(14.0, points[1].altitudeMeters!!, 0.001)

        val midMillis = BatchGpxEngine.parseIso8601Millis("2026-05-01T10:05:00Z")!!
        val matched = BatchGpxEngine.matchTimestamp(points, midMillis, maxTimeGapSeconds = 600L, interpolate = true)
        assertNotNull(matched)
        assertTrue(matched!!.interpolated)
        assertEquals(22.5776, matched.latitude, 0.0001)
        assertEquals(88.3689, matched.longitude, 0.0001)
        assertEquals(14.0, matched.altitudeMeters!!, 0.001)

        // Outside max time gap returns null
        val farMillis = BatchGpxEngine.parseIso8601Millis("2026-05-01T14:00:00Z")!!
        assertNull(BatchGpxEngine.matchTimestamp(points, farMillis, maxTimeGapSeconds = 600L))
    }

    @Test
    fun renameFormatter_appliesTokensRegexCaseAndSingleQuotes() {
        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc).apply {
            clear()
            set(2026, Calendar.DECEMBER, 23, 9, 15, 46)
        }
        val meta = BatchFileMetadata(
            captureDateMillis = cal.timeInMillis,
            make = "Google",
            model = "Pixel 9 Pro",
            city = "Kolkata",
            country = "India",
            iso = 200
        )

        val renamed = BatchOrganizerEngine.formatRenameTarget(
            originalName = "IMG_001.JPG",
            parentFolderName = "Camera",
            fileLastModifiedMillis = cal.timeInMillis,
            metadata = meta,
            config = BatchRenameConfig(
                formatTemplate = "{DT:'PIC_'yyyyMMdd_HHmmss}_{MODEL}_{CITY}_{COUNTER}",
                findText = "\\s+",
                replaceText = "_",
                useRegex = true,
                counterPadDigits = 3,
                caseTransform = RenameCaseTransform.ORIGINAL,
                extensionCase = RenameCaseTransform.LOWERCASE
            ),
            counterValue = 7,
            timeZone = utc
        )
        assertEquals("PIC_20261223_091546_Pixel_9_Pro_Kolkata_007.jpg", renamed)
    }

    @Test
    fun folderFormatter_buildsNestedPathsAndFallback() {
        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc).apply {
            clear()
            set(2026, Calendar.AUGUST, 15, 12, 0, 0)
        }
        val meta = BatchFileMetadata(
            captureDateMillis = cal.timeInMillis,
            country = "India",
            city = "Kolkata"
        )
        val byDate = BatchOrganizerEngine.formatFolderPath(
            template = "{YYYY}/{YYYY-MM}",
            originalName = "a.jpg",
            parentFolderName = "DCIM",
            fileLastModifiedMillis = cal.timeInMillis,
            metadata = meta,
            fallbackFolder = "Unsorted",
            timeZone = utc
        )
        assertEquals("2026/2026-08", byDate)

        val byLocation = BatchOrganizerEngine.formatFolderPath(
            template = "{COUNTRY}/{CITY}",
            originalName = "a.jpg",
            parentFolderName = "DCIM",
            fileLastModifiedMillis = cal.timeInMillis,
            metadata = meta,
            fallbackFolder = "No Location",
            timeZone = utc
        )
        assertEquals("India/Kolkata", byLocation)

        val missingLoc = BatchOrganizerEngine.formatFolderPath(
            template = "{COUNTRY}/{CITY}",
            originalName = "a.jpg",
            parentFolderName = "DCIM",
            fileLastModifiedMillis = cal.timeInMillis,
            metadata = BatchFileMetadata(),
            fallbackFolder = "No Location",
            timeZone = utc
        )
        assertEquals("No Location", missingLoc)
    }

    @Test
    fun exifConditionEvaluator_matchesAllOperators() {
        val meta = BatchFileMetadata(
            make = "SONY",
            model = "ILCE-7M4",
            iso = 1600,
            latitude = 22.57,
            longitude = 88.36,
            hasThumbnail = false
        )
        assertTrue(
            BatchOrganizerEngine.matchesExifConditions(
                meta,
                listOf(
                    ExifCondition(ExifField.MAKE, ExifConditionOperator.EQUALS, "sony"),
                    ExifCondition(ExifField.MODEL, ExifConditionOperator.CONTAINS, "7M4"),
                    ExifCondition(ExifField.ISO, ExifConditionOperator.GREATER_THAN, "800"),
                    ExifCondition(ExifField.GPS, ExifConditionOperator.EXISTS, ""),
                    ExifCondition(ExifField.HAS_THUMBNAIL, ExifConditionOperator.MISSING, "")
                )
            )
        )
        assertFalse(
            BatchOrganizerEngine.matchesExifConditions(
                meta,
                listOf(ExifCondition(ExifField.ISO, ExifConditionOperator.LESS_THAN, "400"))
            )
        )
    }

    @Test
    fun thumbnailInjector_insertsValidApp1Ifd1IntoMinimalJpeg() {
        // Minimal valid JPEG: SOI (FFD8) + SOS (FFDA) + EOI (FFD9)
        val minimalJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val fakeThumb = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())

        val patched = BatchExifThumbnailInjector.injectThumbnailIntoJpegBytes(minimalJpeg, fakeThumb)
        assertNotNull(patched)
        assertEquals(0xFF.toByte(), patched!![0])
        assertEquals(0xD8.toByte(), patched[1])
        assertEquals(0xFF.toByte(), patched[2])
        assertEquals(0xE1.toByte(), patched[3])
        // Verify "Exif\0\0" marker at offset 6
        assertEquals('E'.code.toByte(), patched[6])
        assertEquals('x'.code.toByte(), patched[7])
        assertEquals('i'.code.toByte(), patched[8])
        assertEquals('f'.code.toByte(), patched[9])
    }

    @Test
    fun storeSerialization_roundTripsPresetsWorkflowsAndWatchers() {
        val preset = BatchPreset(
            id = "p1",
            name = "SMB Videos",
            actionType = BatchActionType.MOVE_COPY,
            sourceFolders = listOf("/storage/emulated/0/DCIM/Camera"),
            filter = BatchFileFilter(
                mediaScope = BatchMediaScope.VIDEOS,
                excludeKeywords = listOf("draft"),
                exifConditions = listOf(ExifCondition(ExifField.MAKE, ExifConditionOperator.EXISTS))
            ),
            moveConfig = BatchMoveConfig(
                destinationType = DestinationStorageType.SMB_REMOTE,
                smbRemoteName = "nas_smb",
                smbRemotePath = "Backup/Videos",
                deleteEmptyFolders = true
            )
        )
        val presetsBack = BatchOrganizerStore.parsePresets(BatchOrganizerStore.serializePresets(listOf(preset)))
        assertEquals(1, presetsBack.size)
        assertEquals("nas_smb", presetsBack[0].moveConfig.smbRemoteName)
        assertTrue(presetsBack[0].moveConfig.deleteEmptyFolders)
        assertEquals(BatchMediaScope.VIDEOS, presetsBack[0].filter.mediaScope)

        val wf = BatchWorkflow(
            id = "w1",
            name = "Nightly Cleanup",
            presetIds = listOf("p1"),
            schedule = WorkflowSchedule(
                mode = WorkflowScheduleMode.WEEKLY,
                daysOfWeek = setOf(2, 4, 6),
                hourOfDay = 3,
                minute = 30,
                requireWifi = true
            )
        )
        val wfsBack = BatchOrganizerStore.parseWorkflows(BatchOrganizerStore.serializeWorkflows(listOf(wf)))
        assertEquals(1, wfsBack.size)
        assertEquals(setOf(2, 4, 6), wfsBack[0].schedule.daysOfWeek)
        assertTrue(wfsBack[0].schedule.requireWifi)

        val watcher = FolderAutomationRule(
            id = "r1",
            name = "Camera Auto-Rename",
            watchFolderPath = "/storage/emulated/0/DCIM/Camera",
            presetId = "p1",
            settleDelaySeconds = 8
        )
        val watchersBack = BatchOrganizerStore.parseWatchers(BatchOrganizerStore.serializeWatchers(listOf(watcher)))
        assertEquals(1, watchersBack.size)
        assertEquals(8, watchersBack[0].settleDelaySeconds)
    }

    @Test
    fun needsExifExtraction_skipsExifForFastPathPresets() {
        val fastRename = BatchPreset(
            name = "Fast Rename",
            actionType = BatchActionType.RENAME,
            renameConfig = BatchRenameConfig(
                formatTemplate = "{NAME}_{COUNTER}",
                sortOrder = BatchSortOrder.NAME_ASC
            )
        )
        assertFalse(BatchOrganizerEngine.needsExifExtraction(fastRename))

        val fastMove = BatchPreset(
            name = "Fast Move",
            actionType = BatchActionType.MOVE_COPY
        )
        assertFalse(BatchOrganizerEngine.needsExifExtraction(fastMove))

        val fastOptimize = BatchPreset(
            name = "Fast WebP",
            actionType = BatchActionType.OPTIMIZE_IMAGES
        )
        assertFalse(BatchOrganizerEngine.needsExifExtraction(fastOptimize))

        val exifRename = fastRename.copy(
            renameConfig = fastRename.renameConfig.copy(formatTemplate = "{YYYY}_{MODEL}_{COUNTER}")
        )
        assertTrue(BatchOrganizerEngine.needsExifExtraction(exifRename))

        val conditionalMove = fastMove.copy(
            filter = BatchFileFilter(
                exifConditions = listOf(ExifCondition(ExifField.MODEL, ExifConditionOperator.CONTAINS, "Pixel"))
            )
        )
        assertTrue(BatchOrganizerEngine.needsExifExtraction(conditionalMove))
    }

    @Test
    fun parseIsoModTimeMillis_parsesUtcAndOffsetFormats() {
        val utc = BatchOrganizerEngine.parseIsoModTimeMillis("2026-10-15T14:22:01.123456Z")
        val offset = BatchOrganizerEngine.parseIsoModTimeMillis("2026-10-15T19:52:01+05:30")
        assertTrue(utc > 0L)
        assertEquals(utc, offset)
        assertEquals(0L, BatchOrganizerEngine.parseIsoModTimeMillis(""))
    }
}
