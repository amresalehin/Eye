package com.amresalehin.emregallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.datefixer.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DateFixerUnitTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DateFixerStore.resetForTests()
    }

    @Test
    fun filenameParser_handlesCameraWhatsAppSnapchatIsoUnixAndCustom() {
        val cfg = FilenameParseConfig(multiFormatMode = true, timeZoneId = "UTC")

        val pxl = DateFixerFilenameParser.parse("PXL_20240512_143022123.jpg", cfg)
        assertNotNull(pxl)
        assertTrue(pxl!!.hasTimeComponent)
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = pxl.epochMillis }
        assertEquals(2024, cal.get(Calendar.YEAR))
        assertEquals(Calendar.MAY, cal.get(Calendar.MONTH))
        assertEquals(12, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(14, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, cal.get(Calendar.MINUTE))
        assertEquals(22, cal.get(Calendar.SECOND))

        val wa1 = DateFixerFilenameParser.parse("IMG-20240512-WA0001.jpg", cfg)
        val wa5 = DateFixerFilenameParser.parse("IMG-20240512-WA0005.jpg", cfg)
        assertNotNull(wa1)
        assertNotNull(wa5)
        assertEquals(DateSourceKind.WHATSAPP, wa1!!.sourceKind)
        assertTrue("WhatsApp sequence must preserve order", wa5!!.epochMillis > wa1.epochMillis)

        val snap = DateFixerFilenameParser.parse("Snapchat-20240512_183045.mp4", cfg)
        assertNotNull(snap)
        assertEquals("Snapchat", snap!!.patternName)

        val tg = DateFixerFilenameParser.parse("photo_2024-05-12_14-30-22.jpg", cfg)
        assertNotNull(tg)
        assertEquals("YYYY-MM-DD HH:MM:SS", tg!!.patternName)

        val unixMs = DateFixerFilenameParser.parse("export_1715524222000.png", cfg)
        assertNotNull(unixMs)
        assertEquals(1715524222000L, unixMs!!.epochMillis)

        val autoRegex = DateFixerFilenameParser.buildRegexFromDateFormat("dd-MM-yyyy_HHmm")
        val customCfg = FilenameParseConfig(
            customRegex = autoRegex,
            customDateFormat = "dd-MM-yyyy_HHmm",
            timeZoneId = "UTC"
        )
        val custom = DateFixerFilenameParser.parse("TRIP_12-05-2024_0930.jpg", customCfg)
        assertNotNull(custom)
        assertTrue(custom!!.hasTimeComponent)
    }

    @Test
    fun utcConversion_computesExactUtcFromExifOffsetAndGps() {
        // 2024:05:12 14:30:00 +05:30 => 2024-05-12 09:00:00 UTC
        val utcMs = DateFixerMetadataEngine.parseExifWithExplicitOffset("2024:05:12 14:30:00", "+05:30")
        assertNotNull(utcMs)
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMs!! }
        assertEquals(2024, cal.get(Calendar.YEAR))
        assertEquals(Calendar.MAY, cal.get(Calendar.MONTH))
        assertEquals(12, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(9, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))

        val gpsMs = DateFixerMetadataEngine.parseGpsUtc("2024:05:12", "09:00:00")
        assertEquals(utcMs, gpsMs)
    }

    @Test
    fun pdfCreationDate_parsesStandardPdfHeader() {
        val dir = createTempDirForTest("pdf")
        val pdf = File(dir, "statement.pdf")
        pdf.writeText("%PDF-1.4\n1 0 obj\n<< /CreationDate (D:20240512143022+05'30') >>\nendobj\n")
        val parsed = DateFixerMetadataEngine.readPdfCreationDate(pdf)
        assertNotNull(parsed)
        assertEquals(DateSourceKind.PDF, parsed!!.sourceKind)
    }

    @Test
    fun scanFiles_respectsTypeAndIncludeExcludeFilters() {
        val dir = createTempDirForTest("filters")
        File(dir, "IMG_20240512_100000.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "Screenshot_2024-05-12-10-00-00.png").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "clip.mp4").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "doc.pdf").writeBytes(byteArrayOf(1, 2, 3))
        val thumbs = File(dir, ".thumbnails").apply { mkdirs() }
        File(thumbs, "thumb.jpg").writeBytes(byteArrayOf(1, 2, 3))

        val filtered = DateFixerEngine.scanFiles(
            paths = listOf(dir.absolutePath),
            filter = DateFixerFilterConfig(
                includeImages = true,
                includeVideos = false,
                includePdfs = true,
                excludePattern = "Screenshot*"
            )
        )
        val names = filtered.map { it.name }.toSet()
        assertEquals(setOf("IMG_20240512_100000.jpg", "doc.pdf"), names)
    }

    @Test
    fun manualEdit_computesSingleStepAndOffsetDates() {
        val base = 1_715_500_000_000L
        val singleCfg = ManualEditConfig(mode = ManualEditMode.SINGLE_DATE, baseEpochMillis = base)
        assertEquals(base, DateFixerEngine.computeManualTargetEpoch(1_000_000L, 3, singleCfg))

        val stepCfg = ManualEditConfig(
            mode = ManualEditMode.INCREMENT_STEP,
            baseEpochMillis = base,
            stepAmount = 5,
            stepUnit = IncrementUnit.MINUTES
        )
        assertEquals(base + 10 * 60_000L, DateFixerEngine.computeManualTargetEpoch(1_000_000L, 2, stepCfg))

        val offsetCfg = ManualEditConfig(mode = ManualEditMode.TIME_OFFSET, offsetHours = 2, offsetMinutes = 30)
        assertEquals(base + 150 * 60_000L, DateFixerEngine.computeManualTargetEpoch(base, 0, offsetCfg))
    }

    @Test
    fun archiveEngine_restoresGoogleTakeoutMetaAndSnapchatWithFallback() = runBlocking {
        val dir = createTempDirForTest("archives")

        // 1. Google Takeout ZIP with supplemental-metadata.json + GPS
        val takeoutZip = File(dir, "takeout.zip")
        val targetSec = 1_715_524_222L
        ZipOutputStream(FileOutputStream(takeoutZip)).use { zos ->
            zos.putNextEntry(ZipEntry("Takeout/Google Photos/vacation.jpg"))
            zos.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Takeout/Google Photos/vacation.jpg.supplemental-metadata.json"))
            zos.write(
                """{"title":"vacation.jpg","photoTakenTime":{"timestamp":"$targetSec"},"geoData":{"latitude":22.5726,"longitude":88.3639}}"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }
        val takeoutOut = File(dir, "takeout_out")
        val takeoutCfg = ArchiveRestoreConfig(
            sourceType = ArchiveSourceType.GOOGLE_TAKEOUT,
            archiveOrFolderPath = takeoutZip.absolutePath,
            outputFolderPath = takeoutOut.absolutePath,
            keepOriginalFilename = true,
            writeMetadata = false,
            useExifTool = false
        )
        val takeoutPreview = DateFixerArchiveEngine.previewArchive(takeoutCfg)
        assertEquals(1, takeoutPreview.size)
        assertEquals(targetSec * 1000L, takeoutPreview[0].afterEpochMillis)
        assertEquals(22.5726, takeoutPreview[0].gpsLat!!, 0.0001)
        assertEquals("vacation.jpg", takeoutPreview[0].targetOutputName)

        val takeoutRes = DateFixerArchiveEngine.applyArchiveRestore(context, takeoutCfg, takeoutPreview)
        assertEquals(1, takeoutRes.fixedCount)
        val extracted = File(takeoutOut, "vacation.jpg")
        assertTrue(extracted.isFile)
        assertEquals(targetSec * 1000L, extracted.lastModified())

        // 2. Meta extracted folder
        val metaDir = File(dir, "meta_export").apply { mkdirs() }
        val mediaSub = File(metaDir, "posts/media").apply { mkdirs() }
        val metaPhoto = File(mediaSub, "fb_001.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        File(metaDir, "posts/your_photos.json").writeText(
            """{"photos":[{"uri":"posts/media/fb_001.jpg","creation_timestamp":$targetSec}]}"""
        )
        val metaCfg = ArchiveRestoreConfig(
            sourceType = ArchiveSourceType.META,
            archiveOrFolderPath = metaDir.absolutePath,
            writeMetadata = false,
            useExifTool = false
        )
        val metaPreview = DateFixerArchiveEngine.previewArchive(metaCfg)
        assertEquals(1, metaPreview.size)
        assertEquals(DateSourceKind.ARCHIVE_META, metaPreview[0].sourceKind)
        assertEquals(targetSec * 1000L, metaPreview[0].afterEpochMillis)
        val metaRes = DateFixerArchiveEngine.applyArchiveRestore(context, metaCfg, metaPreview)
        assertEquals(1, metaRes.fixedCount)
        assertEquals(targetSec * 1000L, metaPhoto.lastModified())

        // 3. Snapchat ZIP with JSON match AND filename fallback
        val snapZip = File(dir, "snapchat.zip")
        ZipOutputStream(FileOutputStream(snapZip)).use { zos ->
            zos.putNextEntry(ZipEntry("json/memories_history.json"))
            zos.write(
                """{"Saved Media":[{"Date":"2024-05-12 14:30:22 UTC","File Name":"memory_1.jpg","Location":"Latitude, Longitude: 22.5726, 88.3639"}]}"""
                    .toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("memories/memory_1.jpg"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("memories/Snapchat-20240615_081500.jpg"))
            zos.write(byteArrayOf(4, 5, 6))
            zos.closeEntry()
        }
        val snapCfg = ArchiveRestoreConfig(
            sourceType = ArchiveSourceType.SNAPCHAT,
            archiveOrFolderPath = snapZip.absolutePath,
            keepOriginalFilename = false,
            snapchatFilenameFallback = true,
            writeMetadata = false,
            useExifTool = false
        )
        val snapPreview = DateFixerArchiveEngine.previewArchive(snapCfg)
        assertEquals(2, snapPreview.size)
        val fromJson = snapPreview.first { it.displayName == "memory_1.jpg" }
        val fromFallback = snapPreview.first { it.displayName == "Snapchat-20240615_081500.jpg" }
        assertEquals(DateSourceKind.ARCHIVE_SNAPCHAT_JSON, fromJson.sourceKind)
        assertEquals(DateSourceKind.ARCHIVE_SNAPCHAT_FILENAME, fromFallback.sourceKind)
        assertTrue(fromJson.targetOutputName!!.endsWith("_memory_1.jpg"))
    }

    @Test
    fun creationOrderRewrite_reordersWithoutDuplicates() = runBlocking {
        val dir = createTempDirForTest("creation_order")
        val f1 = File(dir, "a.jpg").apply {
            writeBytes(byteArrayOf(10, 20, 30))
            setLastModified(1_715_500_000_000L)
        }
        val f2 = File(dir, "b.jpg").apply {
            writeBytes(byteArrayOf(40, 50, 60))
            setLastModified(1_715_400_000_000L)
        }

        val preview = DateFixerEngine.previewCreationOrder(
            context = context,
            paths = listOf(dir.absolutePath),
            filter = DateFixerFilterConfig(useExifTool = false),
            config = CreationOrderConfig(
                direction = CreationOrderDirection.OLDEST_FIRST,
                useMetadataDateIfAvailable = false
            )
        )
        assertEquals(listOf("b.jpg", "a.jpg"), preview.map { it.displayName })

        val res = DateFixerEngine.applyCreationOrderRewrite(context, preview, interFileDelayMillis = 1L)
        assertEquals(2, res.fixedCount)
        assertEquals(0, res.failedCount)
        // Must leave exact 2 files and zero temp/duplicate files
        val remaining = dir.listFiles()?.map { it.name }?.sorted()
        assertEquals(listOf("a.jpg", "b.jpg"), remaining)
        assertEquals(1_715_500_000_000L, f1.lastModified())
        assertEquals(1_715_400_000_000L, f2.lastModified())
    }

    @Test
    fun assistantScanApplyAndUndo_restoresOriginalTimestamps() = runBlocking {
        val dir = createTempDirForTest("assistant_undo")
        val wrongTime = 1_735_000_000_000L
        val waFile = File(dir, "IMG-20240512-WA0002.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
            setLastModified(wrongTime)
        }
        val camFile = File(dir, "IMG_20240515_162030.jpg").apply {
            writeBytes(byteArrayOf(5, 6, 7, 8))
            setLastModified(wrongTime)
        }

        val report = DateFixerEngine.runAssistantScan(
            context = context,
            paths = listOf(dir.absolutePath),
            filter = DateFixerFilterConfig(useExifTool = false, writeMetadataTags = false),
            filenameConfig = FilenameParseConfig(writeMetadata = false, timeZoneId = "UTC")
        )
        assertEquals(2, report.totalFiles)
        assertEquals(1, report.whatsappFixable)
        assertEquals(1, report.filenameFixable)

        val applyRes = DateFixerEngine.applyPreviewItems(
            context = context,
            mode = DateFixerMode.METADATA,
            items = report.previewItems,
            useExifTool = false
        )
        assertEquals(2, applyRes.fixedCount)
        assertNotNull(applyRes.undoBatchId)
        assertNotEquals(wrongTime, waFile.lastModified())
        assertNotEquals(wrongTime, camFile.lastModified())

        // Reload store from disk to verify atomic persistence
        DateFixerStore.reloadFromDisk(context)
        val batches = DateFixerStore.undoBatches.value
        assertEquals(1, batches.size)

        val (restored, failed) = DateFixerEngine.undoBatch(context, batches[0])
        assertEquals(2, restored)
        assertEquals(0, failed)
        assertEquals(wrongTime, waFile.lastModified())
        assertEquals(wrongTime, camFile.lastModified())
        assertTrue(DateFixerStore.undoBatches.value.isEmpty())
    }

    private fun createTempDirForTest(prefix: String): File {
        val d = File(context.cacheDir, "df_test_${prefix}_${System.nanoTime()}")
        d.mkdirs()
        return d
    }
}
