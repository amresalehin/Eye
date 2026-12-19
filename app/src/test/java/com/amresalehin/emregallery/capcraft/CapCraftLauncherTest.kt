package com.amresalehin.emregallery.capcraft

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.MediaItem
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CapCraftLauncherTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CapCraftLauncher.consumePendingRefresh()
    }

    private fun sampleItem(uri: String, isVideo: Boolean = false) = MediaItem(
        id = 1L,
        uri = uri,
        name = if (isVideo) "clip.mp4" else "photo.jpg",
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        dateAddedSeconds = 1_700_000_000L,
        dateTakenMillis = 1_700_000_000_000L,
        sizeBytes = 1024L,
        width = 1920,
        height = 1080,
        relativePath = "Movies",
        isVideo = isVideo
    )

    @Test
    fun openSingleVideo_rejectsNonVideoItems() {
        val launched = CapCraftLauncher.openSingleVideo(
            context,
            sampleItem("content://media/external/images/media/1", isVideo = false)
        )
        assertFalse(launched)
        assertFalse(CapCraftLauncher.consumePendingRefresh())
    }

    @Test
    fun openMediaBatch_rejectsEmptyList() {
        assertFalse(CapCraftLauncher.openMediaBatch(context, emptyList()))
        assertFalse(CapCraftLauncher.consumePendingRefresh())
    }

    @Test
    fun noCapCraftStub_returnsFalseGracefully() {
        if (!CapCraftLauncher.isBundled) {
            assertFalse(CapCraftLauncher.openHub(context))
            assertFalse(
                CapCraftLauncher.openSingleVideo(
                    context,
                    sampleItem("content://media/external/video/media/42", isVideo = true)
                )
            )
            assertFalse(CapCraftLauncher.consumePendingRefresh())
        }
    }
}
