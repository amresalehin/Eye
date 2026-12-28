package com.amresalehin.emre.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataClipboardTest {

    private fun richMeta(): UnifiedMediaMetadata = UnifiedMediaMetadata(
        mediaUri = "content://media/external/images/media/10",
        make = "Fujifilm",
        model = "X-T5",
        lens = "XF 35mm f/1.4 R",
        software = "Capture One",
        iso = 400,
        aperture = 1.4,
        shutterSeconds = 0.004,
        focalLengthMm = 35.0,
        focalLength35mm = 53,
        exposureBiasEv = -0.3,
        captureDateMillis = 1_780_308_000_000L,
        offsetTimeOriginal = "+05:30",
        latitude = 22.5200,
        longitude = 88.3600,
        altitudeMeters = 12.5,
        city = "Kolkata",
        state = "West Bengal",
        country = "India",
        title = "Evening Walk",
        description = "Monsoon clouds over Ballygunge",
        author = "Amre Salehin",
        copyright = "© 2026 Amre Salehin",
        keywords = listOf("street", "monsoon", "fujifilm"),
        rating = 5,
        label = "Select"
    )

    @Test
    fun availableGroups_andDefaults_excludeCameraExifByDefault() {
        val snapshot = CopiedMetadataSnapshot(
            sourceUri = "content://media/external/images/media/10",
            sourceName = "DSCF0010.JPG",
            metadata = richMeta()
        )

        assertEquals(MetadataCopyGroup.entries.toList(), snapshot.availableGroups())
        val defaults = snapshot.defaultSelectedGroups()
        assertTrue(MetadataCopyGroup.LOCATION in defaults)
        assertTrue(MetadataCopyGroup.DATE_TIME in defaults)
        assertTrue(MetadataCopyGroup.DESCRIPTION in defaults)
        assertTrue(MetadataCopyGroup.KEYWORDS in defaults)
        assertTrue(MetadataCopyGroup.AUTHOR_COPYRIGHT in defaults)
        assertFalse(MetadataCopyGroup.CAMERA_EXIF in defaults)
    }

    @Test
    fun toEditPatch_copiesOnlySelectedGroupsAndRespectsKeywordMode() {
        val snapshot = CopiedMetadataSnapshot(
            sourceUri = "content://media/external/images/media/10",
            sourceName = "DSCF0010.JPG",
            metadata = richMeta()
        )

        val locAndKeywordsMerge = snapshot.toEditPatch(
            selectedGroups = setOf(MetadataCopyGroup.LOCATION, MetadataCopyGroup.KEYWORDS),
            replaceKeywords = false
        )
        assertTrue(locAndKeywordsMerge.hasAnyChange)
        assertEquals(22.5200, locAndKeywordsMerge.setLatitude ?: 0.0, 0.0001)
        assertEquals(88.3600, locAndKeywordsMerge.setLongitude ?: 0.0, 0.0001)
        assertEquals(12.5, locAndKeywordsMerge.setAltitudeMeters ?: 0.0, 0.01)
        assertEquals("Kolkata", locAndKeywordsMerge.city)
        assertEquals(listOf("street", "monsoon", "fujifilm"), locAndKeywordsMerge.keywordsAdd)
        assertNull(locAndKeywordsMerge.keywordsReplace)
        assertNull(locAndKeywordsMerge.setCaptureDateMillis)
        assertNull(locAndKeywordsMerge.title)
        assertNull(locAndKeywordsMerge.make)

        val keywordsReplace = snapshot.toEditPatch(
            selectedGroups = setOf(MetadataCopyGroup.KEYWORDS),
            replaceKeywords = true
        )
        assertTrue(keywordsReplace.keywordsAdd.isEmpty())
        assertEquals(listOf("street", "monsoon", "fujifilm"), keywordsReplace.keywordsReplace)

        val emptyPatch = snapshot.toEditPatch(selectedGroups = emptySet())
        assertFalse(emptyPatch.hasAnyChange)
    }

    @Test
    fun clipboardSingleton_updatesAndClearsSnapshot() {
        MetadataClipboard.clear()
        assertFalse(MetadataClipboard.hasClipboard())

        MetadataClipboard.copy("content://media/1", "IMG_001.JPG", richMeta())
        assertTrue(MetadataClipboard.hasClipboard())
        assertEquals("IMG_001.JPG", MetadataClipboard.snapshot.value?.sourceName)

        MetadataClipboard.clear()
        assertFalse(MetadataClipboard.hasClipboard())
        assertNull(MetadataClipboard.snapshot.value)
    }
}
