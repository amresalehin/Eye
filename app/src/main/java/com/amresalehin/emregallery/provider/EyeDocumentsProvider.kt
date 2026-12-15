package com.amresalehin.emregallery.provider

import android.content.ContentUris
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.provider.MediaStore
import com.amresalehin.emregallery.R
import com.amresalehin.emregallery.data.SmartAlbumStore

/**
 * Custom Android [DocumentsProvider] exposing Emre Gallery's library and Smart Albums
 * to the system file picker so other apps can select organized media directly without
 * exporting duplicates to shared storage.
 */
class EyeDocumentsProvider : DocumentsProvider() {

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cols = projection ?: DEFAULT_ROOT_PROJECTION
        val cursor = MatrixCursor(cols)
        cursor.newRow().apply {
            add(DocumentsContract.Root.COLUMN_ROOT_ID, ROOT_ID)
            add(DocumentsContract.Root.COLUMN_TITLE, "Emre Gallery")
            add(DocumentsContract.Root.COLUMN_SUMMARY, "Smart Albums & Media Library")
            add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, DOC_ROOT)
            add(DocumentsContract.Root.COLUMN_ICON, R.mipmap.ic_launcher)
            add(DocumentsContract.Root.COLUMN_MIME_TYPES, "image/*\nvideo/*")
            add(DocumentsContract.Root.COLUMN_FLAGS, DocumentsContract.Root.FLAG_LOCAL_ONLY)
        }
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cols = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val cursor = MatrixCursor(cols)
        when {
            documentId == DOC_ROOT -> addVirtualDir(cursor, DOC_ROOT, "Emre Gallery")
            documentId == DOC_RECENT_PHOTOS -> addVirtualDir(cursor, DOC_RECENT_PHOTOS, "Recent Photos")
            documentId == DOC_RECENT_VIDEOS -> addVirtualDir(cursor, DOC_RECENT_VIDEOS, "Recent Videos")
            documentId.startsWith(PREFIX_SMART) -> {
                val id = documentId.removePrefix(PREFIX_SMART)
                val name = context?.let { SmartAlbumStore.findById(it, id)?.name } ?: "Smart Album"
                addVirtualDir(cursor, documentId, name)
            }
            documentId.startsWith(PREFIX_MEDIA) -> {
                val mediaUri = Uri.parse(documentId.removePrefix(PREFIX_MEDIA))
                addMediaRowByUri(cursor, documentId, mediaUri)
            }
        }
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cols = projection ?: DEFAULT_DOCUMENT_PROJECTION
        val cursor = MatrixCursor(cols)
        val ctx = context ?: return cursor

        when {
            parentDocumentId == DOC_ROOT -> {
                addVirtualDir(cursor, DOC_RECENT_PHOTOS, "Recent Photos")
                addVirtualDir(cursor, DOC_RECENT_VIDEOS, "Recent Videos")
                for (album in SmartAlbumStore.loadAll(ctx)) {
                    addVirtualDir(cursor, PREFIX_SMART + album.id, "Smart: ${album.name}")
                }
            }
            parentDocumentId == DOC_RECENT_PHOTOS -> {
                queryMediaStore(cursor, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, isVideo = false, limit = 100)
            }
            parentDocumentId == DOC_RECENT_VIDEOS -> {
                queryMediaStore(cursor, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, isVideo = true, limit = 100)
            }
            parentDocumentId.startsWith(PREFIX_SMART) -> {
                // Expose recent matching photos/videos for the selected Smart Album
                val id = parentDocumentId.removePrefix(PREFIX_SMART)
                val album = SmartAlbumStore.findById(ctx, id)
                if (album != null && album.query.contains("type:video", ignoreCase = true)) {
                    queryMediaStore(cursor, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, isVideo = true, limit = 80)
                } else {
                    queryMediaStore(cursor, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, isVideo = false, limit = 80)
                }
            }
        }
        return cursor
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?
    ): ParcelFileDescriptor {
        val ctx = context ?: throw IllegalStateException("Context unavailable")
        require(documentId.startsWith(PREFIX_MEDIA)) { "Unsupported documentId: $documentId" }
        val mediaUri = Uri.parse(documentId.removePrefix(PREFIX_MEDIA))
        return ctx.contentResolver.openFileDescriptor(mediaUri, "r", signal)
            ?: throw IllegalStateException("Unable to open media: $mediaUri")
    }

    private fun addVirtualDir(cursor: MatrixCursor, docId: String, name: String) {
        cursor.newRow().apply {
            add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId)
            add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, name)
            add(DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.MIME_TYPE_DIR)
            add(DocumentsContract.Document.COLUMN_FLAGS, 0)
            add(DocumentsContract.Document.COLUMN_SIZE, null)
            add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, System.currentTimeMillis())
        }
    }

    private fun queryMediaStore(cursor: MatrixCursor, contentUri: Uri, isVideo: Boolean, limit: Int) {
        val ctx = context ?: return
        val proj = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        runCatching {
            ctx.contentResolver.query(
                contentUri,
                proj,
                null,
                null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { c ->
                var count = 0
                while (c.moveToNext() && count < limit) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: "media_$id"
                    val mime = c.getString(2) ?: if (isVideo) "video/mp4" else "image/jpeg"
                    val size = c.getLong(3)
                    val mod = c.getLong(4) * 1000L
                    val itemUri = ContentUris.withAppendedId(contentUri, id)
                    cursor.newRow().apply {
                        add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, PREFIX_MEDIA + itemUri.toString())
                        add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, name)
                        add(DocumentsContract.Document.COLUMN_MIME_TYPE, mime)
                        add(DocumentsContract.Document.COLUMN_FLAGS, 0)
                        add(DocumentsContract.Document.COLUMN_SIZE, size)
                        add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, mod)
                    }
                    count++
                }
            }
        }
    }

    private fun addMediaRowByUri(cursor: MatrixCursor, docId: String, uri: Uri) {
        val ctx = context ?: return
        val proj = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
        runCatching {
            ctx.contentResolver.query(uri, proj, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    cursor.newRow().apply {
                        add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId)
                        add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, c.getString(0) ?: "Media")
                        add(DocumentsContract.Document.COLUMN_MIME_TYPE, c.getString(1) ?: "image/jpeg")
                        add(DocumentsContract.Document.COLUMN_FLAGS, 0)
                        add(DocumentsContract.Document.COLUMN_SIZE, c.getLong(2))
                        add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, c.getLong(3) * 1000L)
                    }
                }
            }
        }
    }

    companion object {
        private const val ROOT_ID = "eye_root"
        private const val DOC_ROOT = "doc_root"
        private const val DOC_RECENT_PHOTOS = "doc_recent_photos"
        private const val DOC_RECENT_VIDEOS = "doc_recent_videos"
        private const val PREFIX_SMART = "smart:"
        private const val PREFIX_MEDIA = "media:"

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            DocumentsContract.Root.COLUMN_ROOT_ID,
            DocumentsContract.Root.COLUMN_MIME_TYPES,
            DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.COLUMN_ICON,
            DocumentsContract.Root.COLUMN_TITLE,
            DocumentsContract.Root.COLUMN_SUMMARY,
            DocumentsContract.Root.COLUMN_DOCUMENT_ID
        )

        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS,
            DocumentsContract.Document.COLUMN_SIZE
        )
    }
}
