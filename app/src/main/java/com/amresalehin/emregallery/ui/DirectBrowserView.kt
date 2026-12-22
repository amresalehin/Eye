package com.amresalehin.emregallery.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amresalehin.emregallery.data.AdBlockEngine
import com.amresalehin.emregallery.data.BrowserHistoryManager
import com.amresalehin.emregallery.data.BrowserSiteLabelResolver
import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.ScrapedMediaItem
import com.amresalehin.emregallery.data.preferences.BrowserSettingsSnapshot
import com.amresalehin.emregallery.data.preferences.DownloaderPreferencesManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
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
    val lifecycleOwner = LocalLifecycleOwner.current
    // Give WebView's initial about:blank frame the active theme color before first draw.
    val browserSurfaceColor = MaterialTheme.colorScheme.surface.toArgb()

    val downloaderPreferences = remember(context) { DownloaderPreferencesManager(context) }
    val historyManager = remember(context) { BrowserHistoryManager(context) }
    val resolvedDesktopUserAgent = remember(context) { buildDesktopUserAgent(context) }
    val initialBrowserSettings = remember(context) {
        BrowserSettingsSnapshot(
            searchEngine = DownloaderPreferencesManager.getSearchEngineSync(context),
            desktopSiteByDefault = DownloaderPreferencesManager.getBrowserDesktopSiteByDefaultSync(context),
            homepageUrl = DownloaderPreferencesManager.getBrowserHomepageUrlSync(context)
        )
    }
    val browserSettings by downloaderPreferences.browserSettings.collectAsState(initial = initialBrowserSettings)

    val state = rememberDirectBrowserState(
        context = context,
        focusManager = focusManager,
        initialUrl = initialUrl,
        navigationRequestId = navigationRequestId,
        downloaderPreferences = downloaderPreferences,
        historyManager = historyManager,
        initialSettings = browserSettings,
        resolvedDesktopUserAgent = resolvedDesktopUserAgent
    )

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val callback = state.pendingFileChooserCallback
        state.pendingFileChooserCallback = null
        callback?.onReceiveValue(if (uris.isNullOrEmpty()) null else uris.toTypedArray())
    }

    // Keep state holder synchronized with latest composition inputs and callbacks.
    state.browserSettings = browserSettings
    state.browserSurfaceColor = browserSurfaceColor
    state.onUrlChange = onUrlChange
    state.onPageTitleChanged = onPageTitleChanged
    state.onBatchExtracted = onBatchExtracted
    state.launchFileChooser = { mimeTypes -> fileChooserLauncher.launch(mimeTypes) }

    val pullDensity = LocalDensity.current
    val pullThresholdPx = remember(pullDensity) { with(pullDensity) { 72.dp.toPx() } }
    val pullMaxPx = remember(pullDensity) { with(pullDensity) { 128.dp.toPx() } }

    LaunchedEffect(downloaderPreferences) {
        downloaderPreferences.migrateBrowserJavaScriptDefaultOnce()
    }
    LaunchedEffect(browserSettings) {
        AdBlockEngine.updateConfig(browserSettings)
    }
    LaunchedEffect(browserSettings.desktopSiteByDefault) {
        state.isDesktopMode = browserSettings.desktopSiteByDefault
    }
    LaunchedEffect(state.browserTabs) {
        state.syncPersistedTabs()
    }
    LaunchedEffect(state.isPullRefreshing, state.isLoading) {
        if (state.isPullRefreshing && !state.isLoading) {
            delay(350L)
            if (!state.isLoading) {
                state.isPullRefreshing = false
                state.pullToRefreshOffsetPx = 0f
            }
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        state.browserToolbarFirstFrameReady = true
    }
    // Batch-process intercepted network & MutationObserver media off Chromium's IO/JS threads.
    LaunchedEffect(state) {
        state.runMediaCandidateBatchLoop()
    }
    LaunchedEffect(initialUrl, navigationRequestId) {
        val requested = initialUrl.trim()
        if (requested.isBlank()) return@LaunchedEffect
        val formatted = MediaClassifier.formatQueryOrUrl(requested, state.browserSettings.searchEngine)
        if (navigationRequestId != state.lastHandledNavigationRequestId) {
            state.lastHandledNavigationRequestId = navigationRequestId
            // An incoming URL is a distinct browsing session, not a replacement for the
            // page the user already has open.
            state.createBrowserTab(formatted)
        } else if (formatted != state.currentUrl) {
            state.navigateToUrl(requested)
        }
    }

    // Keep the retained browser's page state, but pause its own processing while hidden or backgrounded.
    // Do not use pauseTimers(): that API affects every WebView in the process, including extractors.
    DisposableEffect(lifecycleOwner, state.webViewInstance, isActive, browserSettings.backgroundPlayEnabled) {
        val activeView = state.webViewInstance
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
            onDispose { lifecycle.removeObserver(observer) }
        }
    }

    DisposableEffect(state) {
        onDispose { state.disposeAll() }
    }

    val reloadRequiringSettingsKey = buildReloadRequiringSettingsKey(browserSettings, state.isDesktopMode)
    val liveApplicableSettingsKey = buildLiveApplicableSettingsKey(browserSurfaceColor, browserSettings)

    LaunchedEffect(state.webViewInstance, liveApplicableSettingsKey, reloadRequiringSettingsKey) {
        val activeWebView = state.webViewInstance ?: return@LaunchedEffect
        state.applySettingsToWebView(activeWebView, state.isDesktopMode)
        if (state.browserSettings.javaScriptEnabled && state.currentUrl.isNotBlank()) {
            if (state.browserSettings.muteSitesByDefault) {
                activeWebView.evaluateJavascript(AdBlockEngine.getMuteMediaScript(), null)
            }
            if (state.browserSettings.forceEnableZoom) {
                activeWebView.evaluateJavascript(AdBlockEngine.getForceZoomScript(), null)
            }
            if (state.browserSettings.blockYouTubeDistractions) {
                AdBlockEngine.getYouTubeDistractionsScript(state.currentUrl)?.let {
                    activeWebView.evaluateJavascript(it, null)
                }
            }
        }
    }

    LaunchedEffect(state.webViewInstance, reloadRequiringSettingsKey) {
        val activeWebView = state.webViewInstance ?: return@LaunchedEffect
        val previousSettings = state.lastAppliedReloadSettings
        state.lastAppliedReloadSettings = reloadRequiringSettingsKey
        if (previousSettings != null &&
            previousSettings != reloadRequiringSettingsKey &&
            state.currentUrl.isNotBlank()
        ) {
            state.applySettingsToWebView(activeWebView, state.isDesktopMode)
            activeWebView.setInitialScale(0)
            val activeUrl = activeWebView.url?.takeIf { it.isHttpOrHttpsUrl() } ?: state.currentUrl
            val targetUrl = rewriteUrlForDesktopMode(activeUrl, state.isDesktopMode)
            val headers = buildBraveHeaders(state.browserSettings)
            if (targetUrl != activeUrl) {
                if (headers.isNotEmpty()) activeWebView.loadUrl(targetUrl, headers) else activeWebView.loadUrl(targetUrl)
            } else {
                activeWebView.reload()
            }
        }
    }

    // Intercept back button for fullscreen video, settings, or WebView history.
    BackHandler(
        enabled = isActive && (
            state.fullscreenCustomView != null ||
                state.showBrowserSettings ||
                (state.canGoBack && !state.isAddressBarFocused)
            )
    ) {
        when {
            state.fullscreenCustomView != null -> {
                state.fullscreenCustomViewCallback?.onCustomViewHidden()
                state.fullscreenCustomViewCallback = null
                state.fullscreenCustomView = null
            }
            state.showBrowserSettings -> state.showBrowserSettings = false
            else -> state.webViewInstance?.goBack()
        }
    }

    val savedSites by historyManager.savedSites.collectAsState(initial = emptyList())
    val allHistorySites by historyManager.allSites.collectAsState(initial = emptyList())
    val currentUrlKey = remember(state.currentUrl) { BrowserSiteLabelResolver.normalizeUrlKey(state.currentUrl) }
    val currentSiteIsSaved = remember(savedSites, currentUrlKey) {
        currentUrlKey.isNotBlank() && savedSites.any {
            BrowserSiteLabelResolver.normalizeUrlKey(it.url) == currentUrlKey
        }
    }
    val configuredHomeUrl = remember(browserSettings.homepageUrl, browserSettings.searchEngine) {
        browserSettings.homepageUrl.trim().takeIf { it.isNotBlank() }?.let {
            MediaClassifier.formatQueryOrUrl(it, browserSettings.searchEngine)
        }.orEmpty()
    }
    val isBrowserHomePage = state.currentUrl.isBlank() ||
        (configuredHomeUrl.isNotBlank() && state.currentUrl.equals(configuredHomeUrl, ignoreCase = true))
    val isBottomToolbar = browserSettings.bottomToolbarEnabled

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .testTag("direct_browser_view")
    ) {
        BrowserToolbar(
            state = state,
            browserSettings = browserSettings,
            isBrowserHomePage = isBrowserHomePage,
            currentSiteIsSaved = currentSiteIsSaved,
            discoveredCount = discoveredCount,
            onClose = onClose,
            onOpenSidePanel = onOpenSidePanel,
            onSwitchToMediaTab = onSwitchToMediaTab,
            onAddressBarFocusChanged = onAddressBarFocusChanged,
            modifier = Modifier.align(if (isBottomToolbar) Alignment.BottomCenter else Alignment.TopCenter)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = if (isBottomToolbar) {
                        WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    } else {
                        WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
                    },
                    bottom = if (isBottomToolbar) {
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 68.dp
                    } else {
                        0.dp
                    }
                )
        ) {
            if (state.browserToolbarFirstFrameReady) {
                BrowserLoadingProgressBar(
                    isLoading = state.isLoading,
                    progressState = state.loadingProgressState
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                state.webViewHostContainer = this
                            }
                        },
                        update = { host ->
                            if (state.webViewHostContainer !== host) {
                                state.webViewHostContainer = host
                            }
                        },
                        onRelease = { host ->
                            host.removeAllViews()
                            if (state.webViewHostContainer === host) {
                                state.webViewHostContainer = null
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("browser_webview_canvas")
                    )

                    LaunchedEffect(state.webViewHostContainer, state.activeBrowserTabId, state.webViewGeneration) {
                        val host = state.webViewHostContainer ?: return@LaunchedEffect
                        val existing = state.tabWebViewPool[state.activeBrowserTabId]
                            ?.takeUnless { state.destroyedWebViews.contains(it) }
                        val targetView = existing ?: createConfiguredBrowserWebView(
                            ctx = host.context,
                            state = state,
                            pullThresholdPx = pullThresholdPx,
                            pullMaxPx = pullMaxPx
                        ).also { created ->
                            state.tabWebViewPool[state.activeBrowserTabId] = created
                            state.evictExcessPooledWebViews(keepTabId = state.activeBrowserTabId)
                        }
                        if (host.childCount != 1 || host.getChildAt(0) !== targetView) {
                            (targetView.parent as? ViewGroup)?.removeView(targetView)
                            host.removeAllViews()
                            host.addView(
                                targetView,
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                        state.webViewInstance = targetView
                        state.applySettingsToWebView(targetView, state.isDesktopMode)
                        if (isActive && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            runCatching { targetView.onResume() }
                        }
                        state.canGoBack = targetView.canGoBack()
                        state.canGoForward = targetView.canGoForward()
                    }

                    BrowserPullToRefreshIndicator(
                        pullToRefreshOffsetPx = state.pullToRefreshOffsetPx,
                        isPullRefreshing = state.isPullRefreshing,
                        pullThresholdPx = pullThresholdPx,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )

                    val recoveryMessage = state.rendererRecoveryMessage
                    if (state.rendererCrashAttempts > 1 && recoveryMessage != null) {
                        BrowserRendererCrashCard(
                            recoveryMessage = recoveryMessage,
                            onRetry = { state.retryAfterRendererCrash() },
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    state.pageErrorState?.let { err ->
                        BrowserPageErrorCard(
                            error = err,
                            canGoBack = state.canGoBack,
                            onGoBack = {
                                state.pageErrorState = null
                                state.webViewInstance?.goBack()
                            },
                            onRetry = {
                                state.pageErrorState = null
                                state.webViewInstance?.reload()
                            },
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    if (state.currentUrl.isBlank()) {
                        BrowserEmptyHomePage(
                            onNavigate = { target -> state.navigateToUrl(target) },
                            onRemoveSavedSite = { site ->
                                state.coroutineScope.launch { historyManager.removeSavedSite(site.url) }
                            },
                            onRemoveHistorySite = { site ->
                                state.coroutineScope.launch { historyManager.removeHistorySite(site.url) }
                            },
                            showShortcuts = browserSettings.showShortcuts,
                            showRecentlyVisited = browserSettings.showRecentlyVisited,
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

        if (state.isAddressBarFocused && browserSettings.searchSuggestionsEnabled) {
            BrowserAutocompleteSuggestions(
                addressInputState = state.addressInputState,
                savedSites = savedSites,
                allHistorySites = allHistorySites,
                isBottomToolbar = isBottomToolbar,
                onNavigate = { target -> state.navigateToUrl(target) },
                modifier = Modifier.align(if (isBottomToolbar) Alignment.BottomCenter else Alignment.TopCenter)
            )
        }

        state.fullscreenCustomView?.let { customView ->
            BrowserFullscreenCustomViewOverlay(customView = customView)
        }

        if (state.showTabSwitcher) {
            BrowserTabSwitcherSheet(
                tabs = state.browserTabs,
                activeTabId = state.activeBrowserTabId,
                onCreateTab = { state.createBrowserTab() },
                onActivateTab = { tabId -> state.activateBrowserTab(tabId) },
                onCloseTab = { tabId -> state.closeBrowserTab(tabId) },
                onDismiss = { state.showTabSwitcher = false }
            )
        }

        BrowserSettingsAndShieldsHost(
            state = state,
            browserSettings = browserSettings,
            isActive = isActive
        )
    }
}
