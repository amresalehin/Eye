package com.amresalehin.emregallery.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.navigation.Destination

class GalleryMediaFilterHiddenFolderTest {
    private fun item(id: Long, path: String) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "photo_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1L,
        dateTakenMillis = 1_000L,
        sizeBytes = 3L,
        width = 100,
        height = 100,
        relativePath = path,
        isVideo = false
    )

    @Test
    fun hidesOnlyTheSelectedFolderFromStandardGalleryMedia() {
        val camera = item(1L, "DCIM/Camera")
        val screenshots = item(2L, "Pictures/Screenshots")
        val visible = GalleryMediaFilter.filterStandardVisible(
            media = listOf(camera, screenshots),
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            hiddenFolders = setOf("DCIM/Camera")
        )
        assertEquals(listOf(screenshots), visible)
    }

    @Test
    fun folderMatchingIsCaseInsensitiveButDoesNotHideSiblingNames() {
        assertTrue(isGalleryFolderHidden("dcim/camera", setOf("DCIM/Camera")))
        assertFalse(isGalleryFolderHidden("DCIM/Camera Roll", setOf("DCIM/Camera")))
    }

    @Test
    fun anExplicitlyOpenedDeviceFolderRemainsAccessible() {
        val camera = item(1L, "DCIM/Camera")
        val visible = GalleryMediaFilter.filterVisibleMedia(
            media = listOf(camera),
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            favourites = emptySet(),
            albumFilter = "DCIM/Camera",
            albumFilterReturnDestination = Destination.DEVICE_FOLDERS,
            customAlbums = emptyList(),
            isDeviceFolderCollection = true,
            hiddenFolders = setOf("DCIM/Camera")
        )
        assertEquals(listOf(camera), visible)
    }
}
