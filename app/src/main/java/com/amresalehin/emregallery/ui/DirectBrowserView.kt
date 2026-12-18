package com.amresalehin.emregallery.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.*
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amresalehin.emregallery.data.AdBlockEngine
import com.amresalehin.emregallery.data.BrowserBlobCaptureStore
import com.amresalehin.emregallery.data.BrowserHistoryManager
import com.amresalehin.emregallery.data.LiveBrowserWebViewRegistry
import com.amresalehin.emregallery.data.BrowserSearchEngine
import com.amresalehin.emregallery.data.preferences.BrowserSettingsSnapshot
import com.amresalehin.emregallery.data.preferences.DownloaderPreferencesManager
import com.amresalehin.emregallery.data.BrowserMediaExtractor
import com.amresalehin.emregallery.data.BrowserSite
import com.amresalehin.emregallery.data.DownloaderSession
import com.amresalehin.emregallery.data.ExtractionSource
import com.amresalehin.emregallery.data.MediaCaptureEngine
import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.OkHttpDownloader
import com.amresalehin.emregallery.data.ScrapedMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

private data class PendingBrowserMediaCandidate(
    val rawUrl: String,
    val baseUrl: String,
    val source: ExtractionSource,
    val mimeHint: String? = null
)

private data class BrowserRendererRecoverySnapshot(
    val url: String,
    val webViewState: Bundle?,
    val scrollX: Int,
    val scrollY: Int
)

private data class BrowserTabSession(
    val id: Int,
    val url: String,
    val title: String,
    val savedWebViewState: Bundle? = null,
    val scrollX: Int = 0,
    val scrollY: Int = 0
)

@Composable
private fun BrowserLoadingProgressBar(
    isLoading: Boolean,
    progressState: FloatState
) {
    if (isLoading) {
        LinearProgressIndicator(
            progress = { progressState.floatValue },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

internal const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
internal const val BROWSER_MIN_ZOOM_PERCENT = 50
internal const val BROWSER_MAX_ZOOM_PERCENT = 300
internal const val BROWSER_ZOOM_STEP_PERCENT = 10

internal fun stepBrowserZoomPercent(currentPercent: Int, delta: Int): Int =
    (currentPercent + delta).coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)

internal fun buildPageZoomScript(zoomPercent: Int): String {
    val clamped = zoomPercent.coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)
    return """
        (function() {
            var root = document.documentElement;
            if (!root) return;
            var pct = $clamped;
            root.style.zoom = (pct === 100) ? '' : (pct + '%');
        })();
    """.trimIndent()
}

internal fun buildDesktopViewportScript(desktopMode: Boolean): String {
    if (!desktopMode) return ""
    return """
        (function() {
            try {
                var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
                if (!head) return;
                var metas = document.querySelectorAll('meta[name="viewport"], meta[name="VIEWPORT"]');
                for (var i = 0; i < metas.length; i++) {
                    if (metas[i].parentNode) metas[i].parentNode.removeChild(metas[i]);
                }
                var meta = document.createElement('meta');
                meta.setAttribute('name', 'viewport');
                meta.setAttribute('content', 'width=1280, minimum-scale=0.1, maximum-scale=5.0, user-scalable=yes');
                head.appendChild(meta);
                if (document.documentElement) {
                    document.documentElement.style.touchAction = 'auto';
                }
                if (document.body) {
                    document.body.style.touchAction = 'auto';
                }
            } catch (e) {}
        })();
    """.trimIndent()
}

internal fun rewriteUrlForDesktopMode(rawUrl: String, desktopMode: Boolean): String {
    if (!desktopMode || rawUrl.isBlank()) return rawUrl
    return runCatching {
        val parsed = java.net.URI(rawUrl)
        val scheme = parsed.scheme?.lowercase(java.util.Locale.ROOT) ?: return@runCatching rawUrl
        if (scheme != "http" && scheme != "https") return@runCatching rawUrl
        val host = parsed.host ?: return@runCatching rawUrl
        val lowerHost = host.lowercase(java.util.Locale.ROOT)
        val wwwSites = setOf("youtube.com", "facebook.com", "reddit.com", "imdb.com", "twitch.tv")
        val newHost = when {
            lowerHost == "mobile.twitter.com" || lowerHost == "mobile.x.com" -> "x.com"
            lowerHost.startsWith("m.") && lowerHost.count { it == '.' } >= 2 -> {
                val base = lowerHost.removePrefix("m.")
                if (base in wwwSites) "www.$base" else base
            }
            lowerHost.startsWith("mobile.") && lowerHost.count { it == '.' } >= 2 -> {
                val base = lowerHost.removePrefix("mobile.")
                if (base in wwwSites) "www.$base" else base
            }
            lowerHost.contains(".m.") && lowerHost.count { it == '.' } >= 3 -> {
                lowerHost.replaceFirst(".m.", ".")
            }
            else -> host
        }
        val query = parsed.rawQuery
        val newQuery = if (!query.isNullOrBlank()) {
            query.split("&")
                .filterNot { it.equals("m=1", ignoreCase = true) }
                .joinToString("&")
                .ifBlank { null }
        } else {
            null
        }
        if (newHost == host && newQuery == query) {
            rawUrl
        } else {
            java.net.URI(
                parsed.scheme,
                parsed.rawUserInfo,
                newHost,
                parsed.port,
                parsed.rawPath,
                newQuery,
                parsed.rawFragment
            ).toASCIIString()
        }
    }.getOrDefault(rawUrl)
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectBrowserView(
    initialUrl: String = "",
    navigationRequestId: Int = 0,
    onClose: (() -> Unit)? = null,
    onOpenSidePanel: (() -> Unit)? = null,
    onUrlChange: ((String) -> Unit)? = null,
    onPageTitleChanged: ((String) -> Unit)? = null,
    discoveredCount: Int = 0,
    onMediaExtracted: (ScrapedMediaItem) -> Unit,
    onBatchExtracted: (List<ScrapedMediaItem>, pageTitle: String?, domain: String?) -> Unit,
    onSwitchToMediaTab: () -> Unit,
    isActive: Boolean = true,
    onAddressBarFocusChanged: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    // Give WebView's initial about:blank frame the active theme color before first draw.
    val browserSurfaceColor = MaterialTheme.colorScheme.surface.toArgb()
    val downloaderPreferences = remember(context) { DownloaderPreferencesManager(context) }
    val initialBrowserSettings = remember(context) {
        BrowserSettingsSnapshot(
            searchEngine = DownloaderPreferencesManager.getSearchEngineSync(context),
            desktopSiteByDefault = DownloaderPreferencesManager.getBrowserDesktopSiteByDefaultSync(context),
            homepageUrl = DownloaderPreferencesManager.getBrowserHomepageUrlSync(context)
        )
    }
    val browserSettings by downloaderPreferences.browserSettings.collectAsState(
        initial = initialBrowserSettings
    )
    val defaultSearchEngine = browserSettings.searchEngine
    val browserJavaScriptEnabled = browserSettings.javaScriptEnabled
    val browserAdBlockingEnabled = browserSettings.adBlockingEnabled
    val browserLoadImages = browserSettings.loadImages
    val browserThirdPartyCookies = browserSettings.thirdPartyCookies
    val browserSaveHistory = browserSettings.saveHistory
    val browserDesktopSiteByDefault = browserSettings.desktopSiteByDefault
    val browserTextZoom = browserSettings.textZoom
    val browserSafeBrowsingEnabled = browserSettings.safeBrowsingEnabled
    val browserBlockPopups = browserSettings.blockPopups
    val browserBlockMixedContent = browserSettings.blockMixedContent
    val browserAllowAutoplay = browserSettings.allowAutoplay
    val browserPinchZoomEnabled = browserSettings.pinchZoomEnabled
    val browserHomepageUrl = browserSettings.homepageUrl
    val browserShowShortcuts = browserSettings.showShortcuts
    val browserShowRecentlyVisited = browserSettings.showRecentlyVisited
    val browserDarkenWebsites = browserSettings.darkenWebsites
    val latestAdBlockingEnabled by rememberUpdatedState(browserAdBlockingEnabled)
    val latestSaveHistoryEnabled by rememberUpdatedState(browserSaveHistory)
    val latestJavaScriptEnabled by rememberUpdatedState(browserJavaScriptEnabled)
    val latestDefaultSearchEngine by rememberUpdatedState(defaultSearchEngine)
    val coroutineScope = rememberCoroutineScope()

    val startUrl = remember(initialUrl, defaultSearchEngine, browserHomepageUrl) {
        val trimmed = initialUrl.trim()
        when {
            trimmed.isNotBlank() -> MediaClassifier.formatQueryOrUrl(trimmed, defaultSearchEngine)
            browserHomepageUrl.isNotBlank() -> browserHomepageUrl
            else -> "" // Internal browser home page
        }
    }

    var currentUrl by remember { mutableStateOf(startUrl) }
    val addressInputState = remember { mutableStateOf(startUrl) }
    var pageTitle by remember { mutableStateOf("") }
    var browserTabs by remember {
        mutableStateOf(listOf(BrowserTabSession(id = 1, url = startUrl, title = "")))
    }
    // The first request is represented by the initial tab. Later request IDs are external
    // opens (paste URL, downloader action or share handoff) and must create separate tabs.
    var lastHandledNavigationRequestId by remember {
        mutableIntStateOf(navigationRequestId)
    }
    var activeBrowserTabId by remember { mutableIntStateOf(1) }
    var nextBrowserTabId by remember { mutableIntStateOf(2) }
    var showTabSwitcher by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    val loadingProgressState = remember { mutableFloatStateOf(0f) }
    var browserMenuExpanded by remember { mutableStateOf(false) }
    var showBrowserSettings by remember { mutableStateOf(false) }
    var pageZoomPercent by remember { mutableIntStateOf(100) }
    var isDesktopMode by remember(browserDesktopSiteByDefault) {
        mutableStateOf(browserDesktopSiteByDefault)
    }
    val latestDesktopMode by rememberUpdatedState(isDesktopMode)
    val latestPinchZoomEnabled by rememberUpdatedState(browserPinchZoomEnabled)
    var pullToRefreshOffsetPx by remember { mutableFloatStateOf(0f) }
    var isPullRefreshing by remember { mutableStateOf(false) }
    val latestCurrentUrl by rememberUpdatedState(currentUrl)
    val latestIsPullRefreshing by rememberUpdatedState(isPullRefreshing)
    val pullDensity = LocalDensity.current
    val pullThresholdPx = remember(pullDensity) { with(pullDensity) { 72.dp.toPx() } }
    val pullMaxPx = remember(pullDensity) { with(pullDensity) { 128.dp.toPx() } }
    LaunchedEffect(isPullRefreshing, isLoading) {
        if (isPullRefreshing && !isLoading) {
            delay(350L)
            if (!isLoading) {
                isPullRefreshing = false
                pullToRefreshOffsetPx = 0f
            }
        }
    }
    var isAddressBarFocused by remember { mutableStateOf(false) }
    var browserToolbarFirstFrameReady by remember { mutableStateOf(false) }

    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var webViewGeneration by remember { mutableIntStateOf(0) }
    var rendererRecoveryMessage by remember { mutableStateOf<String?>(null) }
    var rendererCrashUrl by remember { mutableStateOf("") }
    var rendererCrashAttempts by remember { mutableIntStateOf(0) }
    val browserRecoverySnapshotRef = remember { AtomicReference<BrowserRendererRecoverySnapshot?>(null) }
    val destroyedWebViews = remember {
        java.util.Collections.newSetFromMap(java.util.WeakHashMap<WebView, Boolean>())
    }

    fun releaseBrowserWebView(view: WebView) {
        if (!destroyedWebViews.add(view)) return
        LiveBrowserWebViewRegistry.unregister(view)
        runCatching { (view.parent as? android.view.ViewGroup)?.removeView(view) }
        runCatching { view.stopLoading() }
        runCatching { view.removeJavascriptInterface("EmreBridge") }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { view.webChromeClient = WebChromeClient() }
        runCatching { view.destroy() }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        browserToolbarFirstFrameReady = true
    }

    // Keep the retained browser's page state, but pause its own processing while hidden or backgrounded.
    // Do not use pauseTimers(): that API affects every WebView in the process, including extractors.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webViewInstance, isActive) {
        val activeView = webViewInstance
        if (activeView == null) {
            onDispose { }
        } else {
            val lifecycle = lifecycleOwner.lifecycle
            if (isActive && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                activeView.onResume()
            } else {
                activeView.onPause()
            }
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        if (isActive) activeView.onResume() else activeView.onPause()
                    }
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                        activeView.onPause()
                    }
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
            }
        }
    }

    val clipboardManager = LocalClipboardManager.current
    val historyManager = remember { BrowserHistoryManager(context) }
    val savedSites by historyManager.savedSites.collectAsState(initial = emptyList())
    val currentSiteDomain = remember(currentUrl) {
        runCatching { URL(currentUrl).host.removePrefix("www.").lowercase() }.getOrDefault("")
    }
    val currentSiteIsSaved = savedSites.any { it.domain.equals(currentSiteDomain, ignoreCase = true) }
    val configuredHomeUrl = remember(browserHomepageUrl, defaultSearchEngine) {
        browserHomepageUrl.trim().takeIf { it.isNotBlank() }?.let {
            MediaClassifier.formatQueryOrUrl(it, defaultSearchEngine)
        }.orEmpty()
    }
    val isBrowserHomePage = currentUrl.isBlank() ||
        (configuredHomeUrl.isNotBlank() && currentUrl.equals(configuredHomeUrl, ignoreCase = true))

    val seenRawUrls = remember { ConcurrentHashMap.newKeySet<String>() }
    val blobCaptureStore = remember(context) { BrowserBlobCaptureStore(context) }
    val pendingCandidateChannel = remember { Channel<PendingBrowserMediaCandidate>(capacity = 512) }
    val activeBaseUrlRef = remember { AtomicReference(startUrl) }
    val pageTitleRef = remember { AtomicReference("") }
    var lastNotifiedUrl by remember { mutableStateOf(startUrl) }
    var lastRecordedHistoryUrl by remember { mutableStateOf("") }
    var lastScannedDomUrl by remember { mutableStateOf("") }
    var pendingDomScanJob by remember { mutableStateOf<Job?>(null) }

    val latestOnBatchExtracted by rememberUpdatedState(onBatchExtracted)

    // Batch-process intercepted network & MutationObserver media off Chromium's IO/JS threads
    LaunchedEffect(Unit) {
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
                latestOnBatchExtracted(builtItems, title, domain)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingDomScanJob?.cancel()
            pendingCandidateChannel.close()
            blobCaptureStore.abortAll()
            webViewInstance?.let { wv ->
                releaseBrowserWebView(wv)
                webViewInstance = null
            }
        }
    }

    // Intercept back button when browser can navigate back
    BackHandler(enabled = isActive && (showBrowserSettings || (canGoBack && !isAddressBarFocused))) {
        if (showBrowserSettings) {
            showBrowserSettings = false
        } else {
            webViewInstance?.goBack()
        }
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
            runCatching { oldView.onPause() }
            releaseBrowserWebView(oldView)
        }
        webViewInstance = null

        activeBrowserTabId = targetTab.id
        currentUrl = targetTab.url
        addressInputState.value = targetTab.url
        pageTitle = targetTab.title
        pageTitleRef.set(targetTab.title)
        activeBaseUrlRef.set(targetTab.url)
        lastNotifiedUrl = targetTab.url
        lastRecordedHistoryUrl = targetTab.url
        lastScannedDomUrl = ""
        seenRawUrls.clear()
        canGoBack = false
        canGoForward = false
        isLoading = targetTab.url.isNotBlank()
        loadingProgressState.floatValue = 0f
        rendererRecoveryMessage = null
        rendererCrashUrl = ""
        rendererCrashAttempts = 0
        browserRecoverySnapshotRef.set(
            if (targetTab.url.isNotBlank()) {
                BrowserRendererRecoverySnapshot(
                    url = targetTab.url,
                    webViewState = targetTab.savedWebViewState?.let { Bundle(it) },
                    scrollX = targetTab.scrollX,
                    scrollY = targetTab.scrollY
                )
            } else null
        )
        showTabSwitcher = false
        webViewGeneration += 1
        onUrlChange?.invoke(targetTab.url)
        onPageTitleChanged?.invoke(targetTab.title)
        focusManager.clearFocus()
    }

    fun createBrowserTab(targetUrl: String? = null) {
        saveActiveBrowserTabState()
        val newTabId = nextBrowserTabId++
        val requestedUrl = targetUrl?.trim().orEmpty()
        val tabUrl = if (requestedUrl.isNotBlank()) {
            MediaClassifier.formatQueryOrUrl(requestedUrl, defaultSearchEngine)
        } else {
            browserHomepageUrl.trim().takeIf { it.isNotBlank() }?.let {
                MediaClassifier.formatQueryOrUrl(it, defaultSearchEngine)
            }.orEmpty()
        }
        browserTabs = browserTabs + BrowserTabSession(id = newTabId, url = tabUrl, title = "")
        activateBrowserTab(newTabId)
    }

    fun closeBrowserTab(tabId: Int) {
        val closingIndex = browserTabs.indexOfFirst { it.id == tabId }
        if (closingIndex < 0) return

        if (browserTabs.size == 1) {
            val homeUrl = browserHomepageUrl.trim().takeIf { it.isNotBlank() }?.let {
                MediaClassifier.formatQueryOrUrl(it, defaultSearchEngine)
            }.orEmpty()
            webViewInstance?.let { oldView ->
                runCatching { oldView.onPause() }
                releaseBrowserWebView(oldView)
            }
            webViewInstance = null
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
        val formatted = rewriteUrlForDesktopMode(MediaClassifier.formatQueryOrUrl(trimmed, defaultSearchEngine), isDesktopMode)
        if (formatted != currentUrl) {
            seenRawUrls.clear()
            lastScannedDomUrl = ""
        }
        addressInputState.value = formatted
        currentUrl = formatted
        notifyUrlIfChanged(formatted)
        if (browserSaveHistory && formatted != lastRecordedHistoryUrl) {
            lastRecordedHistoryUrl = formatted
            coroutineScope.launch {
                historyManager.recordVisit(formatted)
            }
        }
        val activeWebView = webViewInstance
        if (activeWebView != null) {
            activeWebView.loadUrl(formatted)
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
        if (browserHomepageUrl.isNotBlank()) {
            navigateToUrl(browserHomepageUrl)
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

    LaunchedEffect(initialUrl, navigationRequestId) {
        val requested = initialUrl.trim()
        if (requested.isBlank()) return@LaunchedEffect

        val formatted = MediaClassifier.formatQueryOrUrl(requested, latestDefaultSearchEngine)
        if (navigationRequestId != lastHandledNavigationRequestId) {
            lastHandledNavigationRequestId = navigationRequestId
            // An incoming URL is a distinct browsing session, not a replacement for the
            // page the user already has open.
            createBrowserTab(formatted)
        } else if (formatted != currentUrl) {
            navigateToUrl(requested)
        }
    }

    var lastAppliedBrowserSettings by remember { mutableStateOf<String?>(null) }
    val browserRuntimeSettingsKey = listOf(
        browserJavaScriptEnabled,
        browserAdBlockingEnabled,
        browserLoadImages,
        browserThirdPartyCookies,
        browserSafeBrowsingEnabled,
        browserBlockPopups,
        browserBlockMixedContent,
        browserAllowAutoplay,
        browserPinchZoomEnabled,
        browserDarkenWebsites,
        isDesktopMode
    ).joinToString("|")

    fun applyBrowserPageZoom(view: WebView?, targetPercent: Int) {
        val clamped = targetPercent.coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)
        pageZoomPercent = clamped
        val activeView = view ?: return
        if (browserJavaScriptEnabled) {
            activeView.evaluateJavascript(buildPageZoomScript(clamped), null)
            if (clamped == 100) {
                val density = activeView.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
                val currentScale = activeView.scale
                if (currentScale > 0f && kotlin.math.abs(currentScale - density) > 0.05f) {
                    activeView.zoomBy(density / currentScale)
                }
            }
        } else {
            val density = activeView.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
            val currentRelative = (activeView.scale / density).takeIf { it > 0f } ?: 1f
            val targetRelative = clamped / 100f
            val factor = (targetRelative / currentRelative).coerceIn(0.01f, 100f)
            if (kotlin.math.abs(factor - 1f) > 0.005f) {
                activeView.zoomBy(factor)
            }
        }
    }

    LaunchedEffect(webViewInstance, browserRuntimeSettingsKey) {
        val activeWebView = webViewInstance ?: return@LaunchedEffect
        val previousSettings = lastAppliedBrowserSettings
        lastAppliedBrowserSettings = browserRuntimeSettingsKey
        if (previousSettings != null &&
            previousSettings != browserRuntimeSettingsKey &&
            currentUrl.isNotBlank()
        ) {
            activeWebView.settings.userAgentString = if (isDesktopMode) {
                DESKTOP_USER_AGENT
            } else {
                OkHttpDownloader.DEFAULT_USER_AGENT
            }
            activeWebView.settings.setSupportZoom(browserPinchZoomEnabled)
            activeWebView.settings.builtInZoomControls = browserPinchZoomEnabled
            activeWebView.settings.displayZoomControls = false
            activeWebView.settings.useWideViewPort = true
            activeWebView.settings.loadWithOverviewMode = true
            activeWebView.setInitialScale(0)
            val activeUrl = activeWebView.url?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            } ?: currentUrl
            val targetUrl = rewriteUrlForDesktopMode(activeUrl, isDesktopMode)
            if (targetUrl != activeUrl) {
                activeWebView.loadUrl(targetUrl)
            } else {
                activeWebView.reload()
            }
        }
    }

    fun captureBrowserRecoverySnapshot(view: WebView?, saveNavigationHistory: Boolean = true) {
        val activeView = view ?: return
        if (destroyedWebViews.contains(activeView)) return
        val url = activeView.url?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: activeBaseUrlRef.get().takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: return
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
                    latestOnBatchExtracted(discovered, title, domain)
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .testTag("direct_browser_view")
    ) {
            // Full-width browser search pill, matching the app's standard top-bar treatment.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .zIndex(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("browser_search_bar")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (isBrowserHomePage) {
                                    onOpenSidePanel?.invoke()
                                } else {
                                    navigateToBrowserHome()
                                }
                            },
                            enabled = isBrowserHomePage || onOpenSidePanel != null || currentUrl.isNotBlank(),
                            modifier = Modifier
                                .size(40.dp)
                                .testTag(if (isBrowserHomePage) "browser_app_menu_btn" else "browser_home_btn")
                        ) {
                            Icon(
                                imageVector = if (isBrowserHomePage) Icons.Default.Menu else Icons.Default.Home,
                                contentDescription = if (isBrowserHomePage) {
                                    "Open app navigation menu"
                                } else {
                                    "Go to browser home"
                                },
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Show the site/security indicator only after navigating; keep the home field clean.
                        if (currentUrl.isNotBlank()) {
                            val isSecure = currentUrl.startsWith("https://", ignoreCase = true)
                            Icon(
                                imageVector = if (isSecure) Icons.Default.Lock else Icons.Default.Language,
                                contentDescription = null,
                                tint = if (isSecure) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                        }

                        BrowserAddressInputSection(
                            addressInputState = addressInputState,
                            isAddressBarFocused = isAddressBarFocused,
                            onFocusChanged = { focused ->
                                isAddressBarFocused = focused
                                onAddressBarFocusChanged?.invoke(focused)
                            },
                            onNavigate = { target -> navigateToUrl(target) },
                            modifier = Modifier.weight(1f)
                        )

                    // Chrome-style tab switcher: a rounded outlined tile with the tab count inside.
                    IconButton(
                        onClick = { showTabSwitcher = true },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("browser_tabs_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .border(
                                    BorderStroke(1.6.dp, MaterialTheme.colorScheme.onSurface),
                                    RoundedCornerShape(5.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (browserTabs.size > 99) "99+" else browserTabs.size.toString(),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = if (browserTabs.size > 99) 8.sp else 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                maxLines = 1
                            )
                        }
                    }

                    // Three-dot Overflow Menu in Browser Top Bar Right Corner
                    Box {
                        IconButton(
                            onClick = { browserMenuExpanded = true },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("browser_more_menu_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "More browser options",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = browserMenuExpanded,
                            onDismissRequest = { browserMenuExpanded = false },
                            modifier = Modifier.testTag("browser_dropdown_menu")
                        ) {
                            Text(
                                "Navigation",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            DropdownMenuItem(
                                text = { Text("Back") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = canGoBack,
                                onClick = {
                                    browserMenuExpanded = false
                                    webViewInstance?.goBack()
                                },
                                modifier = Modifier.testTag("browser_menu_back")
                            )

                            DropdownMenuItem(
                                text = { Text("Forward") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = canGoForward,
                                onClick = {
                                    browserMenuExpanded = false
                                    webViewInstance?.goForward()
                                },
                                modifier = Modifier.testTag("browser_menu_forward")
                            )

                            DropdownMenuItem(
                                text = { Text(if (isLoading) "Stop loading" else "Reload") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (isLoading) Icons.Default.Close else Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = currentUrl.isNotBlank() || isLoading,
                                onClick = {
                                    browserMenuExpanded = false
                                    if (isLoading) webViewInstance?.stopLoading()
                                    else webViewInstance?.reload()
                                },
                                modifier = Modifier.testTag("browser_menu_reload")
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .testTag("browser_menu_zoom_controls"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Zoom",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                IconButton(
                                    onClick = {
                                        applyBrowserPageZoom(
                                            webViewInstance,
                                            stepBrowserZoomPercent(pageZoomPercent, -BROWSER_ZOOM_STEP_PERCENT)
                                        )
                                    },
                                    enabled = currentUrl.isNotBlank() && webViewInstance != null && pageZoomPercent > BROWSER_MIN_ZOOM_PERCENT,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("browser_menu_zoom_out")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Remove,
                                        contentDescription = "Zoom out",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = pageZoomPercent.toString() + "%",
                                    modifier = Modifier
                                        .widthIn(min = 48.dp)
                                        .clickable(enabled = currentUrl.isNotBlank() && webViewInstance != null && pageZoomPercent != 100) {
                                            applyBrowserPageZoom(webViewInstance, 100)
                                        }
                                        .testTag("browser_menu_zoom_reset")
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1
                                )
                                IconButton(
                                    onClick = {
                                        applyBrowserPageZoom(
                                            webViewInstance,
                                            stepBrowserZoomPercent(pageZoomPercent, BROWSER_ZOOM_STEP_PERCENT)
                                        )
                                    },
                                    enabled = currentUrl.isNotBlank() && webViewInstance != null && pageZoomPercent < BROWSER_MAX_ZOOM_PERCENT,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("browser_menu_zoom_in")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "Zoom in",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            HorizontalDivider()

                            DropdownMenuItem(
                                text = { Text("Scan page for media") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.TravelExplore,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    browserMenuExpanded = false
                                    scanCurrentPageDOM(webViewInstance)
                                },
                                modifier = Modifier.testTag("browser_menu_scan_page")
                            )

                            Text(
                                "Eye media tools",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (discoveredCount > 0) "Discovered media ($discoveredCount)" else "Discovered media"
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.PermMedia,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                onClick = {
                                    browserMenuExpanded = false
                                    onSwitchToMediaTab()
                                },
                                modifier = Modifier.testTag("browser_menu_discovered_media")
                            )

                            DropdownMenuItem(
                                text = { Text(if (currentSiteIsSaved) "Remove saved shortcut" else "Save to shortcuts") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (currentSiteIsSaved) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    browserMenuExpanded = false
                                    val targetUrl = currentUrl
                                    val targetTitle = pageTitle
                                    coroutineScope.launch {
                                        if (currentSiteIsSaved) {
                                            historyManager.removeSavedSite(targetUrl)
                                        } else {
                                            historyManager.saveSite(targetUrl, targetTitle)
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("browser_menu_save_shortcut")
                            )

                            DropdownMenuItem(
                                text = { Text("Home") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Home,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                onClick = {
                                    browserMenuExpanded = false
                                    navigateToBrowserHome()
                                },
                                modifier = Modifier.testTag("browser_menu_home")
                            )

                            DropdownMenuItem(
                                text = { Text("Desktop site") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.DesktopWindows,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = if (isDesktopMode) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    browserMenuExpanded = false
                                    isDesktopMode = !isDesktopMode
                                },
                                modifier = Modifier.testTag("browser_menu_desktop_site")
                            )

                            HorizontalDivider()

                            DropdownMenuItem(
                                text = { Text("Copy URL") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    browserMenuExpanded = false
                                    if (currentUrl.isNotBlank()) {
                                        clipboardManager.setText(AnnotatedString(currentUrl))
                                        Toast.makeText(context, "URL copied", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.testTag("browser_menu_copy_url")
                            )

                            DropdownMenuItem(
                                text = { Text("Share URL") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    browserMenuExpanded = false
                                    if (currentUrl.isNotBlank()) {
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, currentUrl)
                                        }
                                        runCatching {
                                            context.startActivity(
                                                Intent.createChooser(shareIntent, "Share URL").apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("browser_menu_share_url")
                            )

                            DropdownMenuItem(
                                text = { Text("Open in external browser") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    browserMenuExpanded = false
                                    if (currentUrl.isNotBlank()) {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        runCatching { context.startActivity(intent) }
                                    }
                                },
                                modifier = Modifier.testTag("browser_menu_open_external")
                            )

                            HorizontalDivider()

                            Text(
                                "Browser",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (onClose != null) {
                                DropdownMenuItem(
                                    text = { Text("Close browser") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    },
                                    onClick = {
                                        browserMenuExpanded = false
                                        onClose.invoke()
                                    },
                                    modifier = Modifier.testTag("browser_menu_close_browser")
                                )
                            }

                            DropdownMenuItem(
                                text = { Text("Browser settings") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                onClick = {
                                    browserMenuExpanded = false
                                    showBrowserSettings = true
                                },
                                modifier = Modifier.testTag("browser_menu_settings")
                            )
                        }
                    }
                    }
                }
            }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
                )
        ) {
            if (browserToolbarFirstFrameReady) {
                // Loading Progress Bar (isolated so progress updates do not recompose the toolbar or WebView)
                BrowserLoadingProgressBar(
                    isLoading = isLoading,
                    progressState = loadingProgressState
                )

                // 2. Interactive WebView and Home Page Container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                key(webViewGeneration) {
                AndroidView(
                    factory = { ctx ->
                        val recoveryUrl = activeBaseUrlRef.get().ifBlank { currentUrl }
                        val recoverySnapshot = browserRecoverySnapshotRef.get()?.takeIf { it.url == recoveryUrl }
                        WebView(ctx).apply {
                            setBackgroundColor(browserSurfaceColor)
                            webViewInstance = this
                            LiveBrowserWebViewRegistry.register(
                                webView = this,
                                currentUrl = { activeBaseUrlRef.get() },
                                pageTitle = { pageTitleRef.get() },
                                requestScan = {
                                    if (webViewInstance === this && this.url == activeBaseUrlRef.get()) {
                                        scanCurrentPageDOM(this)
                                    }
                                }
                            )
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT
                            )

                            settings.apply {
                                javaScriptEnabled = browserJavaScriptEnabled
                                blockNetworkImage = !browserLoadImages
                                textZoom = browserTextZoom.coerceIn(50, 200)
                                domStorageEnabled = true
                                databaseEnabled = true
                                cacheMode = WebSettings.LOAD_DEFAULT
                                builtInZoomControls = browserPinchZoomEnabled
                                displayZoomControls = false
                                setSupportZoom(browserPinchZoomEnabled)
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                mediaPlaybackRequiresUserGesture = !browserAllowAutoplay
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    setAlgorithmicDarkeningAllowed(browserDarkenWebsites)
                                }
                                safeBrowsingEnabled = browserSafeBrowsingEnabled
                                javaScriptCanOpenWindowsAutomatically = !browserBlockPopups
                                mixedContentMode = if (browserBlockMixedContent) {
                                    WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                } else {
                                    WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                }
                                userAgentString = if (isDesktopMode) {
                                    DESKTOP_USER_AGENT
                                } else {
                                    OkHttpDownloader.DEFAULT_USER_AGENT
                                }
                            }
                            val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
                            var pullStartX = 0f
                            var pullStartY = 0f
                            var isTrackingPull = false
                            var isPullGestureActive = false
                            setOnTouchListener { view, event ->
                                if (event.pointerCount >= 2 && latestPinchZoomEnabled) {
                                    if (isTrackingPull || isPullGestureActive) {
                                        isTrackingPull = false
                                        isPullGestureActive = false
                                        if (!latestIsPullRefreshing) {
                                            pullToRefreshOffsetPx = 0f
                                        }
                                    }
                                    view.parent?.requestDisallowInterceptTouchEvent(true)
                                    return@setOnTouchListener false
                                }
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        if (view.scrollY == 0 && latestCurrentUrl.isNotBlank() && !latestIsPullRefreshing) {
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
                                            if (view.scrollY > 0 || dy < 0f || (!isPullGestureActive && kotlin.math.abs(dx) > touchSlop && kotlin.math.abs(dx) > dy)) {
                                                isTrackingPull = false
                                                isPullGestureActive = false
                                                if (!latestIsPullRefreshing) {
                                                    pullToRefreshOffsetPx = 0f
                                                }
                                                false
                                            } else if (isPullGestureActive || (dy > touchSlop && dy > kotlin.math.abs(dx) * 1.25f)) {
                                                isPullGestureActive = true
                                                view.parent?.requestDisallowInterceptTouchEvent(true)
                                                pullToRefreshOffsetPx = ((dy - touchSlop) * 0.45f).coerceIn(0f, pullMaxPx)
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
                                            pullToRefreshOffsetPx >= pullThresholdPx &&
                                            latestCurrentUrl.isNotBlank() &&
                                            !latestIsPullRefreshing
                                        isTrackingPull = false
                                        isPullGestureActive = false
                                        if (shouldRefresh) {
                                            isPullRefreshing = true
                                            pullToRefreshOffsetPx = pullThresholdPx * 0.85f
                                            (view as? WebView)?.reload()
                                        } else if (!latestIsPullRefreshing) {
                                            pullToRefreshOffsetPx = 0f
                                        }
                                        wasPulling
                                    }
                                    else -> false
                                }
                            }
                            setOnScrollChangeListener { _, scrollX, scrollY, _, _ ->
                                val pageUrl = url?.takeIf {
                                    it.startsWith("http://", ignoreCase = true) ||
                                        it.startsWith("https://", ignoreCase = true)
                                } ?: activeBaseUrlRef.get().takeIf {
                                    it.startsWith("http://", ignoreCase = true) ||
                                        it.startsWith("https://", ignoreCase = true)
                                }
                                if (pageUrl != null) {
                                    val previousSnapshot = browserRecoverySnapshotRef.get()?.takeIf {
                                        it.url == pageUrl
                                    }
                                    browserRecoverySnapshotRef.set(
                                        BrowserRendererRecoverySnapshot(
                                            url = pageUrl,
                                            webViewState = previousSnapshot?.webViewState,
                                            scrollX = scrollX,
                                            scrollY = scrollY
                                        )
                                    )
                                }
                            }
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, browserThirdPartyCookies)

                            val blobCaptureToken = java.util.UUID.randomUUID().toString()
                            addJavascriptInterface(
                                BrowserMediaExtractor.EmreMediaBridge(
                                    onMediaFound = { rawUrl, mimeHint ->
                                        if (seenRawUrls.size < 2500 && seenRawUrls.add(rawUrl)) {
                                            val base = activeBaseUrlRef.get()
                                            if (base.startsWith("https://", ignoreCase = true) ||
                                                base.startsWith("http://", ignoreCase = true)
                                            ) {
                                                pendingCandidateChannel.trySend(
                                                    PendingBrowserMediaCandidate(
                                                        rawUrl = rawUrl,
                                                        baseUrl = base,
                                                        source = ExtractionSource.DOM_SCRAPE,
                                                        mimeHint = mimeHint
                                                    )
                                                )
                                            }
                                        }
                                    },
                                    blobCaptureStore = blobCaptureStore,
                                    onBlobCaptured = { item ->
                                        coroutineScope.launch {
                                            val pageUrl = item.provenance.pageUrl
                                            val base = activeBaseUrlRef.get()
                                            if (base.isNotBlank() && pageUrl == base) {
                                                val title = pageTitleRef.get().ifBlank { null }
                                                val domain = runCatching { URL(base).host }.getOrDefault("")
                                                DownloaderSession.addDiscoveredItems(listOf(item), title)
                                                LiveBrowserWebViewRegistry.publish(webViewInstance, pageUrl, listOf(item))
                                                latestOnBatchExtracted(listOf(item), title, domain)
                                            }
                                        }
                                    },
                                    expectedToken = blobCaptureToken
                                ),
                                "EmreBridge"
                            )

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadingProgressState.floatValue = newProgress / 100f
                                    val stillLoading = newProgress < 100
                                    if (isLoading != stillLoading) {
                                        isLoading = stillLoading
                                    }
                                }

                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    val resolvedTitle = title.orEmpty()
                                    if (resolvedTitle != pageTitle) {
                                        pageTitle = resolvedTitle
                                        pageTitleRef.set(resolvedTitle)
                                        updateActiveBrowserTab(title = resolvedTitle)
                                        onPageTitleChanged?.invoke(resolvedTitle)
                                    }
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
                                    super.onScaleChanged(view, oldScale, newScale)
                                    if (!latestJavaScriptEnabled) {
                                        val density = view?.resources?.displayMetrics?.density?.takeIf { it > 0f } ?: 1f
                                        pageZoomPercent = Math.round((newScale / density) * 100f)
                                            .coerceIn(BROWSER_MIN_ZOOM_PERCENT, BROWSER_MAX_ZOOM_PERCENT)
                                    }
                                }

                                private fun handleExternalNavigation(view: WebView?, urlString: String): Boolean {
                                    if (urlString.isBlank()) return false
                                    val lower = urlString.trim().lowercase()

                                    // Internal browser schemes should load within Chromium WebView
                                    if (lower.startsWith("http://") || lower.startsWith("https://") ||
                                        lower.startsWith("about:") || lower.startsWith("data:") ||
                                        lower.startsWith("javascript:") || lower.startsWith("blob:") ||
                                        lower.startsWith("file:///android_asset/")
                                    ) {
                                        return false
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
                                                    Log.w("DirectBrowserView", "Blocked unsafe intent URI scheme: $parsedScheme")
                                                    return true
                                                }
                                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                try {
                                                    context.startActivity(intent)
                                                    return true
                                                } catch (_: ActivityNotFoundException) {
                                                    // Target app is not installed; fall back below.
                                                }

                                                // If target app is not installed, check for browser_fallback_url
                                                val fallbackUrl = intent.getStringExtra("browser_fallback_url")
                                                if (!fallbackUrl.isNullOrBlank() &&
                                                    (fallbackUrl.startsWith("http://", ignoreCase = true) || fallbackUrl.startsWith("https://", ignoreCase = true))
                                                ) {
                                                    view?.loadUrl(fallbackUrl)
                                                    return true
                                                }

                                                // If intent specifies target package, route to Google Play Store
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
                                            Log.w("DirectBrowserView", "Failed to resolve intent scheme: $urlString", e)
                                        }
                                        return true // Prevent Chromium from displaying net::ERR_UNKNOWN_URL_SCHEME
                                    }

                                    // 2. Handle specific app/system schemes: market://, tel:, mailto:, sms:, geo:, whatsapp:, tg:, etc.
                                    try {
                                        val uri = Uri.parse(urlString)
                                        val scheme = uri.scheme?.lowercase()
                                        if (scheme == "file" || scheme == "content" || scheme == "javascript") {
                                            Log.w("DirectBrowserView", "Blocked unsafe external URI scheme: $scheme")
                                            return true
                                        }
                                        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                            addCategory(Intent.CATEGORY_BROWSABLE)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        try {
                                            context.startActivity(intent)
                                            return true
                                        } catch (_: ActivityNotFoundException) {
                                            if (lower.startsWith("market://details?id=")) {
                                                val pkg = uri.getQueryParameter("id")
                                                if (!pkg.isNullOrBlank()) {
                                                    view?.loadUrl("https://play.google.com/store/apps/details?id=$pkg")
                                                    return true
                                                }
                                            }
                                            Log.w("DirectBrowserView", "No app available to handle scheme: $urlString")
                                            return true
                                        }
                                    } catch (e: Exception) {
                                        Log.w("DirectBrowserView", "Failed to handle external URI: $urlString", e)
                                        return true
                                    }

                                    return true
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val reqUrl = request?.url?.toString() ?: return false
                                    return handleExternalNavigation(view, reqUrl)
                                }

                                @Suppress("DEPRECATION")
                                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                    if (url.isNullOrBlank()) return false
                                    return handleExternalNavigation(view, url)
                                }
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    view?.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
                                    if (latestDesktopMode && latestJavaScriptEnabled) {
                                        view?.evaluateJavascript(buildDesktopViewportScript(true), null)
                                    }
                                    if (!isLoading) isLoading = true
                                    url?.let {
                                        if (it == "about:blank" || it.isBlank()) {
                                            blobCaptureStore.abortAll()
                                            activeBaseUrlRef.set("")
                                            pendingDomScanJob?.cancel()
                                            seenRawUrls.clear()
                                            lastScannedDomUrl = ""
                                            currentUrl = ""
                                            addressInputState.value = ""
                                            pageTitle = ""
                                            pageTitleRef.set("")
                                            notifyUrlIfChanged("")
                                        } else {
                                            if (it != lastNotifiedUrl) {
                                                blobCaptureStore.abortAll()
                                                activeBaseUrlRef.set(it)
                                                pendingDomScanJob?.cancel()
                                                seenRawUrls.clear()
                                                lastScannedDomUrl = ""
                                            }
                                            currentUrl = it
                                            addressInputState.value = it
                                            notifyUrlIfChanged(it)
                                        }
                                    }
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    super.doUpdateVisitedHistory(view, url, isReload)
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                    val navigatedUrl = url?.takeIf {
                                        it.isNotBlank() && it != "about:blank"
                                    } ?: return
                                    if (navigatedUrl == lastNotifiedUrl) return

                                    blobCaptureStore.abortAll()
                                    activeBaseUrlRef.set(navigatedUrl)
                                    pendingDomScanJob?.cancel()
                                    seenRawUrls.clear()
                                    lastScannedDomUrl = ""
                                    currentUrl = navigatedUrl
                                    addressInputState.value = navigatedUrl
                                    notifyUrlIfChanged(navigatedUrl)

                                    val title = view?.title.orEmpty()
                                    pageTitle = title
                                    pageTitleRef.set(title)
                                    updateActiveBrowserTab(title = title)
                                    onPageTitleChanged?.invoke(title)
                                    pendingDomScanJob = coroutineScope.launch {
                                        delay(320L)
                                        if (view?.url == navigatedUrl &&
                                            activeBaseUrlRef.get() == navigatedUrl &&
                                            lastScannedDomUrl != navigatedUrl
                                        ) {
                                            lastScannedDomUrl = navigatedUrl
                                            scanCurrentPageDOM(view)
                                        }
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    rendererRecoveryMessage = null
                                    url?.let {
                                        if (it == "about:blank" || it.isBlank()) {
                                            currentUrl = ""
                                            addressInputState.value = ""
                                            pageTitle = ""
                                            pageTitleRef.set("")
                                            notifyUrlIfChanged("")
                                        } else {
                                            currentUrl = it
                                            addressInputState.value = it
                                            notifyUrlIfChanged(it)
                                            if (latestSaveHistoryEnabled && it != lastRecordedHistoryUrl) {
                                                lastRecordedHistoryUrl = it
                                                val recordedTitle = view?.title
                                                coroutineScope.launch {
                                                    historyManager.recordVisit(it, recordedTitle)
                                                }
                                            }
                                            // Install dynamic media hooks before the live observer and DOM scan.
                                            view?.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
                                            view?.evaluateJavascript(MediaCaptureEngine.getMutationObserverScript(), null)
                                            if (latestDesktopMode && latestJavaScriptEnabled) {
                                                view?.evaluateJavascript(buildDesktopViewportScript(true), null)
                                            }
                                            if (pageZoomPercent != 100 && latestJavaScriptEnabled) {
                                                view?.evaluateJavascript(buildPageZoomScript(pageZoomPercent), null)
                                            }
                                            if (it != lastScannedDomUrl) {
                                                lastScannedDomUrl = it
                                                pendingDomScanJob?.cancel()
                                                pendingDomScanJob = coroutineScope.launch {
                                                    delay(220L)
                                                    scanCurrentPageDOM(view)
                                                }
                                            }
                                        }
                                    }
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                    view?.let { finishedView ->
                                        finishedView.post {
                                            if (webViewInstance === finishedView && finishedView.url == url) {
                                                captureBrowserRecoverySnapshot(finishedView)
                                            }
                                        }
                                    }
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    val crashedView = view ?: return true
                                    if (webViewInstance !== crashedView) {
                                        releaseBrowserWebView(crashedView)
                                        return true
                                    }
                                    val crashedUrl = crashedView.url?.takeIf {
                                        it.startsWith("http://", ignoreCase = true) ||
                                            it.startsWith("https://", ignoreCase = true)
                                    } ?: activeBaseUrlRef.get().takeIf {
                                        it.startsWith("http://", ignoreCase = true) ||
                                            it.startsWith("https://", ignoreCase = true)
                                    }.orEmpty()

                                    Log.e(
                                        "DirectBrowserView",
                                        "WebView renderer exited (didCrash=${detail?.didCrash()}, url=$crashedUrl)"
                                    )
                                    // Preserve the most recent scroll position even when the
                                    // renderer dies between successful page-finish snapshots.
                                    captureBrowserRecoverySnapshot(crashedView, saveNavigationHistory = false)

                                    if (webViewInstance === crashedView) {
                                        webViewInstance = null
                                    }
                                    pendingDomScanJob?.cancel()
                                    lastScannedDomUrl = ""
                                    seenRawUrls.clear()
                                    if (crashedUrl.isNotBlank()) {
                                        currentUrl = crashedUrl
                                        addressInputState.value = crashedUrl
                                        activeBaseUrlRef.set(crashedUrl)
                                    }
                                    canGoBack = false
                                    canGoForward = false
                                    isLoading = false
                                    loadingProgressState.floatValue = 0f
                                    releaseBrowserWebView(crashedView)

                                    val attempts = if (rendererCrashUrl == crashedUrl) {
                                        rendererCrashAttempts + 1
                                    } else {
                                        1
                                    }
                                    rendererCrashUrl = crashedUrl
                                    rendererCrashAttempts = attempts

                                    if (attempts <= 1) {
                                        rendererRecoveryMessage = "The page renderer stopped. Restoring this page…"
                                        isLoading = true
                                        coroutineScope.launch {
                                            delay(450L)
                                            if (
                                                webViewInstance == null &&
                                                rendererCrashUrl == crashedUrl &&
                                                currentUrl == crashedUrl
                                            ) {
                                                webViewGeneration += 1
                                            }
                                        }
                                    } else {
                                        rendererRecoveryMessage = "The page renderer stopped repeatedly. Retry this page to continue."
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

                                    if (latestAdBlockingEnabled && AdBlockEngine.isAdOrTracker(reqUrl, uri.host)) {
                                        return AdBlockEngine.createEmptyResponse()
                                    }

                                    val candidateUrl = MediaCaptureEngine.matchCandidateMediaUrl(request)
                                    if (candidateUrl != null && seenRawUrls.size < 2500 && seenRawUrls.add(candidateUrl)) {
                                        val base = activeBaseUrlRef.get().ifBlank { reqUrl }
                                        pendingCandidateChannel.trySend(
                                            PendingBrowserMediaCandidate(
                                                rawUrl = candidateUrl,
                                                baseUrl = base,
                                                source = ExtractionSource.NETWORK_INTERCEPT
                                            )
                                        )
                                    }
                                    return null
                                }
                            }

                            val restoredHistory = if (webViewGeneration > 0) {
                                recoverySnapshot?.webViewState?.let { savedState ->
                                    runCatching {
                                        restoreState(Bundle(savedState))
                                    }.onFailure {
                                        Log.w("DirectBrowserView", "Failed to restore WebView navigation state", it)
                                    }.getOrNull()
                                }
                            } else null

                            if (restoredHistory != null && recoverySnapshot != null) {
                                val restoredUrl = url?.takeIf {
                                    it.startsWith("http://", ignoreCase = true) ||
                                        it.startsWith("https://", ignoreCase = true)
                                } ?: recoveryUrl
                                if (restoredUrl.isNotBlank()) {
                                    currentUrl = restoredUrl
                                    addressInputState.value = restoredUrl
                                    activeBaseUrlRef.set(restoredUrl)
                                }
                                postDelayed({
                                    if (webViewInstance === this) {
                                        scrollTo(recoverySnapshot.scrollX, recoverySnapshot.scrollY)
                                    }
                                }, 350L)
                            } else if (recoveryUrl.isNotBlank()) {
                                loadUrl(recoveryUrl)
                            } else {
                                loadUrl("about:blank")
                            }
                        }
                    },
                    update = { wv ->
                        // AndroidView can briefly issue an update for its previous child after a
                        // renderer crash. Never re-register a destroyed WebView as active.
                        if (!destroyedWebViews.contains(wv)) {
                            if (webViewInstance !== wv) {
                                webViewInstance = wv
                            }
                            wv.setBackgroundColor(browserSurfaceColor)
                            wv.settings.javaScriptEnabled = browserJavaScriptEnabled
                            wv.settings.blockNetworkImage = !browserLoadImages
                            wv.settings.textZoom = browserTextZoom.coerceIn(50, 200)
                            wv.settings.safeBrowsingEnabled = browserSafeBrowsingEnabled
                            wv.settings.javaScriptCanOpenWindowsAutomatically = !browserBlockPopups
                            wv.settings.mixedContentMode = if (browserBlockMixedContent) {
                                WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            } else {
                                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            }
                            wv.settings.mediaPlaybackRequiresUserGesture = !browserAllowAutoplay
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                wv.settings.setAlgorithmicDarkeningAllowed(browserDarkenWebsites)
                            }
                            wv.settings.setSupportZoom(browserPinchZoomEnabled)
                            wv.settings.builtInZoomControls = browserPinchZoomEnabled
                            wv.settings.displayZoomControls = false
                            wv.settings.useWideViewPort = true
                            wv.settings.loadWithOverviewMode = true
                            wv.settings.userAgentString = if (isDesktopMode) {
                                DESKTOP_USER_AGENT
                            } else {
                                OkHttpDownloader.DEFAULT_USER_AGENT
                            }
                            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, browserThirdPartyCookies)
                        }
                    },
                    onRelease = { wv ->
                        releaseBrowserWebView(wv)
                        if (webViewInstance === wv) {
                            webViewInstance = null
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("browser_webview_canvas")
                )
                }

                if (pullToRefreshOffsetPx > 1f || isPullRefreshing) {
                    val pullProgress = (pullToRefreshOffsetPx / pullThresholdPx).coerceIn(0f, 1f)
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(5f)
                            .graphicsLayer {
                                translationY = (pullToRefreshOffsetPx - pullThresholdPx * 0.45f).coerceAtLeast(8f)
                                alpha = if (isPullRefreshing) 1f else pullProgress.coerceIn(0.25f, 1f)
                                val scale = if (isPullRefreshing) 1f else 0.78f + 0.22f * pullProgress
                                scaleX = scale
                                scaleY = scale
                            },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 6.dp,
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(
                            modifier = Modifier.size(40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isPullRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Pull to refresh",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .graphicsLayer {
                                            rotationZ = pullProgress * 270f
                                        }
                                )
                            }
                        }
                    }
                }

                if (rendererCrashAttempts > 1 && rendererRecoveryMessage != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                            .zIndex(4f),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 8.dp,
                        shadowElevation = 12.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                rendererRecoveryMessage.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                "Your browser settings and discovered media are preserved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Button(
                                onClick = {
                                    rendererCrashAttempts = 0
                                    rendererCrashUrl = currentUrl
                                    rendererRecoveryMessage = "Restoring this page…"
                                    isLoading = true
                                    webViewGeneration += 1
                                },
                                modifier = Modifier.testTag("browser_renderer_retry")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Retry page")
                            }
                        }
                    }
                }

                if (currentUrl.isBlank()) {
                    BrowserEmptyHomePage(
                        onNavigate = { target ->
                            navigateToUrl(target)
                        },
                        onRemoveSavedSite = { site ->
                            coroutineScope.launch { historyManager.removeSavedSite(site.url) }
                        },
                        showShortcuts = browserShowShortcuts,
                        showRecentlyVisited = browserShowRecentlyVisited,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface)
                            .testTag("browser_empty_home_page")
                    )
                }
            }
            }
        }

        if (showTabSwitcher) {
            ModalBottomSheet(
                onDismissRequest = { showTabSwitcher = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(bottom = 18.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Tabs",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "${browserTabs.size} open",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { showTabSwitcher = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close tabs overview")
                        }
                    }

                    FilledTonalButton(
                        onClick = { createBrowserTab() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .testTag("browser_new_tab_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("New tab")
                    }

                    LazyVerticalGrid(
                        flingBehavior = rememberGalleryFlingBehavior(),
                        columns = GridCells.Fixed(2),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 520.dp)
                            .testTag("browser_tabs_grid"),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(browserTabs, key = { it.id }) { tab ->
                            val displayTitle = tab.title.ifBlank {
                                if (tab.url.isBlank()) "New tab"
                                else runCatching { URL(tab.url).host }.getOrDefault(tab.url)
                            }
                            val displayAddress = tab.url.ifBlank { "Start page" }
                            val tabDomain = remember(tab.url) {
                                runCatching { URL(tab.url).host.removePrefix("www.") }
                                    .getOrDefault("")
                            }
                            val tabSite = remember(tab.url, displayTitle, tabDomain) {
                                BrowserSite(
                                    url = tab.url,
                                    title = displayTitle,
                                    domain = tabDomain
                                )
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 142.dp)
                                    .clickable { activateBrowserTab(tab.id) }
                                    .testTag("browser_tab_${tab.id}"),
                                shape = RoundedCornerShape(18.dp),
                                color = if (tab.id == activeBrowserTabId) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (tab.id == activeBrowserTabId) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    }
                                ),
                                tonalElevation = if (tab.id == activeBrowserTabId) 1.dp else 0.dp
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            BrowserHomeFavicon(
                                                site = tabSite,
                                                modifier = Modifier.fillMaxSize(),
                                                iconPadding = 7.dp
                                            )
                                        }
                                        IconButton(
                                            onClick = { closeBrowserTab(tab.id) },
                                            modifier = Modifier
                                                .size(32.dp)
                                                .testTag("browser_close_tab_${tab.id}")
                                        ) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = "Close ${displayTitle} tab",
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        displayTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (tab.id == activeBrowserTabId) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        displayAddress,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showBrowserSettings) {
            BrowserSettingsScreen(
                searchEngine = defaultSearchEngine,
                javaScriptEnabled = browserJavaScriptEnabled,
                adBlockingEnabled = browserAdBlockingEnabled,
                loadImages = browserLoadImages,
                thirdPartyCookies = browserThirdPartyCookies,
                saveHistory = browserSaveHistory,
                desktopSiteByDefault = browserDesktopSiteByDefault,
                textZoom = browserTextZoom,
                safeBrowsingEnabled = browserSafeBrowsingEnabled,
                blockPopups = browserBlockPopups,
                blockMixedContent = browserBlockMixedContent,
                allowAutoplay = browserAllowAutoplay,
                pinchZoomEnabled = browserPinchZoomEnabled,
                homepageUrl = browserHomepageUrl,
                showShortcuts = browserShowShortcuts,
                showRecentlyVisited = browserShowRecentlyVisited,
                darkenWebsites = browserDarkenWebsites,
                onHomepageSave = { url ->
                    coroutineScope.launch { downloaderPreferences.setBrowserHomepageUrl(url) }
                },
                onShowShortcutsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserShowShortcuts(enabled) }
                },
                onShowRecentlyVisitedChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserShowRecentlyVisited(enabled) }
                },
                onDarkenWebsitesChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserDarkenWebsites(enabled) }
                },
                onSearchEngineChange = { engine ->
                    coroutineScope.launch { downloaderPreferences.setSearchEngine(engine) }
                },
                onJavaScriptChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserJavaScriptEnabled(enabled) }
                },
                onAdBlockingChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserAdBlockingEnabled(enabled) }
                },
                onLoadImagesChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserLoadImages(enabled) }
                },
                onThirdPartyCookiesChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserThirdPartyCookies(enabled) }
                },
                onSaveHistoryChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserSaveHistory(enabled) }
                },
                onDesktopSiteByDefaultChange = { enabled ->
                    isDesktopMode = enabled
                    coroutineScope.launch { downloaderPreferences.setBrowserDesktopSiteByDefault(enabled) }
                },
                onTextZoomChange = { zoom ->
                    coroutineScope.launch { downloaderPreferences.setBrowserTextZoom(zoom) }
                },
                onSafeBrowsingChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserSafeBrowsingEnabled(enabled) }
                },
                onBlockPopupsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserBlockPopups(enabled) }
                },
                onBlockMixedContentChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserBlockMixedContent(enabled) }
                },
                onAllowAutoplayChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserAllowAutoplay(enabled) }
                },
                onPinchZoomChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserPinchZoomEnabled(enabled) }
                },
                onClearBrowsingData = {
                    coroutineScope.launch {
                        historyManager.clearHistory()
                        com.amresalehin.emregallery.data.StorageSyncEvents.notifyStorageChanged()
                    }
                    webViewInstance?.apply {
                        clearHistory()
                        clearCache(true)
                        clearFormData()
                    }
                    com.amresalehin.emregallery.data.OkHttpDownloader.sharedCookieJar.clearSession()
                    CookieManager.getInstance().removeAllCookies {
                        CookieManager.getInstance().flush()
                    }
                    WebStorage.getInstance().deleteAllData()
                    lastRecordedHistoryUrl = ""
                    Toast.makeText(context, "Browsing data cleared", Toast.LENGTH_SHORT).show()
                },
                onBack = { showBrowserSettings = false },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Browser-level preferences opened from the browser overflow menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserSettingsScreen(
    searchEngine: BrowserSearchEngine,
    javaScriptEnabled: Boolean,
    adBlockingEnabled: Boolean,
    loadImages: Boolean,
    thirdPartyCookies: Boolean,
    saveHistory: Boolean,
    desktopSiteByDefault: Boolean,
    textZoom: Int,
    safeBrowsingEnabled: Boolean,
    blockPopups: Boolean,
    blockMixedContent: Boolean,
    allowAutoplay: Boolean,
    pinchZoomEnabled: Boolean,
    homepageUrl: String,
    showShortcuts: Boolean,
    showRecentlyVisited: Boolean,
    darkenWebsites: Boolean,
    onHomepageSave: (String) -> Unit,
    onShowShortcutsChange: (Boolean) -> Unit,
    onShowRecentlyVisitedChange: (Boolean) -> Unit,
    onDarkenWebsitesChange: (Boolean) -> Unit,
    onSearchEngineChange: (BrowserSearchEngine) -> Unit,
    onJavaScriptChange: (Boolean) -> Unit,
    onAdBlockingChange: (Boolean) -> Unit,
    onLoadImagesChange: (Boolean) -> Unit,
    onThirdPartyCookiesChange: (Boolean) -> Unit,
    onSaveHistoryChange: (Boolean) -> Unit,
    onDesktopSiteByDefaultChange: (Boolean) -> Unit,
    onTextZoomChange: (Int) -> Unit,
    onSafeBrowsingChange: (Boolean) -> Unit,
    onBlockPopupsChange: (Boolean) -> Unit,
    onBlockMixedContentChange: (Boolean) -> Unit,
    onAllowAutoplayChange: (Boolean) -> Unit,
    onPinchZoomChange: (Boolean) -> Unit,
    onClearBrowsingData: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showClearDataConfirmation by remember { mutableStateOf(false) }
    var homepageDraft by remember(homepageUrl) { mutableStateOf(homepageUrl) }
    var homepageError by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("browser_settings_screen"),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Browser settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BrowserSettingsSectionTitle("General")
            Text(
                text = "Default search engine",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            BrowserSearchEngine.entries.forEach { engine ->
                Surface(
                    onClick = { onSearchEngineChange(engine) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (searchEngine == engine) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = searchEngine == engine,
                            onClick = { onSearchEngineChange(engine) }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = engine.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (searchEngine == engine) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }

            Text(
                "Homepage",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "Used when the browser starts without an incoming link and when you choose Home.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = homepageDraft,
                onValueChange = {
                    homepageDraft = it
                    homepageError = null
                },
                modifier = Modifier.fillMaxWidth().testTag("browser_homepage_field"),
                singleLine = true,
                label = { Text("Website address") },
                placeholder = { Text("Leave empty for the browser home page") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done
                ),
                isError = homepageError != null,
                supportingText = { homepageError?.let { Text(it) } }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val entered = homepageDraft.trim()
                        val candidate = when {
                            entered.isBlank() -> ""
                            entered.startsWith("https://", ignoreCase = true) ||
                                entered.startsWith("http://", ignoreCase = true) -> entered
                            else -> "https://$entered"
                        }
                        val parsed = Uri.parse(candidate)
                        if (candidate.isNotBlank() &&
                            (parsed.scheme !in listOf("http", "https") || parsed.host.isNullOrBlank())
                        ) {
                            homepageError = "Enter a valid website address."
                        } else {
                            homepageError = null
                            homepageDraft = candidate
                            onHomepageSave(candidate)
                        }
                    },
                    modifier = Modifier.testTag("browser_save_homepage")
                ) {
                    Text("Save homepage")
                }
                TextButton(
                    onClick = {
                        homepageDraft = ""
                        homepageError = null
                        onHomepageSave("")
                    },
                    modifier = Modifier.testTag("browser_reset_homepage")
                ) {
                    Text("Reset")
                }
            }

            BrowserSettingsSwitchRow(
                title = "Show shortcuts",
                description = "Show frequently visited sites on the browser home page",
                checked = showShortcuts,
                onCheckedChange = onShowShortcutsChange
            )
            BrowserSettingsSwitchRow(
                title = "Show recently visited",
                description = "Show recent browsing entries on the browser home page",
                checked = showRecentlyVisited,
                onCheckedChange = onShowRecentlyVisitedChange
            )

            HorizontalDivider()
            BrowserSettingsSectionTitle("Privacy")
            BrowserSettingsSwitchRow(
                title = "Block ads and trackers",
                description = "Block known advertising and tracking requests",
                checked = adBlockingEnabled,
                onCheckedChange = onAdBlockingChange
            )
            BrowserSettingsSwitchRow(
                title = "Save browsing history",
                description = "Show recently visited sites on the browser home page",
                checked = saveHistory,
                onCheckedChange = onSaveHistoryChange
            )
            BrowserSettingsSwitchRow(
                title = "Third-party cookies",
                description = "Allow cookies from sites other than the one you visit",
                checked = thirdPartyCookies,
                onCheckedChange = onThirdPartyCookiesChange
            )
            BrowserSettingsSwitchRow(
                title = "Safe Browsing",
                description = "Warn before loading websites flagged for malware or phishing",
                checked = safeBrowsingEnabled,
                onCheckedChange = onSafeBrowsingChange
            )
            BrowserSettingsSwitchRow(
                title = "Block pop-ups",
                description = "Prevent websites from opening unsolicited windows",
                checked = blockPopups,
                onCheckedChange = onBlockPopupsChange
            )
            OutlinedButton(
                onClick = { showClearDataConfirmation = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.DeleteSweep, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Clear browsing data")
            }

            HorizontalDivider()
            BrowserSettingsSectionTitle("Site settings")
            BrowserSettingsSwitchRow(
                title = "JavaScript",
                description = "Allow websites to run JavaScript",
                checked = javaScriptEnabled,
                onCheckedChange = onJavaScriptChange
            )
            BrowserSettingsSwitchRow(
                title = "Load images",
                description = "Show images embedded in web pages",
                checked = loadImages,
                onCheckedChange = onLoadImagesChange
            )
            BrowserSettingsSwitchRow(
                title = "Block insecure content",
                description = "Prevent HTTP resources from loading inside HTTPS pages",
                checked = blockMixedContent,
                onCheckedChange = onBlockMixedContentChange
            )
            BrowserSettingsSwitchRow(
                title = "Allow media autoplay",
                description = "Let websites play audio and video without a tap",
                checked = allowAutoplay,
                onCheckedChange = onAllowAutoplayChange
            )

            HorizontalDivider()
            BrowserSettingsSectionTitle("Appearance")
            BrowserSettingsSwitchRow(
                title = "Desktop site by default",
                description = "Request desktop versions of websites when possible",
                checked = desktopSiteByDefault,
                onCheckedChange = onDesktopSiteByDefaultChange
            )
            BrowserSettingsSwitchRow(
                title = "Pinch to zoom",
                description = "Allow two-finger zoom gestures and browser zoom controls",
                checked = pinchZoomEnabled,
                onCheckedChange = onPinchZoomChange
            )
            BrowserSettingsSwitchRow(
                title = "Allow website darkening",
                description = "Let WebView darken pages without a dark theme when the app is in dark mode (Android 13+)",
                checked = darkenWebsites,
                onCheckedChange = onDarkenWebsitesChange,
                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Page text size",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "$textZoom%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = textZoom.toFloat().coerceIn(50f, 200f),
                    onValueChange = { onTextZoomChange(it.toInt().coerceIn(50, 200)) },
                    valueRange = 50f..200f,
                    steps = 29,
                    modifier = Modifier.testTag("browser_text_zoom_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("50%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("200%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showClearDataConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearDataConfirmation = false },
            title = { Text("Clear browsing data?") },
            text = {
                Text("This clears browsing history, cached pages, cookies and website storage. Saved shortcuts and downloaded media will remain.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDataConfirmation = false
                        onClearBrowsingData()
                    },
                    modifier = Modifier.testTag("browser_confirm_clear_data")
                ) {
                    Text("Clear data", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDataConfirmation = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun BrowserSettingsSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun BrowserSettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

/**
 * Builds the same host-based favicon URL used by the downloader's recent-site list.
 * Invalid or empty hosts return an empty URL so the UI can render its text fallback.
 */
fun browserFaviconUrl(domain: String): String {
    val host = domain.trim().lowercase().removePrefix("www.")
    if (host.isBlank() || host.any { it.isWhitespace() || it in "/?#@" }) return ""
    return "https://www.google.com/s2/favicons?domain=$host&sz=128"
}

/**
 * Shared browser-home favicon renderer. The site's initial stays visible while the
 * remote icon loads and remains as a fallback if the favicon request fails.
 */
@Composable
private fun BrowserHomeFavicon(
    site: BrowserSite,
    modifier: Modifier = Modifier,
    iconPadding: Dp = 6.dp
) {
    val context = LocalContext.current
    val faviconUrl = remember(site.domain) { browserFaviconUrl(site.domain) }
    var faviconFailed by remember(faviconUrl) {
        mutableStateOf(faviconUrl.isBlank())
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (!faviconFailed) {
            AsyncImage(
                model = remember(faviconUrl, context) {
                    ImageRequest.Builder(context)
                        .data(faviconUrl)
                        .crossfade(true)
                        .listener(onError = { _, _ -> faviconFailed = true })
                        .build()
                },
                contentDescription = "${site.title.ifBlank { site.domain }} favicon",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(iconPadding),
                contentScale = ContentScale.Fit
            )
        } else {
            Text(
                text = site.title.ifBlank { site.domain }
                    .firstOrNull()?.uppercaseChar()?.toString() ?: "W",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1
            )
        }
    }
}

/**
 * Browser home content. The fixed toolbar above this page is the single URL/search field.
 * Each site is assigned to one home section only: saved, then frequent, then recent.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserEmptyHomePage(
    onNavigate: (String) -> Unit,
    onRemoveSavedSite: (BrowserSite) -> Unit = {},
    showShortcuts: Boolean = true,
    showRecentlyVisited: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val historyManager = remember { BrowserHistoryManager(context) }
    val allHistorySites by historyManager.allSites.collectAsState(initial = emptyList())
    val savedSites by historyManager.savedSites.collectAsState(initial = emptyList())
    var sitePendingRemoval by remember { mutableStateOf<BrowserSite?>(null) }

    val savedDomains = remember(savedSites) {
        savedSites.mapTo(HashSet()) { it.domain.lowercase().removePrefix("www.") }
    }
    val shortcutSites = remember(allHistorySites, savedDomains, showShortcuts) {
        if (showShortcuts) {
            allHistorySites
                .asSequence()
                .filterNot { it.domain.lowercase().removePrefix("www.") in savedDomains }
                .sortedWith(
                    compareByDescending<BrowserSite> { it.visitCount }
                        .thenByDescending { it.lastVisitedMillis }
                )
                .take(5)
                .toList()
        } else {
            emptyList()
        }
    }
    val shortcutDomains = remember(shortcutSites) {
        shortcutSites.mapTo(HashSet()) { it.domain.lowercase().removePrefix("www.") }
    }
    val recentSites = remember(allHistorySites, savedDomains, shortcutDomains, showShortcuts, showRecentlyVisited) {
        if (showRecentlyVisited) {
            allHistorySites
                .asSequence()
                .filterNot { it.domain.lowercase().removePrefix("www.") in savedDomains }
                .filterNot {
                    showShortcuts && it.domain.lowercase().removePrefix("www.") in shortcutDomains
                }
                .sortedByDescending { it.lastVisitedMillis }
                .take(8)
                .toList()
        } else {
            emptyList()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        horizontalAlignment = Alignment.Start
    ) {
        if (shortcutSites.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Shortcuts",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    items(shortcutSites, key = { it.domain }) { site ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(68.dp)
                                .clickable { onNavigate(site.url) }
                                .testTag("browser_shortcut_${site.domain}")
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                ),
                                modifier = Modifier.size(48.dp)
                            ) {
                                BrowserHomeFavicon(
                                    site = site,
                                    modifier = Modifier.fillMaxSize(),
                                    iconPadding = 8.dp
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                site.title.ifBlank { site.domain },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        if (savedSites.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Saved",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        savedSites.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    items(savedSites, key = { it.domain }) { site ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(68.dp)
                                .combinedClickable(
                                    onClick = { onNavigate(site.url) },
                                    onLongClick = { sitePendingRemoval = site },
                                    onLongClickLabel = "Remove saved site"
                                )
                                .testTag("browser_saved_site_${site.domain}")
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                ),
                                modifier = Modifier.size(48.dp)
                            ) {
                                BrowserHomeFavicon(
                                    site = site,
                                    modifier = Modifier.fillMaxSize(),
                                    iconPadding = 8.dp
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                site.title.ifBlank { site.domain },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        if (recentSites.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Recently visited",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        recentSites.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                recentSites.forEachIndexed { index, site ->
                    Surface(
                        onClick = { onNavigate(site.url) },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .testTag("browser_recent_site_$index")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.size(38.dp)
                            ) {
                                BrowserHomeFavicon(
                                    site = site,
                                    modifier = Modifier.fillMaxSize(),
                                    iconPadding = 8.dp
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    site.title.ifBlank { site.domain },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    site.domain,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                Icons.Default.ArrowForward,
                                contentDescription = "Open site",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        }

        if (allHistorySites.isEmpty() && savedSites.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 36.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp)
                )
                Text(
                    "Your browsing starts here",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "Websites you visit will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    sitePendingRemoval?.let { site ->
        AlertDialog(
            onDismissRequest = { sitePendingRemoval = null },
            title = { Text("Remove saved site?") },
            text = {
                Text(
                    "Remove ${site.title.ifBlank { site.domain }} from Saved? " +
                        "This will not delete its browsing history."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveSavedSite(site)
                        sitePendingRemoval = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { sitePendingRemoval = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}


/**
 * Isolated recomposition scope for address-bar typing so each keystroke does not
 * recompose DirectBrowserView or its WebView host.
 */
@Composable
private fun BrowserAddressInputSection(
    addressInputState: MutableState<String>,
    isAddressBarFocused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val addressInput = addressInputState.value
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (addressInput.isEmpty()) {
                Text(
                    text = "Search or type URL",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = addressInput,
                onValueChange = { addressInputState.value = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go
                ),
                keyboardActions = KeyboardActions(
                    onGo = { onNavigate(addressInputState.value) }
                ),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        onFocusChanged(focusState.isFocused)
                    }
                    .testTag("browser_address_input")
            )
        }

        if (isAddressBarFocused && addressInput.isNotEmpty()) {
            IconButton(
                onClick = { addressInputState.value = "" },
                modifier = Modifier
                    .size(32.dp)
                    .testTag("browser_address_clear_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Clear address",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        if (isAddressBarFocused && addressInput.isNotBlank()) {
            IconButton(
                onClick = { onNavigate(addressInputState.value) },
                modifier = Modifier
                    .size(32.dp)
                    .testTag("browser_go_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Go",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
