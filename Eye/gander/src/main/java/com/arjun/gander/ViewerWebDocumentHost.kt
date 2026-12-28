package com.arjun.gander

import android.annotation.SuppressLint
import android.net.Uri
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import com.google.android.material.appbar.MaterialToolbar
import kotlin.math.roundToInt

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
internal fun ViewerActivity.showWeb(container: FrameLayout, uri: Uri, kind: FileKind, name: String, ext: String) {
    // Android throws here when it has no working WebView: while Android System WebView is
    // being updated, or where someone has turned it off
    val web = runCatching { ScrollProbeWebView(this) }.getOrElse {
        showCard(container, R.string.no_webview, R.string.no_webview_detail)
        return
    }
    webView = web
    pageSearches = PageChannel.supported() &&
        searchesInPage(kind, webViewChromiumMajor(web.settings.userAgentString))

    with(web.settings) {
        javaScriptEnabled = true
        // Off, which is also the default, and said here so it stays off. Nothing
        // Gander ships reads or writes it, and on a page that renders an untrusted
        // document it is only a place for script that should never have run to leave
        // something behind for the next document to find.
        domStorageEnabled = false
        builtInZoomControls = true
        displayZoomControls = false
        setSupportZoom(true)
        useWideViewPort = true
        loadWithOverviewMode = true
        allowFileAccess = false
        allowContentAccess = false
        /*
         * WebView's own floor on rendered text, which is 8 and is not neutral here.
         *
         * It exists so that a web page cannot make body text unreadably small. A
         * document is not a web page: its type sizes are the author's, the reader
         * can pinch, and a floor silently rewrites the smallest of them.
         *
         * For the PDF viewer it is worse than cosmetic, because pdf.js measures it.
         * TextLayer renders a 1px probe and reads back its height, then, finding 8,
         * lays every text span out at eight times the size it wants and scales it
         * back down by 1/8 so the words still land on the picture. That worked, and
         * it left every span in the selection layer with a layout box eight times
         * the glyphs it covers. Chromium's touch selection then resolved a drag to
         * the layer rather than to the words in it, and a selection dragged with a
         * finger stopped tracking: 584 of 600 moves in a row landing in the same
         * place, which is issue #22.
         *
         * At 1 the probe reads 1, pdf.js skips the compensation, and a span's box
         * is the size of its own text again. Measured against pdf.js's own viewer
         * in Chrome, which reads 1 because Chrome has no such floor, and which
         * tracks a finger correctly.
         *
         * Lowered only where something was measured going wrong: for a PDF, and below
         * for a sheet and a book. The floor rewrites the Word and slide viewers' small
         * type too, but nothing has been seen to go wrong there, and the way to find out
         * is to look rather than to change them on the strength of one.
         *
         * A sheet as well, for its smallest type. It measures text on a canvas, which no
         * floor reaches, to tell what fits a cell, and 5 point text drawn at the floor's 8 px
         * came out a fifth wider than measured, spilling where Excel's fits. Its zoom is CSS
         * zoom, which the floor leaves alone.
         */
        if (kind == FileKind.PDF || kind == FileKind.XLSX) minimumFontSize = 1
        /*
         * A book for another reason, and measured too. Its page writes its own words
         * smaller as the reader's text size goes up, so that the zoom brings them back
         * to the size the phone asks for: 15 px is written as 6 at 250%. The floor made
         * that 8, and the strip over a chapter came out at 20 px where 15 was meant.
         * Only this floor is lowered. The other still holds at 8 every size a book
         * gives in ems or percent, which is how books give them, and is set here to
         * what it starts at so that the two can be read side by side.
         */
        if (kind == FileKind.EPUB) {
            minimumFontSize = 1
            minimumLogicalFontSize = 8
        }
        readout.phoneTextZoom = textZoom
        // A sheet takes the phone's text size as the zoom it opens at, cells and all, rather
        // than as larger letters in columns the file sized for smaller ones: see the URL below
        if (kind == FileKind.XLSX) textZoom = 100
    }
    readout.book = kind == FileKind.EPUB
    readout.spotKept = kind.keepsSpot
    if (readout.book || kind.sizesText) readout.applyTextSize()
    if (readout.book) {
        // Its readout is no page number, so a tap on it has no page to ask for
        readout.indicator.isClickable = false
    }

    // Cookies go for the same reason as DOM storage. Nothing here ever sets one, since
    // every response comes from this app, so the jar could only hold what a document's
    // own script put there.
    CookieManager.getInstance().apply {
        setAcceptCookie(false)
        setAcceptThirdPartyCookies(web, false)
    }

    // Neither of these can change while the document is open, and a ranged load
    // asks for hundreds of pieces, so they are resolved once rather than per request:
    // the type here, and the length before the page loads, below, since that is a
    // round trip to the provider.
    val server = DocumentServer(
        contentResolver,
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build(),
        uri, kind, documentMime(ext),
        simplePdf = { simplePdf },
    )

    web.webViewClient = object : WebViewClientCompat() {
        override fun onPageFinished(view: WebView, url: String) {
            // The viewers that search from inside the page need a way to answer, and a
            // paged document a way to report its pages and hear night mode
            if (PageChannel.handedTo(kind, pageSearches)) openChannel(view, kind)
            // The unknown-format card's View as text turns the page into the text page, which
            // the WebView's own find searches. Only a page served from Gander's own address.
            if (kind == FileKind.UNSUPPORTED && webView === view) {
                val text = url.toUri().let { it.host == ASSET_HOST && it.path?.endsWith("/text.html") == true }
                findViewById<MaterialToolbar>(R.id.toolbar).menu.findItem(R.id.action_search)?.isVisible = text
            }
        }

        /**
         * The renderer is a process of its own, and Android is free to kill it
         * when memory runs short. That happens most easily while Gander is in
         * the background and something heavy is starting in front of it, which
         * is exactly what tapping Share and picking a large app looks like.
         *
         * Not overriding this is not the neutral choice. The default returns
         * false, and false tells WebView to kill the whole application rather
         * than leave it holding a WebView it can no longer draw. So a document
         * left open in the background could take Gander down with it, with no
         * crash of ours behind it and nothing on screen to explain it.
         *
         * Returning true keeps the process, and the price is that this WebView
         * is finished: nothing may call into it again, so it is detached and
         * destroyed here and the reader is offered the document back.
         */
        override fun onRenderProcessGone(
            view: WebView,
            detail: android.webkit.RenderProcessGoneDetail
        ): Boolean {
            if (webView === view) dropPage(container, detail.didCrash())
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
            // Nothing else is followed in the viewer. A link the reader tapped is offered to
            // them, issue #91; anything else goes nowhere.
            addressToOffer(request.url, request.isForMainFrame, request.hasGesture())
                ?.let(::offerAddress)
            return true
        }
    }

    // A document gets its title bar out of the way while it is read. Only a document's page
    // is given the channel, which is how it is told what room to leave the bar at its top, so
    // a picture, a model and a card keep the bar above them.
    val floor = webViewFloorParamsFor(kind, web.settings.userAgentString)
    underFloorCard = floor.isNotEmpty()
    // A page handed the channel only to say where the reader is (keepsSpot), on an engine too
    // old to search itself, keeps the bar standing as in 2.13: its WebView's own search can
    // put a hit where a floating bar would cover it.
    val floats = pageSearches || kind.paged || kind.turnsOver
    if (PageChannel.handedTo(kind, pageSearches) && floats && !underFloorCard) {
        documentChrome = DocumentChrome(
            this, nightChrome, ::touchExplorationOn, channel::tell, fastScroll::keepBelowBar,
            ::applySystemBarInsets, ::keepOverDocumentClear,
        ).apply { float() }
    }
    // Only where the page turns the WebView's own double tap off, or both would zoom
    doubleTapZoom = if (kind.zoomedOnDoubleTap) DoubleTapZoom(this, web) else null
    // A tap on a picture hides the title bar and the phone's bars, and the next brings them
    // back, once no second tap has followed to make a double tap
    val pictureTaps = if (kind == FileKind.IMAGE_WEB) {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                photos.tapped()
                return false
            }
        })
    } else {
        null
    }
    // Not consumed: the document still takes every touch
    web.setOnTouchListener { _, event ->
        documentChrome?.touched(event)
        doubleTapZoom?.touched(event)
        pictureTaps?.onTouchEvent(event)
        false
    }

    // Any scroll at all is what brings the readout up; the number in it comes from
    // the port. See PageReadout.show for why the two are separate.
    web.setOnScrollChangeListener { _, _, y, _, oldY ->
        readout.show()
        fastScroll.sync()
        documentChrome?.scrolled(y, oldY)
    }
    fastScroll.setUp(web, kind)

    container.addView(web, matchParent())
    if (kind == FileKind.PDF_SIMPLE) {
        simplePdf = SimplePdf(
            this, uri,
            inFront = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
            locked = { printLocked = true },
            // The page is pictures the renderer draws, so it goes with the renderer
            gone = { crashed -> if (webView === web) dropPage(container, crashed) },
        ).apply { start() }
    }
    // Out on the URL rather than over the port, so a page opens already turned over
    // instead of drawing itself white and then again. It is also the only route that
    // survives process death and the recreate() in showRendererGone, neither of which
    // leaves a port to send anything down.
    val night = if (kind.turnsOver && Settings.night(this)) 1 else 0
    loadedNight = night == 1
    // The page a PDF or a Word document was left at, or the place a book or any other
    // document was, goes the same way, for the same two reasons and one more: a document
    // that opened at the top and then jumped would spend its opening drawing a page nobody
    // asked to see. Issues #25 and #92. Never for a file inside a zip: the position is
    // filed on the phone under a fingerprint of the file, nothing in a zip is written to
    // the phone, and one under a password would leave a fingerprint of what the password
    // was keeping. A PDF's two views file it under the same fingerprint, so the page left
    // in one is the page the other opens at.
    val keepsPosition =
        (kind == FileKind.PDF || kind == FileKind.PDF_SIMPLE || kind == FileKind.EPUB ||
            kind == FileKind.DOCX || kind.keepsSpot) &&
            !ArchiveProvider.isEntry(this, uri)
    readout.positionKey = null
    readout.docPlace = null

    // Both looked up off the main thread, since both ask the provider, and the page's
    // fingerprint reads the start of the file itself. A provider that fetches a file
    // before handing it over, as a cloud one does, answers when it has it, and asked on
    // the main thread that held the whole viewer still for the length of a download. The
    // page waits for the answers, since it would be waiting on the same provider anyway.
    offMain({ (total, key, placeAt, resumeAt): ViewerOpening ->
        if (webView !== web) return@offMain
        server.total = total
        readout.positionKey = key
        // The load strategy is decided here, not in the page, so the headers we serve
        // and the loader the page picks cannot disagree
        val ranged = if (useRanges(total)) 1 else 0
        // The length goes on the URL too, when the provider gave one, because the
        // Content-Length a page sees is not ours. The WebView adds one of its own,
        // made from what the stream has to hand when it starts, which for a file
        // coming out of a zip through a pipe is nothing: a 1 KB model inside a zip
        // arrived saying it was 0 bytes long. model.js reads it from here instead.
        // Never 0, which is as likely to be a provider that could not tell as a file
        // that is empty, and an empty one says so anyway when there is nothing to read.
        web.loadUrl(
            "https://$ASSET_HOST/assets/viewer/${kind.page}" +
                "?name=${Uri.encode(name)}&ext=${Uri.encode(ext)}&ranged=$ranged" +
                (if (total > 0) "&length=$total" else "") +
                "&night=$night" +
                (if (resumeAt > 1) "&resume=$resumeAt" else "") +
                (placeAt?.let { "&at=${it.chapter}.${it.past}" } ?: "") +
                // The zoom the phone itself asks for, which a book's page keeps its
                // own words at whatever size the reader gives the book's, and a sheet
                // opens zoomed to
                (if (kind == FileKind.EPUB || kind == FileKind.XLSX) "&type=${readout.phoneTextZoom}" else "") +
                // The room to leave at the top for the title bar floating over it, and at the
                // foot for the phone's navigation bar
                (documentChrome?.let { "&top=${it.heightDp()}&foot=${it.footDp()}" } ?: "") +
                floor +
                (if (cardOffersSimple) "&simple=1" else "")
        )
    }) { app ->
        val total = documentLength(app, uri)
        val key = if (keepsPosition) {
            Positions.keyFor(app.contentResolver, uri, total)?.let { positionKeyFor(kind, it) }
        } else {
            null
        }
        // A book reopens at its place, which is finer than the page it also files, and the
        // documents that count no pages at the place they give
        val byPlace = kind == FileKind.EPUB || kind.keepsSpot
        ViewerOpening(
            total, key,
            placeAt = if (byPlace) key?.let { Positions.place(app, it) } else null,
            resumeAt = if (byPlace) 0 else key?.let { Positions.page(app, it) } ?: 0,
        )
    }
}

/**
 * The key a document's position is filed under, given the fingerprint of its bytes. A PDF's
 * and a book's are the fingerprint alone, as they always were. Every other kind adds its
 * own name, since one file can open in two of them, a Markdown file as itself and as text
 * with Show as text, and a place counted in one is not a place in the other.
 */
internal fun ViewerActivity.positionKeyFor(kind: FileKind, fingerprint: String): String =
    if (kind == FileKind.PDF || kind == FileKind.PDF_SIMPLE || kind == FileKind.EPUB) fingerprint
    else "$fingerprint.${kind.name.lowercase()}"

/** What a document's page is told before it loads that has to be asked of its provider: see [showWeb]. */
internal data class ViewerOpening(val total: Long, val key: String?, val placeAt: Positions.Place?, val resumeAt: Int)

/**
 * Takes the WebView away, which can no longer show its document, and puts the card saying so
 * in its place: its renderer has gone, or the simple view's has.
 */
internal fun ViewerActivity.dropPage(container: FrameLayout, didCrash: Boolean) {
    if (webView == null) return
    dropWeb()
    showRendererGone(container, didCrash)
}

/** Takes the WebView out and lets it go: its renderer has gone, or a swipe took its picture off screen. */
internal fun ViewerActivity.dropWeb() {
    val view = webView ?: return
    // A zoom still on its way would go on calling a WebView that has gone
    doubleTapZoom?.cancel()
    doubleTapZoom = null
    webView = null
    underFloorCard = false
    (view.parent as? ViewGroup)?.removeView(view)
    view.destroy()
}

/**
 * Puts a message and a way back where the document was, once its renderer has
 * gone. Reloading is a full restart of the activity rather than a fresh WebView
 * in place, because search holds the WebView it was wired to and a destroyed one
 * cannot answer findAllAsync; going through onCreate again rebuilds both together.
 */
internal fun ViewerActivity.showRendererGone(container: FrameLayout, didCrash: Boolean) {
    // The simple view's renderer goes with the page it drew for
    simplePdf?.close()
    simplePdf = null
    // Both search surfaces go until there is something to search again, and for
    // PDF so does the channel: its far end was in the renderer that just died, so
    // it can neither be asked anything nor answer. The activity restarts to get a
    // working one, which is where a new channel comes from.
    search.close()
    // Kept before it is forgotten, so Reload comes back to this page rather than the top.
    readout.save()
    readout.pageAt = 0
    readout.pageTotal = 0
    readout.goToPageItem?.isVisible = false
    readout.fader.hideNow()
    fastScroll.turnOff()
    // Night mode goes with the search item: the channel both of them speak over is
    // closed below, so leaving either on screen offers a control that does nothing, and
    // night mode would go on rewriting the stored preference at a port nothing hears.
    val goneBar = findViewById<MaterialToolbar>(R.id.toolbar)
    // The line under an unknown file's name says how the page was shown, and the page is
    // gone. Reload reads the file's first bytes again and writes it back. Issue #51.
    goneBar.subtitle = null
    val goneMenu = goneBar.menu
    goneMenu.findItem(R.id.action_search)?.isVisible = false
    goneMenu.findItem(R.id.action_night_mode)?.isVisible = false
    // And Print, which has no document to print until Reload brings it back
    goneMenu.findItem(R.id.action_print)?.isVisible = false
    // And Delete, whose photos were in the page that has gone, with the picking of several
    photos.pageGone(goneMenu)
    // A book's two speak to the page that has gone as well: Contents would do nothing,
    // and Text size would change the stored size with nothing on screen to show for it.
    // Its page can no longer answer Back either.
    readout.contentsItem?.isVisible = false
    readout.listedContents = emptyList()
    readout.textSizeItem?.isVisible = false
    coverBackCallback.isEnabled = false
    closeChannel()
    // Back above the card, which has nothing to scroll that would bring back a bar gone out of sight
    documentChrome?.land()
    documentChrome = null
    // And a picture's, whose dark strip would be left under the title bar in the card's colours
    photos.landPicture()

    // The card is the app's rather than the document's, so the parts around it go back to
    // the phone's colours along with the page that was dark
    nightChrome.show(false)
    container.removeAllViews()
    showCard(
        container,
        if (didCrash) R.string.render_gone_crashed else R.string.render_gone_reclaimed,
        R.string.render_gone_detail,
    )
}

/** A card where the document would be, saying why it isn't, with Reload, which starts the viewer again. */
internal fun ViewerActivity.showCard(container: FrameLayout, @StringRes title: Int, @StringRes detail: Int) {
    val card = layoutInflater.inflate(R.layout.view_render_gone, container, false)
    card.findViewById<TextView>(R.id.renderGoneTitle).setText(title)
    card.findViewById<TextView>(R.id.renderGoneDetail).setText(detail)
    card.findViewById<View>(R.id.renderGoneReload).setOnClickListener { recreate() }
    container.addView(card)
}

/**
 * What the two sources say about the engine, handed to [chromiumMajor] to
 * be read. Only the package lookup is wrapped, because getCurrentWebViewPackage
 * talks to the package manager and a provider in a bad state can throw, and it
 * is only made once the user agent has failed to answer.
 */
internal fun ViewerActivity.webViewChromiumMajor(userAgent: String?): Int? = chromiumMajor(userAgent) {
    runCatching { WebViewCompat.getCurrentWebViewPackage(this)?.versionName }.getOrNull()
}

/** Whether the WebView about to render cannot be swapped for a different one. */
internal fun ViewerActivity.webViewProviderIsLocked(): Boolean = runCatching {
    WebViewCompat.getCurrentWebViewPackage(this)?.packageName in LOCKED_WEBVIEW_PACKAGES
}.getOrDefault(false)

/**
 * The engine's own answers, resolved before [webViewFloorParams] reads them, and
 * only for a format with a floor: no other page needs them, so opening anything
 * else asks nothing.
 */
internal fun ViewerActivity.webViewFloorParamsFor(kind: FileKind, userAgent: String?): String {
    if (minChromiumMajor(kind) == null) return ""
    return webViewFloorParams(kind, webViewChromiumMajor(userAgent), webViewProviderIsLocked())
}

internal fun ViewerActivity.matchParent() = FrameLayout.LayoutParams(
    ViewGroup.LayoutParams.MATCH_PARENT,
    ViewGroup.LayoutParams.MATCH_PARENT
)

/** The scroll thumb and the page readout [bottom] px up from the screen's foot and [end] px in from its end. */
internal fun ViewerActivity.keepOverDocumentClear(bottom: Int, end: Int) {
    readout.place(readout.base + bottom)
    fastScroll.keepClear(bottom, end)
}

/**
 * The text zoom a book's WebView is given: [phone] is the zoom it came with, [chosen] the
 * reader's size as a percentage of that, and [reflows] whether the chapter on screen is one
 * that takes either. See [PageReadout.applyTextSize].
 */
internal fun readerTextZoom(phone: Int, chosen: Int, reflows: Boolean): Int =
    if (reflows) phone * chosen / 100 else 100

/**
 * How far through a book the reader is, from the stretch of it on screen and how many there
 * are: nothing at the first, all of it at the last, which is the foot of its last chapter.
 */
internal fun bookPercent(at: Int, total: Int): Int =
    if (total < 2) 100 else ((at - 1) * 100f / (total - 1)).roundToInt().coerceIn(0, 100)
