package com.amresalehin.emregallery.core.catalog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaCatalogDatabaseTest {
    private fun item(id: Long, date: Long) = MediaItem(
        id = id,
        uri = "content://media/external_primary/images/media/$id",
        name = "image_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1_700_000_000L + id,
        dateTakenMillis = date,
        sizeBytes = id * 1_024L,
        width = 1_600,
        height = 1_200,
        relativePath = "Pictures/Camera/",
        isVideo = false,
        dateModifiedSeconds = 1_700_000_100L + id,
        mediaStoreDateTakenMillis = date
    )

    private fun database(context: Context): MediaCatalogDatabase {
        context.deleteDatabase("media_catalog.db")
        return MediaCatalogDatabase(context)
    }

    @Test
    fun storesFullCatalogueAndPerVolumeGenerationCheckpoint() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = database(context)
        val first = item(1L, 1_600_000L)
        val second = item(2L, 1_700_000L)

        db.applyVolumeScan(
            volumeName = "external_primary",
            version = "version-1",
            generation = 42L,
            seenUris = listOf(first.uri, second.uri),
            changedItems = listOf(first, second),
            replaceVolume = true
        )

        assertEquals(listOf(second, first), db.loadAll())
        assertEquals(
            MediaCatalogVolumeState("version-1", 42L),
            db.loadVolumeState("external_primary")
        )
        db.close()
    }

    @Test
    fun incrementalScanUpdatesChangedRowsAndRemovesDeletedRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = database(context)
        val first = item(1L, 1_600_000L)
        val second = item(2L, 1_700_000L)
        db.applyVolumeScan(
            volumeName = "external_primary",
            version = "version-1",
            generation = 42L,
            seenUris = listOf(first.uri, second.uri),
            changedItems = listOf(first, second),
            replaceVolume = true
        )

        val updatedFirst = first.copy(
            name = "renamed.jpg",
            dateTakenMillis = 1_900_000L,
            dateModifiedSeconds = first.dateModifiedSeconds + 10L
        )
        db.applyVolumeScan(
            volumeName = "external_primary",
            version = "version-1",
            generation = 55L,
            seenUris = listOf(updatedFirst.uri),
            changedItems = listOf(updatedFirst),
            replaceVolume = false
        )

        val result = db.loadAll()
        assertEquals(1, result.size)
        assertEquals(updatedFirst, result.single())
        assertEquals(MediaCatalogVolumeState("version-1", 55L), db.loadVolumeState("external_primary"))
        assertEquals(setOf("external_primary"), db.volumeNamesInDatabase())
        db.close()
    }

    @Test
    fun keepsResolvedCaptureTimeWhenRawMediaStoreDateIsNotPresent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = database(context)
        val resolved = item(9L, 1_500_000L).copy(
            dateTakenMillis = 1_400_000L,
            mediaStoreDateTakenMillis = 0L
        )
        db.applyVolumeScan(
            volumeName = "external_primary",
            version = "version-1",
            generation = 1L,
            seenUris = listOf(resolved.uri),
            changedItems = listOf(resolved),
            replaceVolume = true
        )

        assertNotNull(db.loadAll().singleOrNull())
        assertEquals(resolved, db.loadAll().single())
        db.close()
    }
}
