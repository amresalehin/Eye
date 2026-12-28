package com.amresalehin.emre.browser.downloader

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.amresalehin.emre.browser.downloader.capture.DomMediaScanScripts
import com.amresalehin.emre.browser.downloader.capture.DynamicMediaCaptureScript
import com.amresalehin.emre.browser.downloader.capture.MediaCaptureParsers
import com.amresalehin.emre.browser.downloader.capture.MediaNetworkInterceptor
import com.amresalehin.emre.browser.downloader.capture.PlayerAndFrameScripts
import com.amresalehin.emre.core.media.ExtractionSource

/**
 * Unified Media Capture Engine facade.
 *
 * Delegates JS capture/scan scripts, result parsing, and network request interception to focused
 * internal modules under [com.amresalehin.emre.browser.downloader.capture] while preserving 100%
 * API compatibility for all callers.
 */
object MediaCaptureEngine {

    fun getDynamicMediaCaptureScript(bridgeToken: String? = null): String =
        DynamicMediaCaptureScript.build(bridgeToken)

    fun getPlayerActivationScript(): String =
        PlayerAndFrameScripts.getPlayerActivationScript()

    fun getEmbeddedFrameScanScript(): String =
        PlayerAndFrameScripts.getEmbeddedFrameScanScript()

    fun getPlayerMetadataScanScript(): String =
        PlayerAndFrameScripts.getPlayerMetadataScanScript()

    fun parsePlayerMetadataScanResult(
        resultJson: String?,
        baseUrl: String
    ): List<PlayerMediaMetadata> =
        MediaCaptureParsers.parsePlayerMetadataScanResult(resultJson, baseUrl)

    fun matchPlayerMetadata(
        mediaUrl: String,
        playerMetadata: List<PlayerMediaMetadata>
    ): PlayerMediaMetadata? =
        MediaCaptureParsers.matchPlayerMetadata(mediaUrl, playerMetadata)

    fun getJsDomScanScript(): String =
        DomMediaScanScripts.getJsDomScanScript()

    fun getMutationObserverScript(bridgeToken: String? = null): String =
        DomMediaScanScripts.getMutationObserverScript(bridgeToken)

    fun getAdaptiveScrollScript(): String =
        DomMediaScanScripts.getAdaptiveScrollScript()

    fun parseDurationToMillis(raw: Any?): Long? =
        MediaCaptureParsers.parseDurationToMillis(raw)

    fun filterDownloadHeaders(requestHeaders: Map<String, String>): Map<String, String> =
        MediaCaptureParsers.filterDownloadHeaders(requestHeaders)

    fun parseEmbeddedFrameUrls(
        resultJson: String?,
        baseUrl: String,
        maxResults: Int = 8
    ): List<String> =
        MediaCaptureParsers.parseEmbeddedFrameUrls(resultJson, baseUrl, maxResults)

    fun canonicalWebPageKey(rawUrl: String): String? =
        MediaCaptureParsers.canonicalWebPageKey(rawUrl)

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
    ): ScrapedMediaItem? = MediaNetworkInterceptor.buildMediaItem(
        rawUrl = rawUrl,
        source = source,
        baseUrl = baseUrl,
        poster = poster,
        resolutionHint = resolutionHint,
        mimeHint = mimeHint,
        indexHint = indexHint,
        durationMillis = durationMillis,
        precomputedCookieHeader = precomputedCookieHeader,
        additionalHeaders = additionalHeaders
    )

    fun matchCandidateMediaUrl(request: WebResourceRequest): String? =
        MediaNetworkInterceptor.matchCandidateMediaUrl(request)

    fun shouldInterceptRequest(
        request: WebResourceRequest?,
        baseUrl: String,
        onMediaDiscovered: (ScrapedMediaItem) -> Unit
    ): WebResourceResponse? =
        MediaNetworkInterceptor.shouldInterceptRequest(request, baseUrl, onMediaDiscovered)

    fun parseJsDomScanResult(
        resultJson: String?,
        baseUrl: String
    ): List<ScrapedMediaItem> =
        MediaCaptureParsers.parseJsDomScanResult(resultJson, baseUrl)
}
