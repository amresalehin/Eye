package com.arjun.gander

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.print.PrintManager
import android.webkit.MimeTypeMap
import android.widget.Toast
import com.google.android.material.appbar.MaterialToolbar
import java.io.InputStream
import java.util.concurrent.Executors

/**
 * Show as text, for a Markdown file or a web page: the text it is drawn from, in the text page,
 * and back again. Rebuilt rather than swapped in place, as for the simple view, because the
 * search, text size and print set up around a page are decided by which page it is. Left in
 * the menu when the drawn page fails, since the text is then the way to read the file.
 */
internal fun ViewerActivity.setUpShowAsText(toolbar: MaterialToolbar, kind: FileKind) {
    val item = toolbar.menu.findItem(R.id.action_show_as_text)
    item.isVisible = kind.showsAsText
    item.isChecked = asTextAsked
    item.setOnMenuItemClickListener {
        asTextAsked = !asTextAsked
        recreate()
        true
    }
}

/**
 * Tells [then] whether the file reads as text, which [test] decides from its first bytes.
 * Those are read off the main thread, as a picture's are, since a provider can be slow to
 * hand over even those. One that cannot be read is not text, and gets the page or card it
 * always had.
 */
internal fun ViewerActivity.whetherText(
    uri: Uri,
    test: (InputStream) -> Boolean = ::readsAsText,
    then: (Boolean) -> Unit,
) = offMain(then) { app ->
    runCatching { app.contentResolver.openInputStream(uri)?.use(test) }.getOrNull() == true
}

/**
 * Tells [then] whether the file can be handed to the simple view's renderer, which is given
 * a whole file opened for reading alone, the way [PdfRenderClient.open] checks it: not a file
 * inside a zip, nor one its provider streams through a pipe.
 */
internal fun ViewerActivity.whetherWhole(uri: Uri, then: (Boolean) -> Unit) = offMain(then) { app ->
    !ArchiveProvider.isEntry(app, uri) &&
        runCatching { app.contentResolver.openFileDescriptor(uri, "r")?.use(mayHandOver) }
            .getOrNull() == true
}

/**
 * Asks [ask] off the main thread and hands its answer to [then] on it, unless the viewer has
 * gone by then.
 */
internal fun <T> ViewerActivity.offMain(then: (T) -> Unit, ask: (Context) -> T) {
    val app = applicationContext
    val main = Handler(Looper.getMainLooper())
    val worker = documentLoader ?: Executors.newSingleThreadExecutor()
    worker.execute {
        val answer = ask(app)
        main.post { if (!isDestroyed) then(answer) }
    }
    (worker as? java.util.concurrent.ExecutorService)?.shutdown()
}

/**
 * The title bar's actions: Night mode, Go to page, Contents, Text size, Rotate, Print,
 * Share, Save a copy, Show in file manager and Delete.
 */
internal fun ViewerActivity.setUpActions(
    toolbar: MaterialToolbar,
    kind: FileKind,
    uri: Uri,
    name: String,
    ext: String,
    mime: String?
) {
    setUpNightMode(toolbar, kind)
    readout.goToPageItem = toolbar.menu.findItem(R.id.action_go_to_page).apply {
        setOnMenuItemClickListener { readout.askForPage(); true }
    }
    readout.contentsItem = toolbar.menu.findItem(R.id.action_contents).apply {
        // A PDF's, a Word document's or a book's, which its page sent: see ContentsList
        setOnMenuItemClickListener { readout.showContentsList(); true }
    }
    readout.textSizeItem = toolbar.menu.findItem(R.id.action_text_size).apply {
        setOnMenuItemClickListener { readout.askForTextSize(); true }
        // Not over a card saying the WebView is too old, which has no text of the file's
        isVisible = kind.sizesText && webView != null && !underFloorCard
    }
    photos.setUpRotate(toolbar)
    setUpPrint(toolbar, kind, uri, name)
    pointActionsAt(toolbar, uri, name, ext, mime)
}

/**
 * Share, Save a copy, Show in file manager and Delete, for the file on show, which a swipe
 * through a folder's photos changes.
 */
internal fun ViewerActivity.pointActionsAt(toolbar: MaterialToolbar, uri: Uri, name: String, ext: String, mime: String?) {
    toolbar.menu.findItem(R.id.action_share).setOnMenuItemClickListener {
        shareFile(uri, ext, mime)
        true
    }
    openElsewhere = { openInAnotherApp(uri, ext, mime) }
    toolbar.menu.findItem(R.id.action_save_copy).setOnMenuItemClickListener {
        copySource = uri
        createDocument.type = mime
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "*/*"
        // No picker on the device is the only way this throws, and it leaves
        // the reader on the document rather than on a crash
        runCatching { saveCopy.launch(name) }.onFailure {
            copySource = null
            Toast.makeText(this, R.string.save_copy_failed, Toast.LENGTH_SHORT).show()
        }
        true
    }

    val folder = containingFolder(uri)
    toolbar.menu.findItem(R.id.action_open_folder).apply {
        isVisible = folder != null
        setOnMenuItemClickListener {
            openFolder(folder ?: return@setOnMenuItemClickListener true)
            true
        }
    }

    photos.pointAt(toolbar, uri)
}

/**
 * Turning a document's pages over for reading in the dark: a PDF's since issue #19,
 * a Word document's since #47, and a .doc, .odt or .rtf's on the prose page.
 *
 * Only where the page is handed the message port, see [PageChannel.handedTo], since that is the
 * whole of how it is told. Without it a document still opens in the right mode from the
 * URL, but a control that could not change it would quietly do nothing.
 */
internal fun ViewerActivity.setUpNightMode(toolbar: MaterialToolbar, kind: FileKind) {
    val item = toolbar.menu.findItem(R.id.action_night_mode)
    // Not for a card in place of the document, saying the WebView is too old or isn't there:
    // turning a card dark is not a feature
    val blocked = webView == null || underFloorCard
    if (!kind.turnsOver || !PageChannel.handedTo(kind, pageSearches) || blocked) {
        item.isVisible = false
        return
    }
    item.isVisible = true
    item.isChecked = Settings.night(this)
    item.setOnMenuItemClickListener {
        val on = !it.isChecked
        it.isChecked = on
        Settings.setNight(this, on)
        nightChrome.show(on)
        if (channel.isOpen) loadedNight = on
        channel.tell(PortCommand.nightMode(on))
        true
    }
}

/** Print, through Android's own print screen. Issue #45. */
internal fun ViewerActivity.setUpPrint(toolbar: MaterialToolbar, kind: FileKind, uri: Uri, name: String) {
    val item = toolbar.menu.findItem(R.id.action_print)
    val route = printRoute(kind)
    // A card saying the WebView is too old or isn't there has no document on it to print
    val blocked = webView == null || underFloorCard
    if (route == null || blocked || !packageManager.hasSystemFeature(PackageManager.FEATURE_PRINTING)) {
        item.isVisible = false
        return
    }
    item.isVisible = true
    item.setOnMenuItemClickListener {
        print(route, uri, name)
        true
    }
}

internal fun ViewerActivity.print(route: PrintRoute, uri: Uri, name: String) {
    if (route == PrintRoute.FILE && printLocked) {
        Toast.makeText(this, R.string.print_locked, Toast.LENGTH_LONG).show()
        return
    }
    val job = printJobName(name)
    val adapter = when (route) {
        PrintRoute.FILE -> PdfPrintAdapter(contentResolver, uri, job)
        PrintRoute.PAGE -> webView?.createPrintDocumentAdapter(job)
    }
    val started = adapter != null && runCatching {
        checkNotNull(getSystemService(PrintManager::class.java)).print(job, adapter, null)
    }.isSuccess
    if (!started) Toast.makeText(this, R.string.print_failed, Toast.LENGTH_SHORT).show()
}
