package com.amresalehin.emregallery.studio.video

import com.amresalehin.emregallery.core.catalog.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CapCraftLauncherTest {

    @Test
    fun extractVideoItems_keepsOnlyVideosAndHandlesNullableMimeType() {
        val video = MediaItem(
            id = 1L,
            uri = "content://media/external/file/test",
            name = "clip.mp4",
            mimeType = "video/mp4",
            dateAddedSeconds = 0L,
            dateTakenMillis = 0L,
            sizeBytes = 100L,
            width = 1920,
            height = 1080,
            relativePath = "Movies/",
            isVideo = true,
        )
        val image = MediaItem(
            id = 2L,
            uri = "content://media/external/file/test",
            name = "still.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = 0L,
            dateTakenMillis = 0L,
            sizeBytes = 50L,
            width = 1080,
            height = 1920,
            relativePath = "Pictures/",
            isVideo = false,
        )
        val unknown = MediaItem(
            id = 3L,
            uri = "content://media/external/file/test",
            name = "doc.pdf",
            mimeType = null,
            dateAddedSeconds = 0L,
            dateTakenMillis = 0L,
            sizeBytes = 20L,
            width = 0,
            height = 0,
            relativePath = "Documents/",
            isVideo = false,
        )

        val result = CapCraftLauncher.extractVideoItems(listOf(video, image, unknown))
        assertEquals(1, result.size)
    }

    @Test
    fun computeCenterCropNdc_cropsWidescreenToSquare() {
        val ndc = VideoEditorEngine.computeCenterCropNdc(1920, 1080, 1f)
        assertNotNull(ndc)
        assertEquals(-0.5625f, ndc!![0], 0.001f)
        assertEquals(0.5625f, ndc[1], 0.001f)
        assertEquals(-1f, ndc[2], 0.001f)
        assertEquals(1f, ndc[3], 0.001f)
    }

    @Test
    fun computeCenterCropNdc_returnsNullWhenAspectAlreadyMatches() {
        assertNull(VideoEditorEngine.computeCenterCropNdc(1920, 1080, 16f / 9f))
    }

    @Test
    fun sanitizeTrimRange_clampsBoundsAndEnforcesMinSpan() {
        val (s1, e1) = VideoEditorEngine.sanitizeTrimRange(-100L, 0L, 10_000L)
        assertEquals(0L, s1)
        assertEquals(10_000L, e1)

        val (s2, e2) = VideoEditorEngine.sanitizeTrimRange(5_000L, 5_100L, 10_000L)
        assertEquals(5_000L, s2)
        assertEquals(5_250L, e2)
    }

    @Test
    fun buildKeepSegments_splitsMiddleCutOutCleanly() {
        val noCut = VideoEditorEngine.buildKeepSegments(1_000L, 9_000L, null, null, 10_000L)
        assertEquals(listOf(1_000L to 9_000L), noCut)

        val middleCut = VideoEditorEngine.buildKeepSegments(1_000L, 9_000L, 3_000L, 6_000L, 10_000L)
        assertEquals(listOf(1_000L to 3_000L, 6_000L to 9_000L), middleCut)

        val startEdgeCut = VideoEditorEngine.buildKeepSegments(1_000L, 9_000L, 1_000L, 4_000L, 10_000L)
        assertEquals(listOf(4_000L to 9_000L), startEdgeCut)

        val endEdgeCut = VideoEditorEngine.buildKeepSegments(1_000L, 9_000L, 6_000L, 9_000L, 10_000L)
        assertEquals(listOf(1_000L to 6_000L), endEdgeCut)
    }

    @Test
    fun formatDuration_andFormatSize_workCleanly() {
        assertEquals("0:00", VideoEditorEngine.formatDuration(0L))
        assertEquals("2:34", VideoEditorEngine.formatDuration(154_000L))
        assertEquals("1:02:03", VideoEditorEngine.formatDuration(3_723_000L))
        assertEquals("1.5 MB", VideoEditorEngine.formatSize(1_572_864L))
    }
}
