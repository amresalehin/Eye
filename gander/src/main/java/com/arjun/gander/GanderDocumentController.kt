package com.arjun.gander

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.core.net.toUri
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import java.util.concurrent.Executors

/**
 * Public DTO representing a single Table of Contents / PDF outline / Word heading / EPUB chapter entry.
 */
data class GanderOutlineItem(
    val index: Int,
    val depth: Int,
    val place: Int,
    val title: String
)

/**
 * Callbacks emitted by [GanderDocumentController] on the main thread for Compose UI state.
 */
interface GanderDocumentCallbacks {
    fun onReady(
        kind: FileKind,
        supportsSearch: Boolean,
        supportsNightMode: Boolean,
        supportsPrint: Boolean,
        isBook: Boolean
    ) = Unit

    fun onPageChanged(currentPage: Int, totalPages: Int) = Unit
    fun onScrollProgressChanged(progress: Float, fastScrollVisible: Boolean) = Unit
    fun onSearchCount(currentMatch: Int, totalMatches: Int, done: Boolean) = Unit
    fun onContentsReady(items: List<GanderOutlineItem>) = Unit
    fun onNightModeChanged(enabled: Boolean) = Unit
    fun onCoveredChanged(covered: Boolean) = Unit
    fun onLinkOffer(address: String) = Unit
    fun onRenderFailed(message: String) = Unit
    fun onRenderReclaimed(message: String) = onRenderFailed(message)
    fun onOpenElsewhere() = Unit
}

/**
 * Embeddable offline document rendering controller wrapping Gander's [DocumentServer],
 * [PageChannel], [SimplePdf] isolated-process fallback, [DoubleTapZoom], [Positions],
 * and [Print] without requiring a separate Activity.
 */
class GanderDocumentController(
    private val context: Context,
    private val callbacks: GanderDocumentCallbacks
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "gander-embed-io").apply { isDaemon = true }
    }

    private var webView: ScrollProbeWebView? = null
    private var doubleTapZoom: DoubleTapZoom? = null
    private val channel = PageChannel()
    @Volatile
    private var simplePdf: SimplePdf? = null
    @Volatile
    private var destroyed = false

    private var currentUri: Uri? = null
    private var currentName: String = ""
    private var currentKind: FileKind = FileKind.UNSUPPORTED
    private var pageSearches = false
    private var printLocked = false
    private var covered = false
    private var nightModeEnabled = false
    private var currentAppDarkTheme = false

    private var positionKey: String? = null
    private var currentPage = 0
    private var totalPages = 0
    private var currentPlace: Positions.Place? = null
    private var scrollMetricsEnabled = false
    private var scrollThumbShown = false
    private var lastReportedScrollProgress = -1f
    private var lastReportedScrollVisibility = false

    /**
     * Creates a configured [WebView] suitable for hosting inside Compose `AndroidView`.
     */
    fun createWebView(viewContext: Context): WebView {
        val web = ScrollProbeWebView(viewContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Keep the active document WebView renderer at IMPORTANT priority so Android's
            // LMKD does not casually reclaim it while the user is reading.
            runCatching {
                web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            }
        }
        webView = web
        web.setOnScrollChangeListener { _, _, _, _, _ -> dispatchScrollMetrics(web) }
        web.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            dispatchScrollMetrics(web)
        }
        return web
    }

    /**
     * Loads [uri] into the attached [WebView] with Gander's offline server, CSP, and message channel.
     */
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun load(
        uri: Uri,
        name: String,
        ext: String,
        mime: String?,
        topBarHeightDp: Int,
        footRoomDp: Int,
        initialNightMode: Boolean? = null,
        askedSimple: Boolean = false,
        appDarkTheme: Boolean = false
    ) {
        val web = webView ?: return
        if (destroyed) return

        currentUri = uri
        currentName = name
        currentAppDarkTheme = appDarkTheme
        printLocked = false
        covered = false
        currentPage = 0
        totalPages = 0
        currentPlace = null
        positionKey = null
        scrollMetricsEnabled = false
        scrollThumbShown = false
        lastReportedScrollProgress = -1f
        lastReportedScrollVisibility = false
        callbacks.onScrollProgressChanged(0f, false)

        val userAgent = web.settings.userAgentString
        val detectedInitial = FileKind.detect(ext.lowercase(), mime)

        ioExecutor.execute {
            if (destroyed) return@execute

            // Refine PROSE (.doc/.dot) and unknown text files on the IO thread.
            var resolvedKind = when {
                detectedInitial == FileKind.PROSE -> {
                    runCatching {
                        appContext.contentResolver.openInputStream(uri)?.use { wordFileOpensAs(it, ext.lowercase()) }
                    }.getOrNull() ?: detectedInitial
                }
                FileKind.isUnknown(detectedInitial, ext.lowercase()) -> {
                    val readable = runCatching {
                        appContext.contentResolver.openInputStream(uri)?.use(::readsAsText)
                    }.getOrNull() == true
                    if (readable) FileKind.TEXT else detectedInitial
                }
                else -> detectedInitial
            }

            // Route PDFs on older WebViews (< 125) to isolated-process PdfRenderer fallback when available.
            val major = chromiumMajor(userAgent) {
                runCatching { WebViewCompat.getCurrentWebViewPackage(appContext)?.versionName }.getOrNull()
            }
            val lockedWebView = runCatching {
                WebViewCompat.getCurrentWebViewPackage(appContext)?.packageName in LOCKED_WEBVIEW_PACKAGES
            }.getOrDefault(false)

            var cardOffersSimple = false
            if (resolvedKind == FileKind.PDF) {
                val route = pdfRoute(major, lockedWebView, Build.VERSION.SDK_INT, asked = askedSimple)
                if (route == PdfRoute.SIMPLE) {
                    resolvedKind = FileKind.PDF_SIMPLE
                } else if (route == PdfRoute.CARD) {
                    cardOffersSimple = pdfCardOffersSimple(major, lockedWebView, Build.VERSION.SDK_INT)
                }
            }

            // If this format has no WebView page (e.g. IMAGE/PLAYER/ARCHIVE), fall back to TEXT/UNSUPPORTED.
            if (resolvedKind.page.isEmpty()) {
                resolvedKind = if (resolvedKind == FileKind.IMAGE) FileKind.IMAGE_WEB else FileKind.UNSUPPORTED
            }

            val total = documentLength(appContext, uri)
            val keepsPosition = (
                resolvedKind == FileKind.PDF ||
                    resolvedKind == FileKind.PDF_SIMPLE ||
                    resolvedKind == FileKind.EPUB ||
                    resolvedKind == FileKind.DOCX ||
                    resolvedKind.keepsSpot
                ) && !ArchiveProvider.isEntry(appContext, uri)

            val fingerprint = if (keepsPosition) {
                Positions.keyFor(appContext.contentResolver, uri, total)
            } else {
                null
            }
            val key = fingerprint?.let { positionKeyFor(resolvedKind, it) }
            val byPlace = resolvedKind == FileKind.EPUB || resolvedKind.keepsSpot
            val placeAt = if (byPlace && key != null) Positions.place(appContext, key) else null
            val resumeAt = if (!byPlace && key != null) Positions.page(appContext, key) else 0

            val floorParams = webViewFloorParams(resolvedKind, major, lockedWebView)

            mainHandler.post {
                if (destroyed || webView !== web) return@post
                bindWebView(
                    web = web,
                    uri = uri,
                    kind = resolvedKind,
                    name = name,
                    ext = ext.lowercase(),
                    total = total,
                    key = key,
                    placeAt = placeAt,
                    resumeAt = resumeAt,
                    topBarHeightDp = topBarHeightDp,
                    footRoomDp = footRoomDp,
                    initialNightMode = initialNightMode,
                    appDarkTheme = appDarkTheme,
                    floorParams = floorParams,
                    cardOffersSimple = cardOffersSimple,
                    chromiumMajor = major
                )
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun bindWebView(
        web: ScrollProbeWebView,
        uri: Uri,
        kind: FileKind,
        name: String,
        ext: String,
        total: Long,
        key: String?,
        placeAt: Positions.Place?,
        resumeAt: Int,
        topBarHeightDp: Int,
        footRoomDp: Int,
        initialNightMode: Boolean?,
        appDarkTheme: Boolean,
        floorParams: String,
        cardOffersSimple: Boolean,
        chromiumMajor: Int?
    ) {
        currentKind = kind
        positionKey = key
        scrollMetricsEnabled = kind != FileKind.IMAGE_WEB
        scrollThumbShown = false
        lastReportedScrollProgress = -1f
        lastReportedScrollVisibility = false
        pageSearches = PageChannel.supported() && searchesInPage(kind, chromiumMajor)

        val night = if (kind.turnsOver) {
            initialNightMode ?: Settings.night(appContext)
        } else {
            false
        }
        nightModeEnabled = night

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = false
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            if (kind == FileKind.PDF || kind == FileKind.XLSX) {
                minimumFontSize = 1
            }
            if (kind == FileKind.EPUB) {
                minimumFontSize = 1
                minimumLogicalFontSize = 8
            }
            if (kind == FileKind.XLSX) {
                textZoom = 100
            }
        }
        val phoneTextZoom = web.settings.textZoom

        CookieManager.getInstance().apply {
            setAcceptCookie(false)
            setAcceptThirdPartyCookies(web, false)
        }

        if (kind == FileKind.PDF_SIMPLE) {
            simplePdf?.close()
            simplePdf = SimplePdf(
                appContext,
                uri,
                inFront = { !destroyed },
                locked = { printLocked = true },
                gone = { crashed ->
                    mainHandler.post {
                        if (!destroyed) {
                            if (crashed) {
                                callbacks.onRenderFailed("PDF renderer stopped unexpectedly.")
                            } else {
                                callbacks.onRenderReclaimed("PDF renderer was reclaimed by the system.")
                            }
                        }
                    }
                }
            ).apply { start() }
        }

        val server = DocumentServer(
            appContext.contentResolver,
            WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
                .build(),
            uri,
            kind,
            embedDocumentMime(ext),
            simplePdf = { simplePdf }
        ).apply {
            this.total = total
        }

        web.webViewClient = object : WebViewClientCompat() {
            override fun onPageFinished(view: WebView, url: String) {
                if (destroyed || webView !== view) return
                if (PageChannel.handedTo(kind, pageSearches)) {
                    openChannel(view, topBarHeightDp, footRoomDp)
                }
                view.post { dispatchScrollMetrics(web) }
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail
            ): Boolean {
                if (!destroyed && webView === view) {
                    if (detail.didCrash()) {
                        callbacks.onRenderFailed("Document renderer stopped unexpectedly.")
                    } else {
                        callbacks.onRenderReclaimed("Document renderer was reclaimed by the system.")
                    }
                }
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = server.respond(request)

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                if (isViewerPage(request.url)) return false
                addressToOffer(request.url, request.isForMainFrame, request.hasGesture())?.let { addr ->
                    callbacks.onLinkOffer(addr.toString())
                }
                return true
            }
        }

        doubleTapZoom = if (kind.zoomedOnDoubleTap) DoubleTapZoom(appContext, web) else null
        web.setOnTouchListener { _, event ->
            doubleTapZoom?.touched(event)
            false
        }

        val underFloorCard = floorParams.isNotEmpty()
        val supportsSearch = !underFloorCard && (
            pageSearches || kind in setOf(
                FileKind.DOCX, FileKind.PROSE, FileKind.XLSX, FileKind.PPTX,
                FileKind.MD, FileKind.HTML, FileKind.TEXT, FileKind.EPUB
            )
            )
        val supportsNight = !underFloorCard && kind.turnsOver
        val supportsPrint = !underFloorCard && printRoute(kind) != null

        callbacks.onReady(
            kind = kind,
            supportsSearch = supportsSearch,
            supportsNightMode = supportsNight,
            supportsPrint = supportsPrint,
            isBook = kind == FileKind.EPUB
        )
        callbacks.onNightModeChanged(nightModeEnabled)

        val ranged = if (useRanges(total)) 1 else 0
        val url = "https://$ASSET_HOST/assets/viewer/${kind.page}" +
            "?name=${Uri.encode(name)}&ext=${Uri.encode(ext)}&ranged=$ranged" +
            (if (total > 0) "&length=$total" else "") +
            "&night=${if (night) 1 else 0}" +
            "&theme=${if (appDarkTheme) "dark" else "light"}" +
            (if (resumeAt > 1) "&resume=$resumeAt" else "") +
            (placeAt?.let { "&at=${it.chapter}.${it.past}" } ?: "") +
            (if (kind == FileKind.EPUB || kind == FileKind.XLSX) "&type=$phoneTextZoom" else "") +
            "&top=$topBarHeightDp&foot=$footRoomDp" +
            floorParams +
            (if (cardOffersSimple) "&simple=1" else "")

        web.loadUrl(url)
    }

    private fun openChannel(web: ScrollProbeWebView, topBarHeightDp: Int, footRoomDp: Int) {
        channel.close()
        val opened = channel.open(web) { message ->
            if (destroyed || message == null) return@open
            when (message) {
                is PortMessage.Page -> {
                    currentPage = message.n
                    totalPages = message.of
                    callbacks.onPageChanged(message.n, message.of)
                    dispatchScrollMetrics(web)
                }
                is PortMessage.SearchCount -> {
                    callbacks.onSearchCount(message.at, message.total, message.done)
                }
                is PortMessage.Place -> {
                    currentPlace = Positions.Place(message.chapter, message.past)
                    dispatchScrollMetrics(web)
                }
                is PortMessage.Contents -> {
                    val items = message.entries.mapIndexed { idx, entry ->
                        GanderOutlineItem(
                            index = idx,
                            depth = entry.depth,
                            place = entry.place,
                            title = entry.title
                        )
                    }
                    callbacks.onContentsReady(items)
                }
                is PortMessage.Covered -> {
                    covered = message.on
                    callbacks.onCoveredChanged(message.on)
                }
                is PortMessage.Shrunk -> {
                    doubleTapZoom?.leftToPage = message.on
                }
                PortMessage.Locked -> {
                    printLocked = true
                }
                PortMessage.Failed -> {
                    callbacks.onRenderFailed("This document could not be rendered.")
                }
                PortMessage.OpenElsewhere -> {
                    callbacks.onOpenElsewhere()
                }
                PortMessage.SimpleView -> {
                    val u = currentUri ?: return@open
                    load(
                        uri = u,
                        name = currentName,
                        ext = currentName.substringAfterLast('.', ""),
                        mime = "application/pdf",
                        topBarHeightDp = topBarHeightDp,
                        footRoomDp = footRoomDp,
                        initialNightMode = nightModeEnabled,
                        askedSimple = true,
                        appDarkTheme = currentAppDarkTheme
                    )
                }
                is PortMessage.Reflows -> Unit
            }
        }
        if (opened) {
            channel.tell(PortCommand.barHeight(topBarHeightDp.toString()))
            channel.tell(PortCommand.footRoom(footRoomDp.toString()))
        }
    }

    fun search(query: String) {
        if (destroyed) return
        if (pageSearches && channel.isOpen) {
            if (query.isBlank()) {
                channel.tell(PortCommand.clear())
                callbacks.onSearchCount(0, 0, true)
            } else {
                channel.tell(PortCommand.query(query))
            }
        } else {
            val web = webView ?: return
            if (query.isBlank()) {
                web.clearMatches()
                callbacks.onSearchCount(0, 0, true)
            } else {
                web.setFindListener { active, total, done ->
                    callbacks.onSearchCount(if (total > 0) active + 1 else 0, total, done)
                }
                web.findAllAsync(query)
            }
        }
    }

    fun searchNext() {
        if (destroyed) return
        if (pageSearches && channel.isOpen) {
            channel.tell(PortCommand.next())
        } else {
            webView?.findNext(true)
        }
    }

    fun searchPrev() {
        if (destroyed) return
        if (pageSearches && channel.isOpen) {
            channel.tell(PortCommand.prev())
        } else {
            webView?.findNext(false)
        }
    }

    fun clearSearch() {
        if (destroyed) return
        if (pageSearches && channel.isOpen) {
            channel.tell(PortCommand.clear())
        } else {
            webView?.clearMatches()
        }
        callbacks.onSearchCount(0, 0, true)
    }

    fun setAppTheme(dark: Boolean) {
        if (destroyed) return
        currentAppDarkTheme = dark
        val mode = if (dark) "dark" else "light"
        webView?.evaluateJavascript(
            "document.documentElement.dataset.vwTheme = '$mode';",
            null
        )
    }

    fun setNightMode(enabled: Boolean) {
        if (destroyed || !currentKind.turnsOver) return
        nightModeEnabled = enabled
        Settings.setNight(appContext, enabled)
        if (channel.isOpen) {
            channel.tell(PortCommand.nightMode(enabled))
        }
        callbacks.onNightModeChanged(enabled)
    }

    fun goToPage(page: Int) {
        if (destroyed || page < 1) return
        if (channel.isOpen) {
            channel.tell(PortCommand.goToPage(page))
        }
    }

    /**
     * Seeks the embedded document to a proportional vertical position while preserving its
     * horizontal offset. This works for reflowed text, Office sheets/slides, and other long
     * Gander pages whose natural navigation unit is a continuous scroll rather than a page.
     */
    fun scrollToProgress(progress: Float) {
        if (destroyed || !scrollMetricsEnabled) return
        val web = webView ?: return
        val scrollable = (web.verticalRange() - web.verticalExtent()).coerceAtLeast(0)
        if (scrollable <= 0) return
        web.flingScroll(0, 0)
        web.scrollTo(
            web.scrollX,
            (scrollable * progress.coerceIn(0f, 1f)).toInt().coerceIn(0, scrollable)
        )
        dispatchScrollMetrics(web)
    }

    private fun dispatchScrollMetrics(web: ScrollProbeWebView) {
        if (destroyed || webView !== web || !scrollMetricsEnabled) return
        val extent = web.verticalExtent()
        if (extent <= 0) return

        val range = web.verticalRange()
        scrollThumbShown = thumbShown(range, extent, scrollThumbShown)
        val scrollable = (range - extent).coerceAtLeast(0)
        val progress = if (scrollable > 0) {
            (web.verticalOffset().toFloat() / scrollable).coerceIn(0f, 1f)
        } else {
            0f
        }
        // Quantizing to a tenth of a percent avoids a Compose state update for every pixel
        // while retaining a stable, responsive readout on long Office documents.
        val reportedProgress = (progress * 1000f).toInt() / 1000f
        val changed = scrollThumbShown != lastReportedScrollVisibility ||
            (scrollThumbShown && reportedProgress != lastReportedScrollProgress)
        if (changed) {
            lastReportedScrollVisibility = scrollThumbShown
            lastReportedScrollProgress = reportedProgress
            callbacks.onScrollProgressChanged(reportedProgress, scrollThumbShown)
        }
    }

    fun goToContentsEntry(index: Int) {
        if (destroyed || index < 0) return
        if (channel.isOpen) {
            channel.tell(PortCommand.contentsEntry(index))
        }
    }

    /**
     * Handles back navigation inside the page (e.g. closing an in-page link card or jumping back).
     * Returns true if consumed.
     */
    fun handleBack(): Boolean {
        if (!destroyed && covered && channel.isOpen) {
            channel.tell(PortCommand.closeOver())
            return true
        }
        return false
    }

    /**
     * Prints the open document using Android's system PrintManager.
     */
    fun print(activity: Activity): Boolean {
        if (destroyed || printLocked) return false
        val route = printRoute(currentKind) ?: return false
        val manager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return false
        val jobName = printJobName(currentName)
        return runCatching {
            when (route) {
                PrintRoute.FILE -> {
                    val u = currentUri ?: return false
                    manager.print(jobName, PdfPrintAdapter(activity.contentResolver, u, jobName), PrintAttributes.Builder().build())
                }
                PrintRoute.PAGE -> {
                    val web = webView ?: return false
                    manager.print(jobName, web.createPrintDocumentAdapter(jobName), PrintAttributes.Builder().build())
                }
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Persists reading position and releases the WebView, message channel, and isolated PDF renderer.
     */
    fun release() {
        if (destroyed) return
        destroyed = true

        scrollMetricsEnabled = false
        val key = positionKey
        val page = currentPage
        val total = totalPages
        val place = currentPlace
        if (key != null && (page > 0 || place != null)) {
            ioExecutor.execute {
                runCatching { Positions.save(appContext, key, page, total, place) }
            }
        }

        channel.close()
        simplePdf?.close()
        simplePdf = null
        doubleTapZoom = null

        val web = webView
        webView = null
        if (web != null) {
            runCatching {
                web.stopLoading()
                web.webViewClient = object : WebViewClientCompat() {}
                web.destroy()
            }
        }
        ioExecutor.shutdown()
    }

    private fun positionKeyFor(kind: FileKind, fingerprint: String): String =
        if (kind == FileKind.PDF || kind == FileKind.PDF_SIMPLE || kind == FileKind.EPUB) fingerprint
        else "$fingerprint.${kind.name.lowercase()}"

    private fun embedDocumentMime(ext: String): String = when (ext) {
        "pdf" -> "application/pdf"
        "docx", "docm", "dotx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx", "xlsm", "xltx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx", "ppsx", "pptm", "potx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "xls" -> "application/vnd.ms-excel"
        "xlsb" -> "application/vnd.ms-excel.sheet.binary.macroenabled.12"
        "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
        "odt", "ott", "fodt" -> "application/vnd.oasis.opendocument.text"
        "doc", "dot" -> "application/msword"
        "rtf" -> "application/rtf"
        "epub" -> "application/epub+zip"
        "md", "markdown" -> "text/markdown"
        "html", "htm" -> "text/html"
        "svg" -> "image/svg+xml"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "stl" -> "model/stl"
        "dxf" -> "application/dxf"
        else -> "application/octet-stream"
    }

    companion object {
        private val LOCKED_WEBVIEW_PACKAGES = setOf("com.huawei.webview")
    }
}
