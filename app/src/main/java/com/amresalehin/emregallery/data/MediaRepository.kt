package com.amresalehin.emregallery.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import java.util.UUID

data class MediaLoadResult(
    val items: List<MediaItem>,
    val successfulCollections: Int,
    val isCompleteSnapshot: Boolean = false
)

sealed class MediaLoadEvent {
    data class Batch(val items: List<MediaItem>) : MediaLoadEvent()
    data class Removed(val uris: List<String>) : MediaLoadEvent()
    data class Completed(val result: MediaLoadResult) : MediaLoadEvent()
}

private data class MediaScanResult(val successful: Boolean, val count: Int)

internal fun shouldRunFullMediaSync(
    forceFullRescan: Boolean,
    supportsGenerations: Boolean,
    generationAtStart: Long,
    previousVersion: String?,
    currentVersion: String,
    previousPermissionScope: String?,
    currentPermissionScope: String,
    partialVisualAccess: Boolean
): Boolean =
    forceFullRescan ||
        !supportsGenerations ||
        generationAtStart < 0L ||
        previousVersion == null ||
        previousVersion != currentVersion ||
        currentVersion == "unavailable" ||
        previousPermissionScope != currentPermissionScope ||
        partialVisualAccess

/**
 * A generation delta is already queried incrementally. Do not enumerate every indexed URI
 * after every change just to discover deletions; perform that integrity pass periodically,
 * or explicitly when a MediaStore content notification requires immediate reconciliation.
 */
internal fun shouldRunMembershipAudit(
    forceMembershipAudit: Boolean,
    lastAuditMillis: Long,
    nowMillis: Long
): Boolean =
    forceMembershipAudit ||
        nowMillis - lastAuditMillis >= MediaIndexStore.MEMBERSHIP_AUDIT_INTERVAL_MILLIS

/**
 * Reads MediaStore and maintains a persistent local metadata index.
 *
 * Android 11+ uses MediaStore generation tracking to read only added/modified rows after
 * the first index. Full scans are reserved for first indexing, MediaStore version changes,
 * permission-scope changes, and recovery. Older Android releases retain the safe full-scan
 * fallback because generation columns are unavailable there.
 */
class MediaRepository(
    private val resolver: ContentResolver,
    private val appContext: Context? = null
) {
    private val syncMutex = Mutex()

    private val indexStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        requireNotNull(appContext) { "A Context is required for the persistent media index" }
        MediaIndexStore(appContext)
    }

    suspend fun loadMediaInitial(limitPerCollection: Int = 60): List<MediaItem> =
        loadMediaInitialResult(limitPerCollection).items

    suspend fun loadMedia(): List<MediaItem> = loadMediaResult().items

    suspend fun loadMediaInitialResult(limitPerCollection: Int = 60): MediaLoadResult =
        queryMedia(limitPerCollection)

    suspend fun loadMediaResult(): MediaLoadResult = queryMedia(null)

    fun hasIndexedSnapshot(): Boolean =
        appContext != null && indexStore.hasIndexedSnapshot()

    suspend fun loadIndexedMedia(): List<MediaItem> = withContext(Dispatchers.IO) {
        if (appContext == null) emptyList() else indexStore.loadAllMedia()
    }

    /**
     * Reads the persistent index as ordered batches. A rendezvous buffer prevents the
     * database cursor from racing far ahead and retaining a queue of not-yet-consumed pages.
     */
    fun loadIndexedMediaBatches(
        firstBatchSize: Int = 180,
        batchSize: Int = 2_048
    ): Flow<List<MediaItem>> {
        if (appContext == null) return emptyFlow()
        return indexStore.loadAllMediaBatches(firstBatchSize, batchSize)
            .flowOn(Dispatchers.IO)
            .buffer(Channel.RENDEZVOUS)
    }

    /**
     * Emits full-scan rows only when a volume needs rebuilding. On ordinary Android 11+
     * launches, the flow emits only records changed since the saved generation checkpoint.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun loadMediaBatches(
        firstBatchSize: Int = 72,
        batchSize: Int = 64,
        forceMembershipAudit: Boolean = false,
        forceFullRescan: Boolean = false,
        publishBatches: Boolean = true
    ): Flow<MediaLoadEvent> = channelFlow {
        syncMutex.lock()
        try {
        val context = appContext
        if (context == null) {
            val media = ArrayList<MediaItem>()
            val result = scanVolume(
                volumeName = LEGACY_EXTERNAL_VOLUME,
                lowerGenerationExclusive = null,
                firstBatchSize = firstBatchSize,
                batchSize = batchSize
            ) { records ->
                media.addAll(records.map { it.item })
                if (publishBatches) send(MediaLoadEvent.Batch(records.map { it.item }))
            }
            send(MediaLoadEvent.Completed(MediaLoadResult(media, if (result.successful) 1 else 0)))
            return@channelFlow
        }

        val store = indexStore
        val permissionScope = buildPermissionScope(context)
        val partialVisualAccess = hasPartialVisualAccess(context)
        val volumeNames = resolveExternalVolumes(context)
        var successfulVolumes = 0
        var fullSyncOccurred = false
        val now = System.currentTimeMillis()

        for (volumeName in volumeNames) {
            val version = readVolumeVersion(context, volumeName)
            val supportsGenerations = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                volumeName != LEGACY_EXTERNAL_VOLUME
            val generationAtStart = if (supportsGenerations) {
                runCatching { MediaStore.getGeneration(context, volumeName) }.getOrDefault(-1L)
            } else {
                -1L
            }
            val previous = store.getSyncState(volumeName)
            val needsFullSync = shouldRunFullMediaSync(
                forceFullRescan = forceFullRescan,
                supportsGenerations = supportsGenerations,
                generationAtStart = generationAtStart,
                previousVersion = previous?.version,
                currentVersion = version,
                previousPermissionScope = previous?.permissionScope,
                currentPermissionScope = permissionScope,
                partialVisualAccess = partialVisualAccess
            )

            if (needsFullSync) {
                fullSyncOccurred = true
                val syncToken = UUID.randomUUID().toString()
                val scan = scanVolume(
                    volumeName = volumeName,
                    lowerGenerationExclusive = null,
                    firstBatchSize = firstBatchSize,
                    batchSize = batchSize
                ) { records ->
                    store.stageFullSyncBatch(syncToken, records)
                    if (publishBatches) send(MediaLoadEvent.Batch(records.map { it.item }))
                }
                if (scan.successful) {
                    store.commitFullSync(
                        volumeName = volumeName,
                        syncToken = syncToken,
                        version = version,
                        generation = generationAtStart.coerceAtLeast(0L),
                        permissionScope = permissionScope,
                        auditMillis = now
                    )
                    successfulVolumes++
                } else {
                    store.discardStagedSync(syncToken)
                }
                continue
            }

            val scan = scanVolume(
                volumeName = volumeName,
                lowerGenerationExclusive = previous!!.generation,
                firstBatchSize = firstBatchSize,
                batchSize = batchSize
            ) { records ->
                store.applyIncrementalBatch(records)
                if (publishBatches) send(MediaLoadEvent.Batch(records.map { it.item }))
            }

            if (!scan.successful) continue

            // Generation deltas already identify added/modified rows incrementally. Since
            // MediaStore has no durable deletion feed here, reconcile membership periodically
            // (or immediately when an observer explicitly requests an audit).
            val shouldAuditMembership = shouldRunMembershipAudit(
                forceMembershipAudit = forceMembershipAudit,
                lastAuditMillis = previous.membershipAuditMillis,
                nowMillis = now
            )
            var membershipAuditSucceeded = true
            if (shouldAuditMembership) {
                val presentUris = queryPresentUris(volumeName)
                if (presentUris != null) {
                    val removed = store.reconcileMembership(volumeName, presentUris, now)
                    if (removed.isNotEmpty()) send(MediaLoadEvent.Removed(removed))
                } else {
                    // Do not advance the generation checkpoint if deletion reconciliation failed.
                    // The same generation delta and membership audit will be retried next time.
                    membershipAuditSucceeded = false
                }
            }
            if (membershipAuditSucceeded) {
                store.commitIncrementalSync(
                    volumeName = volumeName,
                    version = version,
                    generation = generationAtStart,
                    permissionScope = permissionScope
                )
            }
            successfulVolumes++
        }

        val removedFromDetachedVolumes = store.removeUnavailableVolumes(volumeNames.toSet())
        if (removedFromDetachedVolumes.isNotEmpty()) {
            send(MediaLoadEvent.Removed(removedFromDetachedVolumes))
        }
        val completeSnapshot = if (fullSyncOccurred) {
            withContext(Dispatchers.IO) { store.loadAllMedia() }
        } else emptyList()
        send(
            MediaLoadEvent.Completed(
                MediaLoadResult(
                    items = completeSnapshot,
                    successfulCollections = successfulVolumes,
                    isCompleteSnapshot = fullSyncOccurred
                )
            )
        )
        } finally {
            syncMutex.unlock()
        }
    }.buffer(Channel.RENDEZVOUS)

    private suspend fun queryMedia(limitPerCollection: Int?): MediaLoadResult {
        val items = ArrayList<MediaItem>()
        val result = scanVolume(
            volumeName = LEGACY_EXTERNAL_VOLUME,
            lowerGenerationExclusive = null,
            firstBatchSize = Int.MAX_VALUE,
            batchSize = Int.MAX_VALUE,
            limitPerCollection = limitPerCollection
        ) { records ->
            items.addAll(records.map { it.item })
        }
        return MediaLoadResult(items, if (result.successful) 1 else 0)
    }

    private suspend fun scanVolume(
        volumeName: String,
        lowerGenerationExclusive: Long?,
        firstBatchSize: Int,
        batchSize: Int,
        limitPerCollection: Int? = null,
        onBatch: suspend (List<MediaStoreMediaRecord>) -> Unit
    ): MediaScanResult = withContext(Dispatchers.IO) {
        // Query the aggregate external collection but scope each generation sync to one volume.
        // Keep the longstanding "external" item URI format so existing favourites, albums,
        // people labels, and metadata keyed by URI remain compatible after this migration.
        val filesUri = MediaStore.Files.getContentUri(LEGACY_EXTERNAL_VOLUME)
        val imageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val videoUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

        val generationColumnsAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            volumeName != LEGACY_EXTERNAL_VOLUME
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // MediaStore exposes video track rotation separately from encoded width/height.
                add(MediaStore.MediaColumns.ORIENTATION)
            }
            add(MediaStore.MediaColumns.RELATIVE_PATH)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            add(MediaStore.Video.VideoColumns.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.MediaColumns.IS_TRASHED)
            }
            if (generationColumnsAvailable) {
                add(MediaStore.MediaColumns.GENERATION_ADDED)
                add(MediaStore.MediaColumns.GENERATION_MODIFIED)
            }
        }.toTypedArray()

        val selection = buildString {
            append("${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)")
            if (volumeName != LEGACY_EXTERNAL_VOLUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                append(" AND ${MediaStore.MediaColumns.VOLUME_NAME} = ?")
            }
            if (lowerGenerationExclusive != null && generationColumnsAvailable) {
                append(" AND (${MediaStore.MediaColumns.GENERATION_ADDED} > ? OR ")
                append("${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?)")
            }
        }
        val selectionArgs = buildList {
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
            if (volumeName != LEGACY_EXTERNAL_VOLUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(volumeName)
            }
            if (lowerGenerationExclusive != null && generationColumnsAvailable) {
                add(lowerGenerationExclusive.toString())
                add(lowerGenerationExclusive.toString())
            }
        }.toTypedArray()
        val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        val cursor = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val queryArgs = android.os.Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                    putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sort)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    }
                }
                resolver.query(filesUri, projection, queryArgs, null)
            } else {
                resolver.query(filesUri, projection, selection, selectionArgs, sort)
            }
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        } ?: return@withContext MediaScanResult(false, 0)

        try {
            cursor.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val addedCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val sizeCol = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val widthCol = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val heightCol = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val orientationCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.ORIENTATION)
                } else -1
                val pathCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val takenCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val mediaTypeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val durationCol = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
                val trashedCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                } else -1
                val generationAddedCol = if (generationColumnsAvailable) {
                    c.getColumnIndex(MediaStore.MediaColumns.GENERATION_ADDED)
                } else -1
                val generationModifiedCol = if (generationColumnsAvailable) {
                    c.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED)
                } else -1

                var imageCount = 0
                var videoCount = 0
                var nextBatchSize = firstBatchSize.coerceAtLeast(1)
                val pending = ArrayList<MediaStoreMediaRecord>(nextBatchSize.coerceAtMost(256))
                var totalCount = 0

                while (c.moveToNext()) {
                    val mediaType = c.getInt(mediaTypeCol)
                    val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    if (!isVideo && mediaType != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) continue
                    if (limitPerCollection != null &&
                        if (isVideo) videoCount >= limitPerCollection else imageCount >= limitPerCollection
                    ) {
                        if (imageCount >= limitPerCollection && videoCount >= limitPerCollection) break
                        continue
                    }

                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: "Untitled"
                    val mimeType = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol) else null
                    if (!isSupportedMedia(name, mimeType, isVideo)) continue

                    val itemCollection = if (isVideo) videoUri else imageUri
                    val itemUri = ContentUris.withAppendedId(itemCollection, id)
                    val item = MediaItem(
                        id = id,
                        uri = itemUri.toString(),
                        name = name,
                        mimeType = mimeType,
                        dateAddedSeconds = if (addedCol >= 0) c.getLong(addedCol) else 0L,
                        dateTakenMillis = if (takenCol >= 0 && !c.isNull(takenCol)) c.getLong(takenCol) else 0L,
                        sizeBytes = if (sizeCol >= 0) c.getLong(sizeCol) else 0L,
                        width = if (widthCol >= 0) c.getInt(widthCol) else 0,
                        height = if (heightCol >= 0) c.getInt(heightCol) else 0,
                        relativePath = if (pathCol >= 0) c.getString(pathCol) ?: "" else "",
                        isVideo = isVideo,
                        durationMillis = if (isVideo && durationCol >= 0 && !c.isNull(durationCol)) c.getLong(durationCol) else 0L,
                        isTrashed = trashedCol >= 0 && !c.isNull(trashedCol) && c.getInt(trashedCol) != 0,
                        orientationDegrees = if (
                            isVideo && orientationCol >= 0 && !c.isNull(orientationCol)
                        ) c.getInt(orientationCol) else 0
                    )
                    pending.add(
                        MediaStoreMediaRecord(
                            item = item,
                            volumeName = volumeName,
                            generationAdded = if (generationAddedCol >= 0) c.getLong(generationAddedCol) else 0L,
                            generationModified = if (generationModifiedCol >= 0) c.getLong(generationModifiedCol) else 0L
                        )
                    )
                    if (isVideo) videoCount++ else imageCount++
                    totalCount++

                    if (pending.size >= nextBatchSize) {
                        onBatch(pending.toList())
                        pending.clear()
                        nextBatchSize = batchSize.coerceAtLeast(1)
                    }
                }
                if (pending.isNotEmpty()) onBatch(pending.toList())
                MediaScanResult(true, totalCount)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            MediaScanResult(false, 0)
        } catch (_: Exception) {
            MediaScanResult(false, 0)
        }
    }

    private suspend fun queryPresentUris(volumeName: String): Set<String>? = withContext(Dispatchers.IO) {
        val filesUri = MediaStore.Files.getContentUri(LEGACY_EXTERNAL_VOLUME)
        val imageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val videoUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.MEDIA_TYPE
        )
        val selection = buildString {
            append("${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)")
            if (volumeName != LEGACY_EXTERNAL_VOLUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                append(" AND ${MediaStore.MediaColumns.VOLUME_NAME} = ?")
            }
        }
        val args = buildList {
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
            add(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
            if (volumeName != LEGACY_EXTERNAL_VOLUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(volumeName)
            }
        }.toTypedArray()
        val cursor = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val queryArgs = android.os.Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    }
                }
                resolver.query(filesUri, projection, queryArgs, null)
            } else {
                resolver.query(filesUri, projection, selection, args, null)
            }
        } catch (_: Exception) {
            null
        } ?: return@withContext null

        try {
            val uris = HashSet<String>()
            cursor.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val typeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                while (c.moveToNext()) {
                    val type = c.getInt(typeCol)
                    val isVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    if (!isVideo && type != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) continue
                    val name = c.getString(nameCol) ?: "Untitled"
                    val mime = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol) else null
                    if (!isSupportedMedia(name, mime, isVideo)) continue
                    val collection = if (isVideo) videoUri else imageUri
                    uris.add(ContentUris.withAppendedId(collection, c.getLong(idCol)).toString())
                }
            }
            uris
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveExternalVolumes(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return listOf(LEGACY_EXTERNAL_VOLUME)
        return runCatching {
            MediaStore.getExternalVolumeNames(context).toList().sorted()
        }.getOrDefault(emptyList()).ifEmpty {
            listOf(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
    }

    private fun readVolumeVersion(context: Context, volumeName: String): String =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && volumeName != LEGACY_EXTERNAL_VOLUME) {
                MediaStore.getVersion(context, volumeName)
            } else {
                MediaStore.getVersion(context)
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "unavailable"

    private fun buildPermissionScope(context: Context): String {
        val permissions = listOf(
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_VIDEO,
            android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            android.Manifest.permission.READ_EXTERNAL_STORAGE,
            android.Manifest.permission.MANAGE_EXTERNAL_STORAGE
        )
        val grants = permissions.map { permission ->
            if (Build.VERSION.SDK_INT >= 23 &&
                androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) "1" else "0"
        }
        val allFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else false
        return grants.joinToString("") + ":allFiles=$allFiles"
    }

    private fun hasPartialVisualAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        val allFiles = runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        if (allFiles) return false
        val selected = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val fullImages = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_MEDIA_IMAGES
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val fullVideos = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_MEDIA_VIDEO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return selected && (!fullImages || !fullVideos)
    }

    companion object {
        private const val LEGACY_EXTERNAL_VOLUME = "external"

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
                name.substring(dotIdx + 1).trim().lowercase(java.util.Locale.ROOT)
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
