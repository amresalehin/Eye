package com.amresalehin.emregallery.ui

import androidx.media3.common.PlaybackException
import java.util.Locale

enum class PlaybackSourceType {
    PROGRESSIVE,
    HLS,
    DASH
}

/**
 * Resolves streaming source type using real path extensions and declared MIME types.
 * Query parameter values are intentionally ignored so words such as "dash" in a signed
 * URL or tracking parameter cannot misclassify an ordinary MP4 file.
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

    /**
     * Android content/file URIs represent device-local media in the gallery. Prefer
     * LibVLC for those items so its demuxer and codec modules are the primary offline
     * playback path, not merely a fallback after Media3 fails.
     */
    fun isLocalMediaUri(uri: String): Boolean {
        if (uri.isBlank()) return false
        val scheme = uri.substringBefore(':', missingDelimiterValue = "")
            .trim()
            .lowercase(Locale.ROOT)
        return scheme.isBlank() || scheme in setOf("content", "file", "android.resource")
    }

    /**
     * Prefer LibVLC for offline media and protocols for which this build has no
     * corresponding Media3 source module. HTTPS/HLS/DASH remain Media3-first.
     */
    fun prefersLibVlc(uri: String): Boolean {
        if (isLocalMediaUri(uri)) return true
        val scheme = uri.substringBefore(':', missingDelimiterValue = "")
            .trim()
            .lowercase(Locale.ROOT)
        return scheme in setOf(
            "rtsp",
            "rtmp",
            "rtmps",
            "rtp",
            "udp",
            "mms",
            "mmsh",
            "smb",
            "ftp",
            "ftps"
        )
    }

    fun isDrmUri(uri: String): Boolean {
        val scheme = uri.substringBefore(':', missingDelimiterValue = "")
            .trim()
            .lowercase(Locale.ROOT)
        return scheme in setOf("skd", "widevine", "playready", "drm")
    }

    /**
     * A fallback is useful for decoder/container/manifest incompatibility, not for
     * HTTP failures, missing files, DRM, or transient resource reclamation.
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
