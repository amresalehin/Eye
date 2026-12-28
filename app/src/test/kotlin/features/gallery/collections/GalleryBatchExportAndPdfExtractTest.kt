package com.amresalehin.emre.gallery.collections

import android.graphics.Bitmap
import android.graphics.Color
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.PdfPageExtractHelper
import com.amresalehin.emre.imagestudio.ImageStudioEngine
import com.amresalehin.emre.imagestudio.StitchCollageLayout
import com.amresalehin.emre.imagestudio.StitchCollageOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GalleryBatchExportAndPdfExtractTest {

    private fun sampleMedia(id: Long, isVideo: Boolean = false): MediaItem = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = if (isVideo) "clip_$id.mp4" else "photo_$id.jpg",
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        dateAddedSeconds = 1_700_000_000L + id,
        dateTakenMillis = 1_700_000_000_000L + id,
        sizeBytes = 1024L * 100L,
        width = 1080,
        height = 1080,
        relativePath = "DCIM/Camera/",
        isVideo = isVideo
    )

    @Test
    fun batchExportHelper_filtersImagesAndRecommendsLayouts() {
        val mixed = listOf(
            sampleMedia(1, isVideo = false),
            sampleMedia(2, isVideo = true),
            sampleMedia(3, isVideo = false)
        )
        val filtered = GalleryBatchExportHelper.filterExportableImages(mixed)
        assertEquals(2, filtered.size)
        assertTrue(filtered.none { it.isVideo })

        assertEquals(BatchExportMode.PDF, GalleryBatchExportHelper.defaultModeForSelection(1))
        assertEquals(BatchExportMode.COLLAGE, GalleryBatchExportHelper.defaultModeForSelection(2))

        assertEquals(StitchCollageLayout.HORIZONTAL_STITCH, GalleryBatchExportHelper.recommendedCollageLayout(2))
        assertEquals(StitchCollageLayout.SPLIT_1_2, GalleryBatchExportHelper.recommendedCollageLayout(3))
        assertEquals(StitchCollageLayout.GRID_2X2, GalleryBatchExportHelper.recommendedCollageLayout(4))
        assertEquals(StitchCollageLayout.GRID_3X3, GalleryBatchExportHelper.recommendedCollageLayout(7))

        assertEquals(4, GalleryBatchExportHelper.maxImagesForLayout(StitchCollageLayout.GRID_2X2))
        assertEquals(9, GalleryBatchExportHelper.maxImagesForLayout(StitchCollageLayout.GRID_3X3))
        assertEquals(3, GalleryBatchExportHelper.maxImagesForLayout(StitchCollageLayout.SPLIT_1_2))
        assertEquals("Collage_4photos", GalleryBatchExportHelper.suggestedCollageBaseName(4))
    }

    @Test
    fun composeStitchOrCollage_rendersAllLayoutsCleanly() {
        val bitmaps = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).map { color ->
            Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        }
        try {
            StitchCollageLayout.entries.forEach { layout ->
                val out = ImageStudioEngine.composeStitchOrCollage(
                    bitmaps = bitmaps,
                    options = StitchCollageOptions(
                        layout = layout,
                        spacingPx = 8,
                        cornerRadiusPx = 12,
                        backgroundArgb = Color.BLACK,
                        targetMaxEdgePx = 512
                    )
                )
                assertNotNull("Expected non-null collage for $layout", out)
                assertTrue(out!!.width > 0)
                assertTrue(out.height > 0)
                out.recycle()
            }
        } finally {
            bitmaps.forEach { it.recycle() }
        }
    }

    @Test
    fun pdfPageExtractHelper_detectsPdfsAndFormatsMetadata() {
        val pdfEntry = FileEntry(
            path = "/storage/emulated/0/Documents/Report 2026.pdf",
            name = "Report 2026.pdf",
            isDirectory = false,
            sizeBytes = 50_000L,
            lastModifiedMillis = 1_700_000_000_000L,
            extension = "pdf",
            mimeType = "application/pdf"
        )
        val jpgEntry = pdfEntry.copy(
            path = "/storage/emulated/0/Pictures/photo.jpg",
            name = "photo.jpg",
            extension = "jpg",
            mimeType = "image/jpeg"
        )
        val dirEntry = pdfEntry.copy(isDirectory = true)

        assertTrue(PdfPageExtractHelper.isPdfEntry(pdfEntry))
        assertFalse(PdfPageExtractHelper.isPdfEntry(jpgEntry))
        assertFalse(PdfPageExtractHelper.isPdfEntry(dirEntry))

        assertEquals("Report 2026", PdfPageExtractHelper.suggestedBaseName("Report 2026.pdf"))
        assertEquals("pdf_page", PdfPageExtractHelper.suggestedBaseName("   "))
        assertEquals("1 page", PdfPageExtractHelper.formatPageCountLabel(1))
        assertEquals("12 pages", PdfPageExtractHelper.formatPageCountLabel(12))
        assertEquals("PDF document", PdfPageExtractHelper.formatPageCountLabel(0))
        assertEquals(4, PdfPageExtractHelper.availableScaleOptions().size)
    }
}
