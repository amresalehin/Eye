package com.amresalehin.emregallery.gallery.albums

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

class AlbumsScreenMediaDataTest {

    @Test
    fun buildsFolderCountsAndOnlyFourPreviewItemsPerFolder() {
        val media = (1L..8L).map { id ->
            mediaItem(
                id = id,
                path = if (id <= 5L) "Pictures/Camera/" else "Pictures/Screenshots/"
            )
        }

        val result = buildAlbumsScreenMediaData(
            media = media,
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            customAlbums = emptyList()
        )

        assertEquals(8, result.folders.sumOf { it.count })
        assertEquals(2, result.folders.size)
        assertEquals("Pictures/Camera", result.folders[0].key)
        assertEquals(5, result.folders[0].count)
        assertEquals(listOf(1L, 2L, 3L, 4L), result.folders[0].previewItems.map { it.id })
        assertEquals("Pictures/Screenshots", result.folders[1].key)
        assertEquals(3, result.folders[1].count)
        assertEquals(listOf(6L, 7L, 8L), result.folders[1].previewItems.map { it.id })
    }

    @Test
    fun albumPreviewsFollowVisibleMediaOrderAndExcludeHiddenTrashedAndArchivedItems() {
        val media = listOf(
            mediaItem(6L, "Pictures/Camera/"),
            mediaItem(1L, "Pictures/Camera/"),
            mediaItem(3L, "Pictures/Camera/", trashed = true),
            mediaItem(4L, "Pictures/Camera/"),
            mediaItem(5L, "Pictures/Camera/"),
            mediaItem(2L, "Pictures/Camera/")
        )
        val album = CustomAlbum(
            id = "album-1",
            name = "Trip",
            parentPath = "",
            mediaUris = setOf(1L, 2L, 3L, 4L, 5L, 6L).mapTo(mutableSetOf()) {
                "content://media/external/images/media/$it"
            }
        )

        val result = buildAlbumsScreenMediaData(
            media = media,
            hidden = setOf(mediaItem(4L, "").uri),
            inBin = setOf(mediaItem(2L, "").uri),
            archive = setOf(mediaItem(5L, "").uri),
            customAlbums = listOf(album)
        )

        assertEquals(2, result.folders.sumOf { it.count })
        assertEquals(listOf(6L, 1L), result.albumPreviews["album-1"]?.map { it.id })
        assertEquals(2, result.albumCounts["album-1"])
        assertEquals(2, result.binCount)
    }

    @Test
    fun albumPreviewWorkIsIndependentOfNumberOfUrisStoredInAnAlbum() {
        val media = (1L..100L).map { mediaItem(it, "Pictures/Camera/") }
        val album = CustomAlbum(
            id = "large-album",
            name = "All media",
            parentPath = "",
            mediaUris = media.mapTo(mutableSetOf()) { it.uri }
        )

        val result = buildAlbumsScreenMediaData(
            media = media,
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            customAlbums = listOf(album)
        )

        assertEquals(listOf(1L, 2L, 3L, 4L), result.albumPreviews["large-album"]?.map { it.id })
        assertEquals(100, result.albumCounts["large-album"])
    }

    @Test
    fun deviceFolderMatchingUsesExactDirectoryBoundariesAndIncludesDescendants() {
        assertTrue(matchesDeviceFolderPath("Pictures/Camera/", "Pictures/Camera"))
        assertTrue(matchesDeviceFolderPath("Pictures/Camera/Edited/", "Pictures/Camera"))
        assertTrue(matchesDeviceFolderPath("pictures/camera", "Pictures/Camera/"))
        assertFalse(matchesDeviceFolderPath("Pictures/CameraBackup/", "Pictures/Camera"))
        assertFalse(matchesDeviceFolderPath("Pictures/Other/Camera/", "Pictures/Camera"))
        assertTrue(matchesDeviceFolderPath("", "Internal storage"))
        assertTrue(matchesDeviceFolderPath("/", ""))
        assertFalse(matchesDeviceFolderPath("DCIM/Camera/", "Internal storage"))
        assertFalse(matchesDeviceFolderPath("DCIM/Camera/", "Camera"))
        assertFalse(matchesDeviceFolderPath("Pictures/Camera/Edited/", "Camera"))
        assertFalse(matchesDeviceFolderPath("WhatsApp/Media/Camera/", "camera"))
        assertTrue(matchesDeviceFolderPath("Camera/", "Camera"))
        assertTrue(matchesDeviceFolderPath("Pictures/Camera/Edited/", "Pictures/Camera"))
        assertFalse(matchesDeviceFolderPath("Pictures/CameraBackup/", "Pictures/Camera"))
    }

    @Test
    fun deviceFolderFilteringExcludesHiddenTrashedBinnedAndArchivedMedia() {
        val media = listOf(
            mediaItem(1L, "Pictures/Camera/"),
            mediaItem(2L, "Pictures/Camera/Edited/"),
            mediaItem(3L, "Pictures/CameraBackup/"),
            mediaItem(4L, "Pictures/Camera/", trashed = true),
            mediaItem(5L, "Pictures/Camera/"),
            mediaItem(6L, "Pictures/Camera/"),
            mediaItem(7L, "Pictures/Camera/")
        )

        val result = filterDeviceFolderMedia(
            media = media,
            hidden = setOf(media[4].uri),
            inBin = setOf(media[5].uri),
            archive = setOf(media[6].uri),
            folderPath = "Pictures/Camera"
        )

        assertEquals(listOf(1L, 2L), result.map { it.id })

        val sameNamedFoldersStaySeparate = filterDeviceFolderMedia(
            media = listOf(
                mediaItem(8L, "DCIM/Camera/"),
                mediaItem(9L, "Pictures/Camera/"),
                mediaItem(10L, "Pictures/CameraBackup/")
            ),
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            folderPath = "DCIM/Camera"
        )
        assertEquals(listOf(8L), sameNamedFoldersStaySeparate.map { it.id })
    }

    @Test
    fun progressiveDeviceFolderFilterEmitsCumulativeMatchesAndCompletion() = runBlocking {
        val media = (1L..1_400L).map { id ->
            mediaItem(
                id = id,
                path = if (id % 3L == 0L) "Pictures/Camera/" else "Pictures/Other/"
            )
        }

        val updates = filterDeviceFolderMediaProgressively(
            media = media,
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            folderPath = "Pictures/Camera"
        ).toList()

        assertTrue(updates.size >= 3)
        assertEquals(256, updates.first().scannedItems)
        assertFalse(updates.first().isComplete)
        assertTrue(updates.zipWithNext().all { (before, after) ->
            after.items.size >= before.items.size &&
                after.scannedItems >= before.scannedItems
        })
        assertTrue(updates.dropLast(1).all { !it.isComplete })
        assertTrue(updates.last().isComplete)
        assertEquals(media.filter { it.relativePath == "Pictures/Camera/" }.map { it.id },
            updates.last().items.map { it.id })
    }

    @Test
    fun computesVisibleCollectionCountsAndLatestAlbumTimestampInSinglePass() {
        val visibleFav = mediaItem(1L, "Pictures/Camera/")
        val newerInAlbum = mediaItem(2L, "Pictures/HiddenFolder/")
        val archivedItem = mediaItem(3L, "Pictures/Camera/")
        val hiddenItem = mediaItem(4L, "Pictures/Camera/")
        val trashedItem = mediaItem(5L, "Pictures/Camera/", trashed = true)
        val album = CustomAlbum(
            id = "alb-1",
            name = "Highlights",
            mediaUris = setOf(visibleFav.uri, newerInAlbum.uri, archivedItem.uri, hiddenItem.uri, trashedItem.uri)
        )

        val result = buildAlbumsScreenMediaData(
            media = listOf(visibleFav, newerInAlbum, archivedItem, hiddenItem, trashedItem),
            hidden = setOf(hiddenItem.uri),
            inBin = emptySet(),
            archive = setOf(archivedItem.uri),
            customAlbums = listOf(album),
            hiddenFolders = setOf("Pictures/HiddenFolder"),
            favourites = setOf(visibleFav.uri, archivedItem.uri, hiddenItem.uri, "uri://deleted")
        )

        assertEquals(2, result.albumCounts["alb-1"])
        assertEquals(2_000L, result.albumLatestMillis["alb-1"])
        assertEquals(1, result.favouritesCount)
        assertEquals(1, result.archiveCount)
        assertEquals(1, result.legacyHiddenCount)
        assertEquals(1, result.binCount)
    }

    private fun mediaItem(
        id: Long,
        path: String,
        trashed: Boolean = false
    ) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "image_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = id,
        dateTakenMillis = id * 1_000L,
        sizeBytes = 1_024L,
        width = 100,
        height = 100,
        relativePath = path,
        isVideo = false,
        isTrashed = trashed
    )
}
