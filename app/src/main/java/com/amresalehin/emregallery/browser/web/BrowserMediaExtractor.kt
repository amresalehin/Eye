package com.amresalehin.emregallery.browser.web

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import androidx.annotation.Keep
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import com.amresalehin.emregallery.browser.downloader.DownloaderSession
import com.amresalehin.emregallery.browser.downloader.MediaCaptureEngine
import com.amresalehin.emregallery.browser.downloader.PlayerMediaMetadata
import com.amresalehin.emregallery.browser.downloader.ScrapedMediaItem
import com.amresalehin.emregallery.core.media.ExtractionSource
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.storage.OkHttpDownloader

/**
 * Chromium WebView-assisted media extraction engine.
 * Powered by unified MediaCaptureEngine:
 * 1. Live network request interception.
 * 2. Deep JavaScript DOM, computed CSS, srcset, schema.org JSON-LD.
 * 3. MutationObserver dynamic DOM change detection.
 * 4. Adaptive viewport scrolling with dynamic content expansion support.
 * 5. Layout with real viewport dimensions, error resilience, anti-bot protection awareness, and non-premature settling watchdog.
 */
class BrowserMediaExtractor(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val seenCandidateUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val blobCaptureStore = BrowserBlobCaptureStore(context)
    private var webView: WebView? = null
    @Volatile
    private var isCancelled = false
    private val extractionGeneration = AtomicLong(0L)

    companion object {
        private val mediaProcessingExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "BrowserMediaExtractor-Worker").apply { isDaemon = true }
        }
        private val domProcessingExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "BrowserMediaExtractor-DOM-Worker").apply { isDaemon = true }
        }
    }

    private fun findActivity(ctx: Context): Activity? {
        var current: Context? = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun startLiveExtraction(
        targetUrl: String,
        onStatusUpdate: (String) -> Unit,
        onMediaDiscovered: (ScrapedMediaItem) -> Unit,
        onFinished: (failureReason: String?) -> Unit,
        onEmbeddedPageDiscovered: (String) -> Unit = {}
    ) {
        val runGeneration = extractionGeneration.incrementAndGet()
        mainHandler.post {
            if (runGeneration != extractionGeneration.get()) return@post
            cleanupWebViewNow()
            if (runGeneration != extractionGeneration.get()) return@post
            isCancelled = false
            fun isCurrentRun(): Boolean = !isCancelled && extractionGeneration.get() == runGeneration

            val normalizedUrl = if (!targetUrl.startsWith("http://", ignoreCase = true) && !targetUrl.startsWith("https://", ignoreCase = true)) {
                "https://$targetUrl"
            } else {
                targetUrl
            }

            val domain = runCatching { URL(normalizedUrl).host }.getOrDefault("")
            onStatusUpdate("Initializing Chromium browser engine...")

            try {
                val act = findActivity(context)
                val wv = if (act != null) WebView(act) else WebView(context)
                webView = wv
                // Use this device's installed WebView Chromium UA rather than a stale
                // hardcoded browser version, and pass the same value to the downloader.
                val extractionUserAgent = WebSettings.getDefaultUserAgent(context)

                // Sync cookies bidirectionally with CookieManager before navigation
                try {
                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)
                    cookieManager.setAcceptThirdPartyCookies(wv, true)
                    val existingCookieStr = OkHttpDownloader.sharedCookieJar.getCookieString(normalizedUrl)
                    if (existingCookieStr.isNotBlank()) {
                        for (c in existingCookieStr.split(";")) {
                            val trimmed = c.trim()
                            if (trimmed.isNotEmpty()) {
                                cookieManager.setCookie(normalizedUrl, trimmed)
                            }
                        }
                        cookieManager.flush()
                    }
                } catch (_: Throwable) {}

                // Measure and layout so modern DOM scripts have real viewport dimensions
                val displayMetrics = context.resources.displayMetrics
                val viewWidth = if (displayMetrics.widthPixels > 0) displayMetrics.widthPixels else 1080
                val viewHeight = if (displayMetrics.heightPixels > 0) displayMetrics.heightPixels else 1920

                if (act != null && !act.isFinishing && !act.isDestroyed) {
                    val root = act.findViewById<ViewGroup>(android.R.id.content)
                    if (root != null) {
                        wv.alpha = 0.001f
                        wv.translationX = 0f
                        wv.translationY = 0f
                        wv.isClickable = false
                        wv.isFocusable = false
                        val lp = ViewGroup.LayoutParams(viewWidth, viewHeight)
                        try {
                            root.addView(wv, 0, lp)
                        } catch (_: Throwable) {
                            root.addView(wv, lp)
                        }
                    }
                }

                wv.measure(
                    View.MeasureSpec.makeMeasureSpec(viewWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(viewHeight, View.MeasureSpec.EXACTLY)
                )
                wv.layout(0, 0, viewWidth, viewHeight)

                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    mediaPlaybackRequiresUserGesture = false
                    loadsImagesAutomatically = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    userAgentString = extractionUserAgent
                    cacheMode = WebSettings.LOAD_DEFAULT
                    javaScriptCanOpenWindowsAutomatically = true
                }

                // A newly-created extraction WebView is not globally paused. Avoid resumeTimers(),
                // which changes timer state for every WebView in the process.
                wv.onResume()

                val seenMap = mutableMapOf<String, ScrapedMediaItem>()
                val playerMetadataRef = AtomicReference<List<PlayerMediaMetadata>>(emptyList())
                var isExtractionCompleted = false
                var pageFinishedCount = 0
                var detectedProtectionReason: String? = null
                var pendingGracePeriodRunnable: Runnable? = null
                var blobWaitFallbackRunnable: Runnable? = null
                var isWaitingForBlobCaptures = false
                var pendingCompletionReason: String? = null
                val blobCaptureToken = java.util.UUID.randomUUID().toString()

                /**
                 * A manifest request may arrive before the video element has received
                 * loadedmetadata. Re-scan after playback and merge newly available poster/duration
                 * into already-discovered HLS/DASH candidates.
                 */
                fun applyPlayerMetadataToKnownCandidates(snapshot: List<PlayerMediaMetadata>) {
                    if (snapshot.isEmpty() || !isCurrentRun()) return
                    val changedItems = mutableListOf<ScrapedMediaItem>()
                    synchronized(seenMap) {
                        val candidates = seenMap.toList()
                        for ((key, existing) in candidates) {
                            if (!existing.isVideo && !existing.isStream) continue
                            val matched = MediaCaptureEngine.matchPlayerMetadata(existing.url, snapshot) ?: continue
                            val poster = existing.thumbnailUrl?.takeUnless {
                                MediaClassifier.isStreamManifestUrl(it) || MediaClassifier.isMediaFragment(it)
                            } ?: matched.posterUrl
                            val duration = existing.durationMillis ?: matched.durationMillis
                            if (poster == existing.thumbnailUrl && duration == existing.durationMillis) continue
                            val updated = existing.copy(
                                thumbnailUrl = poster,
                                durationMillis = duration,
                                metadata = existing.metadata + buildMap {
                                    duration?.let { put("duration_ms", it.toString()) }
                                    matched.title?.let { put("player_title", it) }
                                }
                            )
                            seenMap[key] = updated
                            changedItems.add(updated)
                        }
                    }
                    if (changedItems.isNotEmpty()) {
                        DownloaderSession.addDiscoveredItems(changedItems)
                        changedItems.forEach { item ->
                            runCatching { onMediaDiscovered(item) }
                                .onFailure { error ->
                                    Log.w("BrowserMediaExtractor", "Failed to publish updated player metadata", error)
                                }
                        }
                    }
                }

                fun refreshPlayerMetadata() {
                    if (!isCurrentRun() || isExtractionCompleted) return
                    wv.evaluateJavascript(MediaCaptureEngine.getPlayerMetadataScanScript()) { resultJson ->
                        if (!isCurrentRun() || isExtractionCompleted) return@evaluateJavascript
                        val base = wv.url?.takeIf {
                            it.startsWith("http://", true) || it.startsWith("https://", true)
                        } ?: normalizedUrl
                        val parsed = MediaCaptureEngine.parsePlayerMetadataScanResult(resultJson, base)
                        if (parsed.isNotEmpty()) {
                            playerMetadataRef.set(parsed)
                            applyPlayerMetadataToKnownCandidates(parsed)
                        }
                    }
                }

                fun syncCookies() {
                    try {
                        val cm = CookieManager.getInstance()
                        cm.flush()
                        val latestCookieStr = cm.getCookie(normalizedUrl)
                        if (!latestCookieStr.isNullOrBlank()) {
                            val httpUrl = normalizedUrl.toHttpUrlOrNull()
                            if (httpUrl != null) {
                                val parsed = latestCookieStr.split(";").mapNotNull { part ->
                                    val trimmed = part.trim()
                                    if (trimmed.isNotEmpty()) Cookie.parse(httpUrl, trimmed) else null
                                }
                                if (parsed.isNotEmpty()) {
                                    OkHttpDownloader.sharedCookieJar.saveFromResponse(httpUrl, parsed)
                                }
                            }
                        }
                    } catch (_: Throwable) {}
                }

                fun deliverCompletion(reason: String?) {
                    if (!isCurrentRun() || isExtractionCompleted) return
                    isWaitingForBlobCaptures = false
                    blobWaitFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                    blobWaitFallbackRunnable = null
                    isExtractionCompleted = true
                    pendingGracePeriodRunnable?.let { mainHandler.removeCallbacks(it) }
                    syncCookies()
                    onFinished(reason)
                }

                fun safeComplete(reason: String? = null) {
                    if (isExtractionCompleted || !isCurrentRun() || isWaitingForBlobCaptures) return
                    isWaitingForBlobCaptures = true
                    pendingCompletionReason = reason

                    // Blob data is transferred asynchronously in bounded chunks. Give active
                    // captures time to finish before destroying the renderer and its object URLs.
                    val quotedToken = org.json.JSONObject.quote(blobCaptureToken)
                    val waitForBlobsScript = """
                        (function() {
                            var p = Promise.resolve();
                            try {
                                if (window.__emreWaitForBlobCaptures) {
                                    p = Promise.resolve(window.__emreWaitForBlobCaptures(30000));
                                }
                            } catch(e) {}
                            p.catch(function() {}).finally(function() {
                                try {
                                    if (window.EmreBridge && window.EmreBridge.onBlobCapturesDrained) {
                                        window.EmreBridge.onBlobCapturesDrained($quotedToken);
                                    }
                                } catch(e) {}
                            });
                        })();
                    """.trimIndent()

                    val fallback = Runnable { deliverCompletion(reason) }
                    blobWaitFallbackRunnable = fallback
                    mainHandler.postDelayed(fallback, 35000L)

                    wv.evaluateJavascript(waitForBlobsScript, null)
                }

                fun processDomScanResult(
                    scanJson: String?,
                    baseUrl: String = normalizedUrl,
                    onProcessed: (Int) -> Unit
                ) {
                    // evaluateJavascript callbacks execute on Main. Parsing the returned
                    // DOM JSON, canonicalizing URLs and merging metadata must not.
                    domProcessingExecutor.execute {
                        if (!isCurrentRun()) return@execute
                        val entries = MediaCaptureEngine.parseJsDomScanResult(scanJson, baseUrl)
                        val acceptedItems = ArrayList<ScrapedMediaItem>(entries.size)
                        for (item in entries) {
                            if (!isCurrentRun()) return@execute
                            val key = MediaClassifier.canonicalKey(item.url)
                            val acceptedItem = synchronized(seenMap) {
                                val existing = seenMap[key]
                                if (existing == null) {
                                    seenMap[key] = item
                                    item
                                } else {
                                    val merged = MediaClassifier.mergeScrapedMediaItems(existing, item)
                                    if (merged == existing) null else {
                                        seenMap[key] = merged
                                        merged
                                    }
                                }
                            }
                            if (acceptedItem != null) acceptedItems.add(acceptedItem)
                        }

                        val totalCount = synchronized(seenMap) { seenMap.size }
                        if (acceptedItems.isNotEmpty()) {
                            DownloaderSession.addDiscoveredItems(acceptedItems)
                        }

                        // BrowserProvider's discovery callback is thread-safe: it merges
                        // into a synchronized result map and enqueues work in the extractor scope.
                        // Keep the per-item fan-out off Main; only scan completion/status returns
                        // to the WebView thread.
                        for (item in acceptedItems) {
                            if (!isCurrentRun()) return@execute
                            runCatching { onMediaDiscovered(item) }
                                .onFailure { error ->
                                    Log.w("BrowserMediaExtractor", "Failed to publish a DOM media candidate", error)
                                }
                        }

                        mainHandler.post {
                            if (!isCurrentRun() || isExtractionCompleted) return@post
                            onProcessed(totalCount)
                        }
                    }
                }

                fun dispatchMediaItem(
                    rawUrl: String,
                    source: ExtractionSource,
                    poster: String? = null,
                    resolution: String? = null,
                    mimeHint: String? = null,
                    baseUrlOverride: String? = null,
                    requestHeaders: Map<String, String> = emptyMap()
                ) {
                    if (!isCurrentRun()) return
                    val currentCount = synchronized(seenMap) { seenMap.size }
                    val safeHeaders = MediaCaptureEngine.filterDownloadHeaders(requestHeaders)
                    val cookieHeader = safeHeaders["Cookie"]?.takeIf { it.isNotBlank() } ?: runCatching {
                        CookieManager.getInstance().getCookie(rawUrl)?.takeIf { it.isNotBlank() }
                    }.getOrNull()
                    val itemBaseUrl = baseUrlOverride?.takeIf {
                        it.startsWith("http://") || it.startsWith("https://")
                    } ?: normalizedUrl
                    val isVideoCandidate = rawUrl.contains(".m3u8", true) ||
                        rawUrl.contains(".mpd", true) || rawUrl.contains(".mp4", true) ||
                        rawUrl.contains(".webm", true) || mimeHint.orEmpty().contains("video", true) ||
                        mimeHint.orEmpty().contains("mpegurl", true) || mimeHint.orEmpty().contains("dash", true)
                    val playerMetadata = if (isVideoCandidate) {
                        MediaCaptureEngine.matchPlayerMetadata(rawUrl, playerMetadataRef.get())
                    } else null
                    val candidateItem = MediaCaptureEngine.buildMediaItem(
                        rawUrl = rawUrl,
                        source = source,
                        baseUrl = itemBaseUrl,
                        poster = poster ?: playerMetadata?.posterUrl,
                        resolutionHint = resolution,
                        mimeHint = mimeHint,
                        indexHint = currentCount,
                        durationMillis = playerMetadata?.durationMillis,
                        precomputedCookieHeader = cookieHeader,
                        additionalHeaders = safeHeaders
                    ) ?: return

                    val key = MediaClassifier.canonicalKey(candidateItem.url)
                    val acceptedItem = synchronized(seenMap) {
                        val existing = seenMap[key]
                        if (existing == null) {
                            seenMap[key] = candidateItem
                            candidateItem
                        } else {
                            val merged = MediaClassifier.mergeScrapedMediaItems(existing, candidateItem)
                            if (merged == existing) null else {
                                seenMap[key] = merged
                                merged
                            }
                        }
                    } ?: return

                    DownloaderSession.addDiscoveredItem(acceptedItem)
                    mainHandler.post {
                        if (isCurrentRun()) {
                            onMediaDiscovered(acceptedItem)
                        }
                    }
                }

                fun dispatchCapturedBlobItem(item: ScrapedMediaItem) {
                    if (!isCurrentRun() || !seenCandidateUrls.add(item.url)) return
                    val key = MediaClassifier.canonicalKey(item.url)
                    val acceptedItem = synchronized(seenMap) {
                        val existing = seenMap[key]
                        if (existing == null) {
                            seenMap[key] = item
                            item
                        } else {
                            val merged = MediaClassifier.mergeScrapedMediaItems(existing, item)
                            if (merged == existing) null else {
                                seenMap[key] = merged
                                merged
                            }
                        }
                    } ?: return
                    DownloaderSession.addDiscoveredItem(acceptedItem)
                    mainHandler.post {
                        if (isCurrentRun()) onMediaDiscovered(acceptedItem)
                    }
                }

                fun discoverEmbeddedPages(baseUrl: String, onComplete: () -> Unit) {
                    if (!isCurrentRun() || isExtractionCompleted) return
                    wv.evaluateJavascript(MediaCaptureEngine.getEmbeddedFrameScanScript()) { frameJson ->
                        if (!isCurrentRun() || isExtractionCompleted) return@evaluateJavascript
                        val frames = MediaCaptureEngine.parseEmbeddedFrameUrls(
                            frameJson,
                            baseUrl,
                            maxResults = 8
                        )
                        for (frameUrl in frames) {
                            if (!isCurrentRun()) break
                            runCatching { onEmbeddedPageDiscovered(frameUrl) }
                                .onFailure { error ->
                                    Log.w("BrowserMediaExtractor", "Failed to enqueue embedded player page", error)
                                }
                        }
                        onComplete()
                    }
                }

                wv.addJavascriptInterface(
                    EmreMediaBridge(
                        onMediaFound = { rawUrl, mimeHint ->
                            if (isCurrentRun() && seenCandidateUrls.size < 2500 && seenCandidateUrls.add(rawUrl)) {
                                mediaProcessingExecutor.execute {
                                    if (isCurrentRun()) {
                                        dispatchMediaItem(
                                            rawUrl,
                                            ExtractionSource.DOM_SCRAPE,
                                            mimeHint = mimeHint,
                                            baseUrlOverride = normalizedUrl
                                        )
                                    }
                                }
                            }
                        },
                        blobCaptureStore = blobCaptureStore,
                        onBlobCaptured = { item ->
                            // finishBlobCapture is invoked only after every byte is written;
                            // merge immediately so provider cleanup cannot race a queued callback.
                            if (isCurrentRun()) dispatchCapturedBlobItem(item)
                        },
                        expectedToken = blobCaptureToken,
                        onBlobCapturesDrainedCallback = {
                            mainHandler.post {
                                if (isCurrentRun() && isWaitingForBlobCaptures) {
                                    deliverCompletion(pendingCompletionReason)
                                }
                            }
                        }
                    ),
                    "EmreBridge"
                )

                wv.webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        if (!isCurrentRun()) return
                        if (newProgress < 100) {
                            onStatusUpdate("Loading page: $newProgress% (monitoring network requests)...")
                        }
                    }

                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        if (!isCurrentRun()) return
                        val t = (title ?: "").lowercase(Locale.ROOT)
                        if (t.contains("just a moment") || t.contains("challenge") ||
                            t.contains("security check") || t.contains("turnstile") ||
                            t.contains("are you human") || t.contains("bot verification") ||
                            t.contains("aws waf") || t.contains("cloudflare") || t.contains("ddos-guard")
                        ) {
                            detectedProtectionReason = "Verification challenge detected ($title)"
                            onStatusUpdate(detectedProtectionReason!!)
                        }
                    }
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        if (!isCurrentRun() || request == null) return null
                        val uri = request.url ?: return null
                        val reqUrl = uri.toString()
                        if (AdBlockEngine.shouldBlockRequest(request, normalizedUrl)) {
                            return AdBlockEngine.createEmptyResponse()
                        }
                        val candidateUrl = MediaCaptureEngine.matchCandidateMediaUrl(request)
                        if (candidateUrl != null && seenCandidateUrls.size < 2500 && seenCandidateUrls.add(candidateUrl)) {
                            // Copy browser-originated request context before handing off to
                            // the Python downloader. WebResourceRequest may omit User-Agent from
                            // its map, so explicitly carry the exact UA used by this WebView.
                            val rawRequestHeaders = (request.requestHeaders ?: emptyMap()).toMutableMap()
                            if (rawRequestHeaders.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                                rawRequestHeaders["User-Agent"] = extractionUserAgent
                            }
                            val requestHeaders = MediaCaptureEngine.filterDownloadHeaders(rawRequestHeaders)
                            val requestReferer = requestHeaders["Referer"] ?: normalizedUrl
                            val destination = rawRequestHeaders.entries.firstOrNull {
                                it.key.equals("Sec-Fetch-Dest", ignoreCase = true)
                            }?.value.orEmpty().lowercase(Locale.ROOT)
                            val accept = requestHeaders.entries.firstOrNull {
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
                            val isVideoCandidate = candidateUrl.contains(".m3u8", true) ||
                                candidateUrl.contains(".mpd", true) || candidateUrl.contains(".mp4", true) ||
                                candidateUrl.contains(".webm", true)
                            if (isVideoCandidate) {
                                // evaluateJavascript is main-frame only. This extractor loads an
                                // embedded player as its own page, so the metadata scan observes
                                // that player's actual <video> element rather than the parent page.
                                wv.post {
                                    if (!isCurrentRun() || isExtractionCompleted) return@post
                                    wv.evaluateJavascript(MediaCaptureEngine.getPlayerMetadataScanScript()) { metadataJson ->
                                        if (!isCurrentRun() || isExtractionCompleted) return@evaluateJavascript
                                        val metadataBase = wv.url?.takeIf {
                                            it.startsWith("http://", true) || it.startsWith("https://", true)
                                        } ?: requestReferer
                                        val snapshot = MediaCaptureEngine.parsePlayerMetadataScanResult(
                                            metadataJson,
                                            metadataBase
                                        )
                                        if (snapshot.isNotEmpty()) {
                                            playerMetadataRef.set(snapshot)
                                        }
                                        mediaProcessingExecutor.execute {
                                            if (isCurrentRun()) {
                                                dispatchMediaItem(
                                                    candidateUrl,
                                                    ExtractionSource.NETWORK_INTERCEPT,
                                                    mimeHint = mimeHint,
                                                    baseUrlOverride = requestReferer,
                                                    requestHeaders = requestHeaders
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                mediaProcessingExecutor.execute {
                                    if (isCurrentRun()) {
                                        dispatchMediaItem(
                                            candidateUrl,
                                            ExtractionSource.NETWORK_INTERCEPT,
                                            baseUrlOverride = requestReferer,
                                            requestHeaders = requestHeaders
                                        )
                                    }
                                }
                            }
                        }
                        return null
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val reqUrl = request?.url?.toString() ?: return false
                        val lower = reqUrl.lowercase(Locale.ROOT)
                        if (!lower.startsWith("http://") && !lower.startsWith("https://") &&
                            !lower.startsWith("about:") && !lower.startsWith("data:")
                        ) {
                            return true
                        }
                        return false
                    }

                    @Suppress("DEPRECATION")
                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                        val reqUrl = url ?: return false
                        val lower = reqUrl.lowercase(Locale.ROOT)
                        if (!lower.startsWith("http://") && !lower.startsWith("https://") &&
                            !lower.startsWith("about:") && !lower.startsWith("data:")
                        ) {
                            return true
                        }
                        return false
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        errorCode: Int,
                        description: String?,
                        failingUrl: String?
                    ) {
                        Log.w("BrowserMediaExtractor", "Page error: $errorCode $description on $failingUrl")
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame == true) {
                            Log.w("BrowserMediaExtractor", "Main frame error: ${error?.errorCode} ${error?.description}")
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        if (request?.isForMainFrame == true) {
                            val code = errorResponse?.statusCode ?: 0
                            Log.w("BrowserMediaExtractor", "HTTP error on main frame: $code")
                            if (code == 202) {
                                detectedProtectionReason = "Webpage returned security challenge response (HTTP 202 / AWS WAF)"
                                onStatusUpdate("Dynamic protection challenge encountered (HTTP 202)...")
                            } else if (code == 403) {
                                detectedProtectionReason = "Access restricted (HTTP 403 Forbidden / Anti-Bot Shield)"
                                onStatusUpdate("Access restricted by website anti-bot protection...")
                            }
                        }
                    }

                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?
                    ) {
                        Log.w("BrowserMediaExtractor", "Cancelling request due to SSL error: ${error?.primaryError}")
                        handler?.cancel()
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        Log.e(
                            "BrowserMediaExtractor",
                            "Renderer process exited (didCrash=${detail?.didCrash()}); ending this attempt so the provider can retry"
                        )
                        mainHandler.post {
                            if (!isCurrentRun() || isExtractionCompleted) return@post
                            val hasPartialResults = synchronized(seenMap) { seenMap.isNotEmpty() }
                            onStatusUpdate(
                                if (hasPartialResults) {
                                    "Browser renderer stopped. Preserving discovered media before retrying…"
                                } else {
                                    "Browser renderer stopped. Retrying live extraction…"
                                }
                            )
                            deliverCompletion("Browser renderer process crashed")
                        }
                        return true
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        if (!isCurrentRun()) return
                        view?.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
                        pendingGracePeriodRunnable?.let { mainHandler.removeCallbacks(it) }
                        if (pageFinishedCount > 0) {
                            onStatusUpdate("Verification solved / page navigating to dynamic content...")
                        } else {
                            onStatusUpdate("Browser loaded page. Active network interception listening...")
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (!isCurrentRun() || isExtractionCompleted) return
                        pageFinishedCount++

                        syncCookies()
                        onStatusUpdate("Scanning DOM, API responses, Blob URLs, and dynamic media tags...")

                        // Install page-context API/Blob hooks before DOM and mutation scans.
                        wv.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
                        wv.evaluateJavascript(MediaCaptureEngine.getMutationObserverScript(blobCaptureToken), null)

                        // Native media elements are muted and started inside this private extraction
                        // WebView so player libraries request their lazy manifests and media segments.
                        wv.evaluateJavascript(MediaCaptureEngine.getPlayerActivationScript()) {
                            refreshPlayerMetadata()
                        }
                        // Metadata can become available shortly after the first manifest request;
                        // these bounded refreshes capture loadedmetadata/durationchange without
                        // polling continuously or adding work to scroll frames.
                        wv.postDelayed({ refreshPlayerMetadata() }, 650L)
                        wv.postDelayed({ refreshPlayerMetadata() }, 1_800L)
                        wv.postDelayed({ refreshPlayerMetadata() }, 3_500L)

                        fun performScanAndScroll(onComplete: () -> Unit, forceScroll: Boolean = false) {
                            wv.evaluateJavascript(MediaCaptureEngine.getJsDomScanScript()) { scanJson ->
                                if (!isCurrentRun() || isExtractionCompleted) return@evaluateJavascript
                                val scanBaseUrl = url?.takeIf {
                                    it.startsWith("http://", true) || it.startsWith("https://", true)
                                } ?: normalizedUrl
                                processDomScanResult(scanJson, scanBaseUrl) { initialCount ->
                                    if (initialCount > 0 || forceScroll) {
                                        onStatusUpdate(
                                            if (initialCount > 0) {
                                                "Discovered media ($initialCount). Auto-scrolling for more lazy-loaded media..."
                                            } else {
                                                "No media in the initial viewport. Auto-scrolling to trigger lazy loading..."
                                            }
                                        )
                                        executeAdaptiveScrollSequence(wv, runGeneration) {
                                            if (!isCurrentRun() || isExtractionCompleted) return@executeAdaptiveScrollSequence
                                            wv.evaluateJavascript(MediaCaptureEngine.getJsDomScanScript()) { postScrollJson ->
                                                if (!isCurrentRun() || isExtractionCompleted) return@evaluateJavascript
                                                processDomScanResult(postScrollJson, scanBaseUrl) { totalCount ->
                                                    onStatusUpdate("Live browser extraction completed ($totalCount items).")
                                                    discoverEmbeddedPages(scanBaseUrl) {
                                                        if (totalCount == 0) onComplete() else safeComplete(null)
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        onComplete()
                                    }
                                }
                            }
                        }

                        // First attempt
                        performScanAndScroll(onComplete = {
                            // If 0 items were discovered, probe page DOM for WAF challenge or client-side SPA hydration
                            wv.evaluateJavascript("""
                                (function() {
                                    var title = document.title || '';
                                    var text = (document.body ? document.body.innerText.substring(0, 1000) : '');
                                    var html = (document.body ? document.body.innerHTML.substring(0, 1000) : '').toLowerCase();
                                    var isWaf = html.indexOf('waf') !== -1 || html.indexOf('challenge') !== -1 ||
                                                 html.indexOf('turnstile') !== -1 || html.indexOf('captcha') !== -1 ||
                                                 title.toLowerCase().indexOf('moment') !== -1;
                                    var isSkeleton = document.querySelectorAll('img, video, picture').length === 0;
                                    return JSON.stringify({ isWaf: isWaf, isSkeleton: isSkeleton, title: title });
                                })();
                            """.trimIndent()) { probeJson ->
                                if (!isCurrentRun() || isExtractionCompleted) return@evaluateJavascript
                                val probeObj = runCatching {
                                    val raw = probeJson?.trim().orEmpty()
                                    if (raw.isEmpty() || raw == "null") null
                                    else {
                                        val unescaped = (org.json.JSONTokener(raw).nextValue() as? String) ?: raw
                                        org.json.JSONObject(unescaped)
                                    }
                                }.getOrNull()
                                val isWaf = probeObj?.optBoolean("isWaf", false) ?: false
                                val probeTitle = probeObj?.optString("title", "").orEmpty()

                                if (isWaf || probeTitle.contains("moment", true) || probeTitle.contains("challenge", true)) {
                                    if (detectedProtectionReason == null) {
                                        detectedProtectionReason = "Verification challenge detected (${probeTitle.ifBlank { "AWS WAF / Cloudflare" }})"
                                    }
                                    onStatusUpdate("Solving dynamic protection / anti-bot verification...")
                                } else {
                                    onStatusUpdate("Waiting for dynamic content to hydrate...")
                                }

                                // Grace period: Give challenge / client-side JS 2800ms to complete and populate DOM
                                val graceRunnable = Runnable {
                                    if (!isCurrentRun() || isExtractionCompleted) return@Runnable
                                    performScanAndScroll({
                                        // Still 0 items after hydration grace and auto-scrolling.
                                        val finalReason = detectedProtectionReason
                                            ?: "No media discovered after dynamic page loading and auto-scrolling."
                                        onStatusUpdate(finalReason)
                                        val frameBaseUrl = wv.url?.takeIf {
                                            it.startsWith("http://", true) || it.startsWith("https://", true)
                                        } ?: url?.takeIf {
                                            it.startsWith("http://", true) || it.startsWith("https://", true)
                                        } ?: normalizedUrl
                                        discoverEmbeddedPages(frameBaseUrl) { safeComplete(finalReason) }
                                    }, forceScroll = true)
                                }
                                pendingGracePeriodRunnable = graceRunnable
                                mainHandler.postDelayed(graceRunnable, if (isWaf) 3200L else 2400L)
                            }
                        })
                    }
                }

                // Watchdog timer (16s max): guarantees extraction never hangs if page keeps loading or streams
                val watchdogRunnable = Runnable {
                    if (isCurrentRun() && !isExtractionCompleted) {
                        Log.i("BrowserMediaExtractor", "Extraction watchdog timeout reached, scanning current page DOM...")
                        onStatusUpdate("Completing page scan...")
                        wv.evaluateJavascript(MediaCaptureEngine.getJsDomScanScript()) { fallbackJson ->
                            if (!isCurrentRun() || isExtractionCompleted) return@evaluateJavascript
                            val scanBaseUrl = wv.url?.takeIf {
                                it.startsWith("http://", true) || it.startsWith("https://", true)
                            } ?: normalizedUrl
                            processDomScanResult(fallbackJson, scanBaseUrl) {
                                val isSeenEmpty = synchronized(seenMap) { seenMap.isEmpty() }
                                val finalReason = if (isSeenEmpty) {
                                    detectedProtectionReason ?: "Page scan timed out (anti-bot protection or dynamic content failed to render)"
                                } else null
                                discoverEmbeddedPages(scanBaseUrl) { safeComplete(finalReason) }
                            }
                        }
                    }
                }
                mainHandler.postDelayed(watchdogRunnable, 16000L)

                wv.loadUrl(normalizedUrl)
            } catch (e: Exception) {
                Log.e("BrowserMediaExtractor", "Browser initialization failed", e)
                onStatusUpdate("Browser initialization failed: ${e.localizedMessage}")
                onFinished(e.localizedMessage)
            }
        }
    }

    @Keep
    class EmreMediaBridge(
        private val onMediaFound: (String, String?) -> Unit,
        private val blobCaptureStore: BrowserBlobCaptureStore? = null,
        private val onBlobCaptured: ((ScrapedMediaItem) -> Unit)? = null,
        private val expectedToken: String? = null,
        private val onBlobCapturesDrainedCallback: (() -> Unit)? = null
    ) {
        private fun isAllowedCandidateUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val trimmed = url.trim()
            return trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true)
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun reportMedia(url: String?) {
            if (expectedToken != null) return
            if (isAllowedCandidateUrl(url)) onMediaFound(url!!.trim(), null)
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun reportMediaWithMime(url: String?, mimeHint: String?) {
            if (expectedToken != null) return
            if (isAllowedCandidateUrl(url)) onMediaFound(url!!.trim(), mimeHint)
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun reportMediaWithToken(token: String?, url: String?, mimeHint: String?) {
            if (expectedToken != null && token != expectedToken) return
            if (isAllowedCandidateUrl(url)) onMediaFound(url!!.trim(), mimeHint?.takeIf { it.isNotBlank() })
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun beginBlobCapture(captureId: String?, mimeType: String?, fileName: String?, expectedBytes: Long): Boolean {
            if (expectedToken != null) return false
            return blobCaptureStore?.beginCapture(captureId, mimeType, fileName, expectedBytes) == true
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun beginBlobCaptureWithToken(
            token: String?,
            captureId: String?,
            mimeType: String?,
            fileName: String?,
            expectedBytes: Long
        ): Boolean {
            if (expectedToken != null && token != expectedToken) return false
            return blobCaptureStore?.beginCapture(captureId, mimeType, fileName, expectedBytes) == true
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun appendBlobChunk(captureId: String?, base64Chunk: String?): Boolean {
            return blobCaptureStore?.appendChunk(captureId, base64Chunk) == true
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun finishBlobCapture(captureId: String?, pageUrl: String?): Boolean {
            val item = blobCaptureStore?.finishCapture(captureId, pageUrl) ?: return false
            onBlobCaptured?.invoke(item)
            return true
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun abortBlobCapture(captureId: String?) {
            blobCaptureStore?.abortCapture(captureId)
        }

        @Keep
        @android.webkit.JavascriptInterface
        fun onBlobCapturesDrained(token: String?) {
            if (expectedToken != null && token != expectedToken) return
            onBlobCapturesDrainedCallback?.invoke()
        }
    }

    private fun executeAdaptiveScrollSequence(
        wv: WebView,
        runGeneration: Long,
        step: Int = 1,
        maxSteps: Int = 12,
        stagnantCount: Int = 0,
        lastScrollY: Int = -1,
        onDone: () -> Unit
    ) {
        fun isCurrentRun() = !isCancelled && extractionGeneration.get() == runGeneration
        if (!isCurrentRun()) return
        if (step > maxSteps || stagnantCount >= 2) {
            onDone()
            return
        }

        wv.evaluateJavascript(MediaCaptureEngine.getAdaptiveScrollScript()) { resultJson ->
            if (!isCurrentRun()) return@evaluateJavascript

            var currentScrollY = lastScrollY
            var remaining = 1000
            runCatching {
                val unescaped = if (resultJson != null && resultJson.startsWith("\"") && resultJson.endsWith("\"")) {
                    org.json.JSONTokener(resultJson).nextValue().toString()
                } else resultJson ?: "{}"
                val obj = org.json.JSONObject(unescaped)
                currentScrollY = obj.optInt("scrollY", lastScrollY)
                remaining = obj.optInt("remaining", 1000)
            }

            val isStagnant = lastScrollY != -1 && Math.abs(currentScrollY - lastScrollY) < 10
            val newStagnantCount = if (isStagnant) stagnantCount + 1 else 0

            if (remaining <= 5 || newStagnantCount >= 2) {
                onDone()
            } else {
                mainHandler.postDelayed({
                    if (isCurrentRun()) {
                        executeAdaptiveScrollSequence(
                            wv = wv,
                            runGeneration = runGeneration,
                            step = step + 1,
                            maxSteps = maxSteps,
                            stagnantCount = newStagnantCount,
                            lastScrollY = currentScrollY,
                            onDone = onDone
                        )
                    }
                }, 500)
            }
        }
    }


    private fun cleanupWebViewNow() {
        blobCaptureStore.abortAll()
        mainHandler.removeCallbacksAndMessages(null)
        seenCandidateUrls.clear()
        val oldWebView = webView
        webView = null
        try {
            (oldWebView?.parent as? ViewGroup)?.removeView(oldWebView)
            oldWebView?.stopLoading()
            oldWebView?.removeJavascriptInterface("EmreBridge")
            oldWebView?.webViewClient = WebViewClient()
            oldWebView?.webChromeClient = WebChromeClient()
            oldWebView?.destroy()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("BrowserMediaExtractor", "Suppressed exception: ${e.message}", e) }
        }
    }

    fun cleanup() {
        val cleanupGeneration = extractionGeneration.incrementAndGet()
        isCancelled = true
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanupWebViewNow()
        } else {
            mainHandler.post {
                if (extractionGeneration.get() == cleanupGeneration && isCancelled) {
                    cleanupWebViewNow()
                }
            }
        }
    }
}

