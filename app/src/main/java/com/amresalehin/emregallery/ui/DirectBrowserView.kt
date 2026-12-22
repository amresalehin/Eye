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
import android.net.http.SslError
import android.os.Message
import android.view.View
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.amresalehin.emregallery.data.BrowserFaviconCache
import com.amresalehin.emregallery.data.BrowserHistoryManager
import com.amresalehin.emregallery.data.DownloadQueueManager
import com.amresalehin.emregallery.data.LiveBrowserWebViewRegistry
import com.amresalehin.emregallery.data.BrowserSearchEngine
import com.amresalehin.emregallery.data.preferences.BraveCookieBlockingMode
import com.amresalehin.emregallery.data.preferences.BraveHttpsUpgradeMode
import com.amresalehin.emregallery.data.preferences.BraveShieldsBlockingMode
import com.amresalehin.emregallery.data.preferences.BrowserSettingsSnapshot
import com.amresalehin.emregallery.data.preferences.DownloaderPreferencesManager
import com.amresalehin.emregallery.data.preferences.DownloaderSubfolderMode
import com.amresalehin.emregallery.data.preferences.DownloaderVideoQuality
import com.amresalehin.emregallery.data.BrowserMediaExtractor
import com.amresalehin.emregallery.data.BrowserSite
import com.amresalehin.emregallery.data.BrowserSiteLabelResolver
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
import org.json.JSONObject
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

private data class BrowserPageError(
    val url: String,
    val title: String,
    val detail: String,
    val isSslError: Boolean = false
)

private const val MAX_LIVE_TAB_WEBVIEWS = 4

private fun encodePersistedBrowserTabs(tabs: List<BrowserTabSession>): String {
    val array = JSONArray()
    tabs.forEach { tab ->
        array.put(
            JSONObject().apply {
                put("id", tab.id)
                put("url", tab.url)
                put("title", tab.title)
            }
        )
    }
    return array.toString()
}

private fun decodePersistedBrowserTabs(raw: String): List<BrowserTabSession> {
    if (raw.isBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optInt("id", -1)
                if (id > 0) {
                    add(
                        BrowserTabSession(
                            id = id,
                            url = obj.optString("url", ""),
                            title = obj.optString("title", "")
                        )
                    )
                }
            }
        }
    }.getOrDefault(emptyList())
}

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

internal fun buildDesktopUserAgent(context: android.content.Context): String {
    val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull().orEmpty()
    val chromeVersion = Regex("Chrome/([0-9.]+)").find(defaultUa)?.groupValues?.getOrNull(1)
    return if (!chromeVersion.isNullOrBlank()) {
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Safari/537.36"
    } else {
        DESKTOP_USER_AGENT
    }
}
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

internal fun buildMobilePinchZoomViewportScript(enabled: Boolean): String {
    if (!enabled) return ""
    return """
        (function() {
            try {
                var unlockViewport = function() {
                    var head = document.head || document.getElementsByTagName('head')[0] || document.documentElement;
                    if (!head) return;
                    var metas = document.querySelectorAll('meta[name="viewport"], meta[name="VIEWPORT"]');
                    var preserved = [];
                    var hasWidth = false;
                    var hasInitialScale = false;
                    if (metas.length > 0) {
                        var raw = metas[metas.length - 1].getAttribute('content') || '';
                        var parts = raw.split(/[,;]+/);
                        for (var i = 0; i < parts.length; i++) {
                            var part = parts[i].trim();
                            if (!part) continue;
                            var eq = part.indexOf('=');
                            var key = (eq >= 0 ? part.slice(0, eq) : part).trim().toLowerCase();
                            if (key === 'user-scalable' || key === 'maximum-scale' || key === 'minimum-scale') {
                                continue;
                            }
                            if (key === 'width') hasWidth = true;
                            if (key === 'initial-scale') hasInitialScale = true;
                            preserved.push(part);
                        }
                        for (var j = 0; j < metas.length - 1; j++) {
                            if (metas[j].parentNode) metas[j].parentNode.removeChild(metas[j]);
                        }
                    }
                    if (!hasWidth) preserved.unshift('width=device-width');
                    if (!hasInitialScale) preserved.push('initial-scale=1.0');
                    preserved.push('maximum-scale=5.0');
                    preserved.push('user-scalable=yes');
                    var nextContent = preserved.join(', ');
                    var targetMeta = metas.length > 0 ? metas[metas.length - 1] : null;
                    if (!targetMeta) {
                        targetMeta = document.createElement('meta');
                        targetMeta.setAttribute('name', 'viewport');
                        targetMeta.setAttribute('content', nextContent);
                        head.appendChild(targetMeta);
                    } else if ((targetMeta.getAttribute('content') || '') !== nextContent) {
                        targetMeta.setAttribute('content', nextContent);
                    }
                    if (document.documentElement) {
                        var htmlTa = window.getComputedStyle ? getComputedStyle(document.documentElement).touchAction : '';
                        if (!htmlTa || (htmlTa !== 'auto' && htmlTa.indexOf('pinch-zoom') === -1)) {
                            document.documentElement.style.touchAction = 'auto';
                        }
                    }
                    if (document.body) {
                        var bodyTa = window.getComputedStyle ? getComputedStyle(document.body).touchAction : '';
                        if (!bodyTa || (bodyTa !== 'auto' && bodyTa.indexOf('pinch-zoom') === -1)) {
                            document.body.style.touchAction = 'auto';
                        }
                    }
                };
                unlockViewport();
                if (!window.__emreMobilePinchZoomObs) {
                    var target = document.head || document.documentElement;
                    if (target && typeof MutationObserver !== 'undefined') {
                        window.__emreMobilePinchZoomObs = new MutationObserver(function() {
                            unlockViewport();
                        });
                        window.__emreMobilePinchZoomObs.observe(target, {
                            childList: true,
                            subtree: true,
                            attributes: true,
                            attributeFilter: ['content']
                        });
                    }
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
    val browserSaveHistory = browserSettings.saveHistory
    val resolvedDesktopUserAgent = remember(context) { buildDesktopUserAgent(context) }
    val browserDesktopSiteByDefault = browserSettings.desktopSiteByDefault
    val browserTextZoom = browserSettings.textZoom
    val browserSafeBrowsingEnabled = browserSettings.safeBrowsingEnabled
    val browserBlockPopups = browserSettings.blockPopups
    val browserBlockMixedContent = browserSettings.blockMixedContent
    val browserAllowAutoplay = browserSettings.allowAutoplay
    val browserPinchZoomEnabled = browserSettings.pinchZoomEnabled || browserSettings.forceEnableZoom
    val browserHomepageUrl = browserSettings.homepageUrl
    val browserShowShortcuts = browserSettings.showShortcuts
    val browserShowRecentlyVisited = browserSettings.showRecentlyVisited
    val browserDarkenWebsites = browserSettings.darkenWebsites
    val latestBrowserSettings by rememberUpdatedState(browserSettings)
    val latestAdBlockingEnabled by rememberUpdatedState(browserAdBlockingEnabled)
    val latestSaveHistoryEnabled by rememberUpdatedState(browserSaveHistory)
    val latestJavaScriptEnabled by rememberUpdatedState(browserJavaScriptEnabled)
    val latestDefaultSearchEngine by rememberUpdatedState(defaultSearchEngine)
    val dlVideoQuality by downloaderPreferences.videoQualityCap.collectAsState(initial = DownloaderVideoQuality.BEST)
    val dlAudioOnly by downloaderPreferences.audioOnlyMode.collectAsState(initial = false)
    val dlSubfolderMode by downloaderPreferences.subfolderMode.collectAsState(initial = DownloaderSubfolderMode.FLAT)
    val dlWifiOnly by downloaderPreferences.wifiOnlyDownloads.collectAsState(initial = false)
    val dlMaxConcurrent by downloaderPreferences.maxConcurrentDownloads.collectAsState(initial = 3)
    val downloadsSettingsSnapshot = remember(dlVideoQuality, dlAudioOnly, dlSubfolderMode, dlWifiOnly, dlMaxConcurrent) {
        BraveDownloadsSettingsSnapshot(
            videoQualityCap = dlVideoQuality,
            audioOnlyMode = dlAudioOnly,
            subfolderMode = dlSubfolderMode,
            wifiOnlyDownloads = dlWifiOnly,
            maxConcurrentDownloads = dlMaxConcurrent
        )
    }
    fun buildBraveHeaders(s: BrowserSettingsSnapshot): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        if (s.sendDoNotTrack) {
            headers["DNT"] = "1"
            headers["Sec-GPC"] = "1"
        }
        if (s.preferredLanguage.isNotBlank() && !s.preferredLanguage.equals("system", ignoreCase = true)) {
            headers["Accept-Language"] = s.preferredLanguage
        }
        return headers
    }
    LaunchedEffect(downloaderPreferences) {
        downloaderPreferences.migrateBrowserJavaScriptDefaultOnce()
    }
    LaunchedEffect(browserSettings) {
        AdBlockEngine.updateConfig(browserSettings)
    }
    val coroutineScope = rememberCoroutineScope()

    val startUrl = remember(initialUrl, defaultSearchEngine, browserHomepageUrl) {
        val trimmed = initialUrl.trim()
        when {
            trimmed.isNotBlank() -> MediaClassifier.formatQueryOrUrl(trimmed, defaultSearchEngine)
            browserHomepageUrl.isNotBlank() -> browserHomepageUrl
            else -> "" // Internal browser home page
        }
    }

    var persistedTabsJson by rememberSaveable {
        mutableStateOf(encodePersistedBrowserTabs(listOf(BrowserTabSession(id = 1, url = startUrl, title = ""))))
    }
    var activeBrowserTabId by rememberSaveable { mutableIntStateOf(1) }
    val restoredTabsInitial = remember {
        decodePersistedBrowserTabs(persistedTabsJson).ifEmpty {
            listOf(BrowserTabSession(id = 1, url = startUrl, title = ""))
        }
    }
    var browserTabs by remember { mutableStateOf(restoredTabsInitial) }
    val initialActiveTab = remember(restoredTabsInitial, activeBrowserTabId) {
        restoredTabsInitial.firstOrNull { it.id == activeBrowserTabId } ?: restoredTabsInitial.first()
    }
    var currentUrl by remember { mutableStateOf(initialActiveTab.url) }
    val addressInputState = remember { mutableStateOf(initialActiveTab.url) }
    var pageTitle by remember { mutableStateOf(initialActiveTab.title) }
    // The first request is represented by the initial tab. Later request IDs are external
    // opens (paste URL, downloader action or share handoff) and must create separate tabs.
    var lastHandledNavigationRequestId by rememberSaveable {
        mutableIntStateOf(navigationRequestId)
    }
    var nextBrowserTabId by rememberSaveable {
        mutableIntStateOf((restoredTabsInitial.maxOfOrNull { it.id } ?: 1) + 1)
    }
    LaunchedEffect(browserTabs) {
        persistedTabsJson = encodePersistedBrowserTabs(browserTabs)
    }

    var pageErrorState by remember { mutableStateOf<BrowserPageError?>(null) }
    var fullscreenCustomView by remember { mutableStateOf<View?>(null) }
    var fullscreenCustomViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var pendingFileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val callback = pendingFileChooserCallback
        pendingFileChooserCallback = null
        callback?.onReceiveValue(if (uris.isNullOrEmpty()) null else uris.toTypedArray())
    }
    val upgradedHttpUrls = remember { ConcurrentHashMap<String, String>() }
    var showTabSwitcher by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    val loadingProgressState = remember { mutableFloatStateOf(0f) }
    var browserMenuExpanded by remember { mutableStateOf(false) }
    var showBrowserSettings by remember { mutableStateOf(false) }
    var browserSettingsInitialRoute by remember { mutableStateOf(BraveSettingsRoute.MAIN) }
    var showBraveShieldsPanel by remember { mutableStateOf(false) }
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
    val tabWebViewPool = remember { LinkedHashMap<Int, WebView>(MAX_LIVE_TAB_WEBVIEWS + 1, 0.75f, true) }
    var webViewHostContainer by remember { mutableStateOf<FrameLayout?>(null) }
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
    DisposableEffect(lifecycleOwner, webViewInstance, isActive, browserSettings.backgroundPlayEnabled) {
        val activeView = webViewInstance
        if (activeView == null) {
            onDispose { }
        } else {
            val lifecycle = lifecycleOwner.lifecycle
            val keepPlayingInBackground = browserSettings.backgroundPlayEnabled
            if (isActive && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                activeView.onResume()
            } else if (!keepPlayingInBackground) {
                activeView.onPause()
            }
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        if (isActive || keepPlayingInBackground) activeView.onResume() else activeView.onPause()
                    }
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                        if (!keepPlayingInBackground) activeView.onPause()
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
    val allHistorySites by historyManager.allSites.collectAsState(initial = emptyList())
    val currentUrlKey = remember(currentUrl) { BrowserSiteLabelResolver.normalizeUrlKey(currentUrl) }
    val currentSiteIsSaved = remember(savedSites, currentUrlKey) {
        currentUrlKey.isNotBlank() && savedSites.any {
            BrowserSiteLabelResolver.normalizeUrlKey(it.url) == currentUrlKey
        }
    }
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

    fun performBrowserExitCleanup(clearTabs: Boolean) {
        val settings = latestBrowserSettings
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
            persistedTabsJson = encodePersistedBrowserTabs(resetTabs)
            activeBrowserTabId = 1
            currentUrl = ""
            addressInputState.value = ""
            webViewInstance?.loadUrl("about:blank")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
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

    // Intercept back button for fullscreen video, settings, or WebView history
    BackHandler(enabled = isActive && (fullscreenCustomView != null || showBrowserSettings || (canGoBack && !isAddressBarFocused))) {
        when {
            fullscreenCustomView != null -> {
                fullscreenCustomViewCallback?.onCustomViewHidden()
                fullscreenCustomViewCallback = null
                fullscreenCustomView = null
            }
            showBrowserSettings -> showBrowserSettings = false
            else -> webViewInstance?.goBack()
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
            if (!latestBrowserSettings.backgroundPlayEnabled) {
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
        val isLastTab = browserTabs.size == 1
        if (isLastTab && (latestBrowserSettings.forgetSiteDataOnClose || latestBrowserSettings.privateBrowsingOnly)) {
            runCatching { OkHttpDownloader.sharedCookieJar.clearSession() }
            runCatching { CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() } }
            runCatching { WebStorage.getInstance().deleteAllData() }
            if (latestBrowserSettings.privateBrowsingOnly) {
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
            val homeUrl = browserHomepageUrl.trim().takeIf { it.isNotBlank() }?.let {
                MediaClassifier.formatQueryOrUrl(it, defaultSearchEngine)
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
        val effectiveSearchEngine = if (latestBrowserSettings.privateBrowsingOnly) {
            latestBrowserSettings.privateSearchEngine
        } else {
            defaultSearchEngine
        }
        val rawFormatted = rewriteUrlForDesktopMode(MediaClassifier.formatQueryOrUrl(trimmed, effectiveSearchEngine), isDesktopMode)
        val formatted = AdBlockEngine.cleanNavigationUrl(rawFormatted, latestBrowserSettings)
        if (rawFormatted.startsWith("http://", ignoreCase = true) && formatted.startsWith("https://", ignoreCase = true)) {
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
        if (browserSaveHistory && !latestBrowserSettings.privateBrowsingOnly && formatted != lastRecordedHistoryUrl) {
            lastRecordedHistoryUrl = formatted
            coroutineScope.launch {
                historyManager.recordVisit(formatted)
            }
        }
        val activeWebView = webViewInstance
        if (activeWebView != null) {
            val headers = buildBraveHeaders(latestBrowserSettings)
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

    fun applyWebViewSettings(wv: WebView, s: BrowserSettingsSnapshot, desktop: Boolean) {
        if (destroyedWebViews.contains(wv)) return
        val pinchEnabled = s.pinchZoomEnabled || s.forceEnableZoom
        wv.setBackgroundColor(browserSurfaceColor)
        wv.settings.apply {
            javaScriptEnabled = s.javaScriptEnabled
            blockNetworkImage = !s.loadImages
            textZoom = s.textZoom.coerceIn(50, 200)
            safeBrowsingEnabled = s.safeBrowsingEnabled
            javaScriptCanOpenWindowsAutomatically = !s.blockPopups
            setSupportMultipleWindows(true)
            mixedContentMode = if (s.blockMixedContent) {
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
            } else {
                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
            mediaPlaybackRequiresUserGesture = !s.allowAutoplay
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setAlgorithmicDarkeningAllowed(s.darkenWebsites)
            }
            setSupportZoom(pinchEnabled)
            builtInZoomControls = pinchEnabled
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = if (desktop) {
                resolvedDesktopUserAgent
            } else {
                OkHttpDownloader.DEFAULT_USER_AGENT
            }
            domStorageEnabled = s.domStorageEnabled
            databaseEnabled = s.domStorageEnabled
        }
        CookieManager.getInstance().setAcceptCookie(s.cookieBlockingMode != BraveCookieBlockingMode.ALL)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, s.cookieBlockingMode == BraveCookieBlockingMode.DISABLED)
    }

    var lastAppliedReloadSettings by remember { mutableStateOf<String?>(null) }
    val reloadRequiringSettingsKey = listOf(
        browserJavaScriptEnabled,
        browserAdBlockingEnabled,
        browserLoadImages,
        browserSafeBrowsingEnabled,
        browserBlockPopups,
        browserBlockMixedContent,
        isDesktopMode,
        browserSettings.shieldsBlockingMode.id,
        browserSettings.httpsUpgradeMode.id,
        browserSettings.cookieBlockingMode.id,
        browserSettings.fingerprintingMode.id,
        browserSettings.blockCookieConsentNotices,
        browserSettings.blockSocialTrackers,
        browserSettings.domStorageEnabled,
        browserSettings.blockWebRtcLeaks,
        browserSettings.preferredLanguage,
        browserSettings.disabledShieldsHosts.sorted().joinToString(",")
    ).joinToString("|")

    val liveApplicableSettingsKey = listOf(
        browserSurfaceColor,
        browserTextZoom,
        browserAllowAutoplay,
        browserPinchZoomEnabled,
        browserDarkenWebsites,
        browserSettings.cosmeticFilteringEnabled,
        browserSettings.blockYouTubeDistractions,
        browserSettings.blockSwitchToAppNotices,
        browserSettings.forceEnableZoom,
        browserSettings.muteSitesByDefault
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

    LaunchedEffect(webViewInstance, liveApplicableSettingsKey, reloadRequiringSettingsKey) {
        val activeWebView = webViewInstance ?: return@LaunchedEffect
        applyWebViewSettings(activeWebView, latestBrowserSettings, isDesktopMode)
        if (latestJavaScriptEnabled && currentUrl.isNotBlank()) {
            if (latestBrowserSettings.muteSitesByDefault) {
                activeWebView.evaluateJavascript(AdBlockEngine.getMuteMediaScript(), null)
            }
            if (latestBrowserSettings.forceEnableZoom) {
                activeWebView.evaluateJavascript(AdBlockEngine.getForceZoomScript(), null)
            }
            if (latestBrowserSettings.blockYouTubeDistractions) {
                AdBlockEngine.getYouTubeDistractionsScript(currentUrl)?.let {
                    activeWebView.evaluateJavascript(it, null)
                }
            }
        }
    }

    LaunchedEffect(webViewInstance, reloadRequiringSettingsKey) {
        val activeWebView = webViewInstance ?: return@LaunchedEffect
        val previousSettings = lastAppliedReloadSettings
        lastAppliedReloadSettings = reloadRequiringSettingsKey
        if (previousSettings != null &&
            previousSettings != reloadRequiringSettingsKey &&
            currentUrl.isNotBlank()
        ) {
            applyWebViewSettings(activeWebView, latestBrowserSettings, isDesktopMode)
            activeWebView.setInitialScale(0)
            val activeUrl = activeWebView.url?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            } ?: currentUrl
            val targetUrl = rewriteUrlForDesktopMode(activeUrl, isDesktopMode)
            val headers = buildBraveHeaders(latestBrowserSettings)
            if (targetUrl != activeUrl) {
                if (headers.isNotEmpty()) activeWebView.loadUrl(targetUrl, headers) else activeWebView.loadUrl(targetUrl)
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
            // Full-width browser search pill (supports Brave top or bottom toolbar placement).
            val isBottomToolbar = browserSettings.bottomToolbarEnabled
            Row(
                modifier = Modifier
                    .align(if (isBottomToolbar) Alignment.BottomCenter else Alignment.TopCenter)
                    .fillMaxWidth()
                    .then(if (isBottomToolbar) Modifier.navigationBarsPadding() else Modifier.statusBarsPadding())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .zIndex(2f)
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
                        if (isBrowserHomePage || browserSettings.showHomeButton) {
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
                                    imageVector = if (isBrowserHomePage) Icons.Outlined.Menu else Icons.Outlined.Home,
                                    contentDescription = if (isBrowserHomePage) {
                                        "Open app navigation menu"
                                    } else {
                                        "Go to browser home"
                                    },
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            Spacer(Modifier.width(10.dp))
                        }

                        // Show the site/security indicator only after navigating; keep the home field clean.
                        if (currentUrl.isNotBlank()) {
                            val isSecure = currentUrl.startsWith("https://", ignoreCase = true)
                            Icon(
                                imageVector = if (isSecure) Icons.Outlined.Lock else Icons.Default.Language,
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
                            alwaysShowFullUrls = browserSettings.alwaysShowFullUrls,
                            onFocusChanged = { focused ->
                                isAddressBarFocused = focused
                                onAddressBarFocusChanged?.invoke(focused)
                            },
                            onNavigate = { target -> navigateToUrl(target) },
                            modifier = Modifier.weight(1f)
                        )

                    if (browserSettings.showShieldsIconInToolbar && currentUrl.isNotBlank()) {
                        val shieldsUpForCurrent = AdBlockEngine.isShieldsEnabledForUrl(currentUrl)
                        IconButton(
                            onClick = { showBraveShieldsPanel = true },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("browser_shields_toolbar_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = "Emre Shields",
                                tint = if (shieldsUpForCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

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
                                imageVector = Icons.Outlined.MoreVert,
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
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        browserMenuExpanded = false
                                        webViewInstance?.goBack()
                                    },
                                    enabled = canGoBack,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("browser_menu_back")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = "Back",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        browserMenuExpanded = false
                                        webViewInstance?.goForward()
                                    },
                                    enabled = canGoForward,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("browser_menu_forward")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                        contentDescription = "Forward",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        browserMenuExpanded = false
                                        if (isLoading) webViewInstance?.stopLoading()
                                        else webViewInstance?.reload()
                                    },
                                    enabled = currentUrl.isNotBlank() || isLoading,
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("browser_menu_reload")
                                ) {
                                    Icon(
                                        imageVector = if (isLoading) Icons.Outlined.Close else Icons.Outlined.Refresh,
                                        contentDescription = if (isLoading) "Stop loading" else "Reload",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            HorizontalDivider()

                            DropdownMenuItem(
                                text = { Text("Home") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Home,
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

                            HorizontalDivider()

                            DropdownMenuItem(
                                text = { Text("Save Bookmark") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                enabled = currentUrl.isNotBlank(),
                                onClick = {
                                    browserMenuExpanded = false
                                    val clipUrl = currentUrl
                                    val clipTitle = pageTitleRef.get().ifBlank { null }
                                    if (clipUrl.isNotBlank()) {
                                        val wv = webViewInstance
                                        val persistClip: (com.amresalehin.emregallery.pkm.ExtractedWebPage) -> Unit = { extracted ->
                                            coroutineScope.launch {
                                                val appCtx = context.applicationContext
                                                val clipperSettings = com.amresalehin.emregallery.pkm.WebClipperEngine.getSettings(appCtx)
                                                val res = com.amresalehin.emregallery.pkm.WebClipperEngine.saveExtractedClip(
                                                    context = appCtx,
                                                    url = clipUrl,
                                                    extracted = extracted.copy(
                                                        title = extracted.title?.takeIf { it.isNotBlank() } ?: clipTitle
                                                    )
                                                )
                                                when (res) {
                                                    is com.amresalehin.emregallery.pkm.WebClipResult.Saved -> {
                                                        if (clipperSettings.saveOfflineArchive && wv != null) {
                                                            val archiveFile = com.amresalehin.emregallery.pkm.WebClipperEngine.resolveArchiveOutputFile(appCtx, res.record.file)
                                                            runCatching {
                                                                wv.saveWebArchive(archiveFile.absolutePath, false) { savedPath ->
                                                                    if (!savedPath.isNullOrBlank()) {
                                                                        com.amresalehin.emregallery.pkm.WebClipperEngine.attachArchivePath(appCtx, res.record.file, savedPath)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        val label = if (res.updatedExisting) "Updated bookmark" else "Bookmarked"
                                                        android.widget.Toast.makeText(context, "$label: ${res.record.title}", android.widget.Toast.LENGTH_SHORT).show()
                                                    }
                                                    is com.amresalehin.emregallery.pkm.WebClipResult.DuplicateSkipped -> {
                                                        android.widget.Toast.makeText(context, "Already bookmarked: ${res.existing.title}", android.widget.Toast.LENGTH_SHORT).show()
                                                    }
                                                    is com.amresalehin.emregallery.pkm.WebClipResult.Failed -> {
                                                        android.widget.Toast.makeText(context, "Clip failed: ${res.message}", android.widget.Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                        }
                                        if (wv != null) {
                                            wv.evaluateJavascript(
                                                com.amresalehin.emregallery.pkm.WebClipperEngine.DOM_MARKDOWN_EXTRACTOR_JS
                                            ) { rawJsResult ->
                                                val decodedJson = runCatching {
                                                    val parsed = org.json.JSONTokener(rawJsResult.orEmpty()).nextValue()
                                                    parsed as? String ?: ""
                                                }.getOrDefault("")
                                                persistClip(com.amresalehin.emregallery.pkm.WebClipperEngine.parseExtractedJson(decodedJson))
                                            }
                                        } else {
                                            persistClip(com.amresalehin.emregallery.pkm.ExtractedWebPage(clipTitle, null, null, null, null, clipUrl))
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("browser_menu_clip_to_vault")
                            )

                            DropdownMenuItem(
                                text = { Text("Share URL") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Share,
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

                            if (browserSettings.readerModeAvailable && currentUrl.isNotBlank()) {
                                DropdownMenuItem(
                                    text = { Text("Simplified view") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.MenuBook,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    },
                                    onClick = {
                                        browserMenuExpanded = false
                                        webViewInstance?.evaluateJavascript(AdBlockEngine.getReaderModeScript(), null)
                                    },
                                    modifier = Modifier.testTag("browser_menu_reader_mode")
                                )
                            }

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
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = "Zoom in",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            HorizontalDivider()

                            DropdownMenuItem(
                                text = { Text("Emre Shields") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Shield,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                onClick = {
                                    browserMenuExpanded = false
                                    showBraveShieldsPanel = true
                                },
                                modifier = Modifier.testTag("browser_menu_brave_shields")
                            )

                            DropdownMenuItem(
                                text = { Text("Browser settings") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Settings,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                onClick = {
                                    browserMenuExpanded = false
                                    browserSettingsInitialRoute = BraveSettingsRoute.MAIN
                                    showBrowserSettings = true
                                },
                                modifier = Modifier.testTag("browser_menu_settings")
                            )

                            if (onClose != null) {
                                DropdownMenuItem(
                                    text = { Text("Close browser") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    },
                                    onClick = {
                                        browserMenuExpanded = false
                                        performBrowserExitCleanup(clearTabs = true)
                                        onClose.invoke()
                                    },
                                    modifier = Modifier.testTag("browser_menu_close_browser")
                                )
                            }
                        }
                    }
                    }
                }
            }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = if (browserSettings.bottomToolbarEnabled) {
                        WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    } else {
                        WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
                    },
                    bottom = if (browserSettings.bottomToolbarEnabled) {
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 68.dp
                    } else {
                        0.dp
                    }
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
                fun createConfiguredWebView(ctx: android.content.Context): WebView {
                    val recoveryUrl = activeBaseUrlRef.get().ifBlank { currentUrl }
                    val recoverySnapshot = browserRecoverySnapshotRef.get()?.takeIf { it.url == recoveryUrl }
                    return WebView(ctx).apply {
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
                                domStorageEnabled = browserSettings.domStorageEnabled
                                databaseEnabled = browserSettings.domStorageEnabled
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
                                setSupportMultipleWindows(true)
                                mixedContentMode = if (browserBlockMixedContent) {
                                    WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                } else {
                                    WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                }
                                userAgentString = if (isDesktopMode) {
                                    resolvedDesktopUserAgent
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
                                if (latestPinchZoomEnabled) {
                                    val wv = view as? WebView
                                    val density = view.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
                                    if (wv != null && wv.scale > density * 1.02f) {
                                        view.parent?.requestDisallowInterceptTouchEvent(true)
                                    }
                                }
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        if (latestBrowserSettings.swipeToRefreshEnabled && view.scrollY == 0 && latestCurrentUrl.isNotBlank() && !latestIsPullRefreshing) {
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
                            CookieManager.getInstance().setAcceptCookie(browserSettings.cookieBlockingMode != BraveCookieBlockingMode.ALL)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, browserSettings.cookieBlockingMode == BraveCookieBlockingMode.DISABLED)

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

                            setDownloadListener { downloadUrl, userAgent, contentDisposition, mimeType, _ ->
                                if (downloadUrl.isNullOrBlank()) return@setDownloadListener
                                val fileName = URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType)
                                val cookieHeader = runCatching {
                                    CookieManager.getInstance().getCookie(downloadUrl)
                                }.getOrNull().orEmpty()
                                val referer = activeBaseUrlRef.get().takeIf {
                                    it.startsWith("http://", true) || it.startsWith("https://", true)
                                }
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
                                    context = context.applicationContext,
                                    item = item,
                                    referer = referer,
                                    stackTitle = pageTitleRef.get().ifBlank { domain.ifBlank { "Browser Download" } },
                                    sourceDomain = domain,
                                    sourceUrl = referer ?: downloadUrl
                                )
                                Toast.makeText(context, "Downloading $fileName…", Toast.LENGTH_SHORT).show()
                            }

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
                                    if (latestSaveHistoryEnabled && !latestBrowserSettings.privateBrowsingOnly && resolvedTitle.isNotBlank()) {
                                        val targetUrl = view?.url
                                            ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
                                            ?: currentUrl
                                        if (targetUrl.startsWith("http://", ignoreCase = true) || targetUrl.startsWith("https://", ignoreCase = true)) {
                                            coroutineScope.launch {
                                                historyManager.updateSiteMetadata(targetUrl, title = resolvedTitle)
                                            }
                                        }
                                    }
                                }

                                override fun onGeolocationPermissionsShowPrompt(
                                    origin: String?,
                                    callback: GeolocationPermissions.Callback?
                                ) {
                                    callback?.invoke(origin, latestBrowserSettings.geolocationEnabled, false)
                                }

                                override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                                    if (icon == null || latestBrowserSettings.privateBrowsingOnly) return
                                    val iconUrl = view?.url?.takeIf {
                                        it.startsWith("http://", ignoreCase = true) ||
                                            it.startsWith("https://", ignoreCase = true)
                                    } ?: activeBaseUrlRef.get()
                                    if (iconUrl.isNotBlank()) {
                                        val copy = runCatching { icon.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                                        if (copy != null) {
                                            coroutineScope.launch(Dispatchers.IO) {
                                                BrowserFaviconCache.saveIcon(context, iconUrl, copy)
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
                                    pendingFileChooserCallback?.onReceiveValue(null)
                                    pendingFileChooserCallback = filePathCallback
                                    val mimeTypes = fileChooserParams?.acceptTypes
                                        ?.mapNotNull { it?.trim()?.takeIf { t -> t.isNotBlank() && t.contains('/') } }
                                        ?.distinct()
                                        ?.toTypedArray()
                                        ?.takeIf { it.isNotEmpty() }
                                        ?: arrayOf("*/*")
                                    return runCatching {
                                        fileChooserLauncher.launch(mimeTypes)
                                        true
                                    }.getOrElse {
                                        pendingFileChooserCallback = null
                                        filePathCallback.onReceiveValue(null)
                                        false
                                    }
                                }

                                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                    if (view == null) {
                                        callback?.onCustomViewHidden()
                                        return
                                    }
                                    fullscreenCustomViewCallback?.onCustomViewHidden()
                                    fullscreenCustomView = view
                                    fullscreenCustomViewCallback = callback
                                }

                                override fun onHideCustomView() {
                                    fullscreenCustomViewCallback?.onCustomViewHidden()
                                    fullscreenCustomViewCallback = null
                                    fullscreenCustomView = null
                                }

                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?
                                ): Boolean {
                                    if (!isUserGesture && latestBrowserSettings.blockPopups) return false
                                    val hitUrl = view?.hitTestResult?.extra?.takeIf {
                                        it.startsWith("http://", ignoreCase = true) ||
                                            it.startsWith("https://", ignoreCase = true)
                                    }
                                    if (!hitUrl.isNullOrBlank()) {
                                        createBrowserTab(hitUrl)
                                        return false
                                    }
                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                    val tempWebView = WebView(ctx).apply {
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                                val target = req?.url?.toString()
                                                if (!target.isNullOrBlank() &&
                                                    (target.startsWith("http://", true) || target.startsWith("https://", true))
                                                ) {
                                                    createBrowserTab(target)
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
                                                latestBrowserSettings.protectedMediaDrmEnabled
                                            PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                                            PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                                                latestBrowserSettings.cameraMicEnabled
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

                                    // Internal browser schemes: apply Brave De-AMP, Query Filter & HTTPS Upgrade
                                    if (lower.startsWith("http://") || lower.startsWith("https://")) {
                                        val cleaned = AdBlockEngine.cleanNavigationUrl(urlString, latestBrowserSettings)
                                        if (lower.startsWith("http://") && cleaned.startsWith("https://", ignoreCase = true)) {
                                            upgradedHttpUrls[cleaned] = urlString
                                        }
                                        if (cleaned != urlString) {
                                            val headers = buildBraveHeaders(latestBrowserSettings)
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
                                    if (latestBrowserSettings.blockExternalApps) {
                                        if (lower.startsWith("intent://") || lower.startsWith("intent:")) {
                                            val fallback = runCatching {
                                                Intent.parseUri(urlString, Intent.URI_INTENT_SCHEME)?.getStringExtra("browser_fallback_url")
                                            }.getOrNull()
                                            if (!fallback.isNullOrBlank() &&
                                                (fallback.startsWith("http://", ignoreCase = true) || fallback.startsWith("https://", ignoreCase = true))
                                            ) {
                                                view?.loadUrl(AdBlockEngine.cleanNavigationUrl(fallback, latestBrowserSettings))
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
                                    pageErrorState = null
                                    view?.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
                                    if (latestJavaScriptEnabled) {
                                        AdBlockEngine.getFingerprintingProtectionScript(
                                            latestBrowserSettings.fingerprintingMode,
                                            latestBrowserSettings.sendDoNotTrack,
                                            latestBrowserSettings.blockWebRtcLeaks
                                        )?.let { fpJs -> view?.evaluateJavascript(fpJs, null) }
                                    }
                                    if (latestJavaScriptEnabled) {
                                        if (latestDesktopMode) {
                                            view?.evaluateJavascript(buildDesktopViewportScript(true), null)
                                        } else if (latestPinchZoomEnabled) {
                                            view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
                                        }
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

                                override fun onPageCommitVisible(view: WebView?, url: String?) {
                                    super.onPageCommitVisible(view, url)
                                    if (latestJavaScriptEnabled) {
                                        if (latestDesktopMode) {
                                            view?.evaluateJavascript(buildDesktopViewportScript(true), null)
                                        } else if (latestPinchZoomEnabled) {
                                            view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
                                        }
                                    }
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    super.doUpdateVisitedHistory(view, url, isReload)
                                    if (latestJavaScriptEnabled && !latestDesktopMode && latestPinchZoomEnabled) {
                                        view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
                                    }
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
                                            if (latestSaveHistoryEnabled && !latestBrowserSettings.privateBrowsingOnly) {
                                                val recordedTitle = view?.title
                                                if (it != lastRecordedHistoryUrl) {
                                                    lastRecordedHistoryUrl = it
                                                    coroutineScope.launch {
                                                        historyManager.recordVisit(it, recordedTitle)
                                                    }
                                                } else if (!recordedTitle.isNullOrBlank()) {
                                                    coroutineScope.launch {
                                                        historyManager.updateSiteMetadata(it, title = recordedTitle)
                                                    }
                                                }
                                                if (latestJavaScriptEnabled) {
                                                    val finishedUrl = it
                                                    view?.evaluateJavascript(
                                                        """(function(){try{var q=function(s){var e=document.querySelector(s);return e&&e.content?e.content.trim():'';};var sn=q('meta[property="og:site_name"]')||q('meta[name="application-name"]')||q('meta[name="apple-mobile-web-app-title"]')||'';var t=(document.title||'').trim();return JSON.stringify({siteName:sn,title:t});}catch(e){return '';}})();"""
                                                    ) { rawResult ->
                                                        val parsed = parseBrowserPageMetadataJson(rawResult)
                                                        if (parsed != null && (parsed.first.isNotBlank() || parsed.second.isNotBlank())) {
                                                            coroutineScope.launch {
                                                                historyManager.updateSiteMetadata(
                                                                    rawUrl = finishedUrl,
                                                                    title = parsed.first.ifBlank { null },
                                                                    siteName = parsed.second.ifBlank { null }
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            // Install dynamic media hooks before the live observer and DOM scan.
                                            view?.evaluateJavascript(MediaCaptureEngine.getDynamicMediaCaptureScript(blobCaptureToken), null)
                                            view?.evaluateJavascript(MediaCaptureEngine.getMutationObserverScript(blobCaptureToken), null)
                                            if (latestJavaScriptEnabled) {
                                                if (latestDesktopMode) {
                                                    view?.evaluateJavascript(buildDesktopViewportScript(true), null)
                                                } else if (latestPinchZoomEnabled) {
                                                    view?.evaluateJavascript(buildMobilePinchZoomViewportScript(true), null)
                                                }
                                            }
                                            if (pageZoomPercent != 100 && latestJavaScriptEnabled) {
                                                view?.evaluateJavascript(buildPageZoomScript(pageZoomPercent), null)
                                            }
                                            if (latestJavaScriptEnabled) {
                                                AdBlockEngine.getFingerprintingProtectionScript(
                                                    latestBrowserSettings.fingerprintingMode,
                                                    latestBrowserSettings.sendDoNotTrack,
                                                    latestBrowserSettings.blockWebRtcLeaks
                                                )?.let { fpJs ->
                                                    view?.evaluateJavascript(fpJs, null)
                                                }
                                                if (latestBrowserSettings.muteSitesByDefault) {
                                                    view?.evaluateJavascript(AdBlockEngine.getMuteMediaScript(), null)
                                                }
                                                if (latestAdBlockingEnabled) {
                                                    AdBlockEngine.getCosmeticHideScript(it)?.let { cosmeticJs ->
                                                        view?.evaluateJavascript(cosmeticJs, null)
                                                    }
                                                    AdBlockEngine.getCosmeticScriptlet(it)?.let { scriptletJs ->
                                                        view?.evaluateJavascript(scriptletJs, null)
                                                    }
                                                }
                                                if (latestBrowserSettings.blockYouTubeDistractions) {
                                                    AdBlockEngine.getYouTubeDistractionsScript(it)?.let { ytJs ->
                                                        view?.evaluateJavascript(ytJs, null)
                                                    }
                                                }
                                                if (latestBrowserSettings.forceEnableZoom) {
                                                    view?.evaluateJavascript(AdBlockEngine.getForceZoomScript(), null)
                                                }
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

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    val failedUrl = error?.url ?: view?.url.orEmpty()
                                    val httpFallback = upgradedHttpUrls.remove(failedUrl)
                                    if (httpFallback != null &&
                                        latestBrowserSettings.httpsUpgradeMode == BraveHttpsUpgradeMode.STANDARD
                                    ) {
                                        AdBlockEngine.recordHttpsUpgradeFallback(httpFallback)
                                        view?.loadUrl(httpFallback)
                                        return
                                    }
                                    if (failedUrl.isNotBlank()) {
                                        pageErrorState = BrowserPageError(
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
                                    val httpFallback = upgradedHttpUrls.remove(failedUrl)
                                    if (httpFallback != null &&
                                        latestBrowserSettings.httpsUpgradeMode == BraveHttpsUpgradeMode.STANDARD
                                    ) {
                                        AdBlockEngine.recordHttpsUpgradeFallback(httpFallback)
                                        view?.loadUrl(httpFallback)
                                        return
                                    }
                                    val desc = error?.description?.toString().orEmpty().ifBlank { "Unable to reach this page." }
                                    if (failedUrl.isNotBlank() && !desc.contains("ERR_ABORTED", ignoreCase = true)) {
                                        pageErrorState = BrowserPageError(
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
                                    tabWebViewPool.entries.removeAll { it.value === crashedView }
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

                                    if (latestAdBlockingEnabled && AdBlockEngine.shouldBlockRequest(request, activeBaseUrlRef.get())) {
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
                                val headers = buildBraveHeaders(latestBrowserSettings)
                                if (headers.isNotEmpty()) loadUrl(recoveryUrl, headers) else loadUrl(recoveryUrl)
                            } else {
                                loadUrl("about:blank")
                            }
                        }
                    }

                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            webViewHostContainer = this
                        }
                    },
                    update = { host ->
                        if (webViewHostContainer !== host) {
                            webViewHostContainer = host
                        }
                    },
                    onRelease = { host ->
                        host.removeAllViews()
                        if (webViewHostContainer === host) {
                            webViewHostContainer = null
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("browser_webview_canvas")
                )

                LaunchedEffect(webViewHostContainer, activeBrowserTabId, webViewGeneration) {
                    val host = webViewHostContainer ?: return@LaunchedEffect
                    val existing = tabWebViewPool[activeBrowserTabId]?.takeUnless { destroyedWebViews.contains(it) }
                    val targetView = existing ?: createConfiguredWebView(host.context).also { created ->
                        tabWebViewPool[activeBrowserTabId] = created
                        evictExcessPooledWebViews(keepTabId = activeBrowserTabId)
                    }
                    if (host.childCount != 1 || host.getChildAt(0) !== targetView) {
                        (targetView.parent as? android.view.ViewGroup)?.removeView(targetView)
                        host.removeAllViews()
                        host.addView(
                            targetView,
                            FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                    webViewInstance = targetView
                    applyWebViewSettings(targetView, latestBrowserSettings, isDesktopMode)
                    if (isActive && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        runCatching { targetView.onResume() }
                    }
                    canGoBack = targetView.canGoBack()
                    canGoForward = targetView.canGoForward()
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
                                    imageVector = Icons.Outlined.Refresh,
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
                                Icons.Outlined.Refresh,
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
                                Icon(Icons.Outlined.Refresh, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Retry page")
                            }
                        }
                    }
                }

                pageErrorState?.let { err ->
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
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = if (err.isSslError) Icons.Outlined.Lock else Icons.Default.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = err.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = err.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (canGoBack) {
                                    OutlinedButton(onClick = {
                                        pageErrorState = null
                                        webViewInstance?.goBack()
                                    }) {
                                        Text("Go back")
                                    }
                                }
                                Button(onClick = {
                                    pageErrorState = null
                                    webViewInstance?.reload()
                                }) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry")
                                }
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
                        onRemoveHistorySite = { site ->
                            coroutineScope.launch { historyManager.removeHistorySite(site.url) }
                        },
                        showShortcuts = browserShowShortcuts,
                        showRecentlyVisited = browserShowRecentlyVisited,
                        showBraveStats = browserSettings.showBraveStatsOnNtp,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface)
                            .testTag("browser_empty_home_page")
                    )
                }
            }
            }
        }

        if (isAddressBarFocused && browserSettings.searchSuggestionsEnabled && addressInputState.value.isNotBlank()) {
            val query = addressInputState.value.trim()
            val suggestions = remember(query, savedSites, allHistorySites) {
                val lower = query.lowercase()
                (savedSites + allHistorySites)
                    .distinctBy { BrowserSiteLabelResolver.normalizeUrlKey(it.url) }
                    .filter { site ->
                        site.url.contains(lower, ignoreCase = true) ||
                            site.title.contains(lower, ignoreCase = true) ||
                            site.domain.contains(lower, ignoreCase = true)
                    }
                    .take(5)
            }
            if (suggestions.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 10.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .align(if (isBottomToolbar) Alignment.BottomCenter else Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(
                            horizontal = 16.dp,
                            vertical = if (isBottomToolbar) 72.dp else 0.dp
                        )
                        .then(
                            if (isBottomToolbar) {
                                Modifier.navigationBarsPadding()
                            } else {
                                Modifier.statusBarsPadding().padding(top = 68.dp)
                            }
                        )
                        .zIndex(6f)
                        .testTag("browser_autocomplete_suggestions")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        suggestions.forEachIndexed { idx, site ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { navigateToUrl(site.url) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Language,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = BrowserSiteLabelResolver.resolveRecentTitle(site),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = site.url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (idx < suggestions.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                            }
                        }
                    }
                }
            }
        }

        fullscreenCustomView?.let { customView ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black)
                    .zIndex(20f)
            ) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (customView.parent as? android.view.ViewGroup)?.removeView(customView)
                            addView(
                                customView,
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    onRelease = { host -> host.removeAllViews() },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (showTabSwitcher) {
            ModalBottomSheet(
                onDismissRequest = { showTabSwitcher = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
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
                            Icon(Icons.Outlined.Close, contentDescription = "Close tabs overview")
                        }
                    }

                    FilledTonalButton(
                        onClick = { createBrowserTab() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .testTag("browser_new_tab_button")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null)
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
                                                Icons.Outlined.Close,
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

        if (showBraveShieldsPanel) {
            val shieldsStats by AdBlockEngine.stats.collectAsState()
            BraveShieldsPanelDialog(
                currentUrl = currentUrl,
                settings = browserSettings,
                stats = shieldsStats,
                onToggleSiteShields = { host, shieldsUp ->
                    coroutineScope.launch {
                        downloaderPreferences.setBraveShieldsEnabledForHost(host, shieldsUp)
                    }
                },
                onBlockingModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setBraveShieldsBlockingMode(mode) }
                },
                onJavaScriptChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserJavaScriptEnabled(enabled) }
                },
                onFingerprintingModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setBraveFingerprintingMode(mode) }
                },
                onCookieModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setBraveCookieBlockingMode(mode) }
                },
                onOpenGlobalShieldsSettings = {
                    browserSettingsInitialRoute = BraveSettingsRoute.SHIELDS_AND_PRIVACY
                    showBrowserSettings = true
                },
                onDismiss = { showBraveShieldsPanel = false }
            )
        }

        if (showBrowserSettings) {
            val shieldsStats by AdBlockEngine.stats.collectAsState()
            BraveBrowserSettingsScreen(
                isVisible = isActive,
                settings = browserSettings,
                downloadsSettings = downloadsSettingsSnapshot,
                stats = shieldsStats,
                initialRoute = browserSettingsInitialRoute,
                onSearchEngineChange = { engine ->
                    coroutineScope.launch { downloaderPreferences.setSearchEngine(engine) }
                },
                onPrivateSearchEngineChange = { engine ->
                    coroutineScope.launch { downloaderPreferences.setBravePrivateSearchEngine(engine) }
                },
                onSearchSuggestionsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveSearchSuggestionsEnabled(enabled) }
                },
                onShieldsBlockingModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setBraveShieldsBlockingMode(mode) }
                },
                onHttpsUpgradeModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setBraveHttpsUpgradeMode(mode) }
                },
                onCookieBlockingModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setBraveCookieBlockingMode(mode) }
                },
                onFingerprintingModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setBraveFingerprintingMode(mode) }
                },
                onCosmeticFilteringChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveCosmeticFilteringEnabled(enabled) }
                },
                onBlockCookieConsentNoticesChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBlockCookieConsentNotices(enabled) }
                },
                onBlockSocialTrackersChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBlockSocialTrackers(enabled) }
                },
                onBlockSwitchToAppNoticesChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBlockSwitchToAppNotices(enabled) }
                },
                onBlockTrackingParamsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBlockTrackingParams(enabled) }
                },
                onDeAmpChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveDeAmpEnabled(enabled) }
                },
                onBlockWebRtcLeaksChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBlockWebRtcLeaks(enabled) }
                },
                onPrivateBrowsingOnlyChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBravePrivateBrowsingOnly(enabled) }
                },
                onSendDoNotTrackChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveSendDoNotTrack(enabled) }
                },
                onForgetSiteDataOnCloseChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveForgetSiteDataOnClose(enabled) }
                },
                onClearDataOnExitChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveClearDataOnExit(enabled) }
                },
                onSaveHistoryChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserSaveHistory(enabled) }
                },
                onSafeBrowsingChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserSafeBrowsingEnabled(enabled) }
                },
                onRemoveDisabledHost = { host ->
                    coroutineScope.launch { downloaderPreferences.setBraveShieldsEnabledForHost(host, true) }
                },
                onClearDisabledHosts = {
                    coroutineScope.launch { downloaderPreferences.clearBraveDisabledShieldsHosts() }
                },
                onEnabledFilterListsChange = { lists ->
                    coroutineScope.launch {
                        downloaderPreferences.setBraveEnabledFilterLists(lists)
                        withContext(Dispatchers.IO) {
                            AdBlockEngine.rebuildEngine(context, lists, latestBrowserSettings.customFilterRules)
                        }
                    }
                },
                onSaveAndRebuildCustomFilters = { lists, customRules ->
                    coroutineScope.launch {
                        downloaderPreferences.setBraveEnabledFilterLists(lists)
                        downloaderPreferences.setBraveCustomFilterRules(customRules)
                        val count = withContext(Dispatchers.IO) {
                            AdBlockEngine.rebuildEngine(context, lists, customRules)
                        }
                        Toast.makeText(
                            context,
                            if (count > 0) "Compiled $count Emre filter rules" else "Filter settings saved",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onHomepageSave = { url ->
                    coroutineScope.launch { downloaderPreferences.setBrowserHomepageUrl(url) }
                },
                onShowBraveStatsOnNtpChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveShowStatsOnNtp(enabled) }
                },
                onShowShortcutsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserShowShortcuts(enabled) }
                },
                onShowRecentlyVisitedChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserShowRecentlyVisited(enabled) }
                },
                onCloseTabsOnExitChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveCloseTabsOnExit(enabled) }
                },
                onEnableTabGroupsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveEnableTabGroups(enabled) }
                },
                onAllowAutoplayChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserAllowAutoplay(enabled) }
                },
                onBackgroundPlayChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBackgroundPlayEnabled(enabled) }
                },
                onBlockYouTubeDistractionsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBlockYouTubeDistractions(enabled) }
                },
                onProtectedMediaDrmChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveProtectedMediaDrmEnabled(enabled) }
                },
                onBottomToolbarChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBottomToolbarEnabled(enabled) }
                },
                onShowHomeButtonChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveShowHomeButton(enabled) }
                },
                onAlwaysShowFullUrlsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveAlwaysShowFullUrls(enabled) }
                },
                onDesktopSiteByDefaultChange = { enabled ->
                    isDesktopMode = enabled
                    coroutineScope.launch { downloaderPreferences.setBrowserDesktopSiteByDefault(enabled) }
                },
                onShowShieldsIconChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveShowShieldsIconInToolbar(enabled) }
                },
                onSwipeToRefreshChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveSwipeToRefreshEnabled(enabled) }
                },
                onDarkenWebsitesChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserDarkenWebsites(enabled) }
                },
                onTextZoomChange = { zoom ->
                    coroutineScope.launch { downloaderPreferences.setBrowserTextZoom(zoom) }
                },
                onPinchZoomChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserPinchZoomEnabled(enabled) }
                },
                onForceEnableZoomChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveForceEnableZoom(enabled) }
                },
                onReaderModeAvailableChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveReaderModeAvailable(enabled) }
                },
                onVideoQualityCapChange = { quality ->
                    coroutineScope.launch { downloaderPreferences.setVideoQualityCap(quality) }
                },
                onAudioOnlyModeChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setAudioOnlyMode(enabled) }
                },
                onSubfolderModeChange = { mode ->
                    coroutineScope.launch { downloaderPreferences.setSubfolderMode(mode) }
                },
                onWifiOnlyDownloadsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setWifiOnlyDownloads(enabled) }
                },
                onMaxConcurrentDownloadsChange = { count ->
                    coroutineScope.launch { downloaderPreferences.setMaxConcurrentDownloads(count) }
                },
                onJavaScriptChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserJavaScriptEnabled(enabled) }
                },
                onLoadImagesChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserLoadImages(enabled) }
                },
                onBlockPopupsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserBlockPopups(enabled) }
                },
                onBlockMixedContentChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBrowserBlockMixedContent(enabled) }
                },
                onMuteSitesByDefaultChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveMuteSitesByDefault(enabled) }
                },
                onBlockExternalAppsChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveBlockExternalApps(enabled) }
                },
                onGeolocationChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveGeolocationEnabled(enabled) }
                },
                onCameraMicChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveCameraMicEnabled(enabled) }
                },
                onDomStorageChange = { enabled ->
                    coroutineScope.launch { downloaderPreferences.setBraveDomStorageEnabled(enabled) }
                },
                onPreferredLanguageChange = { lang ->
                    coroutineScope.launch { downloaderPreferences.setBravePreferredLanguage(lang) }
                },
                onClearBrowsingData = { selection ->
                    if (selection.clearHistory) {
                        coroutineScope.launch {
                            historyManager.clearHistory()
                            com.amresalehin.emregallery.data.StorageSyncEvents.notifyStorageChanged()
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
                        com.amresalehin.emregallery.data.OkHttpDownloader.sharedCookieJar.clearSession()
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
                },
                onRebuildFilterEngine = {
                    coroutineScope.launch {
                        val count = withContext(Dispatchers.IO) {
                            AdBlockEngine.rebuildEngine(
                                context,
                                latestBrowserSettings.enabledFilterLists,
                                latestBrowserSettings.customFilterRules
                            )
                        }
                        Toast.makeText(
                            context,
                            if (count > 0) "Rebuilt Emre engine ($count rules)" else "Filter engine refreshed",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onResetAllSettings = {
                    coroutineScope.launch {
                        downloaderPreferences.resetBrowserSettingsToDefaults()
                        isDesktopMode = false
                        withContext(Dispatchers.IO) {
                            AdBlockEngine.rebuildEngine(
                                context,
                                DownloaderPreferencesManager.DEFAULT_BRAVE_FILTER_LISTS,
                                ""
                            )
                        }
                        Toast.makeText(context, "Browser settings reset to defaults", Toast.LENGTH_SHORT).show()
                    }
                },
                onBack = { showBrowserSettings = false },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Builds the same host-based favicon URL used by the downloader's recent-site list.
 * Invalid or empty hosts return an empty URL so the UI can render its text fallback.
 */
fun browserFaviconUrl(domain: String): String {
    val host = domain.trim().lowercase().removePrefix("www.")
    if (host.isBlank() || host.any { it.isWhitespace() || it in "/?#@" }) return ""
    return "https://$host/favicon.ico"
}

/**
 * Parses the JSON string returned by WebView.evaluateJavascript for page title and og:site_name.
 * Returns Pair(pageTitle, siteName) or null if empty/invalid.
 */
private fun parseBrowserPageMetadataJson(rawJsResult: String?): Pair<String, String>? {
    if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return null
    return runCatching {
        val unquoted = if (rawJsResult.startsWith("\"") && rawJsResult.endsWith("\"")) {
            org.json.JSONTokener(rawJsResult).nextValue() as? String ?: return null
        } else {
            rawJsResult
        }
        if (unquoted.isBlank()) return null
        val obj = JSONObject(unquoted)
        val title = obj.optString("title", "").trim()
        val siteName = obj.optString("siteName", "").trim()
        title to siteName
    }.getOrNull()
}

private fun formatRelativeVisitTime(lastVisitedMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
    if (lastVisitedMillis <= 0L) return ""
    val diffMs = (nowMillis - lastVisitedMillis).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        minutes < 1L -> "Just now"
        minutes < 60L -> "${minutes}m ago"
        hours < 24L -> "${hours}h ago"
        days == 1L -> "Yesterday"
        days < 7L -> "${days}d ago"
        else -> "${days / 7L}w ago"
    }
}

/**
 * Shared browser-home favicon renderer. The site's clean brand initial stays visible
 * while the remote icon loads and remains as a fallback if the favicon request fails.
 */
@Composable
private fun BrowserHomeFavicon(
    site: BrowserSite,
    modifier: Modifier = Modifier,
    iconPadding: Dp = 8.dp
) {
    val context = LocalContext.current
    val cachedIconFile = remember(site.domain) {
        BrowserFaviconCache.getCachedIconFile(context, site.domain)
    }
    val brandLabel = remember(site.siteName, site.title, site.domain) {
        BrowserSiteLabelResolver.resolveShortcutLabel(site)
    }
    var faviconLoaded by remember(cachedIconFile) { mutableStateOf(false) }
    var faviconFailed by remember(cachedIconFile) { mutableStateOf(cachedIconFile == null) }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        if (!faviconLoaded || faviconFailed) {
            Text(
                text = brandLabel.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "W",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
        if (cachedIconFile != null && !faviconFailed) {
            AsyncImage(
                model = remember(cachedIconFile, context) {
                    ImageRequest.Builder(context)
                        .data(cachedIconFile)
                        .crossfade(true)
                        .listener(
                            onSuccess = { _, _ -> faviconLoaded = true },
                            onError = { _, _ ->
                                faviconLoaded = false
                                faviconFailed = true
                            }
                        )
                        .build()
                },
                contentDescription = "$brandLabel favicon",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(iconPadding),
                contentScale = ContentScale.Fit
            )
        }
    }
}

/**
 * Standard 4-column responsive shortcut tile grid (matching Chrome/Brave/Safari Android NTP).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserShortcutGrid(
    sites: List<BrowserSite>,
    tagPrefix: String,
    longClickLabel: String,
    onNavigate: (String) -> Unit,
    onLongClick: (BrowserSite) -> Unit
) {
    val rows = remember(sites) { sites.chunked(4) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        rows.forEach { rowSites ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowSites.forEach { site ->
                    val shortLabel = remember(site.siteName, site.title, site.domain) {
                        BrowserSiteLabelResolver.resolveShortcutLabel(site)
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .combinedClickable(
                                onClick = { onNavigate(site.url) },
                                onLongClick = { onLongClick(site) },
                                onLongClickLabel = longClickLabel
                            )
                            .padding(vertical = 2.dp)
                            .testTag("${tagPrefix}${site.domain}")
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier.size(52.dp)
                        ) {
                            BrowserHomeFavicon(
                                site = site,
                                modifier = Modifier.fillMaxSize(),
                                iconPadding = 11.dp
                            )
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(
                            text = shortLabel,
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 15.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                repeat(4 - rowSites.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Browser home content. The fixed toolbar above this page is the single URL/search field.
 * Each site is assigned to one home section only: saved, then frequent shortcuts, then recent.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserEmptyHomePage(
    onNavigate: (String) -> Unit,
    onRemoveSavedSite: (BrowserSite) -> Unit = {},
    onRemoveHistorySite: (BrowserSite) -> Unit = {},
    showShortcuts: Boolean = true,
    showRecentlyVisited: Boolean = true,
    showBraveStats: Boolean = true,
    braveBlockedCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val historyManager = remember { BrowserHistoryManager(context) }
    val allHistorySites by historyManager.allSites.collectAsState(initial = emptyList())
    val savedSites by historyManager.savedSites.collectAsState(initial = emptyList())
    var savedSitePendingRemoval by remember { mutableStateOf<BrowserSite?>(null) }
    var historySitePendingRemoval by remember { mutableStateOf<BrowserSite?>(null) }
    var showAllSaved by remember { mutableStateOf(false) }

    val liveBlockedCount = if (showBraveStats) {
        val stats by AdBlockEngine.stats.collectAsState()
        stats.totalBlocked
    } else {
        braveBlockedCount
    }
    val savedUrlKeys = remember(savedSites) {
        savedSites.mapTo(HashSet()) { BrowserSiteLabelResolver.normalizeUrlKey(it.url) }
    }
    val savedDomains = remember(savedSites) {
        savedSites.mapTo(HashSet()) { BrowserSiteLabelResolver.normalizeDomain(it.domain) }
    }
    val shortcutSites = remember(allHistorySites, savedDomains, showShortcuts) {
        if (showShortcuts) {
            allHistorySites
                .groupBy { BrowserSiteLabelResolver.normalizeDomain(it.domain) }
                .filterKeys { it.isNotBlank() && it !in savedDomains }
                .values
                .map { group ->
                    val latest = group.maxBy { it.lastVisitedMillis }
                    latest.copy(visitCount = group.sumOf { it.visitCount })
                }
                .sortedWith(
                    compareByDescending<BrowserSite> { it.visitCount }
                        .thenByDescending { it.lastVisitedMillis }
                )
                .take(8)
        } else {
            emptyList()
        }
    }
    val shortcutUrlKeys = remember(shortcutSites) {
        shortcutSites.mapTo(HashSet()) { BrowserSiteLabelResolver.normalizeUrlKey(it.url) }
    }
    val recentSites = remember(allHistorySites, savedUrlKeys, shortcutUrlKeys, showShortcuts, showRecentlyVisited) {
        if (showRecentlyVisited) {
            allHistorySites
                .asSequence()
                .filterNot { BrowserSiteLabelResolver.normalizeUrlKey(it.url) in savedUrlKeys }
                .filterNot { showShortcuts && BrowserSiteLabelResolver.normalizeUrlKey(it.url) in shortcutUrlKeys }
                .sortedByDescending { it.lastVisitedMillis }
                .take(12)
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
        verticalArrangement = Arrangement.spacedBy(24.dp),
        horizontalAlignment = Alignment.Start
    ) {
        if (showBraveStats) {
            val estDataSavedKb = liveBlockedCount * 38
            val dataSavedLabel = if (estDataSavedKb >= 1024) {
                String.format(java.util.Locale.US, "%.1f MB", estDataSavedKb / 1024f)
            } else {
                "$estDataSavedKb KB"
            }
            val timeSavedSec = (liveBlockedCount * 50) / 1000
            val timeSavedLabel = if (timeSavedSec >= 60) "${timeSavedSec / 60}m" else "${timeSavedSec}s"
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("brave_ntp_stats_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = "$liveBlockedCount",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Trackers & ads",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = dataSavedLabel,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Est. data saved",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = timeSavedLabel,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Est. time saved",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (shortcutSites.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Shortcuts",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = shortcutSites.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                BrowserShortcutGrid(
                    sites = shortcutSites,
                    tagPrefix = "browser_shortcut_",
                    longClickLabel = "Remove shortcut",
                    onNavigate = onNavigate,
                    onLongClick = { historySitePendingRemoval = it }
                )
            }
        }

        if (savedSites.isNotEmpty()) {
            val visibleSavedSites = remember(savedSites, showAllSaved) {
                if (showAllSaved || savedSites.size <= 8) savedSites else savedSites.take(8)
            }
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
                        text = "Saved",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (savedSites.size > 8) {
                        Text(
                            text = if (showAllSaved) "Show less" else "Show all (${savedSites.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clickable { showAllSaved = !showAllSaved }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    } else {
                        Text(
                            text = savedSites.size.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                BrowserShortcutGrid(
                    sites = visibleSavedSites,
                    tagPrefix = "browser_saved_site_",
                    longClickLabel = "Remove saved site",
                    onNavigate = onNavigate,
                    onLongClick = { savedSitePendingRemoval = it }
                )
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
                        text = "Recently visited",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = recentSites.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        recentSites.forEachIndexed { index, site ->
                            val recentTitle = remember(site.title, site.siteName, site.domain) {
                                BrowserSiteLabelResolver.resolveRecentTitle(site)
                            }
                            val hostLabel = remember(site.domain) {
                                BrowserSiteLabelResolver.normalizeDomain(site.domain).ifBlank { site.domain }
                            }
                            val relativeTime = remember(site.lastVisitedMillis) {
                                formatRelativeVisitTime(site.lastVisitedMillis)
                            }
                            val subtitle = if (relativeTime.isNotBlank()) {
                                "$hostLabel · $relativeTime"
                            } else {
                                hostLabel
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 60.dp)
                                    .combinedClickable(
                                        onClick = { onNavigate(site.url) },
                                        onLongClick = { historySitePendingRemoval = site },
                                        onLongClickLabel = "Remove from history"
                                    )
                                    .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)
                                    .testTag("browser_recent_site_$index"),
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
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = recentTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveHistorySite(site) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Remove from recently visited",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            if (index < recentSites.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 64.dp, end = 14.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
                                )
                            }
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

    savedSitePendingRemoval?.let { site ->
        val label = BrowserSiteLabelResolver.resolveShortcutLabel(site)
        AlertDialog(
            onDismissRequest = { savedSitePendingRemoval = null },
            title = { Text("Remove saved site?") },
            text = {
                Text(
                    "Remove $label from Saved? This will not delete its browsing history."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveSavedSite(site)
                        savedSitePendingRemoval = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { savedSitePendingRemoval = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    historySitePendingRemoval?.let { site ->
        val label = BrowserSiteLabelResolver.resolveShortcutLabel(site)
        AlertDialog(
            onDismissRequest = { historySitePendingRemoval = null },
            title = { Text("Remove shortcut?") },
            text = {
                Text("Remove $label from your browser home page history?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveHistorySite(site)
                        historySitePendingRemoval = null
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { historySitePendingRemoval = null }) {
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
    alwaysShowFullUrls: Boolean = false,
    onFocusChanged: (Boolean) -> Unit,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val addressInput = addressInputState.value
    val displayedAddress = remember(addressInput, isAddressBarFocused, alwaysShowFullUrls) {
        if (isAddressBarFocused || alwaysShowFullUrls || addressInput.isBlank()) {
            addressInput
        } else {
            AdBlockEngine.normalizeHost(addressInput).ifBlank { addressInput }
        }
    }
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
                value = displayedAddress,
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
                    imageVector = Icons.Outlined.Close,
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
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = "Go",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
