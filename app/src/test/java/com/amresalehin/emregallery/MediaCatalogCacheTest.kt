package com.amresalehin.emregallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.MediaCatalogCache
import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaCatalogCacheTest {
    @Test
    fun persistsCompleteMediaMetadataAndResolvedCaptureTime() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.noBackupFilesDir, "media_catalog.bin").delete()
        val expected = listOf(
            MediaItem(
                id = 19L,
                uri = "content://media/external/images/media/19",
                name = "holiday.jpg",
                mimeType = "image/jpeg",
                dateAddedSeconds = 1_700_000_000L,
                dateTakenMillis = 1_600_000_000_000L,
                sizeBytes = 8_192L,
                width = 1_920,
                height = 1_080,
                relativePath = "Pictures/Holiday/",
                isVideo = false,
                durationMillis = 0L,
                isTrashed = false,
                orientationDegrees = 0,
                dateModifiedSeconds = 1_700_000_100L,
                mediaStoreDateTakenMillis = 0L
            )
        )

        MediaCatalogCache.write(context, expected)
        val actual = MediaCatalogCache.read(context)

        assertNotNull(actual)
        assertEquals(expected, actual)
    }
}
