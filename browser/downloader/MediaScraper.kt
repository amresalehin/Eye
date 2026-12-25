package com.amresalehin.emregallery.browser.downloader

import com.amresalehin.emregallery.core.media.DeliveryProtocol
import com.amresalehin.emregallery.core.media.LiveStatus
import com.amresalehin.emregallery.core.media.MediaCategory
import com.amresalehin.emregallery.core.media.MediaKind

data class MediaProvenance(
    val extractorEngine: String = "Static HTML",
    val pageUrl: String = "",
    val domSelector: String? = null
)


/**
 * Metadata captured from a rendered HTML5 video element. The source list is used to
 * associate the element's poster/duration with an HLS/DASH request intercepted separately.
 */
data class PlayerMediaMetadata(
    val posterUrl: String? = null,
    val durationMillis: Long? = null,
    val sourceUrls: List<String> = emptyList(),
    val title: String? = null,
    val isVisible: Boolean = true
)

data class ScrapedMediaItem(
    val id: String,
    val url: String,
    val title: String,
    val isVideo: Boolean = false,
    val isAudio: Boolean = false,
    val isStream: Boolean = false,
    val category: MediaCategory = when {
        isVideo -> MediaCategory.VIDEOS
        isAudio -> MediaCategory.AUDIO
        isStream -> MediaCategory.VIDEOS
        else -> MediaCategory.IMAGES
    },
    val format: String = when {
        isStream -> "HLS/DASH"
        isVideo -> "MP4"
        isAudio -> "AUDIO"
        else -> "IMAGE"
    },
    val thumbnailUrl: String? = null,
    val source: String = "Static HTML",
    val mimeType: String = when {
        isStream -> "application/x-mpegURL"
        isVideo -> "video/mp4"
        isAudio -> "audio/mpeg"
        else -> "image/jpeg"
    },
    val resolutionHint: String? = null,
    val sizeBytes: Long? = null,
    val provenance: MediaProvenance = MediaProvenance(extractorEngine = source),
    val metadata: Map<String, String> = emptyMap(),
    val downloadHeaders: Map<String, String> = emptyMap(),
    val detectedAt: Long = System.currentTimeMillis(),
    val durationMillis: Long? = null,
    val mediaKind: MediaKind = MediaKind.infer(url, mimeType, isVideo, isAudio, isStream, category.name),
    val deliveryProtocol: DeliveryProtocol = DeliveryProtocol.infer(url, mimeType, isStream),
    val liveStatus: LiveStatus = LiveStatus.UNKNOWN
)

data class ScrapeResult(
    val sourceUrl: String,
    val pageTitle: String,
    val domain: String,
    val items: List<ScrapedMediaItem>,
    val errorMessage: String? = null
)
