package com.amresalehin.emregallery.imagetoolbox

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImageToolboxLauncherTest {

    private fun sampleItem(uri: String, isVideo: Boolean = false) = MediaItem(
        id = 1L,
        uri = uri,
        name = if (isVideo) "clip.mp4" else "photo.jpg",
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        dateAddedSeconds = 1_700_000_000L,
        dateTakenMillis = 1_700_000_000_000L,
        sizeBytes = 1024L,
        width = 1000,
        height = 800,
        relativePath = "Pictures",
        isVideo = isVideo
    )

    @Test
    fun openSingleEdit_ignoresVideoItems() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val launched = ImageToolboxLauncher.openSingleEdit(context, sampleItem("content://media/video/1", isVideo = true))
        assertFalse(launched)
        assertFalse(ImageToolboxLauncher.consumePendingRefresh())
    }

    @Test
    fun openBatchEdit_ignoresEmptyOrVideoOnlyLists() {
        val context: Context = ApplicationProvider.getApplicationContext()
        assertFalse(ImageToolboxLauncher.openBatchEdit(context, emptyList()))
        assertFalse(ImageToolboxLauncher.openBatchEdit(context, listOf(sampleItem("content://media/video/2", isVideo = true))))
        assertFalse(ImageToolboxLauncher.consumePendingRefresh())
    }
}
