package com.amresalehin.emregallery.core.catalog

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

data class MediaLoadResult(val items: List<MediaItem>, val successfulCollections: Int)
internal data class MediaPageCursor(
    val displayTimestampMillis: Long,
    val mediaId: Long,
    val volumeName: String = ""
)
internal fun isMediaPageCursorAfter(
    candidate: MediaPageCursor,
    current: MediaPageCursor
): Boolean = when {
    candidate.displayTimestampMillis != current.displayTimestampMillis ->
        candidate.displayTimestampMillis < current.displayTimestampMillis
    candidate.mediaId != current.mediaId ->
        candidate.mediaId < current.mediaId
    else -> candidate.volumeName > current.volumeName
}

internal fun appendUniqueMediaItems(
    target: MutableList<MediaItem>,
    seenUris: MutableSet<String>,
    incoming: Iterable<MediaItem>
) {
    incoming.forEach { item ->
        if (seenUris.add(item.uri)) target.add(item)
    }
}

internal fun mergeMediaItemsByUri(
    existing: List<MediaItem>,
    incoming: List<MediaItem>
): List<MediaItem> {
    val merged = ArrayList<MediaItem>(existing.size + incoming.size)
    val seenUris = HashSet<String>(existing.size + incoming.size)
    appendUniqueMediaItems(merged, seenUris, existing)
    appendUniqueMediaItems(merged, seenUris, incoming)
    return merged
}
internal data class MediaPage(
    val items: List<MediaItem>,
    val nextCursor: MediaPageCursor?,
    val hasMore: Boolean,
    val successful: Boolean,
    val retryable: Boolean = true
)

internal fun mediaDisplayTimestamp(dateTakenMillis: Long, dateAddedSeconds: Long): Long =
    if (dateTakenMillis > 0L) dateTakenMillis else dateAddedSeconds * 1_000L
internal fun mediaDisplayTimestamp(item: MediaItem): Long =
    mediaDisplayTimestamp(item.dateTakenMillis, item.dateAddedSeconds)

internal fun mediaPageCursorFor(item: MediaItem): MediaPageCursor {
    val volumeName = android.net.Uri.parse(item.uri).pathSegments.firstOrNull().orEmpty()
    return MediaPageCursor(mediaDisplayTimestamp(item), item.id, volumeName)
}
/**
 * Builds the keyset WHERE clause for one MediaStore page.
 *
 * ContentResolver binds selection arguments as TEXT. The timestamp CASE expression has no
 * column affinity, so numeric cursor values must be explicitly cast before comparison.
 * Without these casts, SQLite can compare the numeric expression against a TEXT parameter
 * by storage class rather than numeric value, causing paging to repeat rows instead of advance.
 */
internal fun buildMediaPageSelection(
    after: MediaPageCursor?,
    includeVolumeTieBreak: Boolean
): String {
    val ts = "(CASE WHEN ${MediaStore.MediaColumns.DATE_TAKEN} > 0 " +
        "THEN ${MediaStore.MediaColumns.DATE_TAKEN} " +
        "ELSE ${MediaStore.MediaColumns.DATE_ADDED} * 1000 END)"
    val idCol = MediaStore.MediaColumns._ID
    return buildString {
        append("${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)")
        if (after != null) {
            append(" AND ($ts < CAST(? AS INTEGER) OR ($ts = CAST(? AS INTEGER) AND ($idCol < CAST(? AS INTEGER)")
            if (includeVolumeTieBreak && after.volumeName.isNotBlank()) {
                append(" OR ($idCol = CAST(? AS INTEGER) AND ${MediaStore.MediaColumns.VOLUME_NAME} > ?)")
            }
            append(")))")
        }
    }
}

/**
 * MediaStore is the sole catalogue for device photos and videos. No local database mirrors
 * MediaStore rows. Gallery pages use a deterministic keyset (display timestamp, then ID);
 * Kotlin handles sorting and filtering on the loaded snapshot. MediaStore notifications
 * restart paging to reconcile additions, edits, permission changes, and deletions.
 */
class MediaRepository(
    private val resolver: ContentResolver,
    private val appContext: Context? = null
) {
    internal suspend fun loadMediaPage(
        pageSize: Int = DEFAULT_PAGE_SIZE,
        after: MediaPageCursor? = null
    ): MediaPage = withContext(Dispatchers.IO) {
        queryMediaPageWithRetry(pageSize.coerceAtLeast(1), after)
    }

    private suspend fun queryMediaPageWithRetry(
        pageSize: Int,
        after: MediaPageCursor?
    ): MediaPage {
        repeat(MAX_PAGE_QUERY_ATTEMPTS) { attempt ->
            val page = queryMediaPage(pageSize, after)
            if (page.successful) {
                val context = appContext ?: return page
                return page.copy(
                    items = MediaCaptureDateResolver.resolveCaptureDates(context, page.items)
                )
            }
            if (!page.retryable || attempt == MAX_PAGE_QUERY_ATTEMPTS - 1) {
                return page
            }
            delay(PAGE_QUERY_RETRY_DELAY_MS * (attempt + 1))
        }
        return MediaPage(emptyList(), after, after != null, false)
    }

    suspend fun loadMediaResult(): MediaLoadResult = withContext(Dispatchers.IO) {
        val all = ArrayList<MediaItem>()
        var cursor: MediaPageCursor? = null
        do {
            val page = queryMediaPageWithRetry(DEFAULT_PAGE_SIZE, cursor)
            if (!page.successful) return@withContext MediaLoadResult(emptyList(), 0)
            all.addAll(page.items)
            cursor = page.nextCursor
            if (!page.hasMore) break
        } while (true)
        MediaLoadResult(all.distinctBy { it.uri }, 1)
    }

    suspend fun loadMedia(): List<MediaItem> = loadMediaResult().items

    /**
     * Like [loadMedia] but throws when the MediaStore query failed, so callers that PRUNE
     * derived data never mistake a failed query for "the library is empty".
     */
    suspend fun loadMediaOrThrow(): List<MediaItem> {
        val result = loadMediaResult()
        if (result.successfulCollections <= 0) {
            throw java.io.IOException("MediaStore query failed")
        }
        return result.items
    }

    suspend fun loadMediaInitialResult(limitPerCollection: Int = 60): MediaLoadResult =
        withContext(Dispatchers.IO) {
            val limit = limitPerCollection.coerceAtLeast(0)
            val page = queryMediaPageWithRetry((limit * 2).coerceAtLeast(1), null)
            if (!page.successful) return@withContext MediaLoadResult(emptyList(), 0)
            val images = page.items.filterNot { it.isVideo }.take(limit)
            val videos = page.items.filter { it.isVideo }.take(limit)
            MediaLoadResult((images + videos).distinctBy { it.uri }.sortedWith(mediaDisplayOrder), 1)
        }

    suspend fun loadMediaInitial(limitPerCollection: Int = 60): List<MediaItem> =
        loadMediaInitialResult(limitPerCollection).items

    private fun queryMediaPage(pageSize: Int, after: MediaPageCursor?): MediaPage {
        val filesUri = MediaStore.Files.getContentUri(LEGACY_EXTERNAL_VOLUME)
        val legacyImageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val legacyVideoUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.RELATIVE_PATH)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.VOLUME_NAME)
            }
            add(MediaStore.Video.VideoColumns.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(MediaStore.MediaColumns.IS_TRASHED)
        }.toTypedArray()
        val timestampExpression =
            "(CASE WHEN ${MediaStore.MediaColumns.DATE_TAKEN} > 0 " +
                "THEN ${MediaStore.MediaColumns.DATE_TAKEN} " +
                "ELSE ${MediaStore.MediaColumns.DATE_ADDED} * 1000 END)"
        val selection = buildMediaPageSelection(
            after = after,
            includeVolumeTieBreak = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        )
        val args = buildList {
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
            if (after != null) {
                add(after.displayTimestampMillis.toString())
                add(after.displayTimestampMillis.toString())
                add(after.mediaId.toString())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && after.volumeName.isNotBlank()) {
                    add(after.mediaId.toString())
                    add(after.volumeName)
                }
            }
        }.toTypedArray()
        val sortOrder = buildString {
            append("$timestampExpression DESC, ${MediaStore.MediaColumns._ID} DESC")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                append(", ${MediaStore.MediaColumns.VOLUME_NAME} ASC")
            }
        }
        val sqlLimit = pageSize + 64
        val sqlLimitApplied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val cursor = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val queryArgs = Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                    putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
                    if (sqlLimitApplied) {
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                        putInt(ContentResolver.QUERY_ARG_LIMIT, sqlLimit)
                    }
                }
                val bundleCursor = try {
                    resolver.query(filesUri, projection, queryArgs, null)
                } catch (error: SecurityException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "MediaStore bundle query failed; retrying with the compatibility overload", error)
                    null
                }
                bundleCursor ?: resolver.query(filesUri, projection, selection, args, sortOrder)
            } else {
                resolver.query(filesUri, projection, selection, args, sortOrder)
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "MediaStore query was denied; media pagination will remain resumable", error)
            return MediaPage(emptyList(), after, after != null, false, false)
        } catch (error: Exception) {
            Log.w(TAG, "MediaStore page query failed; media pagination will remain resumable", error)
            return MediaPage(emptyList(), after, after != null, false, true)
        }
        if (cursor == null) {
            Log.w(TAG, "MediaStore returned a null cursor; media pagination will remain resumable")
            return MediaPage(emptyList(), after, after != null, false, true)
        }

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
                val orientationCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) c.getColumnIndex(MediaStore.MediaColumns.ORIENTATION) else -1
                val pathCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val takenCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val typeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val volumeCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                } else {
                    -1
                }
                val durationCol = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
                val trashedCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED) else -1
                val rows = ArrayList<MediaItem>(pageSize + 1)
                val seenUris = HashSet<String>(pageSize + 1)
                var rawRowsRead = 0
                var lastRawCursor: MediaPageCursor? = null
                while (c.moveToNext() && rows.size <= pageSize) {
                    rawRowsRead++
                    val id = c.getLong(idCol)
                    val dateAddedSeconds = if (addedCol >= 0 && !c.isNull(addedCol)) c.getLong(addedCol) else 0L
                    val dateTakenMillis = if (takenCol >= 0 && !c.isNull(takenCol)) c.getLong(takenCol) else 0L
                    val volumeName = if (volumeCol >= 0 && !c.isNull(volumeCol)) {
                        c.getString(volumeCol)?.takeIf { it.isNotBlank() } ?: LEGACY_EXTERNAL_VOLUME
                    } else {
                        LEGACY_EXTERNAL_VOLUME
                    }
                    lastRawCursor = MediaPageCursor(
                        mediaDisplayTimestamp(dateTakenMillis, dateAddedSeconds),
                        id,
                        volumeName
                    )

                    val type = c.getInt(typeCol)
                    val isVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    if (!isVideo && type != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) continue
                    val name = c.getString(nameCol) ?: "Untitled"
                    val mime = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol) else null
                    if (!isSupportedMedia(name, mime, isVideo)) continue
                    val collectionUri = when {
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> {
                            if (isVideo) legacyVideoUri else legacyImageUri
                        }
                        isVideo -> MediaStore.Video.Media.getContentUri(volumeName)
                        else -> MediaStore.Images.Media.getContentUri(volumeName)
                    }
                    val itemUri = ContentUris.withAppendedId(collectionUri, id).toString()
                    // Duplicate provider rows must not generate duplicate gallery tiles.
                    if (!seenUris.add(itemUri)) continue
                    rows.add(
                        MediaItem(
                            id = id,
                            uri = itemUri,
                            name = name,
                            mimeType = mime,
                            dateAddedSeconds = dateAddedSeconds,
                            dateTakenMillis = dateTakenMillis,
                            dateModifiedSeconds = if (modifiedCol >= 0 && !c.isNull(modifiedCol)) c.getLong(modifiedCol) else 0L,
                            mediaStoreDateTakenMillis = dateTakenMillis,
                            sizeBytes = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L,
                            width = if (widthCol >= 0 && !c.isNull(widthCol)) c.getInt(widthCol) else 0,
                            height = if (heightCol >= 0 && !c.isNull(heightCol)) c.getInt(heightCol) else 0,
                            relativePath = if (pathCol >= 0 && !c.isNull(pathCol)) c.getString(pathCol).orEmpty() else "",
                            isVideo = isVideo,
                            durationMillis = if (isVideo && durationCol >= 0 && !c.isNull(durationCol)) c.getLong(durationCol) else 0L,
                            isTrashed = trashedCol >= 0 && !c.isNull(trashedCol) && c.getInt(trashedCol) != 0,
                            orientationDegrees = if (isVideo && orientationCol >= 0 && !c.isNull(orientationCol)) c.getInt(orientationCol) else 0
                        )
                    )
                }
                val hasMore = rows.size > pageSize || (sqlLimitApplied && rawRowsRead >= sqlLimit)
                val items = if (rows.size > pageSize) rows.subList(0, pageSize).toList() else rows.toList()
                val nextCursor = if (rows.size > pageSize) {
                    items.lastOrNull()?.let(::mediaPageCursorFor)
                } else {
                    lastRawCursor ?: items.lastOrNull()?.let(::mediaPageCursorFor)
                }
                MediaPage(items, nextCursor, hasMore, true)
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "MediaStore cursor access was denied; keeping the page cursor unchanged", error)
            MediaPage(emptyList(), after, after != null, false, false)
        } catch (error: Exception) {
            Log.w(TAG, "MediaStore cursor processing failed; keeping the page cursor unchanged", error)
            MediaPage(emptyList(), after, after != null, false, true)
        }
    }

    companion object {
        private const val TAG = "MediaRepository"
        private const val LEGACY_EXTERNAL_VOLUME = "external"
        private const val DEFAULT_PAGE_SIZE = 600
        private const val MAX_PAGE_QUERY_ATTEMPTS = 3
        private const val PAGE_QUERY_RETRY_DELAY_MS = 120L
        private val mediaDisplayOrder =
            compareByDescending<MediaItem> { mediaDisplayTimestamp(it) }.thenByDescending { it.id }
        private val NON_MEDIA_EXTENSIONS = setOf(
            "xml", "txt", "json", "html", "htm", "css", "js", "bin", "pdf",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "zip", "rar", "7z", "tar", "gz",
            "apk", "dat", "db", "log", "sqlite", "properties", "yaml", "yml", "ini", "cfg",
            "sh", "py", "java", "kt", "class", "dex", "tmp", "temp", "bak", "nomedia",
            "srt", "vtt", "sub", "lrc", "meta", "downloading", "part", "crdownload"
        )
        private val VALID_IMAGE_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif",
            "dng", "cr2", "nef", "arw", "raw", "ico", "svg"
        )
        private val VALID_VIDEO_EXTENSIONS = setOf(
            "mp4", "mkv", "webm", "avi", "mov", "3gp", "flv", "m4v", "ts", "wmv", "mpg", "mpeg"
        )

        fun isSupportedMedia(name: String, mimeType: String?, isVideo: Boolean): Boolean {
            val dotIdx = name.lastIndexOf('.')
            val ext = if (dotIdx >= 0 && dotIdx < name.length - 1) {
                name.substring(dotIdx + 1).trim().lowercase(Locale.ROOT)
            } else ""
            if (ext.isNotEmpty() && ext in NON_MEDIA_EXTENSIONS) return false
            val mime = mimeType?.trim()
            if (mime != null) {
                if (mime.equals("text/xml", true) || mime.equals("application/xml", true) ||
                    (mime.contains("xml", ignoreCase = true) && !mime.contains("svg", ignoreCase = true)) ||
                    mime.equals("text/plain", true) || mime.equals("application/json", true) ||
                    mime.equals("text/html", true) || mime.equals("application/zip", true) ||
                    mime.equals("application/pdf", true) || mime.startsWith("text/", ignoreCase = true)
                ) return false
            }
            return if (isVideo) {
                (ext.isNotEmpty() && ext in VALID_VIDEO_EXTENSIONS) ||
                    (mime != null && mime.startsWith("video/", ignoreCase = true))
            } else {
                (ext.isNotEmpty() && ext in VALID_IMAGE_EXTENSIONS) ||
                    (mime != null && mime.startsWith("image/", ignoreCase = true))
            }
        }
    }
}
