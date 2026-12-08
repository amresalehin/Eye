package com.amresalehin.emregallery.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HiddenMediaScannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun findsDotFoldersDotFilesNoMediaAndAndroidMediaWhileSkippingDuplicatesAndTrash() = runBlocking {
        val root = tempFolder.newFolder("storage_root")

        // Normal visible file (should NOT be returned by HiddenMediaScanner)
        val dcim = File(root, "DCIM/Camera").apply { mkdirs() }
        File(dcim, "visible.jpg").writeBytes(byteArrayOf(1, 2, 3))

        // Dot-prefixed file inside normal folder (SHOULD be found)
        File(dcim, ".secret_photo.jpg").writeBytes(byteArrayOf(1, 2, 3))

        // MediaStore trash & pending placeholders (should be skipped)
        File(dcim, ".trashed-1700000000-old.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(dcim, ".pending-1700000000-temp.jpg").writeBytes(byteArrayOf(1, 2, 3))

        // Standard OS thumbnail/cache/trash folders (should be skipped)
        val thumbnailsDir = File(root, "DCIM/.thumbnails").apply { mkdirs() }
        File(thumbnailsDir, "cached_thumb.jpg").writeBytes(byteArrayOf(1, 2, 3))
        val trashDir = File(root, "Pictures/.trash").apply { mkdirs() }
        File(trashDir, "binned.jpg").writeBytes(byteArrayOf(1, 2, 3))

        // Dot-prefixed folder (SHOULD be found)
        val dotFolder = File(root, "WhatsApp/Media/.Statuses").apply { mkdirs() }
        File(dotFolder, "status_clip.mp4").writeBytes(byteArrayOf(4, 5, 6))

        // Folder with .nomedia marker (SHOULD be found)
        val noMediaFolder = File(root, "Private/HiddenAlbum").apply { mkdirs() }
        File(noMediaFolder, ".nomedia").writeText("")
        File(noMediaFolder, "hidden_pic.png").writeBytes(byteArrayOf(7, 8, 9))

        // Android/media folder (SHOULD be found, except already-indexed item)
        val androidMedia = File(root, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images").apply { mkdirs() }
        File(androidMedia, "wa_new.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(androidMedia, "wa_existing.jpg").writeBytes(byteArrayOf(1, 2, 3))

        // Android/data folder (should be skipped)
        val androidData = File(root, "Android/data/com.example/files").apply { mkdirs() }
        File(androidData, "ignored.jpg").writeBytes(byteArrayOf(1, 2, 3))

        val existing = listOf(
            MediaItem(
                id = 100L,
                uri = "content://media/external/images/media/100",
                name = "wa_existing.jpg",
                mimeType = "image/jpeg",
                dateAddedSeconds = 1L,
                dateTakenMillis = 1000L,
                sizeBytes = 3L,
                width = 100,
                height = 100,
                relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
                isVideo = false
            )
        )

        val found = HiddenMediaScanner.scanRoots(listOf(root), existing)
        val names = found.map { it.name }.toSet()

        assertEquals(setOf(".secret_photo.jpg", "status_clip.mp4", "hidden_pic.png", "wa_new.jpg"), names)
        assertTrue(found.all { it.id < 0L })
        assertTrue(found.first { it.name == "status_clip.mp4" }.isVideo)
    }

    @Test
    fun scanRootsForFolderCoversEmitsAtMostOneCoverPerHiddenFolder() = runBlocking {
        val root = tempFolder.newFolder("cover_scan_root")
        val hiddenAlbum = File(root, "Private/HiddenAlbum").apply { mkdirs() }
        File(hiddenAlbum, ".nomedia").writeText("")
        File(hiddenAlbum, "img1.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(hiddenAlbum, "img2.jpg").writeBytes(byteArrayOf(4, 5, 6))
        File(hiddenAlbum, "img3.png").writeBytes(byteArrayOf(7, 8, 9))

        val statuses = File(root, "WhatsApp/Media/.Statuses").apply { mkdirs() }
        File(statuses, "clip1.mp4").writeBytes(byteArrayOf(1, 2, 3))
        File(statuses, "clip2.mp4").writeBytes(byteArrayOf(4, 5, 6))

        val progressSnapshots = mutableListOf<Int>()
        val covers = HiddenMediaScanner.scanRootsForFolderCovers(listOf(root)) { partial ->
            progressSnapshots.add(partial.size)
        }

        val paths = covers.map { it.relativePath }.toSet()
        assertEquals(setOf("Private/HiddenAlbum", "WhatsApp/Media/.Statuses"), paths)
        assertEquals(2, covers.size)
        assertTrue(progressSnapshots.isNotEmpty())
    }
}
