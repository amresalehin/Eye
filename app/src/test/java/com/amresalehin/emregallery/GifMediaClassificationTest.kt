package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.MediaItem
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
}
