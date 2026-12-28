package com.amresalehin.emregallery.core.media

import java.util.Locale

/**
 * Content kind is independent from the protocol used to deliver it.
 */
enum class MediaKind(val label: String, val singularLabel: String) {
    IMAGE("Images", "Image"), VIDEO("Videos", "Video"), AUDIO("Audio", "Audio"),
    DOCUMENT("Documents", "Document"), ARCHIVE("Archives", "Archive"),
    SUBTITLE("Subtitles", "Subtitle"), PLAYLIST("Playlists", "Playlist"),
    FONT("Fonts", "Font"), MODEL_3D("3D Models", "3D model"), OTHER("Other", "File");

    fun toLegacyCategory(): MediaCategory = when (this) {
        IMAGE -> MediaCategory.IMAGES; VIDEO -> MediaCategory.VIDEOS; AUDIO -> MediaCategory.AUDIO
        DOCUMENT -> MediaCategory.DOCUMENTS; ARCHIVE -> MediaCategory.ARCHIVES
        SUBTITLE -> MediaCategory.SUBTITLES; PLAYLIST -> MediaCategory.PLAYLISTS
        FONT -> MediaCategory.FONTS; MODEL_3D -> MediaCategory.MODELS_3D; OTHER -> MediaCategory.OTHER
    }

    companion object {
        fun fromStorage(value: String?, fallback: MediaKind = OTHER): MediaKind {
            val key = value?.trim()?.uppercase(Locale.ROOT).orEmpty().replace('-', '_').replace(' ', '_')
            return when (key) {
                "IMAGE", "IMAGES", "PHOTO", "PHOTOS" -> IMAGE
                "VIDEO", "VIDEOS", "STREAM", "STREAMS" -> VIDEO
                "AUDIO", "MUSIC" -> AUDIO
                "DOCUMENT", "DOCUMENTS", "DOC" -> DOCUMENT
                "ARCHIVE", "ARCHIVES", "COMPRESSED" -> ARCHIVE
                "SUBTITLE", "SUBTITLES", "CAPTIONS" -> SUBTITLE
                "PLAYLIST", "PLAYLISTS" -> PLAYLIST
                "FONT", "FONTS" -> FONT
                "MODEL_3D", "3D_MODEL", "3D_MODELS", "MODEL3D" -> MODEL_3D
                "OTHER", "FILE", "FILES" -> OTHER
                else -> fallback
            }
        }
        fun infer(url: String, mimeType: String? = null, isVideo: Boolean = false,
                  isAudio: Boolean = false, isStream: Boolean = false, legacyCategory: String? = null): MediaKind {
            // Explicit extractor semantics can be more reliable than a misleading preview MIME
            // (e.g. a video payload accompanied by image/gif poster metadata).
            if (isAudio) return AUDIO
            if (isVideo || isStream) return VIDEO
            val c = MediaClassifier.classify(url, mimeType)
            if (c.mediaKind != OTHER) return c.mediaKind
            return fromStorage(legacyCategory, c.mediaKind)
        }
    }
}

enum class DeliveryProtocol(val label: String) {
    DIRECT("Direct"), PROGRESSIVE_HTTP("Progressive HTTP"), HLS("HLS"), DASH("DASH"), OTHER("Other");
    companion object {
        fun fromStorage(value: String?, fallback: DeliveryProtocol = DIRECT): DeliveryProtocol =
            when (value?.trim()?.uppercase(Locale.ROOT).orEmpty()) {
                "HLS", "M3U8", "HLS (M3U8)" -> HLS
                "DASH", "MPD", "DASH (MPD)" -> DASH
                "PROGRESSIVE_HTTP", "PROGRESSIVE", "HTTP" -> PROGRESSIVE_HTTP
                "DIRECT", "FILE" -> DIRECT
                "OTHER" -> OTHER
                else -> fallback
            }
        fun infer(url: String, mimeType: String? = null, legacyStream: Boolean = false): DeliveryProtocol {
            val path = url.lowercase(Locale.ROOT).substringBefore('?').substringBefore('#')
            val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
            return when {
                path.endsWith(".m3u8") || mime.contains("mpegurl") -> HLS
                path.endsWith(".mpd") || mime.contains("dash+xml") -> DASH
                legacyStream -> OTHER
                path.startsWith("http://") || path.startsWith("https://") -> PROGRESSIVE_HTTP
                else -> DIRECT
            }
        }
    }
}

/** Live state must be inferred from manifest/player evidence, never from HLS/DASH alone. */
enum class LiveStatus(val label: String) {
    LIVE("Live"), VOD("VOD"), EVENT("Event"), UNKNOWN("Unknown");
    companion object {
        fun fromStorage(value: String?, fallback: LiveStatus = UNKNOWN): LiveStatus =
            value?.trim()?.uppercase(Locale.ROOT)?.let { key -> values().firstOrNull { it.name == key } } ?: fallback
    }
}

/** Legacy category retained for backwards-compatible persisted records and extractor payloads. */
enum class MediaCategory(val label: String) {
    ALL("All"), IMAGES("Images"), VIDEOS("Videos"), AUDIO("Audio"), STREAMS("Streams"),
    DOCUMENTS("Documents"), ARCHIVES("Archives"), SUBTITLES("Subtitles"), PLAYLISTS("Playlists"),
    FONTS("Fonts"), MODELS_3D("3D Models"), OTHER("Other")
}

/**
 * Extraction source indicator for transparency.
 */
enum class ExtractionSource(val label: String) {
    GALLERY_DL("gallery-dl"),
    STATIC_HTML("HTML"),
    DOM_SCRAPE("DOM"),
    CSS_BACKGROUND("CSS"),
    SRCSET("Srcset"),
    NETWORK_INTERCEPT("Network"),
    IFRAME("iFrame")
}

enum class BrowserSearchEngine(val label: String, val shortLabel: String, val searchUrl: String) {
    BRAVE("Brave Search", "Brave", "https://search.brave.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "DDG", "https://duckduckgo.com/?q="),
    GOOGLE("Google", "Google", "https://www.google.com/search?q="),
    BING("Bing", "Bing", "https://www.bing.com/search?q="),
    STARTPAGE("Startpage", "SP", "https://www.startpage.com/do/search?q="),
    QWANT("Qwant", "Qwant", "https://www.qwant.com/?q="),
    ECOSIA("Ecosia", "Ecosia", "https://www.ecosia.org/search?q="),
    WIKIPEDIA("Wikipedia", "Wiki", "https://en.wikipedia.org/wiki/Special:Search?search=")
}

data class ClassificationResult(
    val category: MediaCategory,
    val format: String,
    val mimeType: String,
    val isVideo: Boolean,
    val isAudio: Boolean,
    val isStream: Boolean,
    val mediaKind: MediaKind = when {
        isAudio -> MediaKind.AUDIO
        isVideo || isStream -> MediaKind.VIDEO
        else -> MediaKind.fromStorage(category.name)
    },
    val deliveryProtocol: DeliveryProtocol = DeliveryProtocol.infer(format, mimeType, isStream),
    val liveStatus: LiveStatus = LiveStatus.UNKNOWN
)
