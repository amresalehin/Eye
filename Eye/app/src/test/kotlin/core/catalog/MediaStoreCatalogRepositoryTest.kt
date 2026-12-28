package com.amresalehin.emregallery.core.catalog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreCatalogRepositoryTest {
    private fun item() = MediaItem(
        id = 7L,
        uri = "content://media/external/images/media/7",
        name = "sample.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1_700_000_000L,
        dateTakenMillis = 1_600_000_000_000L,
        sizeBytes = 4_096L,
        width = 1_200,
        height = 800,
        relativePath = "Pictures/Sample/",
        isVideo = false,
        dateModifiedSeconds = 1_700_000_010L,
        mediaStoreDateTakenMillis = 0L
    )

    @Test
    fun reusesUnchangedMediaStoreRecordEvenWhenResolvedCaptureDateIsEmbeddedMetadata() {
        val scanned = item().copy(dateTakenMillis = 0L)
        val cached = scanned.copy(dateTakenMillis = 1_600_000_000_000L)

        assertTrue(canReuseMediaCatalogEntry(cached, scanned))
    }

    @Test
    fun refreshesRecordWhenModificationTimeChanges() {
        val cached = item()
        val scanned = cached.copy(dateModifiedSeconds = cached.dateModifiedSeconds + 1L)

        assertFalse(canReuseMediaCatalogEntry(cached, scanned))
    }

    @Test
    fun refreshesRecordWhenNameOrLocationChanges() {
        val cached = item()

        assertFalse(canReuseMediaCatalogEntry(cached, cached.copy(name = "renamed.jpg")))
        assertFalse(canReuseMediaCatalogEntry(cached, cached.copy(relativePath = "Pictures/New/")))
    }

    @Test
    fun refreshesRecordWhenRawMediaStoreCaptureDateChanges() {
        val cached = item()
        val scanned = cached.copy(mediaStoreDateTakenMillis = 1_700_000_000_000L)

        assertFalse(canReuseMediaCatalogEntry(cached, scanned))
    }
}
