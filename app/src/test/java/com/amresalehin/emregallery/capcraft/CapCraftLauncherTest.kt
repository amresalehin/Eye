package com.amresalehin.emregallery.capcraft

import android.net.Uri
import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CapCraftLauncherTest {

    @Test
    fun extractUris_keepsVideosAndImagesAndSkipsNullUnsupported() {
        val video = MediaItem(
            id = 1L,
            uri = "content://media/external/video/media/1",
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
            uri = "content://media/external/images/media/2",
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
            uri = "content://media/external/files/3",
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

        val result = CapCraftLauncher.extractUris(listOf(video, image, unknown))
        assertEquals(listOf(Uri.parse(video.uri), Uri.parse(image.uri)), result)
    }

    @Test
    fun formatDuration_handlesZeroMinutesAndHours() {
        assertEquals("0:00", CapCraftLauncher.formatDuration(0L))
        assertEquals("0:05", CapCraftLauncher.formatDuration(5_000_000L))
        assertEquals("2:34", CapCraftLauncher.formatDuration(154_000_000L))
        assertEquals("1:02:03", CapCraftLauncher.formatDuration(3_723_000_000L))
    }

    @Test
    fun formatSize_formatsHumanReadableUnits() {
        assertEquals("0 B", CapCraftLauncher.formatSize(0L))
        assertEquals("512 B", CapCraftLauncher.formatSize(512L))
        assertEquals("2 KB", CapCraftLauncher.formatSize(2048L))
        assertEquals("1.5 MB", CapCraftLauncher.formatSize(1_572_864L))
    }

    @Test
    fun nextProjectName_incrementsDailySuffix() {
        val now = 1_760_600_000_000L
        val first = CapCraftLauncher.nextProjectName(emptyList(), nowMillis = now)
        val second = CapCraftLauncher.nextProjectName(listOf(first), nowMillis = now)
        assertTrue(first.endsWith("-01"))
        assertTrue(second.endsWith("-02"))
    }
}
