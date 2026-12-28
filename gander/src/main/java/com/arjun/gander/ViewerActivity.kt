package com.arjun.gander

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import com.arjun.gander.FileKind.Companion.detect
import com.google.android.material.appbar.MaterialToolbar
import java.io.File

open class ViewerActivity : AppCompatActivity() {

    companion object {
        /** What goes from the menu when the page says its document could not be shown. */
        internal val DOCUMENT_ONLY_ACTIONS = listOf(
            R.id.action_search, R.id.action_night_mode, R.id.action_print,
            R.id.action_go_to_page, R.id.action_contents, R.id.action_text_size,
        )

        const val EXTRA_PATH = "path"

        /** The document id of the folder Gander listed the file in, for Next file where its provider can't say. */
        const val EXTRA_FOLDER = "folder"

        /**
         * The one part of the cache Gander's FileProvider covers: the files of its own the viewer
         * can share, which are text another app shared and About's pages.
         */
        fun shareableDir(context: Context): File = File(context.cacheDir, "shared").apply { mkdirs() }
        private const val STATE_COPY_SOURCE = "copy_source"
        internal const val STATE_ARCHIVE_FOLDER = "archive_folder"
        internal const val STATE_ARCHIVE_CODE_PAGE = "archive_code_page"
        private const val STATE_SIMPLE_VIEW = "simple_view"
        private const val STATE_AS_TEXT = "as_text"

        /**
         * Opens a PDF in the simple view whatever the WebView, so that a phone pdf.js runs on can
         * show it. Read only by a debuggable build: see [pdfRouteHere].
         */
        const val EXTRA_SIMPLE_VIEW = "com.arjun.gander.SIMPLE_VIEW"

        /** The keys a WebView scrolls a document by. */
        private val SCROLL_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END,
        )

        /**
         * This activity again, under the name Gander's own screens open it by.
         *
         * A subclass, InternalViewer, so that it can be declared not exported and nothing outside
         * Gander can start it, which lets the activity tell a file Gander chose from one another app
         * handed it. The exported name is the door for other apps, and through it only a
         * content URI from someone else's provider comes in, the grant that came with it
         * being the whole of what Gander may read. Gander's own URIs and paths are refused
         * there, because each reads with Gander's access rather than the sender's:
         * - a file:// path or the path extra, anything Gander's own storage holds, such as
         *   the Recents file, or /dev/zero, which never ends;
         * - its FileProvider, which covers the cache and the thumbnails of the reader's
         *   documents in it;
         * - ArchiveProvider, which reads whatever archive its URI names: a folder the reader
         *   granted, or a file in Recents.
         * And only a file opened from Gander's own screens goes into Recents, so another app
         * cannot plant an entry there under a name of its choosing.
         *
         * Nothing would leave the phone either way, since nothing can, but another app has
         * no business deciding what Gander shows.
         */
        const val INTERNAL_VIEWER = "com.arjun.gander.InternalViewer"
    }

    internal var webView: ScrollProbeWebView? = null

    /** The scroll thumb beside every WebView page but a picture's. See [FastScroll]. */
    internal val fastScroll: FastScroll by lazy {
        FastScroll(
            this, { webView },
            grabbed = {
                documentChrome?.grabbed()
                channel.tell(PortCommand.moved())
            },
            released = { event ->
                documentChrome?.touched(event)
                readout.restartIdle()
            },
            dragReadout = { readout.dragged(it) },
        )
    }

    /**
     * Whether the page on show searches its own text over the channel, see [searchesInPage],
     * rather than being searched by Chromium's own find. Decided once the WebView exists.
     */
    internal var pageSearches = false

    /**
     * Whether the page on show is the card saying the WebView is too old for the file's format,
     * see [webViewFloorParams], which has no document on it to search, size, turn over or print.
     * Decided once the WebView exists, since each answer asks the package manager.
     */
    internal var underFloorCard = false

    /** A video or a track, while one is on show. See [PlayerScreen]. Read by tests. */
    internal var playerScreen: PlayerScreen? = null
        private set

    /** The list of what is in a zip, when this is one. */
    internal var archiveBrowser: ArchiveBrowser? = null

    /** Where that list reads the archive; tests swap in one that runs inline. */
    @androidx.annotation.VisibleForTesting
    internal var archiveLoader: java.util.concurrent.Executor? = null

    /** The file the destination picker is currently open for. */
    internal var copySource: Uri? = null

    /** Whether the PDF on show asked for a password. See [PortMessage.Locked]. Read by tests. */
    @androidx.annotation.VisibleForTesting
    internal var printLocked = false
        private set

    /** Whether the reader asked for a PDF's simple view, which the viewer is rebuilt to show. */
    internal var simpleAsked = false

    /** Whether the reader asked to see a Markdown file or a web page as text: see [setUpShowAsText]. */
    internal var asTextAsked = false

    /** Whether the card on show has a button for the simple view, which asks over the channel. */
    internal var cardOffersSimple = false

    /** The box offering a tapped link's address, while it is up: see [offerAddress]. */
    internal var linkOffer: AlertDialog? = null

    /** Whether the page has put up its card saying the document could not be shown. */
    internal var documentFailed = false

    /** Hands the file on show to another app, for that card's button. */
    internal var openElsewhere: (() -> Unit)? = null

    /** The simple view's renderer and the pages it serves, while a PDF is shown there. */
    @Volatile
    internal var simplePdf: SimplePdf? = null

    /** The title bar over a document, which goes up out of sight as it is read. See [DocumentChrome]. Read by tests. */
    internal var documentChrome: DocumentChrome? = null
        private set

    /** The double tap of a document's pages or a picture in the WebView. See [DoubleTapZoom]. */
    internal var doubleTapZoom: DoubleTapZoom? = null

    /** The photos of the folder a photo was opened from, a swipe apart. Read by tests. */
    internal val photoPager: PhotoPager?
        get() = photos.photoPager

    internal val createDocument = CreateTypedDocument()

    /** Writes the open file wherever the reader points the picker. See [SaveCopy]. */
    @androidx.annotation.VisibleForTesting
    internal val copier by lazy { SaveCopy(this) }

    internal val saveCopy = registerForActivityResult(createDocument) { dest ->
        val src = copySource
        copySource = null
        if (dest != null && src != null) copier.copy(src, dest)
    }

    /** A picture, or a folder's photos, with Rotate and Delete. See [FolderPhotos]. */
    internal val photos = FolderPhotos(this, object : FolderPhotos.Host {
        override val readout get() = this@ViewerActivity.readout
        override val nightChrome get() = this@ViewerActivity.nightChrome

        override fun <T> offMain(then: (T) -> Unit, ask: (Context) -> T) = this@ViewerActivity.offMain(then, ask)

        override fun touchExplorationOn() = this@ViewerActivity.touchExplorationOn()

        override fun applySystemBarInsets(root: View) = this@ViewerActivity.applySystemBarInsets(root)

        override fun showWeb(container: FrameLayout, uri: Uri, kind: FileKind, name: String, ext: String) =
            this@ViewerActivity.showWeb(container, uri, kind, name, ext)

        override fun dropWeb() = this@ViewerActivity.dropWeb()

        override fun pointActionsAt(toolbar: MaterialToolbar, uri: Uri, name: String, ext: String, mime: String?) =
            this@ViewerActivity.pointActionsAt(toolbar, uri, name, ext, mime)

        override fun copying() = copier.saving
    })

    /**
     * The picker outlives the activity if Android reclaims the process while it is
     * open, and the callback is handed the destination but never the source, so
     * without this the save comes back to a null source and silently does nothing.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_COPY_SOURCE, copySource?.toString())
        outState.putString(STATE_ARCHIVE_FOLDER, archiveBrowser?.folder)
        outState.putString(STATE_ARCHIVE_CODE_PAGE, archiveBrowser?.codePage)
        playerScreen?.save(outState)
        outState.putBoolean(STATE_SIMPLE_VIEW, simpleAsked)
        outState.putBoolean(STATE_AS_TEXT, asTextAsked)
        photos.save(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)
        applySystemBarInsets(findViewById(R.id.root))
        onBackPressedDispatcher.addCallback(this, search.backCallback)
        // After the search bar's, so it is asked first: what it closes is over the whole page
        onBackPressedDispatcher.addCallback(this, coverBackCallback)
        onBackPressedDispatcher.addCallback(this, photos.pickBackCallback)
        readout.indicator.setOnClickListener { readout.askForPage() }

        copySource = savedInstanceState?.getString(STATE_COPY_SOURCE)?.let(Uri::parse)
        photos.restore(savedInstanceState)
        simpleAsked = savedInstanceState?.getBoolean(STATE_SIMPLE_VIEW) == true
        asTextAsked = savedInstanceState?.getBoolean(STATE_AS_TEXT) == true

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        // The cross it shows while photos are picked ends the picking, and the arrow leaves
        toolbar.setNavigationOnClickListener { if (photos.picking) photos.stopPicking() else finish() }
        val container = findViewById<FrameLayout>(R.id.container)

        // Files arrive via VIEW (data), the share sheet (EXTRA_STREAM), a plain path extra
        // from Gander itself, or as shared text (EXTRA_TEXT). Who sent them decides which
        // of those may be opened: see INTERNAL_VIEWER.
        val fromGander = componentName.className == INTERNAL_VIEWER
        val handed = intent.data
            ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.getStringExtra(EXTRA_PATH)?.let { Uri.fromFile(File(it)) }
        if (handed != null && !fromGander && !mayOpenFromOutside(handed)) {
            finish()
            return
        }
        // A photo swiped to in a folder's photos is the one to show again, not the one opened
        val swipedTo = FolderPhotos.swipedTo(savedInstanceState)
            ?.takeIf { fromGander && handed != null && inSameTree(it, handed) }
        // The shared-text file is written here, from text the sender handed over, so it
        // is Gander's own URI but never one another app chose.
        val uri = swipedTo ?: handed ?: sharedTextUri()
        if (uri == null) {
            finish()
            return
        }

        val name = resolveDisplayName(uri)
        toolbar.title = name
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: intent.type

        // Picker selections carry a persistable grant, and a file in an added folder is kept
        // open by the folder's; both go in Recents. Anything else throws here and is skipped.
        // A file inside a zip is kept out by name: nothing in a zip is written to the phone,
        // and Recents is on the phone. Only from Gander's own screens: another app offering
        // a persistable grant would otherwise get an entry, under a name of its choosing.
        if (fromGander && uri.scheme == "content" && !ArchiveProvider.isEntry(this, uri)) {
            runCatching {
                if (!Recents.inAddedFolder(this, uri)) {
                    contentResolver.takePersistableUriPermission(
                        uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                Recents.add(this, uri, name)
            }
        }

        fun show(kind: FileKind) {
            when (kind) {
                FileKind.IMAGE, FileKind.IMAGE_WEB -> {
                    photos.floatOverPicture()
                    when {
                        fromGander && DocumentsContract.isTreeUri(uri) -> photos.showPhotos(container, uri, name, mime)
                        kind == FileKind.IMAGE -> photos.showPicture(container, uri, name, ext)
                        else -> showWeb(container, uri, kind, name, ext)
                    }
                }
                FileKind.PLAYER -> playerScreen = PlayerScreen(
                    this, nightChrome, ::touchExplorationOn, ::applySystemBarInsets, savedInstanceState,
                    failed = { showWeb(container, uri, FileKind.UNSUPPORTED, name, ext) },
                ).apply { show(container, uri, name, ext) }
                FileKind.ARCHIVE -> showArchive(container, uri, name, savedInstanceState)
                else -> showWeb(container, uri, kind, name, ext)
            }
            search.setUp(toolbar, kind, pageSearches, underFloorCard)
            setUpActions(toolbar, kind, uri, name, ext, mime)
            // A photo's folder is swiped through instead, and a zip's list has its own way back
            if (fromGander && kind != FileKind.IMAGE && kind != FileKind.IMAGE_WEB && kind != FileKind.ARCHIVE) {
                findNeighbours(toolbar, uri, kind)
            }
            // A document that opens turned over opens with the parts around it dark as well
            if (loadedNight) nightChrome.show(true)
            // What the simple view can't show, under the file's name
            if (kind == FileKind.PDF_SIMPLE) {
                val notesDrawn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                toolbar.subtitle =
                    getString(if (notesDrawn) R.string.simple_view_line_notes else R.string.simple_view_line)
            }
        }

        val detected = detect(ext, mime)
        setUpShowAsText(toolbar, detected)
        if (detected.showsAsText && asTextAsked) {
            toolbar.subtitle = getString(R.string.shown_as_text)
            return show(FileKind.TEXT)
        }
        if (detected == FileKind.PDF) {
            // A PDF bound for the simple view goes there once the file is found to be one it can be
            // handed, and to the card saying pdf.js can't run here otherwise
            if (pdfRouteHere() == PdfRoute.SIMPLE) {
                return whetherWhole(uri) { whole -> show(if (whole) FileKind.PDF_SIMPLE else detected) }
            }
            // The card's button for it is offered on the same terms, and needs the channel to ask over
            if (PageChannel.supported() &&
                pdfCardOffersSimple(engineHere(), webViewProviderIsLocked(), Build.VERSION.SDK_INT)
            ) {
                return whetherWhole(uri) { whole ->
                    cardOffersSimple = whole
                    show(detected)
                }
            }
        }
        // A file for the prose page may be Word's single-file XML, which only the Word page reads,
        // whatever it is named or typed as, and a .dot may be a Graphviz graph, which opens as
        // text (issue #58). See wordFileOpensAs.
        if (detected == FileKind.PROSE) {
            return offMain(::show) { app ->
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { wordFileOpensAs(it, ext) }
                }.getOrNull() ?: detected
            }
        }
        if (!FileKind.isUnknown(detected, ext)) return show(detected)
        // A file of no known format that reads as text opens as text, with no card to tap
        // through, and the line under its name says so. Issue #51.
        whetherText(uri) { text ->
            if (text) toolbar.subtitle = getString(R.string.unknown_shown_as_text)
            show(if (text) FileKind.TEXT else detected)
        }
    }

    /** Gander's own end of the channel to the page, for every page that is given one. */
    internal val channel = PageChannel()

    /** Search in the page on show. See [InPageSearch]. */
    internal val search: InPageSearch by lazy {
        InPageSearch(
            this, channel, { webView },
            opened = {
                documentChrome?.searching(true)
                readout.fader.hideNow()
            },
            closed = { documentChrome?.searching(false) },
        )
    }

    /**
     * The night mode the page was loaded with, so a tap made before the channel exists
     * is not lost. setUpNightMode runs in onCreate and the port only arrives on page
     * finished; in between the item is tappable and there is nowhere to send it. The
     * preference is the truth, so the port corrects the page on the way up, the same
     * way openChannel replays a query typed too early.
     */
    internal var loadedNight = false

    /**
     * Back while a book's page has something for it to do first: the place the reader was at
     * before a link took them to a note. And while a sheet has a cell selected, whose bar Back puts away before it leaves.
     * The page says when there is: see [PortMessage.Covered].
     *
     * Switched off as it fires rather than on the page's word that the thing has closed, so
     * a page that never answers cannot hold on to Back.
     */
    internal val coverBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            isEnabled = false
            channel.tell(PortCommand.closeOver())
        }
    }

    /**
     * Where a document's length and a PDF's page are looked up before the page loads, which
     * means asking its provider and, for the page, reading the start of the file, and where a
     * WebP or PNG is read for whether it moves. Tests swap in one that runs inline.
     */
    @androidx.annotation.VisibleForTesting
    internal var documentLoader: java.util.concurrent.Executor? = null

    /** The viewer's own parts, dark with a document in night mode. See [NightChrome]. */
    internal val nightChrome by lazy { NightChrome(this) }

    /** Where in the document the reader is, and the page or place kept. See [PageReadout]. */
    internal val readout: PageReadout by lazy {
        PageReadout(
            this, nightChrome, channel, { webView },
            searchOpen = { search.isOpen },
            dragging = { fastScroll.dragging },
            touchExploration = ::touchExplorationOn,
        )
    }

    // What the tests read and set, kept where they look for them
    @androidx.annotation.VisibleForTesting
    internal var pageTotal: Int
        get() = readout.pageTotal
        set(value) { readout.pageTotal = value }

    @androidx.annotation.VisibleForTesting
    internal var listedContents: List<ContentsEntry>
        get() = readout.listedContents
        set(value) { readout.listedContents = value }

    @androidx.annotation.VisibleForTesting
    internal fun showContentsList() = readout.showContentsList()

    internal val accessibility: AccessibilityManager? by lazy {
        getSystemService(ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }

    /** The file shared text was written to, which goes when the viewer closes. */
    internal var sharedText: File? = null

    /**
     * The tap highlight goes as the viewer leaves, for the reason MainActivity.onPause gives: a
     * back swipe shows the frame drawn on the way out, and a zip's list, drawn with the home
     * screen's rows, came back with the file just opened still lit.
     */
    override fun onPause() {
        super.onPause()
        window.decorView.isPressed = false
        window.decorView.jumpDrawablesToCurrentState()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        playerScreen?.videoChrome?.focusChanged(hasFocus)
        documentChrome?.focusChanged(hasFocus)
    }

    // A mouse wheel or a touchpad scrolling a document moves its title bar as a finger does. Seen
    // here, before the WebView, which takes them in its own way.
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) documentChrome?.nudged()
        return super.dispatchGenericMotionEvent(event)
    }

    // And so do the keys that scroll it
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in SCROLL_KEYS) documentChrome?.nudged()
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        playerScreen?.started()
        // Delete for good is set in a folder's menu, which may have been changed while this was behind it
        findViewById<MaterialToolbar>(R.id.toolbar)?.menu?.findItem(R.id.action_delete)?.showDelete(this)
    }

    /** A track may play on with the screen off: see [PlayerScreen.stopped]. */
    override fun onStop() {
        playerScreen?.stopped()
        readout.save()
        super.onStop()
    }

    override fun onDestroy() {
        playerScreen?.release()
        doubleTapZoom?.cancel()
        webView?.destroy()
        webView = null
        simplePdf?.close()
        simplePdf = null
        // Written again from the intent whenever the viewer is made again, so only a closing one
        // takes it away
        if (isFinishing) sharedText?.delete()
        super.onDestroy()
    }
}
