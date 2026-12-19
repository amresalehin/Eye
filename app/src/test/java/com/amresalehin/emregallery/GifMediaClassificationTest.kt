package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ui.shouldUseAnimatedViewer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifMediaClassificationTest {

    @Test
    fun recognizesGifFromMimeWhenFilenameHasNoGifExtension() {
        assertTrue(MediaClassifier.isGif("download_123", "image/gif"))
        assertTrue(MediaClassifier.isGif("download_123", "IMAGE/GIF; charset=binary"))
    }

    @Test
    fun recognizesGifFromCaseInsensitiveExtensionAndUrlPath() {
        assertTrue(MediaClassifier.isGif("ANIMATION.GIF", null))
        assertTrue(MediaClassifier.isGif("https://example.test/media/animation.gif?token=abc#frame"))
    }

    @Test
    fun explicitVideoMetadataTakesPrecedenceOverGifFilenameOrMime() {
        assertFalse(MediaClassifier.isGif("clip.gif", "video/mp4"))
        assertFalse(MediaClassifier.isGif("clip.gif", "image/gif", isVideo = true))
    }

    @Test
    fun explicitNonGifImageMimeTakesPrecedenceOverGifFilename() {
        assertFalse(MediaClassifier.isGif("photo.gif", "image/jpeg"))
        assertFalse(MediaClassifier.isGif("photo.gif", "image/webp"))
    }

    @Test
    fun classifiesMediaItemUsingItsMimeAndVideoFlag() {
        val gif = MediaItem(
            id = 1L,
            uri = "content://media/external/images/media/1",
            name = "downloaded_file",
            mimeType = "image/gif",
            dateAddedSeconds = 1L,
            dateTakenMillis = 1_000L,
            sizeBytes = 12_000L,
            width = 320,
            height = 240,
            relativePath = "Pictures/GIFs",
            isVideo = false
        )
        val videoWithGifName = gif.copy(
            id = 2L,
            name = "preview.gif",
            mimeType = "video/mp4",
            isVideo = true
        )

        assertTrue(MediaClassifier.isGif(gif))
        assertFalse(MediaClassifier.isGif(videoWithGifName))
    }

    @Test
    fun animatedViewerRoutesGifsAndMislabeledGifFilesWhileExcludingVideos() {
        val standardGif = MediaItem(
            id = 10L,
            uri = "content://media/external/images/media/10",
            name = "funny_cat.gif",
            mimeType = "image/gif",
            dateAddedSeconds = 1L,
            dateTakenMillis = 1_000L,
            sizeBytes = 24_000L,
            width = 480,
            height = 360,
            relativePath = "Pictures/GIFs",
            isVideo = false
        )
        val mislabeledGif = standardGif.copy(
            id = 11L,
            uri = "content://media/external/images/media/11",
            name = "downloaded_anim.gif",
            mimeType = "image/jpeg"
        )
        val videoNamedGif = standardGif.copy(
            id = 12L,
            uri = "content://media/external/video/media/12",
            name = "loop.gif",
            mimeType = "video/mp4",
            isVideo = true
        )
        val regularPhoto = standardGif.copy(
            id = 13L,
            uri = "content://media/external/images/media/13",
            name = "IMG_0001.jpg",
            mimeType = "image/jpeg"
        )

        assertTrue(shouldUseAnimatedViewer(standardGif))
        assertTrue(shouldUseAnimatedViewer(mislabeledGif))
        assertFalse(shouldUseAnimatedViewer(videoNamedGif))
        assertFalse(shouldUseAnimatedViewer(regularPhoto))
    }
}
