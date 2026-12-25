package com.amresalehin.emregallery.navigation

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.files.explorer.FileCategory
import com.amresalehin.emregallery.files.explorer.FileEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.core.catalog.GalleryMediaFilter
import com.amresalehin.emregallery.files.explorer.FileViewerMode

class GalleryNavigationAndFilterTest {

    private fun mediaItem(
        id: Long,
        relativePath: String = "DCIM/Camera",
        isVideo: Boolean = false,
        isTrashed: Boolean = false,
        dateAddedSeconds: Long = 1_700_000_000L
    ): MediaItem = MediaItem(
        id = id,
        uri = "content://media/external/images/$id",
        name = "item_$id.jpg",
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        dateAddedSeconds = dateAddedSeconds,
        dateTakenMillis = dateAddedSeconds * 1_000L,
        sizeBytes = 1024L,
        width = 100,
        height = 100,
        relativePath = relativePath,
        isVideo = isVideo,
        isTrashed = isTrashed
    )

    @Test
    fun navigationControllerPushesAndPopsBackStackCleanly() {
        val controller = GalleryNavigationController()
        assertEquals(Destination.HOME, controller.current.destination)
        assertFalse(controller.current.canGoBack)

        controller.navigateTo(Destination.ALBUMS)
        assertEquals(Destination.ALBUMS, controller.current.destination)
        assertTrue(controller.current.hasOpenedAlbumsScreen)
        assertTrue(controller.current.canGoBack)

        controller.openCollection("album-1", Destination.ALBUMS)
        assertEquals(Destination.HOME, controller.current.destination)
        assertEquals("album-1", controller.current.albumFilter)
        assertEquals(Destination.ALBUMS, controller.current.albumFilterReturnDestination)
        assertFalse(controller.current.isDeviceFolderCollection)

        var invalidated = false
        controller.performBackNavigation { invalidated = true }
        assertFalse(invalidated)
        assertEquals(Destination.ALBUMS, controller.current.destination)
        assertNull(controller.current.albumFilter)

        controller.performBackNavigation()
        assertEquals(Destination.HOME, controller.current.destination)
        assertFalse(controller.current.canGoBack)
    }

    @Test
    fun deviceFolderBackNavigationInvalidatesFolderScan() {
        val controller = GalleryNavigationController()
        controller.navigateTo(Destination.DEVICE_FOLDERS)
        controller.openDeviceFolder("DCIM/Camera", Destination.DEVICE_FOLDERS)

        assertTrue(controller.current.isDeviceFolderCollection)
        assertEquals("DCIM/Camera", controller.current.albumFilter)

        var invalidated = false
        controller.performBackNavigation { invalidated = true }
        assertTrue(invalidated)
        assertEquals(Destination.DEVICE_FOLDERS, controller.current.destination)
        assertFalse(controller.current.isDeviceFolderCollection)
    }

    @Test
    fun hiddenFoldersIsSeparateNavigationDestinationAndFolderOpenReturnsToIt() {
        val controller = GalleryNavigationController()
        controller.navigateTo(Destination.DEVICE_FOLDERS)
        controller.navigateTo(Destination.HIDDEN_FOLDERS, rememberPrevious = false)

        assertEquals(Destination.HIDDEN_FOLDERS, controller.current.destination)

        controller.openDeviceFolder("Pictures/Private", Destination.HIDDEN_FOLDERS)
        assertEquals("Pictures/Private", controller.current.albumFilter)
        assertEquals(Destination.HIDDEN_FOLDERS, controller.current.albumFilterReturnDestination)
        assertTrue(controller.current.isDeviceFolderCollection)

        controller.performBackNavigation()
        assertEquals(Destination.HIDDEN_FOLDERS, controller.current.destination)
        assertNull(controller.current.albumFilter)
        assertFalse(controller.current.isDeviceFolderCollection)
    }

    @Test
    fun hiddenFolderDestinationFiltersItsSelectedDevicePath() {
        val inHiddenFolder = mediaItem(20L, relativePath = "Pictures/Private")
        val inOtherFolder = mediaItem(21L, relativePath = "DCIM/Camera")

        val filtered = GalleryMediaFilter.filterVisibleMedia(
            media = listOf(inHiddenFolder, inOtherFolder),
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            favourites = emptySet(),
            albumFilter = "Pictures/Private",
            albumFilterReturnDestination = Destination.HIDDEN_FOLDERS,
            customAlbums = emptyList(),
            isDeviceFolderCollection = false
        )

        assertEquals(listOf(inHiddenFolder), filtered)
    }

    @Test
    fun backNavigationClearsSelectionBeforePoppingDestination() {
        val controller = GalleryNavigationController()
        controller.navigateTo(Destination.ALBUMS)
        controller.setHomeSelectedUris(setOf("uri://1", "uri://2"))

        controller.performBackNavigation()
        assertEquals(Destination.ALBUMS, controller.current.destination)
        assertTrue(controller.current.homeSelectedUris.isEmpty())

        controller.performBackNavigation()
        assertEquals(Destination.HOME, controller.current.destination)
    }

    @Test
    fun viewerLocksLockedFolderWhenNavigatingElsewhere() {
        val controller = GalleryNavigationController()
        val item = mediaItem(1L)
        controller.navigateTo(Destination.LOCKED_FOLDER)
        controller.setLockedFolderUnlocked(true)
        assertTrue(controller.current.isLockedFolderUnlocked)

        // Opening viewer keeps locked folder unlocked
        controller.openMediaInViewer(item, listOf(item))
        assertEquals(Destination.VIEWER, controller.current.destination)
        assertTrue(controller.current.isLockedFolderUnlocked)

        // Navigating to Settings re-locks the folder
        controller.navigateTo(Destination.SETTINGS)
        assertFalse(controller.current.isLockedFolderUnlocked)
    }

    @Test
    fun filterVisibleMediaRespectsScopeAndCustomAlbums() {
        val normal = mediaItem(1L, relativePath = "DCIM/Camera")
        val hiddenItem = mediaItem(2L)
        val binnedItem = mediaItem(3L)
        val archivedItem = mediaItem(4L)
        val favItem = mediaItem(5L)
        val videoItem = mediaItem(6L, isVideo = true)

        val all = listOf(normal, hiddenItem, binnedItem, archivedItem, favItem, videoItem)
        val hidden = setOf(hiddenItem.uri)
        val bin = setOf(binnedItem.uri)
        val archive = setOf(archivedItem.uri)
        val favourites = setOf(favItem.uri)
        val albums = listOf(
            CustomAlbum(
                id = "trip",
                name = "Trip",
                parentPath = "",
                mediaUris = setOf(normal.uri, favItem.uri)
            )
        )

        val homeVisible = GalleryMediaFilter.filterVisibleMedia(
            media = all,
            hidden = hidden,
            inBin = bin,
            archive = archive,
            favourites = favourites,
            albumFilter = null,
            albumFilterReturnDestination = Destination.HOME,
            customAlbums = albums,
            isDeviceFolderCollection = false
        )
        assertEquals(listOf(normal, favItem, videoItem), homeVisible)

        val albumVisible = GalleryMediaFilter.filterVisibleMedia(
            media = all,
            hidden = hidden,
            inBin = bin,
            archive = archive,
            favourites = favourites,
            albumFilter = "trip",
            albumFilterReturnDestination = Destination.ALBUMS,
            customAlbums = albums,
            isDeviceFolderCollection = false
        )
        assertEquals(listOf(normal, favItem), albumVisible)

        assertEquals(
            listOf(binnedItem),
            GalleryMediaFilter.filterBin(all, bin)
        )
        assertEquals(
            listOf(archivedItem),
            GalleryMediaFilter.filterArchive(all, archive, bin, hidden)
        )
        assertEquals(
            listOf(favItem),
            GalleryMediaFilter.filterFavourites(all, favourites, hidden, bin, archive)
        )
        assertEquals(
            listOf(videoItem),
            GalleryMediaFilter.filterVideos(all, hidden, bin, archive)
        )
    }

    @Test
    fun customAlbumStaysIndependentOfHiddenFoldersAndReservedNames() {
        val inHiddenFolder = mediaItem(10L, relativePath = "Pictures/PrivateFolder/")
        val regularPhoto = mediaItem(11L, relativePath = "DCIM/Camera/")
        val mapNamedAlbum = CustomAlbum(
            id = "album-uuid-map",
            name = "Map",
            mediaUris = setOf(inHiddenFolder.uri, regularPhoto.uri)
        )

        val filtered = GalleryMediaFilter.filterVisibleMedia(
            media = listOf(inHiddenFolder, regularPhoto),
            hidden = emptySet(),
            inBin = emptySet(),
            archive = emptySet(),
            favourites = emptySet(),
            albumFilter = mapNamedAlbum.id,
            albumFilterReturnDestination = Destination.ALBUMS,
            customAlbums = listOf(mapNamedAlbum),
            isDeviceFolderCollection = false,
            hiddenFolders = setOf("Pictures/PrivateFolder")
        )

        assertEquals(listOf(inHiddenFolder, regularPhoto), filtered)
    }

    @Test
    fun albumsConstellationShortcutNavigatesToConstellationAndIgnoresRemovedTidyUp() {
        val controller = GalleryNavigationController()
        controller.navigateTo(Destination.ALBUMS)

        controller.openAlbumsFilterShortcut("Tidy up")
        assertEquals(Destination.ALBUMS, controller.current.destination)

        controller.openAlbumsFilterShortcut("Constellation")
        assertEquals(Destination.CONSTELLATION, controller.current.destination)

        controller.performBackNavigation()
        assertEquals(Destination.ALBUMS, controller.current.destination)
    }

    @Test
    fun filesMainScreenNavigationAndGlobalBarToggle() {
        val controller = GalleryNavigationController()
        assertFalse(controller.current.hasOpenedFilesScreen)

        controller.selectBottomNavDestination(Destination.FILES)
        assertEquals(Destination.FILES, controller.current.destination)
        assertTrue(controller.current.hasOpenedFilesScreen)
        assertTrue(controller.current.showFilesGlobalNavigation)
        assertTrue(controller.current.canGoBack)

        controller.setFilesGlobalNavigation(false)
        assertFalse(controller.current.showFilesGlobalNavigation)

        controller.performBackNavigation()
        assertEquals(Destination.HOME, controller.current.destination)
    }

    @Test
    fun fileViewerScreenNavigationPreservesFilesBackStackAndRefreshNonce() {
        val controller = GalleryNavigationController()
        controller.selectBottomNavDestination(Destination.FILES)

        val samplePdf = FileEntry(
            name = "spec.pdf",
            path = "/storage/emulated/0/Documents/spec.pdf",
            isDirectory = false,
            sizeBytes = 2048L,
            lastModifiedMillis = 1_700_000_000_000L,
            extension = "pdf",
            mimeType = "application/pdf",
            category = FileCategory.DOCUMENTS
        )

        controller.openFileInViewer(samplePdf, FileViewerMode.PDF)
        assertEquals(Destination.FILE_VIEWER, controller.current.destination)
        assertEquals(samplePdf, controller.current.fileViewerRequest?.entry)
        assertEquals(FileViewerMode.PDF, controller.current.fileViewerRequest?.mode)
        assertTrue(controller.current.canGoBack)

        val beforeNonce = controller.current.filesRefreshNonce
        controller.notifyFilesChanged()
        assertEquals(beforeNonce + 1, controller.current.filesRefreshNonce)

        controller.performBackNavigation()
        assertEquals(Destination.FILES, controller.current.destination)
        assertNull(controller.current.fileViewerRequest)
    }
}
