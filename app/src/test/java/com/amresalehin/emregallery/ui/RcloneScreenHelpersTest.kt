package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.rclone.RcloneEntry
import com.amresalehin.emregallery.rclone.RcloneServeInstance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RcloneScreenHelpersTest {

    private fun sampleEntry(
        name: String,
        isDir: Boolean = false,
        size: Long = 1024L,
        mimeType: String = "application/octet-stream",
        modTime: String = "2026-01-01T00:00:00Z"
    ) = RcloneEntry(
        path = name,
        name = name,
        size = size,
        mimeType = mimeType,
        modTime = modTime,
        isDir = isDir
    )

    @Test
    fun isValidRcloneEntryName_rejectsBlankDotsSlashesAndUnchanged() {
        assertFalse(isValidRcloneEntryName(""))
        assertFalse(isValidRcloneEntryName("   "))
        assertFalse(isValidRcloneEntryName("."))
        assertFalse(isValidRcloneEntryName(".."))
        assertFalse(isValidRcloneEntryName("foo/bar"))
        assertFalse(isValidRcloneEntryName("foo\\bar"))
        assertFalse(isValidRcloneEntryName("photo.jpg", unchangedName = "photo.jpg"))
        assertFalse(isValidRcloneEntryName("  photo.jpg  ", unchangedName = "photo.jpg"))

        assertTrue(isValidRcloneEntryName("vacation_2026"))
        assertTrue(isValidRcloneEntryName("renamed.jpg", unchangedName = "photo.jpg"))
    }

    @Test
    fun canLoadRemotePreview_respectsServerAvailabilityDirAndSizeLimits() {
        val server = RcloneServeInstance(id = "1", remoteName = "gdrive", addr = "127.0.0.1:8080")
        val smallImage = sampleEntry("pic.jpg", size = 5L * 1024 * 1024, mimeType = "image/jpeg")
        val hugeImage = sampleEntry("raw.png", size = 30L * 1024 * 1024, mimeType = "image/png")
        val unknownSizeImage = sampleEntry("stream.webp", size = 0L, mimeType = "image/webp")
        val video = sampleEntry("clip.mp4", size = 200L * 1024 * 1024, mimeType = "video/mp4")
        val hugeVideo = sampleEntry("movie.mkv", size = 600L * 1024 * 1024, mimeType = "video/x-matroska")
        val folder = sampleEntry("Photos", isDir = true, size = 0L)
        val doc = sampleEntry("notes.pdf", size = 1024L, mimeType = "application/pdf")

        assertFalse(canLoadRemotePreview(smallImage, serveInstance = null))
        assertFalse(canLoadRemotePreview(folder, serveInstance = server))
        assertFalse(canLoadRemotePreview(doc, serveInstance = server))
        assertTrue(canLoadRemotePreview(smallImage, serveInstance = server))
        assertTrue(canLoadRemotePreview(unknownSizeImage, serveInstance = server))
        assertFalse(canLoadRemotePreview(hugeImage, serveInstance = server))
        assertTrue(canLoadRemotePreview(video, serveInstance = server))
        assertFalse(canLoadRemotePreview(hugeVideo, serveInstance = server))
    }

    @Test
    fun filterAndSortRcloneEntries_keepsDirsFirstAndAppliesSortOrders() {
        val entries = listOf(
            sampleEntry("alpha.txt", size = 500L, modTime = "2026-01-01T10:00:00Z"),
            sampleEntry("Zeta", isDir = true, size = 0L, modTime = "2026-01-02T10:00:00Z"),
            sampleEntry("beta.txt", size = 5000L, modTime = "2026-01-05T10:00:00Z"),
            sampleEntry("Archive", isDir = true, size = 0L, modTime = "2026-01-03T10:00:00Z")
        )

        val descNames = filterAndSortRcloneEntries(entries, "", RcloneSortOrder.NAME_DESC).map { it.name }
        assertEquals(listOf("Zeta", "Archive", "beta.txt", "alpha.txt"), descNames)

        val bySize = filterAndSortRcloneEntries(entries, "", RcloneSortOrder.SIZE_DESC).map { it.name }
        assertEquals(listOf("Zeta", "Archive", "beta.txt", "alpha.txt"), bySize)

        val byMod = filterAndSortRcloneEntries(entries, "", RcloneSortOrder.MODIFIED_DESC).map { it.name }
        assertEquals(listOf("Archive", "Zeta", "beta.txt", "alpha.txt"), byMod)

        val filtered = filterAndSortRcloneEntries(entries, "ta", RcloneSortOrder.NAME_ASC).map { it.name }
        assertEquals(listOf("Zeta", "beta.txt"), filtered)
    }

    @Test
    fun buildRcloneFastScrollSections_onlyEmitsForNameSorts() {
        val entries = listOf(
            sampleEntry("Apple"),
            sampleEntry("Apricot"),
            sampleEntry("Banana")
        )

        val ascSections = buildRcloneFastScrollSections(entries, RcloneSortOrder.NAME_ASC)
        assertEquals(listOf(0 to "A", 2 to "B"), ascSections.map { it.itemIndex to it.label })

        assertTrue(buildRcloneFastScrollSections(entries, RcloneSortOrder.SIZE_DESC).isEmpty())
        assertTrue(buildRcloneFastScrollSections(entries, RcloneSortOrder.MODIFIED_DESC).isEmpty())
    }

    @Test
    fun displayNameForRemoteType_usesPresetOrUppercaseFallback() {
        assertEquals("Google Drive", displayNameForRemoteType("drive"))
        assertEquals("CUSTOM_BACKEND", displayNameForRemoteType("custom_backend"))
    }
}
