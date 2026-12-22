package com.amresalehin.emregallery.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.amresalehin.emregallery.data.AdBlockEngine
import com.amresalehin.emregallery.data.BrowserFaviconCache
import com.amresalehin.emregallery.data.BrowserMediaExtractor
import com.amresalehin.emregallery.data.DownloadQueueManager
import com.amresalehin.emregallery.data.ExtractionSource
import com.amresalehin.emregallery.data.LiveBrowserWebViewRegistry
import com.amresalehin.emregallery.data.MediaCaptureEngine
import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.ScrapedMediaItem
import com.amresalehin.emregallery.data.preferences.BraveHttpsUpgradeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URL
import java.util.UUID

private const val BROWSER_LOG_TAG = "DirectBrowserView"

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
internal fun createConfiguredBrowserWebView(
    ctx: Context,
    state: DirectBrowserState,
    pullThresholdPx: Float,
    pullMaxPx: Float
): WebView {
    val recoveryUrl = state.activeBaseUrlRef.get().ifBlank { state.currentUrl }
    val recoverySnapshot = state.browserRecoverySnapshotRef.get()?.takeIf { it.url == recoveryUrl }
    val blobCaptureToken = UUID.randomUUID().toString()

    return WebView(ctx).apply {
        state.webViewInstance = this
        LiveBrowserWebViewRegistry.register(
            webView = this,
            currentUrl = { state.activeBaseUrlRef.get() },
            pageTitle = { state.pageTitleRef.get() },
            requestScan = {
                if (state.webViewInstance === this && this.url == state.activeBaseUrlRef.get()) {
                    state.scanCurrentPageDOM(this)
                }
            }
        )
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        settings.cacheMode = WebSettings.LOAD_DEFAULT
        state.applySettingsToWebView(this, state.isDesktopMode)

        attachPullToRefreshAndPinchTouchListener(
            webView = this,
            ctx = ctx,
            state = state,
            pullThresholdPx = pullThresholdPx,
            pullMaxPx = pullMaxPx
        )
        attachScrollRecoveryListener(this, state)

        addJavascriptInterface(
            BrowserMediaExtractor.EmreMediaBridge(
                onMediaFound = { rawUrl, mimeHint ->
                    state.enqueueMediaCandidate(
                        rawUrl = rawUrl,
                        source = ExtractionSource.DOM_SCRAPE,
                        mimeHint = mimeHint
                    )
                },
                blobCaptureStore = state.blobCaptureStore,
                onBlobCaptured = { item -> state.onBlobCaptured(item) },
                expectedToken = blobCaptureToken
            ),
            "EmreBridge"
        )

        attachBrowserDownloadListener(this, state)
        webChromeClient = createBrowserWebChromeClient(ctx, state)
        webViewClient = createBrowserWebViewClient(state, blobCaptureToken)

        restoreOrLoadInitialUrl(this, state, recoveryUrl, recoverySnapshot)
    }
}

@SuppressLint("ClickableViewAccessibility")
private fun attachPullToRefreshAndPinchTouchListener(
    webView: WebView,
    ctx: Context,
    state: DirectBrowserState,
    pullThresholdPx: Float,
    pullMaxPx: Float
) {
    val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
    var pullStartX = 0f
    var pullStartY = 0f
    var isTrackingPull = false
    var isPullGestureActive = false

    webView.setOnTouchListener { view, event ->
        if (event.pointerCount >= 2 && state.isPinchZoomEnabled) {
            if (isTrackingPull || isPullGestureActive) {
                isTrackingPull = false
                isPullGestureActive = false
                if (!state.isPullRefreshing) {
                    state.pullToRefreshOffsetPx = 0f
                }
            }
            view.parent?.requestDisallowInterceptTouchEvent(true)
            return@setOnTouchListener false
        }
        if (state.isPinchZoomEnabled) {
            val wv = view as? WebView
            val density = view.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
            if (wv != null && wv.scale > density * 1.02f) {
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (state.browserSettings.swipeToRefreshEnabled &&
                    view.scrollY == 0 &&
                    state.currentUrl.isNotBlank() &&
                    !state.isPullRefreshing
                ) {
                    pullStartX = event.rawX
                    pullStartY = event.rawY
                    isTrackingPull = true
                    isPullGestureActive = false
                } else {
                    isTrackingPull = false
                    isPullGestureActive = false
                }
                false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isTrackingPull) {
                    false
                } else {
                    val dx = event.rawX - pullStartX
                    val dy = event.rawY - pullStartY
                    if (view.scrollY > 0 || dy < 0f ||
                        (!isPullGestureActive && kotlin.math.abs(dx) > touchSlop && kotlin.math.abs(dx) > dy)
                    ) {
                        isTrackingPull = false
                        isPullGestureActive = false
                        if (!state.isPullRefreshing) {
                            state.pullToRefreshOffsetPx = 0f
                        }
                        false
                    } else if (isPullGestureActive || (dy > touchSlop && dy > kotlin.math.abs(dx) * 1.25f)) {
                        isPullGestureActive = true
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        state.pullToRefreshOffsetPx = ((dy - touchSlop) * 0.45f).coerceIn(0f, pullMaxPx)
                        true
                    } else {
                        false
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasPulling = isPullGestureActive
                val shouldRefresh = wasPulling &&
                    event.actionMasked == MotionEvent.ACTION_UP &&
                    state.pullToRefreshOffsetPx >= pullThresholdPx &&
                    state.currentUrl.isNotBlank() &&
                    !state.isPullRefreshing
                isTrackingPull = false
                isPullGestureActive = false
                if (shouldRefresh) {
                    state.isPullRefreshing = true
                    state.pullToRefreshOffsetPx = pullThresholdPx * 0.85f
                    (view as? WebView)?.reload()
                } else if (!state.isPullRefreshing) {
                    state.pullToRefreshOffsetPx = 0f
                }
                wasPulling
            }
            else -> false
        }
    }
}

private fun attachScrollRecoveryListener(webView: WebView, state: DirectBrowserState) {
    webView.setOnScrollChangeListener { _, scrollX, scrollY, _, _ ->
        val pageUrl = webView.url?.takeIf { it.isHttpOrHttpsUrl() }
            ?: state.activeBaseUrlRef.get().takeIf { it.isHttpOrHttpsUrl() }
        if (pageUrl != null) {
            val previousSnapshot = state.browserRecoverySnapshotRef.get()?.takeIf { it.url == pageUrl }
            state.browserRecoverySnapshotRef.set(
                BrowserRendererRecoverySnapshot(
                    url = pageUrl,
                    webViewState = previousSnapshot?.webViewState,
                    scrollX = scrollX,
                    scrollY = scrollY
                )
            )
        }
    }
}

private fun attachBrowserDownloadListener(webView: WebView, state: DirectBrowserState) {
    webView.setDownloadListener { downloadUrl, userAgent, contentDisposition, mimeType, _ ->
        if (downloadUrl.isNullOrBlank()) return@setDownloadListener
        val fileName = URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType)
        val cookieHeader = runCatching {
            CookieManager.getInstance().getCookie(downloadUrl)
        }.getOrNull().orEmpty()
        val referer = state.activeBaseUrlRef.get().takeIf { it.isHttpOrHttpsUrl() }
        val headers = buildMap {
            if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
            if (cookieHeader.isNotBlank()) put("Cookie", cookieHeader)
            if (!referer.isNullOrBlank()) put("Referer", referer)
        }
        val classification = MediaClassifier.classify(downloadUrl, mimeType)
        val item = ScrapedMediaItem(
            id = "browser_dl_${System.currentTimeMillis()}_${downloadUrl.hashCode().toUInt().toString(16)}",
            url = downloadUrl,
            title = fileName,
            isVideo = classification.isVideo,
            isAudio = classification.isAudio,
            isStream = classification.isStream,
            category = classification.category,
            format = classification.format,
            mediaKind = classification.mediaKind,
            deliveryProtocol = classification.deliveryProtocol,
            liveStatus = classification.liveStatus,
            source = "Browser Download",
            mimeType = mimeType?.takeIf { it.isNotBlank() } ?: classification.mimeType,
            downloadHeaders = headers
        )
        val domain = runCatching { URL(referer ?: downloadUrl).host }.getOrDefault("")
        DownloadQueueManager.enqueueDownload(
            context = state.context.applicationContext,
            item = item,
            referer = referer,
            stackTitle = state.pageTitleRef.get().ifBlank { domain.ifBlank { "Browser Download" } },
            sourceDomain = domain,
            sourceUrl = referer ?: downloadUrl
        )
        Toast.makeText(state.context, "Downloading $fileName…", Toast.LENGTH_SHORT).show()
    }
}

private fun createBrowserWebChromeClient(
    ctx: Context,
    state: DirectBrowserState
): WebChromeClient = object : WebChromeClient() {
    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        state.loadingProgressState.floatValue = newProgress / 100f
        val stillLoading = newProgress < 100
        if (state.isLoading != stillLoading) {
            state.isLoading = stillLoading
        }
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        val resolvedTitle = title.orEmpty()
        if (resolvedTitle != state.pageTitle) {
            state.pageTitle = resolvedTitle
            state.pageTitleRef.set(resolvedTitle)
            state.updateActiveBrowserTab(title = resolvedTitle)
            state.onPageTitleChanged?.invoke(resolvedTitle)
        }
        if (state.browserSettings.saveHistory &&
            !state.browserSettings.privateBrowsingOnly &&
            resolvedTitle.isNotBlank()
        ) {
            val targetUrl = view?.url?.takeIf { it.isHttpOrHttpsUrl() } ?: state.currentUrl
            if (targetUrl.isHttpOrHttpsUrl()) {
                state.coroutineScope.launch {
                    state.historyManager.updateSiteMetadata(targetUrl, title = resolvedTitle)
                }
            }
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?
    ) {
        callback?.invoke(origin, state.browserSettings.geolocationEnabled, false)
    }

    override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
        if (icon == null || state.browserSettings.privateBrowsingOnly) return
        val iconUrl = view?.url?.takeIf { it.isHttpOrHttpsUrl() } ?: state.activeBaseUrlRef.get()
        if (iconUrl.isNotBlank()) {
            val copy = runCatching { icon.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
            if (copy != null) {
                state.coroutineScope.launch(Dispatchers.IO) {
                    BrowserFaviconCache.saveIcon(state.context, iconUrl, copy)
                    copy.recycle()
                }
            }
        }
    }

    override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: FileChooserParams?
    ): Boolean {
        if (filePathCallback == null) return false
        state.pendingFileChooserCallback?.onReceiveValue(null)
        state.pendingFileChooserCallback = filePathCallback
        val mimeTypes = fileChooserParams?.acceptTypes
            ?.mapNotNull { it?.trim()?.takeIf { t -> t.isNotBlank() && t.contains('/') } }
            ?.distinct()
            ?.toTypedArray()
            ?.takeIf { it.isNotEmpty() }
            ?: arrayOf("*/*")
        val launcher = state.launchFileChooser
        return if (launcher != null) {
            runCatching {
                launcher(mimeTypes)
                true
            }.getOrElse {
                state.pendingFileChooserCallback = null
                filePathCallback.onReceiveValue(null)
                false
            }
        } else {
            state.pendingFileChooserCallback = null
            filePathCallback.onReceiveValue(null)
            false
        }
    }

    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        if (view == null) {
            callback?.onCustomViewHidden()
            return
        }
        state.fullscreenCustomViewCallback?.onCustomViewHidden()
        state.fullscreenCustomView = view
        state.fullscreenCustomViewCallback = callback
    }

    override fun onHideCustomView() {
        state.fullscreenCustomViewCallback?.onCustomViewHidden()
        state.fullscreenCustomViewCallback = null
        state.fullscreenCustomView = null
    }

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?
    ): Boolean {
        if (!isUserGesture && state.browserSettings.blockPopups) return false
        val hitUrl = view?.hitTestResult?.extra?.takeIf { it.isHttpOrHttpsUrl() }
        if (!hitUrl.isNullOrBlank()) {
            state.createBrowserTab(hitUrl)
            return false
        }
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        val tempWebView = WebView(ctx).apply {
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                    val target = req?.url?.toString()
                    if (target.isHttpOrHttpsUrl()) {
                        state.createBrowserTab(target)
                    }
                    runCatching { v?.destroy() }
                    return true
                }
            }
        }
        transport.webView = tempWebView
        resultMsg.sendToTarget()
        return true
    }

    override fun onPermissionRequest(request: PermissionRequest?) {
        if (request == null) return
        val allowed = request.resources.filter { res ->
            when (res) {
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID ->
                    state.browserSettings.protectedMediaDrmEnabled
                PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                    state.browserSettings.cameraMicEnabled
                else -> false
            }
        }.toTypedArray()
        if (allowed.isNotEmpty()) {
            request.grant(allowed)
        } else {
            request.deny()
        }
    }
}

private fun createBrowserWebViewClient(
    state: DirectBrowserState,
    blobCaptureToken: String
): WebViewClient = object : WebViewClient() {
    override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
        super.onScaleChanged(view, oldScale, newScale)
        if (!state.browserSettings.javaScriptEnabled) {
            val density = view?.resources?.displayMetrics?.density?.takeIf { it > 0f } ?: 1f
            state.pageZoomPercent = Math.round((newScale / density) * 100f)
                .coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val reqUrl = request?.url?.toString() ?: return false
        return handleExternalBrowserNavigation(view, reqUrl, state)
    }

    @Suppress("DEPRECATION")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return handleExternalBrowserNavigation(view, url, state)
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        state.pageErrorState = null
        view?.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
        if (state.browserSettings.javaScriptEnabled) {
            AdBlockEngine.getFingerprintingProtectionScript(
                state.browserSettings.fingerprintingMode,
                state.browserSettings.sendDoNotTrack,
                state.browserSettings.blockWebRtcLeaks
            )?.let { fpJs -> view?.evaluateJavascript(fpJs, null) }

            if (state.isDesktopMode) {
                view?.evaluateJavascript(buildDesktopViewportScript(true), null)
            } else if (state.isPinchZoomEnabled) {
                view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
            }
        }
        if (!state.isLoading) state.isLoading = true
        url?.let {
            if (it == "about:blank" || it.isBlank()) {
                state.blobCaptureStore.abortAll()
                state.activeBaseUrlRef.set("")
                state.pendingDomScanJob?.cancel()
                state.seenRawUrls.clear()
                state.lastScannedDomUrl = ""
                state.currentUrl = ""
                state.addressInputState.value = ""
                state.pageTitle = ""
                state.pageTitleRef.set("")
                state.notifyUrlIfChanged("")
            } else {
                if (it != state.lastNotifiedUrl) {
                    state.blobCaptureStore.abortAll()
                    state.activeBaseUrlRef.set(it)
                    state.pendingDomScanJob?.cancel()
                    state.seenRawUrls.clear()
                    state.lastScannedDomUrl = ""
                }
                state.currentUrl = it
                state.addressInputState.value = it
                state.notifyUrlIfChanged(it)
            }
        }
        state.canGoBack = view?.canGoBack() == true
        state.canGoForward = view?.canGoForward() == true
    }

    override fun onPageCommitVisible(view: WebView?, url: String?) {
        super.onPageCommitVisible(view, url)
        if (state.browserSettings.javaScriptEnabled) {
            if (state.isDesktopMode) {
                view?.evaluateJavascript(buildDesktopViewportScript(true), null)
            } else if (state.isPinchZoomEnabled) {
                view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
            }
        }
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        if (state.browserSettings.javaScriptEnabled && !state.isDesktopMode && state.isPinchZoomEnabled) {
            view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
        }
        state.canGoBack = view?.canGoBack() == true
        state.canGoForward = view?.canGoForward() == true
        val navigatedUrl = url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: return
        if (navigatedUrl == state.lastNotifiedUrl) return

        state.blobCaptureStore.abortAll()
        state.activeBaseUrlRef.set(navigatedUrl)
        state.pendingDomScanJob?.cancel()
        state.seenRawUrls.clear()
        state.lastScannedDomUrl = ""
        state.currentUrl = navigatedUrl
        state.addressInputState.value = navigatedUrl
        state.notifyUrlIfChanged(navigatedUrl)

        val title = view?.title.orEmpty()
        state.pageTitle = title
        state.pageTitleRef.set(title)
        state.updateActiveBrowserTab(title = title)
        state.onPageTitleChanged?.invoke(title)
        state.pendingDomScanJob = state.coroutineScope.launch {
            delay(320L)
            if (view?.url == navigatedUrl &&
                state.activeBaseUrlRef.get() == navigatedUrl &&
                state.lastScannedDomUrl != navigatedUrl
            ) {
                state.lastScannedDomUrl = navigatedUrl
                state.scanCurrentPageDOM(view)
            }
        }
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        state.isLoading = false
        state.rendererRecoveryMessage = null
        url?.let { finishedUrl ->
            if (finishedUrl == "about:blank" || finishedUrl.isBlank()) {
                state.currentUrl = ""
                state.addressInputState.value = ""
                state.pageTitle = ""
                state.pageTitleRef.set("")
                state.notifyUrlIfChanged("")
            } else {
                state.currentUrl = finishedUrl
                state.addressInputState.value = finishedUrl
                state.notifyUrlIfChanged(finishedUrl)
                recordFinishedVisitAndMetadata(view, finishedUrl, state)
                injectPostLoadScripts(view, finishedUrl, blobCaptureToken, state)

                if (finishedUrl != state.lastScannedDomUrl) {
                    state.lastScannedDomUrl = finishedUrl
                    state.pendingDomScanJob?.cancel()
                    state.pendingDomScanJob = state.coroutineScope.launch {
                        delay(220L)
                        state.scanCurrentPageDOM(view)
                    }
                }
            }
        }
        state.canGoBack = view?.canGoBack() == true
        state.canGoForward = view?.canGoForward() == true
        view?.let { finishedView ->
            finishedView.post {
                if (state.webViewInstance === finishedView && finishedView.url == url) {
                    state.captureBrowserRecoverySnapshot(finishedView)
                }
            }
        }
    }

    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?
    ) {
        handler?.cancel()
        val failedUrl = error?.url ?: view?.url.orEmpty()
        val httpFallback = state.upgradedHttpUrls.remove(failedUrl)
        if (httpFallback != null &&
            state.browserSettings.httpsUpgradeMode == BraveHttpsUpgradeMode.STANDARD
        ) {
            AdBlockEngine.recordHttpsUpgradeFallback(httpFallback)
            view?.loadUrl(httpFallback)
            return
        }
        if (failedUrl.isNotBlank()) {
            state.pageErrorState = BrowserPageError(
                url = failedUrl,
                title = "Connection is not private",
                detail = "This site's security certificate could not be verified.",
                isSslError = true
            )
        }
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?
    ) {
        if (request?.isForMainFrame != true) return
        val failedUrl = request.url?.toString().orEmpty()
        val httpFallback = state.upgradedHttpUrls.remove(failedUrl)
        if (httpFallback != null &&
            state.browserSettings.httpsUpgradeMode == BraveHttpsUpgradeMode.STANDARD
        ) {
            AdBlockEngine.recordHttpsUpgradeFallback(httpFallback)
            view?.loadUrl(httpFallback)
            return
        }
        val desc = error?.description?.toString().orEmpty().ifBlank { "Unable to reach this page." }
        if (failedUrl.isNotBlank() && !desc.contains("ERR_ABORTED", ignoreCase = true)) {
            state.pageErrorState = BrowserPageError(
                url = failedUrl,
                title = "Page couldn't load",
                detail = desc,
                isSslError = false
            )
        }
    }

    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?
    ): Boolean {
        val crashedView = view ?: return true
        state.tabWebViewPool.entries.removeAll { it.value === crashedView }
        if (state.webViewInstance !== crashedView) {
            state.releaseBrowserWebView(crashedView)
            return true
        }
        val crashedUrl = crashedView.url?.takeIf { it.isHttpOrHttpsUrl() }
            ?: state.activeBaseUrlRef.get().takeIf { it.isHttpOrHttpsUrl() }.orEmpty()

        Log.e(
            BROWSER_LOG_TAG,
            "WebView renderer exited (didCrash=${detail?.didCrash()}, url=$crashedUrl)"
        )
        // Preserve the most recent scroll position even when the
        // renderer dies between successful page-finish snapshots.
        state.captureBrowserRecoverySnapshot(crashedView, saveNavigationHistory = false)

        if (state.webViewInstance === crashedView) {
            state.webViewInstance = null
        }
        state.pendingDomScanJob?.cancel()
        state.lastScannedDomUrl = ""
        state.seenRawUrls.clear()
        if (crashedUrl.isNotBlank()) {
            state.currentUrl = crashedUrl
            state.addressInputState.value = crashedUrl
            state.activeBaseUrlRef.set(crashedUrl)
        }
        state.canGoBack = false
        state.canGoForward = false
        state.isLoading = false
        state.loadingProgressState.floatValue = 0f
        state.releaseBrowserWebView(crashedView)

        val attempts = if (state.rendererCrashUrl == crashedUrl) {
            state.rendererCrashAttempts + 1
        } else {
            1
        }
        state.rendererCrashUrl = crashedUrl
        state.rendererCrashAttempts = attempts

        if (attempts <= 1) {
            state.rendererRecoveryMessage = "The page renderer stopped. Restoring this page…"
            state.isLoading = true
            state.coroutineScope.launch {
                delay(450L)
                if (state.webViewInstance == null &&
                    state.rendererCrashUrl == crashedUrl &&
                    state.currentUrl == crashedUrl
                ) {
                    state.webViewGeneration += 1
                }
            }
        } else {
            state.rendererRecoveryMessage =
                "The page renderer stopped repeatedly. Retry this page to continue."
        }
        return true
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? {
        if (request == null) return null
        val uri = request.url ?: return null
        val scheme = uri.scheme
        if (scheme != "http" && scheme != "https") return null
        val reqUrl = uri.toString()

        if (state.browserSettings.adBlockingEnabled &&
            AdBlockEngine.shouldBlockRequest(request, state.activeBaseUrlRef.get())
        ) {
            return AdBlockEngine.createEmptyResponse()
        }

        val candidateUrl = MediaCaptureEngine.matchCandidateMediaUrl(request)
        if (candidateUrl != null) {
            state.enqueueMediaCandidate(
                rawUrl = candidateUrl,
                source = ExtractionSource.NETWORK_INTERCEPT,
                fallbackBaseUrl = reqUrl
            )
        }
        return null
    }
}

private fun recordFinishedVisitAndMetadata(
    view: WebView?,
    finishedUrl: String,
    state: DirectBrowserState
) {
    if (!state.browserSettings.saveHistory || state.browserSettings.privateBrowsingOnly) return
    val recordedTitle = view?.title
    if (finishedUrl != state.lastRecordedHistoryUrl) {
        state.lastRecordedHistoryUrl = finishedUrl
        state.coroutineScope.launch {
            state.historyManager.recordVisit(finishedUrl, recordedTitle)
        }
    } else if (!recordedTitle.isNullOrBlank()) {
        state.coroutineScope.launch {
            state.historyManager.updateSiteMetadata(finishedUrl, title = recordedTitle)
        }
    }
    if (state.browserSettings.javaScriptEnabled) {
        view?.evaluateJavascript(BROWSER_PAGE_METADATA_JS) { rawResult ->
            val parsed = parseBrowserPageMetadataJson(rawResult)
            if (parsed != null && (parsed.first.isNotBlank() || parsed.second.isNotBlank())) {
                state.coroutineScope.launch {
                    state.historyManager.updateSiteMetadata(
                        rawUrl = finishedUrl,
                        title = parsed.first.ifBlank { null },
                        siteName = parsed.second.ifBlank { null }
                    )
                }
            }
        }
    }
}

private fun injectPostLoadScripts(
    view: WebView?,
    finishedUrl: String,
    blobCaptureToken: String,
    state: DirectBrowserState
) {
    // Install dynamic media hooks before the live observer and DOM scan.
    view?.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
    view?.evaluateJavascript(MediaCaptureEngine.getMutationObserverScript(blobCaptureToken), null)

    if (!state.browserSettings.javaScriptEnabled) return

    if (state.isDesktopMode) {
        view?.evaluateJavascript(buildDesktopViewportScript(true), null)
    } else if (state.isPinchZoomEnabled) {
        view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
    }
    if (state.pageZoomPercent != 100) {
        view?.evaluateJavascript(buildPageZoomScript(state.pageZoomPercent), null)
    }
    AdBlockEngine.getFingerprintingProtectionScript(
        state.browserSettings.fingerprintingMode,
        state.browserSettings.sendDoNotTrack,
        state.browserSettings.blockWebRtcLeaks
    )?.let { fpJs ->
        view?.evaluateJavascript(fpJs, null)
    }
    if (state.browserSettings.muteSitesByDefault) {
        view?.evaluateJavascript(AdBlockEngine.getMuteMediaScript(), null)
    }
    if (state.browserSettings.adBlockingEnabled) {
        AdBlockEngine.getCosmeticHideScript(finishedUrl)?.let { cosmeticJs ->
            view?.evaluateJavascript(cosmeticJs, null)
        }
        AdBlockEngine.getCosmeticScriptlet(finishedUrl)?.let { scriptletJs ->
            view?.evaluateJavascript(scriptletJs, null)
        }
    }
    if (state.browserSettings.blockYouTubeDistractions) {
        AdBlockEngine.getYouTubeDistractionsScript(finishedUrl)?.let { ytJs ->
            view?.evaluateJavascript(ytJs, null)
        }
    }
    if (state.browserSettings.forceEnableZoom) {
        view?.evaluateJavascript(AdBlockEngine.getForceZoomScript(), null)
    }
}

private fun handleExternalBrowserNavigation(
    view: WebView?,
    urlString: String,
    state: DirectBrowserState
): Boolean {
    if (urlString.isBlank()) return false
    val lower = urlString.trim().lowercase()

    // Internal browser schemes: apply Brave De-AMP, Query Filter & HTTPS Upgrade
    if (lower.startsWith("http://") || lower.startsWith("https://")) {
        val cleaned = AdBlockEngine.cleanNavigationUrl(urlString, state.browserSettings)
        if (lower.startsWith("http://") && cleaned.startsWith("https://", ignoreCase = true)) {
            state.upgradedHttpUrls[cleaned] = urlString
        }
        if (cleaned != urlString) {
            val headers = buildBraveHeaders(state.browserSettings)
            if (headers.isNotEmpty()) {
                view?.loadUrl(cleaned, headers)
            } else {
                view?.loadUrl(cleaned)
            }
            return true
        }
        return false
    }
    if (lower.startsWith("about:") || lower.startsWith("data:") ||
        lower.startsWith("javascript:") || lower.startsWith("blob:") ||
        lower.startsWith("file:///android_asset/")
    ) {
        return false
    }

    // Respect Brave "Block opening links in external apps" setting
    if (state.browserSettings.blockExternalApps) {
        if (lower.startsWith("intent://") || lower.startsWith("intent:")) {
            val fallback = runCatching {
                Intent.parseUri(urlString, Intent.URI_INTENT_SCHEME)?.getStringExtra("browser_fallback_url")
            }.getOrNull()
            fallback?.takeIf { it.isHttpOrHttpsUrl() }?.let {
                view?.loadUrl(AdBlockEngine.cleanNavigationUrl(it, state.browserSettings))
            }
        }
        return true
    }

    val context = view?.context ?: return false

    // 1. Handle intent:// URI scheme (e.g. intent://...#Intent;scheme=...;package=...;end)
    if (lower.startsWith("intent://") || lower.startsWith("intent:")) {
        try {
            val intent = Intent.parseUri(urlString, Intent.URI_INTENT_SCHEME)
            if (intent != null) {
                intent.addCategory(Intent.CATEGORY_BROWSABLE)
                intent.component = null
                intent.selector = null
                val parsedScheme = intent.data?.scheme?.lowercase()
                if (parsedScheme == "file" || parsedScheme == "content" || parsedScheme == "javascript") {
                    Log.w(BROWSER_LOG_TAG, "Blocked unsafe intent URI scheme: $parsedScheme")
                    return true
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(intent)
                    return true
                } catch (_: ActivityNotFoundException) {
                    // Target app is not installed; fall back below.
                }

                val fallbackUrl = intent.getStringExtra("browser_fallback_url")
                val safeFallback = fallbackUrl?.takeIf { it.isHttpOrHttpsUrl() }
                if (safeFallback != null) {
                    view?.loadUrl(safeFallback)
                    return true
                }

                val packageName = intent.`package`
                if (!packageName.isNullOrBlank()) {
                    val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        context.startActivity(marketIntent)
                        return true
                    } catch (_: ActivityNotFoundException) {
                        view?.loadUrl("https://play.google.com/store/apps/details?id=$packageName")
                        return true
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(BROWSER_LOG_TAG, "Failed to resolve intent scheme: $urlString", e)
        }
        return true // Prevent Chromium from displaying net::ERR_UNKNOWN_URL_SCHEME
    }

    // 2. Handle specific app/system schemes: market://, tel:, mailto:, sms:, geo:, whatsapp:, tg:, etc.
    return try {
        val uri = Uri.parse(urlString)
        val scheme = uri.scheme?.lowercase()
        if (scheme == "file" || scheme == "content" || scheme == "javascript") {
            Log.w(BROWSER_LOG_TAG, "Blocked unsafe external URI scheme: $scheme")
            return true
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            if (lower.startsWith("market://details?id=")) {
                val pkg = uri.getQueryParameter("id")
                if (!pkg.isNullOrBlank()) {
                    view?.loadUrl("https://play.google.com/store/apps/details?id=$pkg")
                    return true
                }
            }
            Log.w(BROWSER_LOG_TAG, "No app available to handle scheme: $urlString")
            true
        }
    } catch (e: Exception) {
        Log.w(BROWSER_LOG_TAG, "Failed to handle external URI: $urlString", e)
        true
    }
}

private fun restoreOrLoadInitialUrl(
    webView: WebView,
    state: DirectBrowserState,
    recoveryUrl: String,
    recoverySnapshot: BrowserRendererRecoverySnapshot?
) {
    val restoredHistory = if (state.webViewGeneration > 0) {
        recoverySnapshot?.webViewState?.let { savedState ->
            runCatching {
                webView.restoreState(Bundle(savedState))
            }.onFailure {
                Log.w(BROWSER_LOG_TAG, "Failed to restore WebView navigation state", it)
            }.getOrNull()
        }
    } else null

    if (restoredHistory != null && recoverySnapshot != null) {
        val restoredUrl = webView.url?.takeIf { it.isHttpOrHttpsUrl() } ?: recoveryUrl
        if (restoredUrl.isNotBlank()) {
            state.currentUrl = restoredUrl
            state.addressInputState.value = restoredUrl
            state.activeBaseUrlRef.set(restoredUrl)
        }
        webView.postDelayed({
            if (state.webViewInstance === webView) {
                webView.scrollTo(recoverySnapshot.scrollX, recoverySnapshot.scrollY)
            }
        }, 350L)
    } else if (recoveryUrl.isNotBlank()) {
        val headers = buildBraveHeaders(state.browserSettings)
        if (headers.isNotEmpty()) {
            webView.loadUrl(recoveryUrl, headers)
        } else {
            webView.loadUrl(recoveryUrl)
        }
    } else {
        webView.loadUrl("about:blank")
    }
}
