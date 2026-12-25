package com.amresalehin.emregallery.core.media

import androidx.media3.common.PlaybackException
import java.util.Locale

enum class PlaybackSourceType {
    PROGRESSIVE,
    HLS,
    DASH
}

/**
 * Resolves a stream from its path and declared MIME type. Query parameters are ignored:
 * signed URLs and tracking parameters must not change the media source type.
 */
object PlaybackSourceResolver {
    private val hlsMimeTypes = setOf(
        "application/vnd.apple.mpegurl",
        "application/x-mpegurl",
        "application/mpegurl",
        "audio/mpegurl",
        "audio/x-mpegurl"
    )

    fun resolve(uri: String, declaredMimeType: String? = null): PlaybackSourceType {
        val mime = declaredMimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        val path = uri
            .substringBefore('#')
            .substringBefore('?')
            .lowercase(Locale.ROOT)
            .substringAfterLast('/')

        return when {
            mime in hlsMimeTypes || mime.contains("mpegurl") -> PlaybackSourceType.HLS
            mime == "application/dash+xml" || mime.contains("dash+xml") -> PlaybackSourceType.DASH
            path.endsWith(".m3u8") -> PlaybackSourceType.HLS
            path.endsWith(".mpd") -> PlaybackSourceType.DASH
            else -> PlaybackSourceType.PROGRESSIVE
        }
    }

    fun isLocalMediaUri(uri: String): Boolean {
        if (uri.isBlank()) return false
        val scheme = uri.substringBefore(':', missingDelimiterValue = "")
            .trim()
            .lowercase(Locale.ROOT)
        return scheme.isBlank() || scheme in setOf("content", "file", "android.resource")
    }

    /**
     * Media3's standard data sources cover local content/file resources and HTTP(S).
     * Protocols without a configured Media3 source module are routed directly to LibVLC.
     */
    fun prefersLibVlc(uri: String): Boolean {
        val scheme = uri.substringBefore(':', missingDelimiterValue = "")
            .trim()
            .lowercase(Locale.ROOT)
        return scheme !in setOf(
            "", "http", "https", "content", "file", "android.resource", "asset", "data"
        )
    }

    fun isDrmUri(uri: String): Boolean {
        val scheme = uri.substringBefore(':', missingDelimiterValue = "")
            .trim()
            .lowercase(Locale.ROOT)
        return scheme in setOf("skd", "widevine", "playready", "drm")
    }

    /**
     * Audio-only fallback is for failed video decoding only. It runs at most once
     * and must never be used to bypass a DRM-protected source.
     */
    fun shouldStartAudioOnlyFallback(
        isVideo: Boolean,
        uri: String,
        fallbackAlreadyAttempted: Boolean
    ): Boolean {
        return isVideo && !fallbackAlreadyAttempted && !isDrmUri(uri)
    }

    /**
     * Only decode/container/manifest incompatibility should trigger a player fallback.
     * Network failures, missing resources and DRM errors must remain visible as such.
     */
    fun shouldAttemptLibVlcFallback(errorCode: Int, uri: String): Boolean {
        if (isDrmUri(uri)) return false
        return errorCode in setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE
        )
    }
}
