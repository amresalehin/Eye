package com.arjun.gander

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import com.google.android.material.appbar.MaterialToolbar
import java.io.File
import java.util.concurrent.Executors

/**
 * Next file and Previous file, once the folder has been read, for a file from a folder added
 * in Gander. Issue #87. A document gets them in the menu, greyed at either end of the folder,
 * and a video or a track gets the player's own buttons. Nothing is offered for a file alone
 * in its folder, or one another app opened, which comes without its folder.
 */
internal fun ViewerActivity.findNeighbours(toolbar: MaterialToolbar, uri: Uri, kind: FileKind) {
    if (!DocumentsContract.isTreeUri(uri)) return
    val openedIn = intent.getStringExtra(ViewerActivity.EXTRA_FOLDER)
    offMain({ found: Neighbours? ->
        if (found == null || !found.any) return@offMain
        val back = found.previous?.let { doc -> { stepTo(uri, doc, forward = false) } }
        val on = found.next?.let { doc -> { stepTo(uri, doc, forward = true) } }
        if (kind == FileKind.PLAYER) {
            playerScreen?.stepsTo(back, on)
            return@offMain
        }
        for ((id, go) in listOf(R.id.action_next_file to on, R.id.action_previous_file to back)) {
            toolbar.menu.findItem(id)?.apply {
                isVisible = true
                isEnabled = go != null
                setOnMenuItemClickListener {
                    go?.invoke()
                    true
                }
            }
        }
    }) { app -> neighboursOf(app.contentResolver, uri, Settings.sortOrder(app), openedIn) }
}

/**
 * Opens [to], from the same folder as [from], in a viewer of its own in place of this one, so it
 * is read, routed and filed in Recents as any file opened from the folder is, and Back still
 * goes to the folder. It slides in from the side it lies on.
 */
internal fun ViewerActivity.stepTo(from: Uri, to: ChildDoc, forward: Boolean) {
    // A second tap lands before this viewer has gone, and would open a second one over the first
    if (isFinishing) return
    val target = runCatching { DocumentsContract.buildDocumentUriUsingTree(from, to.docId) }.getOrNull() ?: return
    startActivity(
        Intent()
            .setClassName(this, ViewerActivity.INTERNAL_VIEWER)
            .setData(target)
            .putExtra(ViewerActivity.EXTRA_FOLDER, intent.getStringExtra(ViewerActivity.EXTRA_FOLDER))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )
    finish()
    // Still honoured for the start and finish just made. Its replacement, overrideActivityTransition,
    // is set by the viewer being opened, which would then have to be told which way it came from.
    @Suppress("DEPRECATION")
    overridePendingTransition(
        if (forward) R.anim.file_next_in else R.anim.file_previous_in,
        if (forward) R.anim.file_next_out else R.anim.file_previous_out,
    )
}

/**
 * Offers the file to the apps that open its type, for a file Gander could not show. Not to
 * Gander itself, for the reason Share gives.
 */
internal fun ViewerActivity.openInAnotherApp(uri: Uri, ext: String, mime: String?) {
    val outUri = outgoingUri(uri)
    if (outUri == null) {
        Toast.makeText(this, R.string.open_elsewhere_failed, Toast.LENGTH_SHORT).show()
        return
    }
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(outUri, mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(view, getString(R.string.open_elsewhere))
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, ViewerActivity::class.java)))
    runCatching { startActivity(chooser) }
        .onFailure { Toast.makeText(this, R.string.open_elsewhere_failed, Toast.LENGTH_SHORT).show() }
}

/**
 * [uri] as another app is handed it. Received content:// URIs go out with a read grant passed
 * along; our own file:// URIs (the shared-text temp file) go through the FileProvider.
 */
internal fun ViewerActivity.outgoingUri(uri: Uri): Uri? =
    if (uri.scheme == "content") uri
    else runCatching {
        FileProvider.getUriForFile(this, "$packageName.fileprovider", File(uri.path!!))
    }.getOrNull()

internal fun ViewerActivity.shareFile(uri: Uri, ext: String, mime: String?) {
    val shareUri = outgoingUri(uri)
    if (shareUri == null) {
        Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND)
        .setType(mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*")
        .putExtra(Intent.EXTRA_STREAM, shareUri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // Not to Gander itself, as the home screen's share is not: a file from a zip or
    // the shared-text file would be turned away at the door (see ViewerActivity.INTERNAL_VIEWER),
    // which looks like a crash, and any other file is already open right here.
    val chooser = Intent.createChooser(send, getString(R.string.share_file))
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, ViewerActivity::class.java)))
    // Some Android versions refuse to delegate a tree-derived grant and
    // throw here rather than at read time
    runCatching { startActivity(chooser) }
        .onFailure { Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show() }
}

/**
 * The folder this document is in, for the Files app, or null where its provider has no place
 * on the phone's storage, which hides the menu item. The MediaStore lookup is here because it
 * needs a resolver; the rest is provider id string work in StorageUris.kt.
 */
internal fun ViewerActivity.containingFolder(uri: Uri): Uri? = parentDocUri(
    uri,
    Environment.getExternalStorageDirectory().absolutePath
) { mediaUri ->
    contentResolver.query(mediaUri, arrayOf("_data"), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}

internal fun ViewerActivity.openFolder(folder: Uri) {
    // The system Files app (and most file managers) handle VIEW on a
    // directory document; no grant needed, they have provider access
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR)
    runCatching { startActivity(view) }.onFailure {
        Toast.makeText(this, R.string.no_file_manager, Toast.LENGTH_SHORT).show()
    }
}

/** Shared plain text becomes a temp file shown in the text viewer. */
internal fun ViewerActivity.sharedTextUri(): Uri? {
    val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
    return runCatching {
        val f = File(ViewerActivity.shareableDir(this), "shared-text.txt")
        f.writeText(text)
        sharedText = f
        Uri.fromFile(f)
    }.getOrNull()
}

/**
 * What the exported viewer takes from another app: a content URI on somebody else's
 * provider, read with the grant that came with it. Never a path, and never one of
 * Gander's own providers, all of which are named under its package and read with
 * Gander's access rather than the sender's. Read the way Android reads it to find the
 * provider: the authority decoded, and whatever is before its last @ left off.
 * content://0@... names the same provider, the 0 being the phone's own user, and so
 * does the same with the @ written as %40, whose host is not the provider's, since the
 * host is split out of the authority as written.
 */
internal fun ViewerActivity.mayOpenFromOutside(uri: Uri): Boolean {
    val authority = uri.authority?.substringAfterLast('@') ?: return false
    return uri.scheme == "content" &&
        !authority.equals(packageName, ignoreCase = true) &&
        !authority.startsWith("$packageName.", ignoreCase = true)
}

internal fun ViewerActivity.resolveDisplayName(uri: Uri): String {
    if (uri.scheme == "content") {
        runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    cursor.getString(idx)?.let { return it }
                }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
}

/** A zip, listed rather than drawn. See [ArchiveBrowser]. */
internal fun ViewerActivity.showArchive(container: FrameLayout, uri: Uri, name: String, state: Bundle?) {
    val browser = ArchiveBrowser(
        activity = this,
        toolbar = findViewById(R.id.toolbar),
        // The bar under the toolbar that a save reports on, doing the same job for the
        // list that the home screen's does for a folder
        progress = findViewById(R.id.saveProgress),
        saving = { copier.saving },
        archive = uri,
        archiveName = name,
        restoredFolder = state?.getString(ViewerActivity.STATE_ARCHIVE_FOLDER),
        restoredCodePage = state?.getString(ViewerActivity.STATE_ARCHIVE_CODE_PAGE),
        loader = archiveLoader ?: java.util.concurrent.Executors.newSingleThreadExecutor(),
    )
    archiveBrowser = browser
    browser.attach(container)
}

/**
 * Edge to edge is enforced from targetSdk 35 on, so push the layout out of the
 * status bar, display cutout and navigation bar areas.
 */
internal fun ViewerActivity.applySystemBarInsets(root: View) {
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        WindowInsetsCompat.CONSUMED
    }
}

internal fun ViewerActivity.inFront() = !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

internal fun ViewerActivity.touchExplorationOn(): Boolean =
    accessibility?.isTouchExplorationEnabled == true
