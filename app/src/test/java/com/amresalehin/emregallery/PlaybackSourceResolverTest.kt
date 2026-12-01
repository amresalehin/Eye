package com.amresalehin.emregallery

import androidx.media3.common.PlaybackException
import com.amresalehin.emregallery.ui.PlaybackSourceResolver
import com.amresalehin.emregallery.ui.PlaybackSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourceResolverTest {

    @Test
    fun recognizesHlsFromPathAndMimeType() {
        assertEquals(
            PlaybackSourceType.HLS,
            PlaybackSourceResolver.resolve("https://cdn.example/video.m3u8?token=abc")
        )
        assertEquals(
            PlaybackSourceType.HLS,
            PlaybackSourceResolver.resolve(
                "https://cdn.example/manifest?id=17",
                "application/vnd.apple.mpegurl; charset=utf-8"
            )
        )
    }

    @Test
    fun recognizesDashFromPathAndMimeType() {
        assertEquals(
            PlaybackSourceType.DASH,
            PlaybackSourceResolver.resolve("https://cdn.example/stream.mpd?sig=xyz")
        )
        assertEquals(
            PlaybackSourceType.DASH,
            PlaybackSourceResolver.resolve(
                "https://cdn.example/manifest",
                "application/dash+xml"
            )
        )
    }

    @Test
    fun routesVlcNativeNetworkProtocolsToLibVlc() {
        assertTrue(PlaybackSourceResolver.prefersLibVlc("rtsp://camera.example/live"))
        assertTrue(PlaybackSourceResolver.prefersLibVlc("rtmp://stream.example/app/key"))
        assertTrue(PlaybackSourceResolver.prefersLibVlc("smb://server.example/share/video.mkv"))
        assertTrue(PlaybackSourceResolver.prefersLibVlc("content://media/external/video/123"))
        assertTrue(PlaybackSourceResolver.prefersLibVlc("file:///storage/emulated/0/Movies/clip.mkv"))
        assertTrue(PlaybackSourceResolver.prefersLibVlc("android.resource://com.example/raw/sample"))
        assertFalse(PlaybackSourceResolver.prefersLibVlc("https://cdn.example/video.m3u8"))
        assertFalse(PlaybackSourceResolver.isLocalMediaUri("https://cdn.example/video.mp4"))
        assertFalse(PlaybackSourceResolver.isLocalMediaUri(""))
    }

    @Test
    fun wordsInQueryParametersDoNotMisclassifyProgressiveVideo() {
        assertEquals(
            PlaybackSourceType.PROGRESSIVE,
            PlaybackSourceResolver.resolve("https://cdn.example/clip.mp4?campaign=dash")
        )
        assertEquals(
            PlaybackSourceType.PROGRESSIVE,
            PlaybackSourceResolver.resolve("https://cdn.example/clip.mp4")
        )
    }

    @Test
    fun fallbackIsLimitedToDecodeAndUnsupportedContainerErrors() {
        assertTrue(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                "content://media/external/video/media/12"
            )
        )
        assertTrue(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                "https://cdn.example/clip.avi"
            )
        )
        assertTrue(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                "https://cdn.example/odd-container.bin"
            )
        )
        assertTrue(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
                "https://cdn.example/live-manifest"
            )
        )
        assertTrue(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
                "https://cdn.example/wrong-content-type"
            )
        )
        assertFalse(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                "https://cdn.example/clip.mp4"
            )
        )
    }

    @Test
    fun drmUrisAndDrmFailuresNeverTriggerFallback() {
        assertTrue(PlaybackSourceResolver.isDrmUri("skd://license.example/key"))
        assertFalse(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                "skd://license.example/key"
            )
        )
        assertFalse(
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(
                PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR,
                "https://cdn.example/encrypted.mpd"
            )
        )
    }
}
