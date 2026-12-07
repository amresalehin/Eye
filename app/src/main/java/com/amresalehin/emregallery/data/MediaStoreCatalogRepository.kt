package com.amresalehin.emregallery.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class MediaCatalogResult(
    val items: List<MediaItem>,
    val successful: Boolean,
    val scannedCount: Int = 0,
    val updatedCount: Int = 0
)

/**
 * Reuses a cached catalogue row when MediaStore metadata is unchanged. The resolved capture date
 * is intentionally not compared with the freshly queried DATE_TAKEN value: the cached value may
 * have come from EXIF, XMP, or a Google Photos Takeout sidecar.
 */
internal fun canReuseMediaCatalogEntry(previous: MediaItem, scanned: MediaItem): Boolean =
    previous.uri == scanned.uri &&
        previous.id == scanned.id &&
        previous.name == scanned.name &&
        previous.mimeType == scanned.mimeType &&
        previous.dateAddedSeconds == scanned.dateAddedSeconds &&
        previous.dateModifiedSeconds == scanned.dateModifiedSeconds &&
        previous.mediaStoreDateTakenMillis == scanned.mediaStoreDateTakenMillis &&
        previous.sizeBytes == scanned.sizeBytes &&
        previous.width == scanned.width &&
        previous.height == scanned.height &&
        previous.relativePath == scanned.relativePath &&
        previous.isVideo == scanned.isVideo &&
        previous.durationMillis == scanned.durationMillis &&
        previous.isTrashed == scanned.isTrashed &&
        previous.orientationDegrees == scanned.orientationDegrees

/**
 * Aves-inspired catalogue refresh: scan MediaStore metadata in one cursor, reuse unchanged
 * entries, resolve capture dates only for new/modified rows, and remove rows absent from the
 * successful scan. No thumbnail decoding occurs during this operation.
 *
 * The app keeps the resulting metadata catalogue in a small local binary cache and applies the
 * currently selected sort/group settings to the complete in-memory collection.
 */
class MediaStoreCatalogRepository(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    internal suspend fun synchronize(previousItems: List<MediaItem>): MediaCatalogResult =
        withContext(Dispatchers.IO) {
            val scannedItems = queryCompleteCatalog()
                ?: return@withContext MediaCatalogResult(previousItems, successful = false)

            val previousByUri = previousItems.associateBy { it.uri }
            val unchanged = ArrayList<MediaItem>(scannedItems.size)
            val changed = ArrayList<MediaItem>()
            scannedItems.forEach { scanned ->
                val previous = previousByUri[scanned.uri]
                if (previous != null && canReuseMediaCatalogEntry(previous, scanned)) {
                    unchanged += previous
                } else {
                    changed += scanned
                }
            }

            val resolvedChanges = if (changed.isEmpty()) {
                emptyList()
            } else {
                MediaCaptureDateResolver.resolveCaptureDates(context, changed)
            }
            val ordered = (unchanged + resolvedChanges).sortedWith(
                compareByDescending<MediaItem> {
                    if (it.dateTakenMillis > 0L) it.dateTakenMillis else it.dateAddedSeconds * 1_000L
                }.thenByDescending { it.id }.thenBy { it.uri }
            )
            MediaCatalogResult(
                items = ordered,
                successful = true,
                scannedCount = scannedItems.size,
                updatedCount = changed.size
            )
        }

    /**
     * Reads metadata only. The query is ordered by modification time so providers that stream
     * results can return recently changed rows first, as in Aves; all rows are still consumed
     * before the result is considered authoritative for deletion reconciliation.
     */
    private fun queryCompleteCatalog(): List<MediaItem>? {
        val filesUri = MediaStore.Files.getContentUri(EXTERNAL_VOLUME)
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.ORIENTATION)
            add(MediaStore.MediaColumns.RELATIVE_PATH)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.VOLUME_NAME)
            add(MediaStore.Video.VideoColumns.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(MediaStore.MediaColumns.IS_TRASHED)
        }.toTypedArray()
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        val sortOrder = buildString {
            append("${MediaStore.MediaColumns.DATE_MODIFIED} DESC, ${MediaStore.MediaColumns._ID} DESC")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                append(", ${MediaStore.MediaColumns.VOLUME_NAME} ASC")
            }
        }

        val cursor = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val queryArgs = Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                    putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    }
                }
                val bundleCursor = try {
                    resolver.query(filesUri, projection, queryArgs, null)
                } catch (error: SecurityException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "MediaStore catalogue bundle query failed; using compatibility query", error)
                    null
                }
                bundleCursor ?: resolver.query(filesUri, projection, selection, selectionArgs, sortOrder)
            } else {
                resolver.query(filesUri, projection, selection, selectionArgs, sortOrder)
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "MediaStore catalogue access denied", error)
            return null
        } catch (error: Exception) {
            Log.w(TAG, "MediaStore catalogue query failed", error)
            return null
        } ?: return null

        return try {
            cursor.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val addedCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val modifiedCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val sizeCol = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val widthCol = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val heightCol = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val orientationCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.ORIENTATION)
                } else {
                    -1
                }
                val pathCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val takenCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val typeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val volumeCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                } else {
                    -1
                }
                val durationCol = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
                val trashedCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                } else {
                    -1
                }

                val items = ArrayList<MediaItem>()
                val seenUris = HashSet<String>()
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val type = c.getInt(typeCol)
                    val isVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    if (!isVideo && type != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) continue

                    val name = c.getString(nameCol) ?: "Untitled"
                    val mimeType = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol) else null
                    if (!MediaRepository.isSupportedMedia(name, mimeType, isVideo)) continue

                    val volumeName = if (volumeCol >= 0 && !c.isNull(volumeCol)) {
                        c.getString(volumeCol)?.takeIf { it.isNotBlank() } ?: EXTERNAL_VOLUME
                    } else {
                        EXTERNAL_VOLUME
                    }
                    val collectionUri = when {
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ->
                            if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        isVideo -> MediaStore.Video.Media.getContentUri(volumeName)
                        else -> MediaStore.Images.Media.getContentUri(volumeName)
                    }
                    val itemUri = ContentUris.withAppendedId(collectionUri, id).toString()
                    if (!seenUris.add(itemUri)) continue

                    val dateAddedSeconds = if (addedCol >= 0 && !c.isNull(addedCol)) c.getLong(addedCol) else 0L
                    val dateTakenMillis = if (takenCol >= 0 && !c.isNull(takenCol)) c.getLong(takenCol) else 0L
                    items += MediaItem(
                        id = id,
                        uri = itemUri,
                        name = name,
                        mimeType = mimeType,
                        dateAddedSeconds = dateAddedSeconds,
                        dateTakenMillis = dateTakenMillis,
                        sizeBytes = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L,
                        width = if (widthCol >= 0 && !c.isNull(widthCol)) c.getInt(widthCol) else 0,
                        height = if (heightCol >= 0 && !c.isNull(heightCol)) c.getInt(heightCol) else 0,
                        relativePath = if (pathCol >= 0 && !c.isNull(pathCol)) c.getString(pathCol).orEmpty() else "",
                        isVideo = isVideo,
                        durationMillis = if (isVideo && durationCol >= 0 && !c.isNull(durationCol)) c.getLong(durationCol) else 0L,
                        isTrashed = trashedCol >= 0 && !c.isNull(trashedCol) && c.getInt(trashedCol) != 0,
                        orientationDegrees = if (isVideo && orientationCol >= 0 && !c.isNull(orientationCol)) c.getInt(orientationCol) else 0,
                        dateModifiedSeconds = if (modifiedCol >= 0 && !c.isNull(modifiedCol)) c.getLong(modifiedCol) else 0L,
                        mediaStoreDateTakenMillis = dateTakenMillis
                    )
                }
                items
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "MediaStore catalogue cursor access denied; retaining the previous catalogue", error)
            null
        } catch (error: Exception) {
            Log.w(TAG, "MediaStore catalogue cursor failed; retaining the previous catalogue", error)
            null
        }
    }

    companion object {
        private const val TAG = "MediaStoreCatalog"
        private const val EXTERNAL_VOLUME = "external"
    }
}
