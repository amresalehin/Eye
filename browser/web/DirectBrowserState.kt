package com.amresalehin.emregallery.browser.web

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import com.amresalehin.emregallery.browser.adblock.AdBlockEngine
import com.amresalehin.emregallery.browser.downloader.DownloaderSession
import com.amresalehin.emregallery.core.media.ExtractionSource
import com.amresalehin.emregallery.browser.downloader.MediaCaptureEngine
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import com.amresalehin.emregallery.browser.downloader.ScrapedMediaItem
import com.amresalehin.emregallery.core.storage.StorageSyncEvents
import com.amresalehin.emregallery.core.preferences.BrowserSettingsSnapshot
import com.amresalehin.emregallery.core.preferences.DownloaderPreferencesManager
import com.amresalehin.emregallery.pkm.webclipper.ExtractedWebPage
import com.amresalehin.emregallery.pkm.webclipper.WebClipResult
import com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import java.net.URL
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import com.amresalehin.emregallery.browser.adblock.BraveSettingsRoute
import com.amresalehin.emregallery.browser.adblock.ClearBrowsingDataSelection

@Stable
internal class DirectBrowserState(
    val context: Context,
    val focusManager: FocusManager,
    val coroutineScope: CoroutineScope,
    val downloaderPreferences: DownloaderPreferencesManager,
    val historyManager: BrowserHistoryManager,
    val resolvedDesktopUserAgent: String,
    initialSettings: BrowserSettingsSnapshot,
    initialTabs: List<BrowserTabSession>,
    private val persistedTabsJsonState: MutableState<String>,
    private val activeBrowserTabIdState: MutableIntState,
    private val lastHandledNavigationRequestIdState: MutableIntState,
    private val nextBrowserTabIdState: MutableIntState,
    initialStartUrl: String
) {
    // Live-updated callbacks and settings bridged from composition
    var browserSettings: BrowserSettingsSnapshot = initialSettings
    var browserSurfaceColor: Int = 0
    var onUrlChange: ((String) -> Unit)? = null
    var onPageTitleChanged: ((String) -> Unit)? = null
    var onBatchExtracted: (List<ScrapedMediaItem>, String?, String?) -> Unit = { _, _, _ -> }
    var launchFileChooser: ((Array<String>) -> Unit)? = null

    val blobCaptureStore: BrowserBlobCaptureStore = BrowserBlobCaptureStore(context)
    val pendingCandidateChannel: Channel<PendingBrowserMediaCandidate> = Channel(capacity = 512)
    val seenRawUrls: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val upgradedHttpUrls: ConcurrentHashMap<String, String> = ConcurrentHashMap()
    val tabWebViewPool: LinkedHashMap<Int, WebView> = LinkedHashMap(MAX_LIVE_TAB_WEBVIEWS + 1, 0.75f, true)
    val destroyedWebViews: MutableSet<WebView> = Collections.newSetFromMap(WeakHashMap())
    val activeBaseUrlRef: AtomicReference<String> = AtomicReference(initialStartUrl)
    val pageTitleRef: AtomicReference<String> = AtomicReference("")
    val browserRecoverySnapshotRef: AtomicReference<BrowserRendererRecoverySnapshot?> = AtomicReference(null)

    var browserTabs by mutableStateOf(initialTabs)
    var activeBrowserTabId: Int
        get() = activeBrowserTabIdState.intValue
        set(value) {
            activeBrowserTabIdState.intValue = value
        }
    var lastHandledNavigationRequestId: Int
        get() = lastHandledNavigationRequestIdState.intValue
        set(value) {
            lastHandledNavigationRequestIdState.intValue = value
        }

    private val initialActiveTab = initialTabs.firstOrNull { it.id == activeBrowserTabId } ?: initialTabs.first()

    var currentUrl by mutableStateOf(initialActiveTab.url)
    val addressInputState: MutableState<String> = mutableStateOf(initialActiveTab.url)
    var pageTitle by mutableStateOf(initialActiveTab.title)

    var pageErrorState by mutableStateOf<BrowserPageError?>(null)
    var fullscreenCustomView by mutableStateOf<View?>(null)
    var fullscreenCustomViewCallback by mutableStateOf<WebChromeClient.CustomViewCallback?>(null)
    var pendingFileChooserCallback by mutableStateOf<ValueCallback<Array<Uri>>?>(null)

    var showTabSwitcher by mutableStateOf(false)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var isLoading by mutableStateOf(false)
    val loadingProgressState = mutableFloatStateOf(0f)
    var browserMenuExpanded by mutableStateOf(false)
    var showBrowserSettings by mutableStateOf(false)
    var browserSettingsInitialRoute by mutableStateOf(BraveSettingsRoute.MAIN)
    var showBraveShieldsPanel by mutableStateOf(false)
    var pageZoomPercent by mutableIntStateOf(100)
    var isDesktopMode by mutableStateOf(initialSettings.desktopSiteByDefault)

    var pullToRefreshOffsetPx by mutableFloatStateOf(0f)
    var isPullRefreshing by mutableStateOf(false)
    var isAddressBarFocused by mutableStateOf(false)
    var browserToolbarFirstFrameReady by mutableStateOf(false)

    var webViewInstance by mutableStateOf<WebView?>(null)
    var webViewGeneration by mutableIntStateOf(0)
    var webViewHostContainer by mutableStateOf<FrameLayout?>(null)
    var rendererRecoveryMessage by mutableStateOf<String?>(null)
    var rendererCrashUrl by mutableStateOf("")
    var rendererCrashAttempts by mutableIntStateOf(0)

    var lastNotifiedUrl by mutableStateOf(initialStartUrl)
    var lastRecordedHistoryUrl by mutableStateOf("")
    var lastScannedDomUrl by mutableStateOf("")
    var pendingDomScanJob: Job? = null
    var lastAppliedReloadSettings: String? = null

    val isPinchZoomEnabled: Boolean
        get() = browserSettings.pinchZoomEnabled || browserSettings.forceEnableZoom

    fun syncPersistedTabs() {
        persistedTabsJsonState.value = encodePersistedBrowserTabs(browserTabs)
    }

    fun releaseBrowserWebView(view: WebView) {
        if (!destroyedWebViews.add(view)) return
        LiveBrowserWebViewRegistry.unregister(view)
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.stopLoading() }
        runCatching { view.removeJavascriptInterface("EmreBridge") }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { view.webChromeClient = WebChromeClient() }
        runCatching { view.destroy() }
    }

    fun applySettingsToWebView(wv: WebView, desktop: Boolean = isDesktopMode) {
        if (destroyedWebViews.contains(wv)) return
        applyWebViewSettings(
            webView = wv,
            settings = browserSettings,
            desktop = desktop,
            browserSurfaceColor = browserSurfaceColor,
            resolvedDesktopUserAgent = resolvedDesktopUserAgent
        )
    }

    fun applyPageZoom(targetPercent: Int) {
        pageZoomPercent = applyWebViewPageZoom(
            view = webViewInstance,
            targetPercent = targetPercent,
            javaScriptEnabled = browserSettings.javaScriptEnabled
        )
    }

    fun updateActiveBrowserTab(
        url: String = currentUrl,
        title: String = pageTitle,
        clearSavedState: Boolean = false
    ) {
        browserTabs = browserTabs.map { tab ->
            if (tab.id == activeBrowserTabId) {
                tab.copy(
                    url = url,
                    title = title,
                    savedWebViewState = if (clearSavedState) null else tab.savedWebViewState,
                    scrollX = if (clearSavedState) 0 else tab.scrollX,
                    scrollY = if (clearSavedState) 0 else tab.scrollY
                )
            } else tab
        }
    }

    fun saveActiveBrowserTabState() {
        val activeTab = browserTabs.firstOrNull { it.id == activeBrowserTabId } ?: return
        val activeView = webViewInstance
        val state = Bundle()
        val stateSaved = activeView != null && runCatching {
            activeView.saveState(state)
            !state.isEmpty
        }.getOrDefault(false)
        val savedUrl = activeView?.url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: currentUrl
        val savedTitle = activeView?.title?.takeIf { it.isNotBlank() } ?: pageTitle
        browserTabs = browserTabs.map { tab ->
            if (tab.id == activeBrowserTabId) {
                tab.copy(
                    url = savedUrl,
                    title = savedTitle,
                    savedWebViewState = if (stateSaved) Bundle(state) else activeTab.savedWebViewState,
                    scrollX = activeView?.scrollX ?: tab.scrollX,
                    scrollY = activeView?.scrollY ?: tab.scrollY
                )
            } else tab
        }
    }

    fun evictExcessPooledWebViews(keepTabId: Int) {
        while (tabWebViewPool.size > MAX_LIVE_TAB_WEBVIEWS) {
            val eldestEntry = tabWebViewPool.entries.firstOrNull { it.key != keepTabId } ?: break
            val (evictedId, evictedView) = eldestEntry
            val state = Bundle()
            val saved = runCatching {
                evictedView.saveState(state)
                !state.isEmpty
            }.getOrDefault(false)
            if (saved) {
                browserTabs = browserTabs.map { tab ->
                    if (tab.id == evictedId) {
                        tab.copy(
                            savedWebViewState = Bundle(state),
                            scrollX = evictedView.scrollX,
                            scrollY = evictedView.scrollY
                        )
                    } else tab
                }
            }
            tabWebViewPool.remove(evictedId)
            releaseBrowserWebView(evictedView)
        }
    }

    fun activateBrowserTab(tabId: Int) {
        if (tabId == activeBrowserTabId) {
            showTabSwitcher = false
            return
        }
        val requestedTab = browserTabs.firstOrNull { it.id == tabId } ?: return
        saveActiveBrowserTabState()
        val targetTab = browserTabs.firstOrNull { it.id == tabId } ?: requestedTab

        pendingDomScanJob?.cancel()
        webViewInstance?.let { oldView ->
            if (!browserSettings.backgroundPlayEnabled) {
                runCatching { oldView.onPause() }
            }
            if (!destroyedWebViews.contains(oldView)) {
                tabWebViewPool[activeBrowserTabId] = oldView
            }
        }

        activeBrowserTabId = targetTab.id
        val pooledTarget = tabWebViewPool[targetTab.id]?.takeUnless { destroyedWebViews.contains(it) }
        val resolvedUrl = pooledTarget?.url?.takeIf { it.isNotBlank() && it != "about:blank" } ?: targetTab.url
        val resolvedTitle = pooledTarget?.title?.takeIf { it.isNotBlank() } ?: targetTab.title

        currentUrl = resolvedUrl
        addressInputState.value = resolvedUrl
        pageTitle = resolvedTitle
        pageTitleRef.set(resolvedTitle)
        activeBaseUrlRef.set(resolvedUrl)
        lastNotifiedUrl = resolvedUrl
        lastRecordedHistoryUrl = resolvedUrl
        lastScannedDomUrl = ""
        seenRawUrls.clear()
        pageErrorState = null
        canGoBack = pooledTarget?.canGoBack() == true
        canGoForward = pooledTarget?.canGoForward() == true
        isLoading = pooledTarget == null && resolvedUrl.isNotBlank()
        loadingProgressState.floatValue = 0f
        rendererRecoveryMessage = null
        rendererCrashUrl = ""
        rendererCrashAttempts = 0
        browserRecoverySnapshotRef.set(
            if (pooledTarget == null && targetTab.url.isNotBlank()) {
                BrowserRendererRecoverySnapshot(
                    url = targetTab.url,
                    webViewState = targetTab.savedWebViewState?.let { Bundle(it) },
                    scrollX = targetTab.scrollX,
                    scrollY = targetTab.scrollY
                )
            } else null
        )
        showTabSwitcher = false
        evictExcessPooledWebViews(keepTabId = targetTab.id)
        webViewGeneration += 1
        onUrlChange?.invoke(resolvedUrl)
        onPageTitleChanged?.invoke(resolvedTitle)
        focusManager.clearFocus()
    }

    fun createBrowserTab(targetUrl: String? = null) {
        saveActiveBrowserTabState()
        val newTabId = nextBrowserTabIdState.intValue++
        val requestedUrl = targetUrl?.trim().orEmpty()
        val tabUrl = if (requestedUrl.isNotBlank()) {
            MediaClassifier.formatQueryOrUrl(requestedUrl, browserSettings.searchEngine)
        } else {
            browserSettings.homepageUrl.trim().takeIf { it.isNotBlank() }?.let {
                MediaClassifier.formatQueryOrUrl(it, browserSettings.searchEngine)
            }.orEmpty()
        }
        browserTabs = browserTabs + BrowserTabSession(id = newTabId, url = tabUrl, title = "")
        activateBrowserTab(newTabId)
    }

    fun closeBrowserTab(tabId: Int) {
        val closingIndex = browserTabs.indexOfFirst { it.id == tabId }
        if (closingIndex < 0) return
        val isLastTab = browserTabs.size == 1
        if (isLastTab && (browserSettings.forgetSiteDataOnClose || browserSettings.privateBrowsingOnly)) {
            runCatching { OkHttpDownloader.sharedCookieJar.clearSession() }
            runCatching { CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() } }
            runCatching { WebStorage.getInstance().deleteAllData() }
            if (browserSettings.privateBrowsingOnly) {
                tabWebViewPool.values.forEach { wv ->
                    runCatching { wv.clearCache(true) }
                    runCatching { wv.clearFormData() }
                }
            }
        }

        tabWebViewPool.remove(tabId)?.let { pooledView ->
            if (pooledView !== webViewInstance) {
                runCatching { pooledView.onPause() }
                releaseBrowserWebView(pooledView)
            }
        }

        if (isLastTab) {
            val homeUrl = browserSettings.homepageUrl.trim().takeIf { it.isNotBlank() }?.let {
                MediaClassifier.formatQueryOrUrl(it, browserSettings.searchEngine)
            }.orEmpty()
            webViewInstance?.let { oldView ->
                runCatching { oldView.onPause() }
                releaseBrowserWebView(oldView)
            }
            webViewInstance = null
            pageErrorState = null
            pendingDomScanJob?.cancel()
            browserTabs = listOf(BrowserTabSession(id = tabId, url = homeUrl, title = ""))
            activeBrowserTabId = tabId
            currentUrl = homeUrl
            addressInputState.value = homeUrl
            pageTitle = ""
            pageTitleRef.set("")
            activeBaseUrlRef.set(homeUrl)
            lastNotifiedUrl = homeUrl
            lastRecordedHistoryUrl = homeUrl
            lastScannedDomUrl = ""
            seenRawUrls.clear()
            canGoBack = false
            canGoForward = false
            isLoading = homeUrl.isNotBlank()
            loadingProgressState.floatValue = 0f
            browserRecoverySnapshotRef.set(null)
            rendererRecoveryMessage = null
            rendererCrashUrl = ""
            rendererCrashAttempts = 0
            webViewGeneration += 1
            showTabSwitcher = false
            onUrlChange?.invoke(homeUrl)
            onPageTitleChanged?.invoke("")
            return
        }

        val wasActive = tabId == activeBrowserTabId
        val nextTab = if (wasActive) {
            browserTabs.getOrNull(closingIndex + 1) ?: browserTabs.getOrNull(closingIndex - 1)
        } else null
        browserTabs = browserTabs.filterNot { it.id == tabId }
        if (wasActive && nextTab != null) {
            activateBrowserTab(nextTab.id)
        }
    }

    fun notifyUrlIfChanged(newUrl: String) {
        activeBaseUrlRef.set(newUrl)
        if (newUrl != rendererCrashUrl) {
            rendererCrashUrl = ""
            rendererCrashAttempts = 0
            rendererRecoveryMessage = null
        }
        if (newUrl != lastNotifiedUrl) {
            lastNotifiedUrl = newUrl
            pageTitle = ""
            pageTitleRef.set("")
            updateActiveBrowserTab(url = newUrl, title = "", clearSavedState = true)
            onPageTitleChanged?.invoke("")
            onUrlChange?.invoke(newUrl)
        }
    }

    fun navigateToUrl(target: String) {
        val trimmed = target.trim()
        if (trimmed.isBlank()) return
        val effectiveSearchEngine = if (browserSettings.privateBrowsingOnly) {
            browserSettings.privateSearchEngine
        } else {
            browserSettings.searchEngine
        }
        val rawFormatted = rewriteUrlForDesktopMode(
            MediaClassifier.formatQueryOrUrl(trimmed, effectiveSearchEngine),
            isDesktopMode
        )
        val formatted = AdBlockEngine.cleanNavigationUrl(rawFormatted, browserSettings)
        if (rawFormatted.startsWith("http://", ignoreCase = true) &&
            formatted.startsWith("https://", ignoreCase = true)
        ) {
            upgradedHttpUrls[formatted] = rawFormatted
        }
        pageErrorState = null
        if (formatted != currentUrl) {
            seenRawUrls.clear()
            lastScannedDomUrl = ""
        }
        addressInputState.value = formatted
        currentUrl = formatted
        notifyUrlIfChanged(formatted)
        if (browserSettings.saveHistory &&
            !browserSettings.privateBrowsingOnly &&
            formatted != lastRecordedHistoryUrl
        ) {
            lastRecordedHistoryUrl = formatted
            coroutineScope.launch {
                historyManager.recordVisit(formatted)
            }
        }
        val activeWebView = webViewInstance
        if (activeWebView != null) {
            val headers = buildBraveHeaders(browserSettings)
            if (headers.isNotEmpty()) {
                activeWebView.loadUrl(formatted, headers)
            } else {
                activeWebView.loadUrl(formatted)
            }
        } else {
            // A renderer can die while the browser surface is still open. Recreate
            // the WebView when the user navigates instead of leaving the address bar inert.
            rendererCrashAttempts = 0
            rendererCrashUrl = ""
            rendererRecoveryMessage = "Opening page…"
            isLoading = true
            webViewGeneration += 1
        }
        focusManager.clearFocus()
    }

    fun navigateToBrowserHome() {
        if (browserSettings.homepageUrl.isNotBlank()) {
            navigateToUrl(browserSettings.homepageUrl)
            return
        }

        pendingDomScanJob?.cancel()
        currentUrl = ""
        addressInputState.value = ""
        pageTitle = ""
        pageTitleRef.set("")
        activeBaseUrlRef.set("")
        lastRecordedHistoryUrl = ""
        lastScannedDomUrl = ""
        seenRawUrls.clear()
        canGoBack = false
        canGoForward = false
        isLoading = false
        loadingProgressState.floatValue = 0f
        rendererRecoveryMessage = null
        rendererCrashUrl = ""
        rendererCrashAttempts = 0
        browserRecoverySnapshotRef.set(null)
        updateActiveBrowserTab(url = "", title = "", clearSavedState = true)
        notifyUrlIfChanged("")
        webViewInstance?.loadUrl("about:blank")
        focusManager.clearFocus()
    }

    fun captureBrowserRecoverySnapshot(view: WebView?, saveNavigationHistory: Boolean = true) {
        val activeView = view ?: return
        if (destroyedWebViews.contains(activeView)) return
        val url = activeView.url?.takeIf { it.isHttpOrHttpsUrl() }
            ?: activeBaseUrlRef.get().takeIf { it.isHttpOrHttpsUrl() }
            ?: return
        val previousSnapshot = browserRecoverySnapshotRef.get()?.takeIf { it.url == url }
        val state = Bundle()
        val stateSaved = saveNavigationHistory && runCatching {
            activeView.saveState(state)
            !state.isEmpty
        }.getOrDefault(false)
        browserRecoverySnapshotRef.set(
            BrowserRendererRecoverySnapshot(
                url = url,
                webViewState = if (stateSaved) Bundle(state) else previousSnapshot?.webViewState,
                scrollX = activeView.scrollX,
                scrollY = activeView.scrollY
            )
        )
    }

    fun retryAfterRendererCrash() {
        rendererCrashAttempts = 0
        rendererCrashUrl = currentUrl
        rendererRecoveryMessage = "Restoring this page…"
        isLoading = true
        webViewGeneration += 1
    }

    fun scanCurrentPageDOM(wv: WebView?) {
        if (wv == null) return
        val current = wv.url ?: return
        if (current.isBlank() || current == "about:blank" || currentUrl.isBlank()) return

        wv.evaluateJavascript(MediaCaptureEngine.getJsDomScanScript()) { jsonRaw ->
            if (jsonRaw.isNullOrBlank() || jsonRaw == "null") return@evaluateJavascript
            // A navigation may finish while JavaScript is still serializing the previous page.
            if (wv.url != current || activeBaseUrlRef.get() != current) return@evaluateJavascript
            coroutineScope.launch {
                if (wv.url != current || activeBaseUrlRef.get() != current) return@launch
                val discovered = withContext(Dispatchers.Default) {
                    MediaCaptureEngine.parseJsDomScanResult(jsonRaw, current)
                }
                if (discovered.isNotEmpty() && wv.url == current && activeBaseUrlRef.get() == current) {
                    val domain = runCatching { URL(current).host }.getOrDefault("")
                    val title = pageTitleRef.get()
                    DownloaderSession.addDiscoveredItems(discovered, title)
                    LiveBrowserWebViewRegistry.publish(wv, current, discovered)
                    onBatchExtracted(discovered, title, domain)
                }
            }
        }
    }

    fun enqueueMediaCandidate(
        rawUrl: String,
        source: ExtractionSource,
        mimeHint: String? = null,
        fallbackBaseUrl: String? = null
    ) {
        if (seenRawUrls.size < 2500 && seenRawUrls.add(rawUrl)) {
            val base = activeBaseUrlRef.get().ifBlank { fallbackBaseUrl.orEmpty() }
            if (base.isHttpOrHttpsUrl()) {
                pendingCandidateChannel.trySend(
                    PendingBrowserMediaCandidate(
                        rawUrl = rawUrl,
                        baseUrl = base,
                        source = source,
                        mimeHint = mimeHint
                    )
                )
            }
        }
    }

    fun onBlobCaptured(item: ScrapedMediaItem) {
        coroutineScope.launch {
            val pageUrl = item.provenance.pageUrl
            val base = activeBaseUrlRef.get()
            if (base.isNotBlank() && pageUrl == base) {
                val title = pageTitleRef.get().ifBlank { null }
                val domain = runCatching { URL(base).host }.getOrDefault("")
                DownloaderSession.addDiscoveredItems(listOf(item), title)
                LiveBrowserWebViewRegistry.publish(webViewInstance, pageUrl, listOf(item))
                onBatchExtracted(listOf(item), title, domain)
            }
        }
    }

    suspend fun runMediaCandidateBatchLoop() {
        val batch = ArrayList<PendingBrowserMediaCandidate>(24)
        while (true) {
            val first = pendingCandidateChannel.receive()
            batch.clear()
            batch.add(first)

            val deadlineMs = System.currentTimeMillis() + 180L
            while (batch.size < 24) {
                val next = pendingCandidateChannel.tryReceive().getOrNull()
                if (next != null) {
                    batch.add(next)
                    continue
                }
                val remainingMs = deadlineMs - System.currentTimeMillis()
                if (remainingMs <= 0L) break
                val awaited = withTimeoutOrNull(remainingMs) {
                    pendingCandidateChannel.receive()
                } ?: break
                batch.add(awaited)
            }

            // Do not let delayed network callbacks from the previous page pollute the new page.
            val activePageUrl = activeBaseUrlRef.get()
            val activeBatch = batch.filter { it.baseUrl == activePageUrl }
            if (activeBatch.isEmpty()) continue

            val builtItems = withContext(Dispatchers.Default) {
                val cookieCache = HashMap<String, String>(4)
                val built = ArrayList<ScrapedMediaItem>(activeBatch.size)
                for ((idx, cand) in activeBatch.withIndex()) {
                    val cookieHeader = cookieCache.getOrPut(cand.baseUrl) {
                        OkHttpDownloader.sharedCookieJar.getCookieString(cand.baseUrl)
                    }
                    val item = MediaCaptureEngine.buildMediaItem(
                        rawUrl = cand.rawUrl,
                        source = cand.source,
                        baseUrl = cand.baseUrl,
                        mimeHint = cand.mimeHint,
                        indexHint = idx,
                        precomputedCookieHeader = cookieHeader
                    )
                    if (item != null) {
                        built.add(item)
                    }
                }
                built
            }

            if (builtItems.isNotEmpty() && activeBaseUrlRef.get() == activePageUrl) {
                val title = pageTitleRef.get().ifBlank { null }
                val domain = runCatching { URL(activePageUrl).host }.getOrDefault("")
                DownloaderSession.addDiscoveredItems(builtItems, title)
                webViewInstance?.let { liveView ->
                    LiveBrowserWebViewRegistry.publish(liveView, activePageUrl, builtItems)
                }
                onBatchExtracted(builtItems, title, domain)
            }
        }
    }

    fun saveCurrentPageBookmark() {
        val clipUrl = currentUrl
        val clipTitle = pageTitleRef.get().ifBlank { null }
        if (clipUrl.isBlank()) return
        val wv = webViewInstance
        val persistClip: (ExtractedWebPage) -> Unit = { extracted ->
            coroutineScope.launch {
                val appCtx = context.applicationContext
                val clipperSettings = WebClipperEngine.getSettings(appCtx)
                val res = WebClipperEngine.saveExtractedClip(
                    context = appCtx,
                    url = clipUrl,
                    extracted = extracted.copy(
                        title = extracted.title?.takeIf { it.isNotBlank() } ?: clipTitle
                    )
                )
                when (res) {
                    is WebClipResult.Saved -> {
                        if (clipperSettings.saveOfflineArchive && wv != null) {
                            val archiveFile = WebClipperEngine.resolveArchiveOutputFile(appCtx, res.record.file)
                            runCatching {
                                wv.saveWebArchive(archiveFile.absolutePath, false) { savedPath ->
                                    if (!savedPath.isNullOrBlank()) {
                                        WebClipperEngine.attachArchivePath(appCtx, res.record.file, savedPath)
                                    }
                                }
                            }
                        }
                        val label = if (res.updatedExisting) "Updated bookmark" else "Bookmarked"
                        Toast.makeText(context, "$label: ${res.record.title}", Toast.LENGTH_SHORT).show()
                    }
                    is WebClipResult.DuplicateSkipped -> {
                        Toast.makeText(context, "Already bookmarked: ${res.existing.title}", Toast.LENGTH_SHORT).show()
                    }
                    is WebClipResult.Failed -> {
                        Toast.makeText(context, "Clip failed: ${res.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        if (wv != null) {
            wv.evaluateJavascript(WebClipperEngine.DOM_MARKDOWN_EXTRACTOR_JS) { rawJsResult ->
                val decodedJson = runCatching {
                    val parsed = JSONTokener(rawJsResult.orEmpty()).nextValue()
                    parsed as? String ?: ""
                }.getOrDefault("")
                persistClip(WebClipperEngine.parseExtractedJson(decodedJson))
            }
        } else {
            persistClip(ExtractedWebPage(clipTitle, null, null, null, null, clipUrl))
        }
    }

    fun performBrowserExitCleanup(clearTabs: Boolean) {
        val settings = browserSettings
        if (settings.forgetSiteDataOnClose || settings.privateBrowsingOnly || settings.clearDataOnExit) {
            if (settings.clearDataOnExit) {
                coroutineScope.launch { historyManager.clearHistory() }
                tabWebViewPool.values.forEach { wv ->
                    runCatching { wv.clearHistory() }
                    runCatching { wv.clearCache(true) }
                    runCatching { wv.clearFormData() }
                }
                webViewInstance?.apply {
                    runCatching { clearHistory() }
                    runCatching { clearCache(true) }
                    runCatching { clearFormData() }
                }
                BrowserFaviconCache.clearAll(context)
            }
            if (settings.privateBrowsingOnly) {
                tabWebViewPool.values.forEach { wv ->
                    runCatching { wv.clearCache(true) }
                    runCatching { wv.clearFormData() }
                }
            }
            runCatching { OkHttpDownloader.sharedCookieJar.clearSession() }
            runCatching {
                CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
            }
            runCatching { WebStorage.getInstance().deleteAllData() }
        }
        if (clearTabs && (settings.closeTabsOnExit || settings.privateBrowsingOnly)) {
            val resetTabs = listOf(BrowserTabSession(id = 1, url = "", title = ""))
            browserTabs = resetTabs
            persistedTabsJsonState.value = encodePersistedBrowserTabs(resetTabs)
            activeBrowserTabId = 1
            currentUrl = ""
            addressInputState.value = ""
            webViewInstance?.loadUrl("about:blank")
        }
    }

    fun clearBrowsingData(selection: ClearBrowsingDataSelection) {
        if (selection.clearHistory) {
            coroutineScope.launch {
                historyManager.clearHistory()
                StorageSyncEvents.notifyStorageChanged()
            }
            webViewInstance?.clearHistory()
            lastRecordedHistoryUrl = ""
        }
        if (selection.clearCache) {
            tabWebViewPool.values.forEach { wv -> runCatching { wv.clearCache(true) } }
            webViewInstance?.clearCache(true)
            BrowserFaviconCache.clearAll(context)
        }
        if (selection.clearFormData) {
            webViewInstance?.clearFormData()
        }
        if (selection.clearCookiesAndSiteData) {
            OkHttpDownloader.sharedCookieJar.clearSession()
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
            }
            WebStorage.getInstance().deleteAllData()
        }
        if (selection.clearShieldsExceptions) {
            coroutineScope.launch {
                downloaderPreferences.clearBraveDisabledShieldsHosts()
            }
        }
        AdBlockEngine.clearAllSessionStats()
        Toast.makeText(context, "Selected browsing data cleared", Toast.LENGTH_SHORT).show()
    }

    fun disposeAll() {
        pendingDomScanJob?.cancel()
        pendingCandidateChannel.close()
        blobCaptureStore.abortAll()
        pendingFileChooserCallback?.onReceiveValue(null)
        pendingFileChooserCallback = null
        fullscreenCustomViewCallback?.onCustomViewHidden()
        fullscreenCustomViewCallback = null
        fullscreenCustomView = null
        performBrowserExitCleanup(clearTabs = false)
        val allViews = (tabWebViewPool.values + listOfNotNull(webViewInstance)).distinct()
        tabWebViewPool.clear()
        webViewInstance = null
        allViews.forEach { wv -> releaseBrowserWebView(wv) }
    }
}

@Composable
internal fun rememberDirectBrowserState(
    context: Context,
    focusManager: FocusManager,
    initialUrl: String,
    navigationRequestId: Int,
    downloaderPreferences: DownloaderPreferencesManager,
    historyManager: BrowserHistoryManager,
    initialSettings: BrowserSettingsSnapshot,
    resolvedDesktopUserAgent: String
): DirectBrowserState {
    val coroutineScope = rememberCoroutineScope()
    val startUrl = remember(initialUrl, initialSettings.searchEngine, initialSettings.homepageUrl) {
        val trimmed = initialUrl.trim()
        when {
            trimmed.isNotBlank() -> MediaClassifier.formatQueryOrUrl(trimmed, initialSettings.searchEngine)
            initialSettings.homepageUrl.isNotBlank() -> initialSettings.homepageUrl
            else -> ""
        }
    }
    val persistedTabsJsonState = rememberSaveable {
        mutableStateOf(encodePersistedBrowserTabs(listOf(BrowserTabSession(id = 1, url = startUrl, title = ""))))
    }
    val activeBrowserTabIdState = rememberSaveable { mutableIntStateOf(1) }
    val restoredTabsInitial = remember {
        decodePersistedBrowserTabs(persistedTabsJsonState.value).ifEmpty {
            listOf(BrowserTabSession(id = 1, url = startUrl, title = ""))
        }
    }
    val lastHandledNavigationRequestIdState = rememberSaveable { mutableIntStateOf(navigationRequestId) }
    val nextBrowserTabIdState = rememberSaveable {
        mutableIntStateOf((restoredTabsInitial.maxOfOrNull { it.id } ?: 1) + 1)
    }

    return remember(context, focusManager, downloaderPreferences, historyManager, resolvedDesktopUserAgent) {
        DirectBrowserState(
            context = context,
            focusManager = focusManager,
            coroutineScope = coroutineScope,
            downloaderPreferences = downloaderPreferences,
            historyManager = historyManager,
            resolvedDesktopUserAgent = resolvedDesktopUserAgent,
            initialSettings = initialSettings,
            initialTabs = restoredTabsInitial,
            persistedTabsJsonState = persistedTabsJsonState,
            activeBrowserTabIdState = activeBrowserTabIdState,
            lastHandledNavigationRequestIdState = lastHandledNavigationRequestIdState,
            nextBrowserTabIdState = nextBrowserTabIdState,
            initialStartUrl = startUrl
        )
    }
}
