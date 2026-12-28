package com.arjun.gander

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import com.google.android.material.appbar.MaterialToolbar

/**
 * Hands the page its end of the channel, see [PageChannel], and sends down it what was
 * asked for before it existed.
 */
internal fun ViewerActivity.openChannel(web: WebView, kind: FileKind) {
    if (!channel.open(web) { said -> heard(said, kind) }) return
    // Anything typed while there was nowhere to send it.
    if (search.pendingQuery.isNotEmpty()) channel.tell(PortCommand.query(search.pendingQuery))
    // And any night mode tapped in the same window. Compared against what the URL
    // carried rather than tracked as a flag, so any number of taps comes out right.
    if (Settings.night(this) != loadedNight) {
        loadedNight = Settings.night(this)
        channel.tell(PortCommand.nightMode(loadedNight))
    }
    // And the title bar as it is now, which may not be as the URL had it
    documentChrome?.replay()
}

/** What the page on show, a [kind], said over the channel. */
internal fun ViewerActivity.heard(said: PortMessage?, kind: FileKind) {
    when (said) {
        // Only a document that counts pages has pages to report. Any other
        // page saying so is its document talking, and is not given a
        // readout to write in.
        is PortMessage.Page -> if (kind.paged) {
            if (readout.pageTotal == 0) {
                readout.goToPageItem?.isVisible = !readout.book
                readout.textSizeItem?.isVisible = readout.book
            }
            readout.pageAt = said.n
            readout.pageTotal = said.of
            readout.showContentsItem()
            readout.setText()
            readout.show()
        }
        is PortMessage.SearchCount ->
            search.counted(said.at, said.total, said.done)
        PortMessage.Locked -> if (kind == FileKind.PDF) printLocked = true
        // A book's place, or where in any document that counts no pages the reader is
        is PortMessage.Place -> if (readout.book || readout.spotKept) {
            readout.docPlace = Positions.Place(said.chapter, said.past)
            // The page works its place out once it has stopped moving, and
            // that may be after the viewer has left the screen and saved
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                readout.save()
            }
        }
        // A book's place to go back to, or a sheet's selected cell
        is PortMessage.Covered ->
            if (readout.book || kind == FileKind.XLSX) coverBackCallback.isEnabled = said.on
        is PortMessage.Reflows -> if (readout.book) {
            readout.bookReflows = said.on
            readout.applyTextSize()
        }
        // A PDF's outline, a Word document's headings or a book's own list
        is PortMessage.Contents -> if (kind == FileKind.PDF || kind == FileKind.DOCX || readout.book) {
            readout.listedContents = said.entries
            readout.showContentsItem()
        }
        // Only the card that has the button may ask
        PortMessage.SimpleView -> if (kind == FileKind.PDF && cardOffersSimple) askForSimpleView()
        // Only a PDF shrinks its pages, and zooms its own double tap while they are
        is PortMessage.Shrunk -> if (kind == FileKind.PDF) doubleTapZoom?.leftToPage = said.on
        PortMessage.Failed -> onDocumentFailed()
        // Only once the card that has the button is up
        PortMessage.OpenElsewhere -> if (documentFailed) openElsewhere?.invoke()
        // Anything else came from the document rather than from
        // the renderer, and is dropped without a word.
        null -> Unit
    }
}

internal fun ViewerActivity.closeChannel() {
    channel.close()
    search.forgetCount()
}

/**
 * Opens the PDF on show again in the simple view, when the reader asks for it on the card
 * saying pdf.js can't run here. Rebuilt rather than swapped in place, because the search,
 * night mode and print the viewer sets up around a page are decided by which view it is.
 */
internal fun ViewerActivity.askForSimpleView() {
    simpleAsked = true
    recreate()
}

/**
 * A tapped link to a website, an email address or a phone number, issue #91: the whole
 * address, with Open, Copy and Cancel. Open hands it to the browser, mail app or dialer,
 * which comes to the front, so nothing in a document leaves the phone unseen. The address is
 * shown in full rather than the link's text, which is how a link that says one site and
 * leads to another gives itself away.
 */
internal fun ViewerActivity.offerAddress(address: Uri) {
    if (!inFront() || linkOffer?.isShowing == true) return
    val text = address.toString()
    linkOffer = DialogBuilder(nightChrome.dialogs)
        .setTitle(R.string.open_link_title)
        .setMessage(text)
        .setPositiveButton(R.string.open_link) { _, _ -> openAddress(address) }
        .setNeutralButton(R.string.copy_address) { _, _ -> copyAddress(text) }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}

internal fun ViewerActivity.openAddress(address: Uri) {
    val view = Intent(Intent.ACTION_VIEW, address).addCategory(Intent.CATEGORY_BROWSABLE)
    runCatching { startActivity(view) }
        .onFailure { Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show() }
}

internal fun ViewerActivity.copyAddress(text: String) {
    val clipboard = getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.link_address), text))
    // From Android 13 the phone shows what was copied by itself
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(this, R.string.address_copied, Toast.LENGTH_SHORT).show()
    }
}

/**
 * What the page's card says the document could not be shown: Search, Night mode, Print, Go to
 * page, Contents and Text size go, as they do when the renderer goes, since each would act on a
 * document that is not there. Share, Save a copy and Show in file manager stay, as the file
 * itself is still there to hand on.
 */
internal fun ViewerActivity.onDocumentFailed() {
    if (documentFailed) return
    documentFailed = true
    search.close()
    val menu = findViewById<MaterialToolbar>(R.id.toolbar).menu
    for (id in ViewerActivity.DOCUMENT_ONLY_ACTIONS) menu.findItem(id)?.isVisible = false
    readout.pageAt = 0
    readout.pageTotal = 0
    readout.fader.hideNow()
    fastScroll.turnOff()
}

/**
 * Where a PDF goes on this phone: see [pdfRoute]. Asked before the WebView is made, so the
 * engine is read from the user agent a WebView starts with, which is the one it keeps, since
 * Gander never sets its own.
 *
 * A debuggable build also takes [ViewerActivity.EXTRA_SIMPLE_VIEW], so that the simple view can be checked
 * on a phone pdf.js runs on, which is every phone a test is run on. Never on Android 8, where
 * the renderer isn't walled off from Gander.
 */
internal fun ViewerActivity.pdfRouteHere(): PdfRoute {
    val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    if (debuggable && intent.getBooleanExtra(ViewerActivity.EXTRA_SIMPLE_VIEW, false) &&
        PdfRenderClient.containedOn(Build.VERSION.SDK_INT)
    ) return PdfRoute.SIMPLE
    return pdfRoute(engineHere(), webViewProviderIsLocked(), Build.VERSION.SDK_INT, simpleAsked)
}

/** The engine's major version, as [pdfRouteHere] reads it before there is a WebView. */
internal fun ViewerActivity.engineHere(): Int? =
    webViewChromiumMajor(runCatching { WebSettings.getDefaultUserAgent(this) }.getOrNull())
