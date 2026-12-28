package com.amresalehin.emre.browser.downloader.capture

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.amresalehin.emre.browser.adblock.AdBlockEngine
import com.amresalehin.emre.browser.downloader.MediaProvenance
import com.amresalehin.emre.browser.downloader.ScrapedMediaItem
import com.amresalehin.emre.core.media.ContentAwareMediaFilter
import com.amresalehin.emre.core.media.ExtractionSource
import com.amresalehin.emre.core.media.MediaCategory
import com.amresalehin.emre.core.media.MediaClassifier
import com.amresalehin.emre.core.media.MediaKind
import com.amresalehin.emre.core.network.OkHttpDownloader
import java.util.Locale

/**
 * Network request interception, candidate URL classification, and [ScrapedMediaItem] assembly.
 */
internal object MediaNetworkInterceptor {

    private val IMAGE_FORMAT_QUERY_REGEX = Regex("""[?&](?:format|fmt|ext)=(?:jpg|jpeg|png|webp|avif)""")

    fun buildMediaItem(
        rawUrl: String,
        source: ExtractionSource,
        baseUrl: String,
        poster: String? = null,
        resolutionHint: String? = null,
        mimeHint: String? = null,
        indexHint: Int = 0,
        durationMillis: Long? = null,
        precomputedCookieHeader: String? = null,
        additionalHeaders: Map<String, String> = emptyMap()
    ): ScrapedMediaItem? {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("blob:", ignoreCase = true)) return null
        if (trimmed.startsWith("data:", ignoreCase = true) && !MediaClassifier.isSubstantialDataUri(trimmed)) return null
        if (MediaClassifier.isMediaFragment(trimmed)) return null
        if (AdBlockEngine.isAdOrTracker(trimmed)) return null

        val resolved = MediaClassifier.resolveUrl(trimmed, baseUrl) ?: return null
        val normalizedMimeHint = mimeHint?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val hasMediaMimeHint = normalizedMimeHint.startsWith("image/") ||
            normalizedMimeHint.startsWith("video/") ||
            normalizedMimeHint.startsWith("audio/") ||
            normalizedMimeHint.contains("mpegurl") ||
            normalizedMimeHint.contains("dash+xml")
        if (!MediaClassifier.isValidMedia(resolved) && !hasMediaMimeHint) return null
        if (MediaClassifier.isMediaFragment(resolved)) return null

        val resolvedInfo = MediaClassifier.resolveOriginalMedia(resolved)
        val cleanedUrl = MediaClassifier.cleanMediaUrl(resolvedInfo.mediaUrl)
        if (MediaClassifier.isMediaFragment(cleanedUrl)) return null

        val classification = MediaClassifier.classify(cleanedUrl, mimeHint)
        val isVidAudStream = classification.isVideo || classification.isAudio || classification.isStream
        val title = resolvedInfo.cleanTitle ?: MediaClassifier.deriveFileName(cleanedUrl, classification.format, indexHint)

        if (ContentAwareMediaFilter.isUiChromeUrl(
                url = cleanedUrl,
                title = title,
                isVideoOrAudioOrStream = isVidAudStream
            )
        ) {
            return null
        }

        val thumb = resolvedInfo.thumbnailUrl ?: poster ?: if (classification.category == MediaCategory.IMAGES) resolved else poster

        val headers = mutableMapOf<String, String>()
        headers["Referer"] = baseUrl
        headers["User-Agent"] = OkHttpDownloader.DEFAULT_USER_AGENT
        headers.putAll(MediaCaptureParsers.filterDownloadHeaders(additionalHeaders))
        val cookieStr = sequenceOf(
            headers["Cookie"],
            precomputedCookieHeader,
            OkHttpDownloader.sharedCookieJar.getCookieString(resolved),
            OkHttpDownloader.sharedCookieJar.getCookieString(baseUrl)
        ).firstOrNull { !it.isNullOrBlank() }
        if (!cookieStr.isNullOrBlank()) {
            headers["Cookie"] = cookieStr
        } else {
            headers.remove("Cookie")
        }

        val metadataMap = mutableMapOf<String, String>()
        resolutionHint?.let { metadataMap["resolution"] = it }
        mimeHint?.let { metadataMap["mime_hint"] = it }
        durationMillis?.takeIf { it > 0L }?.let { metadataMap["duration_ms"] = it.toString() }
        metadataMap["source_url"] = baseUrl

        return ScrapedMediaItem(
            id = "captured_${indexHint}_${System.currentTimeMillis()}_${cleanedUrl.hashCode()}",
            url = cleanedUrl,
            title = title,
            isVideo = classification.isVideo,
            isAudio = classification.isAudio,
            isStream = classification.isStream,
            category = classification.category,
            format = classification.format,
            mediaKind = classification.mediaKind,
            deliveryProtocol = classification.deliveryProtocol,
            liveStatus = classification.liveStatus,
            thumbnailUrl = thumb,
            source = source.label,
            mimeType = classification.mimeType,
            resolutionHint = resolutionHint,
            durationMillis = durationMillis?.takeIf { it > 0L },
            provenance = MediaProvenance(
                extractorEngine = "MediaCaptureEngine (${source.label})",
                pageUrl = baseUrl,
                domSelector = if (source == ExtractionSource.NETWORK_INTERCEPT) "network_request" else null
            ),
            metadata = metadataMap,
            downloadHeaders = headers
        )
    }

    fun matchCandidateMediaUrl(request: WebResourceRequest): String? {
        val reqUrl = request.url.toString()
        if (MediaClassifier.isMediaFragment(reqUrl)) return null

        val reqLower = reqUrl.lowercase()
        val cleanReqPath = reqLower.substringBefore("?").substringBefore("#")
        val headers = request.requestHeaders ?: emptyMap()
        fun header(name: String): String = headers.entries.firstOrNull {
            it.key.equals(name, ignoreCase = true)
        }?.value.orEmpty().lowercase(Locale.ROOT)
        val acceptHeader = header("Accept")
        val destination = header("Sec-Fetch-Dest")
        val looksLikeManifest = reqLower.contains(".m3u8") || reqLower.contains(".mpd") ||
            reqLower.contains("chunklist") || reqLower.contains("manifest.mpd") ||
            reqLower.contains("format=hls") || reqLower.contains("type=m3u8")
        val videoRequestHint = destination == "video" ||
            (acceptHeader.startsWith("video/") && !acceptHeader.contains("text/html") && !acceptHeader.contains("*/*"))
        val audioRequestHint = destination == "audio" ||
            (acceptHeader.startsWith("audio/") && !acceptHeader.contains("video/") &&
                !acceptHeader.contains("image/") && !acceptHeader.contains("text/html") &&
                !acceptHeader.contains("*/*"))

        if ((cleanReqPath.endsWith(".html") || cleanReqPath.endsWith(".htm") ||
            cleanReqPath.endsWith(".php") || cleanReqPath.endsWith(".js") || cleanReqPath.endsWith(".css") ||
            cleanReqPath.endsWith(".do") || cleanReqPath.endsWith(".asp") || cleanReqPath.endsWith(".aspx")) &&
            !looksLikeManifest && !videoRequestHint && !audioRequestHint
        ) {
            return null
        }

        if (cleanReqPath.contains("/api/") || cleanReqPath.contains("/apis/") ||
            cleanReqPath.contains("/youtubei/") || cleanReqPath.contains("/stats/") ||
            cleanReqPath.contains("/log") || cleanReqPath.contains("/logging") ||
            cleanReqPath.contains("/ptracking") || cleanReqPath.contains("/beacon") ||
            cleanReqPath.contains("/telemetry") || cleanReqPath.contains("/metrics") ||
            cleanReqPath.contains("generate_204") || cleanReqPath.contains("/recaptcha") ||
            (cleanReqPath.contains("/embed/") && !looksLikeManifest && !videoRequestHint) ||
            cleanReqPath.contains("play.google.com/log") ||
            cleanReqPath.contains("youtube.com/api/") || cleanReqPath.contains("/wiki/") ||
            cleanReqPath.contains("/geohack") || cleanReqPath.contains("centralautologin")
        ) {
            return null
        }

        val isStream = looksLikeManifest || cleanReqPath.endsWith(".m3u8") ||
            cleanReqPath.endsWith(".mpd") || cleanReqPath.contains("chunklist") ||
            acceptHeader.contains("mpegurl") || acceptHeader.contains("dash+xml")
        val isVideo = isStream || cleanReqPath.endsWith(".mp4") || cleanReqPath.endsWith(".webm") ||
            cleanReqPath.endsWith(".mov") || cleanReqPath.endsWith(".mkv") ||
            videoRequestHint

        val isAudio = cleanReqPath.endsWith(".mp3") || cleanReqPath.endsWith(".m4a") ||
            cleanReqPath.endsWith(".aac") || cleanReqPath.endsWith(".wav") ||
            cleanReqPath.endsWith(".ogg") || cleanReqPath.endsWith(".flac") ||
            cleanReqPath.endsWith(".opus") || audioRequestHint

        val hasImageExt = cleanReqPath.endsWith(".jpg") || cleanReqPath.endsWith(".jpeg") ||
            cleanReqPath.endsWith(".png") || cleanReqPath.endsWith(".webp") ||
            cleanReqPath.endsWith(".gif") || cleanReqPath.endsWith(".avif") ||
            cleanReqPath.endsWith(".svg") || cleanReqPath.endsWith(".bmp") ||
            cleanReqPath.contains("/vi/") || cleanReqPath.contains("/vi_webp/") ||
            IMAGE_FORMAT_QUERY_REGEX.containsMatchIn(reqLower)

        val isImage = hasImageExt && !acceptHeader.contains("text/html")

        val inferredKind = MediaClassifier.classify(reqUrl, null).mediaKind
        return when {
            isVideo || isStream -> MediaClassifier.cleanMediaUrl(reqUrl)
            isAudio || isImage -> reqUrl
            inferredKind != MediaKind.OTHER -> reqUrl
            else -> null
        }
    }

    fun shouldInterceptRequest(
        request: WebResourceRequest?,
        baseUrl: String,
        onMediaDiscovered: (ScrapedMediaItem) -> Unit
    ): WebResourceResponse? {
        if (request == null) return null

        if (AdBlockEngine.shouldBlockRequest(request, baseUrl)) {
            return AdBlockEngine.createEmptyResponse()
        }

        val candidateUrl = matchCandidateMediaUrl(request) ?: return null
        val destination = request.requestHeaders?.entries?.firstOrNull {
            it.key.equals("Sec-Fetch-Dest", ignoreCase = true)
        }?.value.orEmpty().lowercase(Locale.ROOT)
        val accept = request.requestHeaders?.entries?.firstOrNull {
            it.key.equals("Accept", ignoreCase = true)
        }?.value.orEmpty().lowercase(Locale.ROOT)
        val isStrictAudioAccept = accept.startsWith("audio/") && !accept.contains("video/") &&
            !accept.contains("image/") && !accept.contains("text/html") && !accept.contains("*/*")
        val isStrictVideoAccept = accept.startsWith("video/") && !accept.contains("text/html") &&
            !accept.contains("*/*")
        val mimeHint = when {
            candidateUrl.contains(".m3u8", true) && (destination == "audio" || isStrictAudioAccept) -> "audio/mpegurl"
            candidateUrl.contains(".mpd", true) && (destination == "audio" || isStrictAudioAccept) -> "audio/dash+xml"
            destination == "audio" -> "audio/mpeg"
            isStrictAudioAccept -> accept.substringBefore(',').substringBefore(';').trim().takeIf { !it.contains('*') }
            destination == "video" -> "video/mp4"
            isStrictVideoAccept -> accept.substringBefore(',').substringBefore(';').trim().takeIf { !it.contains('*') }
            else -> null
        }
        val item = buildMediaItem(
            rawUrl = candidateUrl,
            source = ExtractionSource.NETWORK_INTERCEPT,
            baseUrl = baseUrl,
            mimeHint = mimeHint
        )
        if (item != null) {
            onMediaDiscovered(item)
        }

        return null
    }
}
