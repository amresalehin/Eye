package com.amresalehin.emregallery.core.catalog

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal data class MediaCatalogResult(
    val items: List<MediaItem>,
    val successful: Boolean,
    val scannedCount: Int = 0,
    val updatedCount: Int = 0,
    val removedCount: Int = 0,
    val usedGenerationDelta: Boolean = false
)

/**
 * Aves-style MediaStore synchronization.
 *
 * On Android 11+, a persisted MediaStore generation checkpoint retrieves only records changed
 * since the previous scan. A lightweight ID/identity pass reconciles deletions, while unchanged
 * records stay in SQLite and keep their already-resolved EXIF/XMP/Takeout capture dates.
 *
 * Older Android versions fall back to a metadata cursor scan and compare rows against the local
 * catalogue, matching Aves' date-modified reconciliation behavior. No image thumbnails are read
 * by this repository.
 */
class MediaStoreCatalogRepository(
    private val context: Context,
    private val database: MediaCatalogDatabase
) {
    private val resolver: ContentResolver = context.contentResolver

    internal suspend fun synchronize(
        previousItems: List<MediaItem>,
        onFastSnapshotReady: ((List<MediaItem>) -> Unit)? = null
    ): MediaCatalogResult =
        withContext(Dispatchers.IO) {
            val previousByVolume = previousItems.groupBy { mediaVolumeName(it.uri) }
            val volumes = externalVolumes()
            if (volumes.isEmpty()) return@withContext MediaCatalogResult(previousItems, successful = false)

            var scannedCount = 0
            var updatedCount = 0
            var totalRemovedCount = 0
            val allRemovedUris = mutableListOf<String>()
            var anyDatabaseMutation = false
            var usedGenerationDelta = false

            for (volumeName in volumes) {
                val version = mediaStoreVersion(volumeName)
                    ?: return@withContext MediaCatalogResult(previousItems, successful = false)
                val generationAtScanStart = mediaStoreGeneration(volumeName)
                val savedState = database.loadVolumeState(volumeName)
                val versionChanged = savedState != null && savedState.version != version
                val canUseGeneration = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    generationAtScanStart != null &&
                    savedState?.generation != null &&
                    !versionChanged

                val volumePreviousList = previousByVolume[volumeName].orEmpty()
                val volumePrevious = volumePreviousList.associateBy { it.uri }

                // Fast path: on Android 11+, MediaStore's generation increments on every insert,
                // update, or delete. When version and generation are unchanged and we already have
                // the catalogue in memory, skip the full IPC scan and SQLite reload entirely.
                if (canUseGeneration &&
                    generationAtScanStart == savedState!!.generation &&
                    volumePrevious.isNotEmpty()
                ) {
                    usedGenerationDelta = true
                    continue
                }

                val seenUris: Set<String>
                val scannedRows: List<MediaItem>

                if (canUseGeneration) {
                    // Reconcile missing content IDs separately from changed records.
                    seenUris = queryCurrentSupportedUris(volumeName)
                        ?: return@withContext MediaCatalogResult(previousItems, successful = false)
                    scannedRows = queryMediaRows(
                        volumeName = volumeName,
                        modifiedAfterGeneration = savedState!!.generation
                    ) ?: return@withContext MediaCatalogResult(previousItems, successful = false)
                    usedGenerationDelta = true
                } else {
                    // First catalogue build, MediaStore database reset, or pre-generation Android.
                    scannedRows = queryMediaRows(volumeName, modifiedAfterGeneration = null)
                        ?: return@withContext MediaCatalogResult(previousItems, successful = false)
                    seenUris = scannedRows.mapTo(HashSet(scannedRows.size)) { it.uri }
                }

                scannedCount += scannedRows.size

                val mustRebuildVolume = versionChanged
                val changedRows = if (mustRebuildVolume) {
                    scannedRows
                } else {
                    scannedRows.filter { scanned ->
                        val known = volumePrevious[scanned.uri]
                        known == null || !canReuseMediaCatalogEntry(known, scanned)
                    }
                }

                // On a cold start with no cached catalogue yet, publish the fast MediaStore cursor
                // snapshot immediately before slow EXIF/video capture-date resolution runs.
                if (previousItems.isEmpty() && scannedRows.isNotEmpty() && onFastSnapshotReady != null) {
                    onFastSnapshotReady(scannedRows)
                }

                val resolvedRows = if (changedRows.isEmpty()) {
                    emptyList()
                } else {
                    MediaCaptureDateResolver.resolveCaptureDates(context, changedRows)
                }
                updatedCount += resolvedRows.size

                val staleVolumeUris = volumePrevious.keys.filter { it !in seenUris }
                if (staleVolumeUris.isNotEmpty()) {
                    allRemovedUris.addAll(staleVolumeUris)
                }
                val removedUris = if (mustRebuildVolume) {
                    emptyList()
                } else {
                    staleVolumeUris
                }
                totalRemovedCount += removedUris.size

                if (mustRebuildVolume || removedUris.isNotEmpty() || resolvedRows.isNotEmpty() || savedState?.generation != generationAtScanStart) {
                    database.applyVolumeDelta(
                        volumeName = volumeName,
                        version = version,
                        // Save the generation observed before querying. Any changes that occur during
                        // this pass are intentionally picked up on the next launch/refresh.
                        generation = generationAtScanStart,
                        removedUris = removedUris,
                        changedItems = resolvedRows,
                        replaceVolume = mustRebuildVolume
                    )
                    if (mustRebuildVolume || removedUris.isNotEmpty() || resolvedRows.isNotEmpty()) {
                        anyDatabaseMutation = true
                    }
                }
            }

            val currentVolumes = volumes.toSet()
            val obsoleteVolumes = database.volumeNamesInDatabase() - currentVolumes
            obsoleteVolumes.forEach { obsolete ->
                database.applyVolumeDelta(
                    volumeName = obsolete,
                    version = "removed",
                    generation = null,
                    removedUris = emptyList(),
                    changedItems = emptyList(),
                    replaceVolume = true
                )
                anyDatabaseMutation = true
            }

            if (allRemovedUris.isNotEmpty()) {
                com.amresalehin.emregallery.core.ui.cleanupDeletedMediaIndexes(context, allRemovedUris)
            }

            val items = if (!anyDatabaseMutation && previousItems.isNotEmpty()) {
                previousItems
            } else {
                database.loadAll()
            }
            MediaCatalogResult(
                items = items,
                successful = true,
                scannedCount = scannedCount,
                updatedCount = updatedCount,
                removedCount = totalRemovedCount.coerceAtLeast((previousItems.size - items.size).coerceAtLeast(0)),
                usedGenerationDelta = usedGenerationDelta
            )
        }

    private fun externalVolumes(): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { MediaStore.getExternalVolumeNames(context).toList().sorted() }
                .getOrDefault(emptyList())
        } else {
            listOf(LEGACY_EXTERNAL_VOLUME)
        }

    private fun mediaStoreVersion(volumeName: String): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { MediaStore.getVersion(context, volumeName) }.getOrNull()
        } else {
            LEGACY_MEDIA_STORE_VERSION
        }

    private fun mediaStoreGeneration(volumeName: String): Long? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { MediaStore.getGeneration(context, volumeName) }.getOrNull()
        } else {
            null
        }

    /**
     * Returns only the identifiers needed for deletion reconciliation. Name and MIME fields
     * prevent unsupported files from being kept as gallery items after a type/extension change.
     */
    private fun queryCurrentSupportedUris(volumeName: String): Set<String>? {
        val filesUri = MediaStore.Files.getContentUri(volumeName)
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.MEDIA_TYPE
        )
        val cursor = queryCursor(
            uri = filesUri,
            projection = projection,
            selection = MEDIA_TYPE_SELECTION,
            selectionArgs = MEDIA_TYPE_ARGS,
            sortOrder = null
        ) ?: return null

        return runCatching {
            cursor.use { c ->
                val idColumn = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeColumn = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val typeColumn = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val uris = HashSet<String>(c.count.coerceAtLeast(0))
                while (c.moveToNext()) {
                    val type = c.getInt(typeColumn)
                    val isVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    if (!isVideo && type != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) continue
                    val name = c.getString(nameColumn) ?: "Untitled"
                    val mime = if (mimeColumn >= 0 && !c.isNull(mimeColumn)) c.getString(mimeColumn) else null
                    if (MediaRepository.isSupportedMedia(name, mime, isVideo)) {
                        val id = c.getLong(idColumn)
                        uris += mediaUriFor(volumeName, id, isVideo).toString()
                    }
                }
                uris
            }
        }.getOrElse {
            Log.w(TAG, "MediaStore identity scan failed for volume=$volumeName", it)
            null
        }
    }

    private fun queryMediaRows(
        volumeName: String,
        modifiedAfterGeneration: Long?
    ): List<MediaItem>? {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.ORIENTATION)
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                add(MediaStore.MediaColumns.DATA)
            }
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            add(MediaStore.Video.VideoColumns.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.MediaColumns.GENERATION_MODIFIED)
                add(MediaStore.MediaColumns.IS_TRASHED)
            }
        }.toTypedArray()

        val selection = if (modifiedAfterGeneration == null) {
            MEDIA_TYPE_SELECTION
        } else {
            "$MEDIA_TYPE_SELECTION AND ${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?"
        }
        val selectionArgs = if (modifiedAfterGeneration == null) {
            MEDIA_TYPE_ARGS
        } else {
            arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                modifiedAfterGeneration.toString()
            )
        }
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC, ${MediaStore.MediaColumns._ID} DESC"
        val cursor = queryCursor(
            uri = MediaStore.Files.getContentUri(volumeName),
            projection = projection,
            selection = selection,
            selectionArgs = selectionArgs,
            sortOrder = sortOrder
        ) ?: return null

        return runCatching {
            cursor.use { c ->
                val idColumn = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeColumn = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val addedColumn = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val modifiedColumn = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val sizeColumn = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val widthColumn = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val heightColumn = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val orientationColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.ORIENTATION)
                } else {
                    -1
                }
                val relativePathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                } else {
                    -1
                }
                val dataPathColumn = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.DATA)
                } else {
                    -1
                }
                val takenColumn = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val typeColumn = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val durationColumn = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
                val trashedColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                } else {
                    -1
                }

                val result = ArrayList<MediaItem>(c.count.coerceAtLeast(0))
                val seen = HashSet<String>(c.count.coerceAtLeast(0))
                while (c.moveToNext()) {
                    val type = c.getInt(typeColumn)
                    val isVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    if (!isVideo && type != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) continue
                    val name = c.getString(nameColumn) ?: "Untitled"
                    val mime = if (mimeColumn >= 0 && !c.isNull(mimeColumn)) c.getString(mimeColumn) else null
                    if (!MediaRepository.isSupportedMedia(name, mime, isVideo)) continue

                    val id = c.getLong(idColumn)
                    val itemUri = mediaUriFor(volumeName, id, isVideo).toString()
                    if (!seen.add(itemUri)) continue

                    val dataPath = if (dataPathColumn >= 0 && !c.isNull(dataPathColumn)) c.getString(dataPathColumn).orEmpty() else ""
                    val relativePath = if (relativePathColumn >= 0 && !c.isNull(relativePathColumn)) {
                        c.getString(relativePathColumn).orEmpty()
                    } else {
                        legacyRelativePath(dataPath)
                    }

                    val rawTaken = if (takenColumn >= 0 && !c.isNull(takenColumn)) c.getLong(takenColumn) else 0L
                    result += MediaItem(
                        id = id,
                        uri = itemUri,
                        name = name,
                        mimeType = mime,
                        dateAddedSeconds = if (addedColumn >= 0 && !c.isNull(addedColumn)) c.getLong(addedColumn) else 0L,
                        dateTakenMillis = rawTaken,
                        sizeBytes = if (sizeColumn >= 0 && !c.isNull(sizeColumn)) c.getLong(sizeColumn) else 0L,
                        width = if (widthColumn >= 0 && !c.isNull(widthColumn)) c.getInt(widthColumn) else 0,
                        height = if (heightColumn >= 0 && !c.isNull(heightColumn)) c.getInt(heightColumn) else 0,
                        relativePath = relativePath,
                        isVideo = isVideo,
                        durationMillis = if (isVideo && durationColumn >= 0 && !c.isNull(durationColumn)) c.getLong(durationColumn) else 0L,
                        isTrashed = trashedColumn >= 0 && !c.isNull(trashedColumn) && c.getInt(trashedColumn) != 0,
                        orientationDegrees = if (isVideo && orientationColumn >= 0 && !c.isNull(orientationColumn)) c.getInt(orientationColumn) else 0,
                        dateModifiedSeconds = if (modifiedColumn >= 0 && !c.isNull(modifiedColumn)) c.getLong(modifiedColumn) else 0L,
                        mediaStoreDateTakenMillis = rawTaken
                    )
                }
                result
            }
        }.getOrElse {
            Log.w(TAG, "MediaStore metadata scan failed for volume=$volumeName", it)
            null
        }
    }

    private fun queryCursor(
        uri: Uri,
        projection: Array<String>,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?
    ): android.database.Cursor? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val args = Bundle().apply {
                    if (selection != null) {
                        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                    }
                    if (sortOrder != null) {
                        putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    }
                }
                try {
                    resolver.query(uri, projection, args, null)
                        ?: resolver.query(uri, projection, selection, selectionArgs, sortOrder)
                } catch (security: SecurityException) {
                    throw security
                } catch (error: Exception) {
                    Log.w(TAG, "MediaStore bundle query failed; using compatibility query", error)
                    resolver.query(uri, projection, selection, selectionArgs, sortOrder)
                }
            } else {
                resolver.query(uri, projection, selection, selectionArgs, sortOrder)
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "MediaStore access denied for $uri", error)
            null
        } catch (error: Exception) {
            Log.w(TAG, "MediaStore query failed for $uri", error)
            null
        }
    }

    private fun mediaUriFor(volumeName: String, id: Long, isVideo: Boolean): Uri {
        val collection = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ->
                if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            isVideo -> MediaStore.Video.Media.getContentUri(volumeName)
            else -> MediaStore.Images.Media.getContentUri(volumeName)
        }
        return ContentUris.withAppendedId(collection, id)
    }

    private fun legacyRelativePath(path: String): String {
        if (path.isBlank()) return ""
        val parent = File(path).parentFile?.path.orEmpty()
        val normalized = parent.replace('\\', '/').trim('/')
        val externalRoot = "storage/emulated/0"
        val relative = if (normalized.startsWith(externalRoot, ignoreCase = true)) {
            normalized.removePrefix(externalRoot).trim('/')
        } else {
            normalized.substringAfterLast("/storage/", normalized).trim('/')
        }
        return relative.takeIf { it.isNotBlank() }?.plus("/") ?: ""
    }

    private fun mediaVolumeName(uri: String): String =
        Uri.parse(uri).pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: LEGACY_EXTERNAL_VOLUME

    companion object {
        private const val TAG = "MediaStoreCatalogRepository"
        private const val LEGACY_EXTERNAL_VOLUME = "external"
        private const val LEGACY_MEDIA_STORE_VERSION = "legacy"
        private const val MEDIA_TYPE_SELECTION =
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        private val MEDIA_TYPE_ARGS = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
    }
}

/** A changed MediaStore row may still have an authoritative capture date from embedded metadata. */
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
