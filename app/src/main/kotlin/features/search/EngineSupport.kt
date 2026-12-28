package com.amresalehin.emre.search

import android.content.Context
import com.amresalehin.emre.core.catalog.MediaColorPaletteStore
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.MediaClassifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal const val SEARCH_ENGINE_TAG = "SearchEngine"
internal val SEARCH_WHITESPACE_REGEX = Regex("\\s+")
private val searchMonthYearFormatter = ThreadLocal<SimpleDateFormat>()

internal inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (t: Throwable) {
        Result.failure(t)
    }

internal fun isSearchGif(item: MediaItem): Boolean = MediaClassifier.isGif(item)

internal fun searchItemTimestamp(item: MediaItem): Long =
    if (item.dateTakenMillis > 0) item.dateTakenMillis else item.dateAddedSeconds * 1000L

internal fun formatSearchItemDate(item: MediaItem): String {
    val t = searchItemTimestamp(item)
    if (t <= 0) return ""
    val fmt = searchMonthYearFormatter.get() ?: SimpleDateFormat("MMM yyyy", Locale.getDefault()).also {
        searchMonthYearFormatter.set(it)
    }
    return fmt.format(Date(t))
}

internal data class CachedFolderBucket(
    val path: String,
    val pathLower: String,
    val name: String,
    val nameLower: String,
    val count: Int,
    val firstUri: String?
)

internal class LibrarySearchSnapshot(
    val sourceMedia: List<MediaItem>,
    val sourceSize: Int,
    val nonTrashMedia: List<MediaItem>,
    val nonTrashByUri: Map<String, MediaItem>,
    val folders: List<CachedFolderBucket>,
    val folderNamesSet: Set<String>,
    val visiblePhotoUris: List<String>,
    val visiblePhotoUriSet: Set<String>,
    val allNonTrashUris: List<String>,
    val lowerNames: Array<String>,
    val pathIndices: IntArray,
    val photoCount: Int,
    val samplePhotoUris: List<String>,
    val videoCount: Int,
    val sampleVideoUris: List<String>
)

/**
 * Thread-safe, identity-keyed library snapshot cache shared across Discovery,
 * Live Suggestions, Operator Autocomplete, and Full Search so O(N) filtering,
 * folder grouping, and filename lowercasing run at most once per library snapshot.
 */
internal class LibrarySnapshotCache {
    @Volatile
    private var cachedSnapshot: LibrarySearchSnapshot? = null
    private val snapshotLock = Any()

    fun getOrBuild(
        media: List<MediaItem>,
        mediaByUri: Map<String, MediaItem>? = null
    ): LibrarySearchSnapshot {
        val existing = cachedSnapshot
        if (existing != null && existing.sourceMedia === media && existing.sourceSize == media.size) {
            return existing
        }
        return synchronized(snapshotLock) {
            val again = cachedSnapshot
            if (again != null && again.sourceMedia === media && again.sourceSize == media.size) {
                return@synchronized again
            }
            val estimatedSize = media.size.coerceAtLeast(16)
            val nonTrash = ArrayList<MediaItem>(estimatedSize)
            val byUri = HashMap<String, MediaItem>(estimatedSize * 4 / 3 + 1)
            val visiblePhotos = ArrayList<String>(estimatedSize)
            val visiblePhotoSet = HashSet<String>(estimatedSize * 4 / 3 + 1)
            val allUris = ArrayList<String>(estimatedSize)
            val allUriSet = HashSet<String>(estimatedSize * 4 / 3 + 1)
            val samplePhotos = ArrayList<String>(3)
            val sampleVideos = ArrayList<String>(3)
            var photoCount = 0
            var videoCount = 0

            class FolderAcc(
                val path: String,
                val pathLower: String,
                val name: String,
                val nameLower: String,
                val firstUri: String?,
                var count: Int = 0
            )
            val folderMap = LinkedHashMap<String, FolderAcc>()
            val rawPaths = ArrayList<String>(estimatedSize)

            for (item in media) {
                if (item.isTrashed) continue
                nonTrash.add(item)
                byUri[item.uri] = item
                if (allUriSet.add(item.uri)) {
                    allUris.add(item.uri)
                }
                if (item.isVideo) {
                    videoCount++
                    if (sampleVideos.size < 3) sampleVideos.add(item.uri)
                } else {
                    if (visiblePhotoSet.add(item.uri)) {
                        visiblePhotos.add(item.uri)
                    }
                    if (!isSearchGif(item)) {
                        photoCount++
                        if (samplePhotos.size < 3) samplePhotos.add(item.uri)
                    }
                }
                val normPath = item.relativePath.trim().trim('/')
                rawPaths.add(normPath)
                val acc = folderMap[normPath]
                if (acc != null) {
                    acc.count++
                } else {
                    val fName = normPath.substringAfterLast('/').ifBlank { "Internal storage" }
                    folderMap[normPath] = FolderAcc(
                        path = normPath,
                        pathLower = normPath.lowercase(Locale.ROOT),
                        name = fName,
                        nameLower = fName.lowercase(Locale.ROOT),
                        firstUri = item.uri,
                        count = 1
                    )
                }
            }

            val sortedFolders = folderMap.values
                .sortedWith(
                    compareByDescending<FolderAcc> { it.count }
                        .thenBy { it.pathLower }
                )
                .map { acc ->
                    CachedFolderBucket(
                        path = acc.path,
                        pathLower = acc.pathLower,
                        name = acc.name,
                        nameLower = acc.nameLower,
                        count = acc.count,
                        firstUri = acc.firstUri
                    )
                }
            val folderIndexByPath = HashMap<String, Int>(sortedFolders.size * 4 / 3 + 1)
            val folderNamesSet = HashSet<String>(sortedFolders.size * 4 / 3 + 1)
            for (i in sortedFolders.indices) {
                val bucket = sortedFolders[i]
                folderIndexByPath[bucket.path] = i
                if (bucket.name.length >= 2 && bucket.path.isNotBlank()) {
                    folderNamesSet.add(bucket.name)
                }
            }

            val lowerNames = Array(nonTrash.size) { idx -> nonTrash[idx].name.lowercase(Locale.ROOT) }
            val pathIndices = IntArray(nonTrash.size) { idx -> folderIndexByPath[rawPaths[idx]] ?: -1 }

            val resolvedLookup = if (mediaByUri != null && nonTrash.size == media.size && mediaByUri.size == nonTrash.size) {
                mediaByUri
            } else {
                byUri
            }

            LibrarySearchSnapshot(
                sourceMedia = media,
                sourceSize = media.size,
                nonTrashMedia = nonTrash,
                nonTrashByUri = resolvedLookup,
                folders = sortedFolders,
                folderNamesSet = folderNamesSet,
                visiblePhotoUris = visiblePhotos,
                visiblePhotoUriSet = visiblePhotoSet,
                allNonTrashUris = allUris,
                lowerNames = lowerNames,
                pathIndices = pathIndices,
                photoCount = photoCount,
                samplePhotoUris = samplePhotos,
                videoCount = videoCount,
                sampleVideoUris = sampleVideos
            ).also { cachedSnapshot = it }
        }
    }

    fun prewarm(
        media: List<MediaItem>,
        mediaByUri: Map<String, MediaItem>? = null
    ) {
        if (media.isNotEmpty()) {
            getOrBuild(media, mediaByUri)
        }
    }
}

/**
 * Triggers non-blocking background color palette extraction so color searches return
 * cached matches immediately and stream newly extracted hits via MediaColorEvents.
 */
internal class BackgroundColorPaletteExtractor(
    private val appContext: Context
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    fun trigger(candidates: List<MediaItem>) {
        if (candidates.isEmpty()) return
        if (!running.compareAndSet(false, true)) return
        val batch = candidates.toList()
        ioScope.launch {
            try {
                MediaColorPaletteStore.getInstance(appContext)
                    .ensurePalettesExtracted(appContext, batch, maxNewPerPass = 400)
            } catch (_: Throwable) {
                // Best-effort background extraction; MediaColorEvents refreshes results when ready.
            } finally {
                running.set(false)
            }
        }
    }
}

/**
 * Triggers non-blocking background EXIF/Gear/C2PA metadata indexing so free-text
 * FTS4 metadata searches return cached hits immediately and stream newly indexed
 * records via MetadataSyncEvents.
 */
internal class BackgroundMetadataIndexer(
    private val appContext: Context
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    fun trigger(candidates: List<MediaItem>) {
        if (candidates.isEmpty()) return
        if (!running.compareAndSet(false, true)) return
        val batch = candidates.toList()
        ioScope.launch {
            try {
                com.amresalehin.emre.metadata.UnifiedMetadataStore.getInstance(appContext)
                    .scanMissingBounded(appContext, batch, maxNewPerPass = 250)
            } catch (_: Throwable) {
                // Best-effort background indexing; MetadataSyncEvents refreshes results when ready.
            } finally {
                running.set(false)
            }
        }
    }
}
