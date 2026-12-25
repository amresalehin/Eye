package com.amresalehin.emregallery.files.tools

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.system.Os
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext
import com.amresalehin.emregallery.files.explorer.DuplicateGroup
import com.amresalehin.emregallery.files.explorer.FileCategory
import com.amresalehin.emregallery.files.explorer.FileEntry
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.explorer.FileExplorerHardening
import com.amresalehin.emregallery.files.explorer.FileOperationResult

enum class KrokietScanMode(val label: String, val isGrouped: Boolean) {
    DUPLICATES("Duplicates", true),
    SIMILAR_IMAGES("Similar Images", true),
    SIMILAR_VIDEOS("Similar Videos", true),
    SAME_MUSIC("Same Music", true),
    BIG_FILES("Big Files", false),
    EMPTY_FILES("Empty Files", false),
    TEMPORARY_FILES("Temp Files", false),
    BAD_EXTENSIONS("Bad Extensions", false),
    BROKEN_FILES("Broken Files", false)
}

enum class DuplicateCheckMethod(val label: String) {
    HASH("Hash"),
    NAME("Name"),
    SIZE("Size"),
    SIZE_AND_NAME("Size + Name")
}

enum class DuplicateHashAlgorithm(val label: String) {
    BLAKE3("BLAKE3"),
    XXH64("XXH64 (Fastest)"),
    CRC32("CRC32"),
    MD5("MD5"),
    SHA1("SHA-1"),
    SHA256("SHA-256")
}

enum class ImageHashAlgorithm(val label: String) {
    GRADIENT("Gradient"),
    DOUBLE_GRADIENT("Double Gradient"),
    MEAN("Mean"),
    VERT_GRADIENT("Vertical Gradient")
}

enum class ImageSimilarityPreset(val label: String, val maxHammingDistance: Int) {
    EXACT("Exact", 0),
    VERY_HIGH("Very High", 4),
    HIGH("High", 8),
    MEDIUM("Medium", 12),
    LOW("Low", 16)
}

enum class DuplicateSortOption(val label: String) {
    RECLAIMABLE_DESC("Reclaimable"),
    SIZE_DESC("Size"),
    COUNT_DESC("Copies"),
    NAME_ASC("Name"),
    NEWEST_DESC("Newest"),
    OLDEST_ASC("Oldest")
}

enum class DuplicateSelectionRule(val label: String) {
    KEEP_OLDEST("Keep Oldest"),
    KEEP_NEWEST("Keep Newest"),
    KEEP_SHORTEST_PATH("Shortest Path"),
    KEEP_LONGEST_PATH("Longest Path"),
    KEEP_SHORTEST_NAME("Shortest Name"),
    KEEP_LARGEST("Keep Largest"),
    KEEP_SMALLEST("Keep Smallest")
}

enum class DuplicateScanPhase(val label: String) {
    WALKING("Scanning folders…"),
    PREHASHING("Prehashing candidates…"),
    HASHING("Computing full hashes…"),
    SIMILARITY("Indexing perceptual hashes…"),
    INSPECTING("Analyzing files…"),
    DONE("Done")
}

@Immutable
data class DuplicateScanProgress(
    val phase: DuplicateScanPhase,
    val scannedFiles: Int = 0,
    val processedCandidates: Int = 0,
    val totalCandidates: Int = 0,
    val detail: String = ""
) {
    val fraction: Float?
        get() = if (totalCandidates > 0) {
            (processedCandidates.toFloat() / totalCandidates.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
}

@Immutable
data class KrokietFlatItem(
    val entry: FileEntry,
    val badge: String,
    val detail: String,
    val isReference: Boolean = false,
    val suggestedExtension: String? = null
)

@Immutable
data class DuplicateScanConfig(
    val includedDirectories: List<String>,
    val excludedDirectories: List<String> = emptyList(),
    val referenceDirectories: List<String> = emptyList(),
    val excludedNamePatterns: List<String> = emptyList(),
    val allowedExtensions: Set<String> = emptySet(),
    val categoryFilter: FileCategory? = null,
    val mode: KrokietScanMode = KrokietScanMode.DUPLICATES,
    val checkMethod: DuplicateCheckMethod = DuplicateCheckMethod.HASH,
    val hashAlgorithm: DuplicateHashAlgorithm = DuplicateHashAlgorithm.BLAKE3,
    val imageHashAlgorithm: ImageHashAlgorithm = ImageHashAlgorithm.GRADIENT,
    val imageSimilarityPreset: ImageSimilarityPreset = ImageSimilarityPreset.HIGH,
    val bigFilesLimit: Int = 100,
    val minSizeBytes: Long = 1024L,
    val maxSizeBytes: Long? = null,
    val recursive: Boolean = true,
    val includeHidden: Boolean = false,
    val caseSensitiveName: Boolean = false,
    val ignoreHardlinks: Boolean = true,
    val usePersistentCache: Boolean = true,
    val onlyGroupsWithReference: Boolean = false
)

@Immutable
data class DuplicateScanSummary(
    val mode: KrokietScanMode = KrokietScanMode.DUPLICATES,
    val groups: List<DuplicateGroup>,
    val flatItems: List<KrokietFlatItem> = emptyList(),
    val totalScannedFiles: Int,
    val totalDuplicateFiles: Int,
    val totalReclaimableBytes: Long,
    val elapsedMillis: Long,
    val cacheHits: Int = 0,
    val prehashEliminated: Int = 0,
    val workerThreads: Int = 1
)

private data class ScannedCandidate(
    val file: File,
    val canonicalPath: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val isReference: Boolean
)

private data class CachedHashEntry(
    val sizeBytes: Long,
    val mtimeMillis: Long,
    val prehash: String?,
    val fullHash: String?
)

/**
 * Bulk RAM-backed SQLite hash cache:
 * - Loads an algorithm partition in ONE SELECT before workers start.
 * - Lock-free O(1) reads from ConcurrentHashMap across all parallel workers.
 * - Flushes only dirty entries in ONE batched transaction at scan end.
 */
private class DuplicateHashCacheDb(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS hash_cache (
                path TEXT NOT NULL,
                algo TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                mtime_ms INTEGER NOT NULL,
                prehash TEXT,
                full_hash TEXT,
                PRIMARY KEY (path, algo)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_hash_cache_algo ON hash_cache(algo)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS hash_cache")
        onCreate(db)
    }

    fun loadPartition(algo: String): ConcurrentHashMap<String, CachedHashEntry> {
        val map = ConcurrentHashMap<String, CachedHashEntry>()
        runCatching {
            readableDatabase.query(
                "hash_cache",
                arrayOf("path", "size_bytes", "mtime_ms", "prehash", "full_hash"),
                "algo = ?",
                arrayOf(algo),
                null,
                null,
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    map[cursor.getString(0)] = CachedHashEntry(
                        sizeBytes = cursor.getLong(1),
                        mtimeMillis = cursor.getLong(2),
                        prehash = if (cursor.isNull(3)) null else cursor.getString(3),
                        fullHash = if (cursor.isNull(4)) null else cursor.getString(4)
                    )
                }
            }
        }
        return map
    }

    fun flushDirty(algo: String, dirty: Map<String, CachedHashEntry>) {
        if (dirty.isEmpty()) return
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                val values = ContentValues()
                for ((path, entry) in dirty) {
                    values.clear()
                    values.put("path", path)
                    values.put("algo", algo)
                    values.put("size_bytes", entry.sizeBytes)
                    values.put("mtime_ms", entry.mtimeMillis)
                    values.put("prehash", entry.prehash)
                    values.put("full_hash", entry.fullHash)
                    db.insertWithOnConflict("hash_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun clearAll() {
        runCatching {
            writableDatabase.delete("hash_cache", null, null)
        }
    }

    companion object {
        private const val DB_NAME = "eye_duplicate_hash_cache.db"
        private const val DB_VERSION = 2
    }
}

private class BulkCacheSession(
    private val db: DuplicateHashCacheDb?,
    private val algo: String
) {
    private val entries: ConcurrentHashMap<String, CachedHashEntry> =
        db?.loadPartition(algo) ?: ConcurrentHashMap()
    private val dirty = ConcurrentHashMap<String, CachedHashEntry>()

    fun getValid(path: String, sizeBytes: Long, mtimeMillis: Long): CachedHashEntry? {
        val hit = entries[path] ?: return null
        return if (hit.sizeBytes == sizeBytes && hit.mtimeMillis == mtimeMillis) hit else null
    }

    fun put(path: String, sizeBytes: Long, mtimeMillis: Long, prehash: String?, fullHash: String?) {
        val prev = entries[path]
        val merged = CachedHashEntry(
            sizeBytes = sizeBytes,
            mtimeMillis = mtimeMillis,
            prehash = prehash ?: if (prev?.sizeBytes == sizeBytes && prev.mtimeMillis == mtimeMillis) prev.prehash else null,
            fullHash = fullHash ?: if (prev?.sizeBytes == sizeBytes && prev.mtimeMillis == mtimeMillis) prev.fullHash else null
        )
        entries[path] = merged
        dirty[path] = merged
    }

    fun flush() {
        db?.flushDirty(algo, dirty)
    }
}

object DuplicateFinderEngine {

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif"
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "ts", "flv"
    )
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wma", "aiff"
    )
    private val ARCHIVE_EXTENSIONS = setOf(
        "zip", "apk", "jar", "docx", "xlsx", "pptx", "epub", "cbz"
    )
    private val TEMP_EXTENSIONS = setOf(
        "tmp", "temp", "bak", "old", "swp", "swo", "crdownload", "part", "download", "cache", "dmp"
    )
    private val TEMP_EXACT_NAMES = setOf(
        "thumbs.db", "desktop.ini", ".ds_store", "ehthumbs.db"
    )

    @Volatile
    private var cacheDb: DuplicateHashCacheDb? = null

    private fun getCacheDb(context: Context?): DuplicateHashCacheDb? {
        val appCtx = context?.applicationContext ?: return null
        return cacheDb ?: synchronized(this) {
            cacheDb ?: DuplicateHashCacheDb(appCtx).also { cacheDb = it }
        }
    }

    fun clearPersistentCache(context: Context?) {
        getCacheDb(context)?.clearAll()
    }

    suspend fun scan(
        context: Context?,
        config: DuplicateScanConfig,
        onProgress: (DuplicateScanProgress) -> Unit = {}
    ): DuplicateScanSummary {
        val startMs = System.currentTimeMillis()
        val db = if (config.usePersistentCache) getCacheDb(context) else null
        val workers = FastHashPrimitives.workerCount()

        onProgress(DuplicateScanProgress(phase = DuplicateScanPhase.WALKING))
        val candidates = collectCandidates(config, onProgress)
        if (candidates.isEmpty()) {
            onProgress(DuplicateScanProgress(phase = DuplicateScanPhase.DONE))
            return DuplicateScanSummary(
                mode = config.mode,
                groups = emptyList(),
                flatItems = emptyList(),
                totalScannedFiles = 0,
                totalDuplicateFiles = 0,
                totalReclaimableBytes = 0L,
                elapsedMillis = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
                workerThreads = workers
            )
        }

        var cacheHits = 0
        var prehashEliminated = 0
        var rawGroups: List<DuplicateGroup> = emptyList()
        var flatItems: List<KrokietFlatItem> = emptyList()

        when (config.mode) {
            KrokietScanMode.DUPLICATES -> {
                when (config.checkMethod) {
                    DuplicateCheckMethod.HASH -> {
                        val (groups, hits, eliminated) = findHashDuplicatesParallel(
                            candidates = candidates,
                            algorithm = config.hashAlgorithm,
                            db = db,
                            onProgress = onProgress
                        )
                        rawGroups = groups
                        cacheHits = hits
                        prehashEliminated = eliminated
                    }
                    DuplicateCheckMethod.NAME -> {
                        rawGroups = findByKey(
                            candidates = candidates,
                            matchLabel = if (config.caseSensitiveName) "Same name (case)" else "Same name",
                            keySelector = {
                                val name = it.file.name
                                if (config.caseSensitiveName) name else name.lowercase(Locale.ROOT)
                            }
                        )
                    }
                    DuplicateCheckMethod.SIZE -> {
                        rawGroups = findByKey(
                            candidates = candidates,
                            matchLabel = "Same size",
                            keySelector = { it.sizeBytes.toString() }
                        )
                    }
                    DuplicateCheckMethod.SIZE_AND_NAME -> {
                        rawGroups = findByKey(
                            candidates = candidates,
                            matchLabel = "Same size & name",
                            keySelector = {
                                val name = if (config.caseSensitiveName) it.file.name else it.file.name.lowercase(Locale.ROOT)
                                "${it.sizeBytes}|$name"
                            }
                        )
                    }
                }
            }
            KrokietScanMode.SIMILAR_IMAGES -> {
                val (groups, hits) = findSimilarImagesParallel(
                    candidates = candidates,
                    algorithm = config.imageHashAlgorithm,
                    preset = config.imageSimilarityPreset,
                    db = db,
                    onProgress = onProgress
                )
                rawGroups = groups
                cacheHits = hits
            }
            KrokietScanMode.SIMILAR_VIDEOS -> {
                val (groups, hits) = findSimilarVideosParallel(
                    candidates = candidates,
                    preset = config.imageSimilarityPreset,
                    db = db,
                    onProgress = onProgress
                )
                rawGroups = groups
                cacheHits = hits
            }
            KrokietScanMode.SAME_MUSIC -> {
                rawGroups = findSameMusicParallel(candidates, onProgress)
            }
            KrokietScanMode.BIG_FILES -> {
                flatItems = candidates
                    .sortedByDescending { it.sizeBytes }
                    .take(config.bigFilesLimit.coerceIn(10, 1000))
                    .map { cand ->
                        val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                        KrokietFlatItem(
                            entry = entry,
                            badge = entry.extension.uppercase(Locale.ROOT).ifBlank { "FILE" },
                            detail = File(entry.path).parent ?: entry.path,
                            isReference = cand.isReference
                        )
                    }
            }
            KrokietScanMode.EMPTY_FILES -> {
                flatItems = candidates
                    .filter { it.sizeBytes == 0L }
                    .sortedBy { it.file.path.lowercase(Locale.ROOT) }
                    .map { cand ->
                        val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                        KrokietFlatItem(
                            entry = entry,
                            badge = "0 B",
                            detail = File(entry.path).parent ?: entry.path,
                            isReference = cand.isReference
                        )
                    }
            }
            KrokietScanMode.TEMPORARY_FILES -> {
                flatItems = candidates
                    .filter { isTemporaryFile(it.file.name) }
                    .sortedByDescending { it.sizeBytes }
                    .map { cand ->
                        val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                        KrokietFlatItem(
                            entry = entry,
                            badge = "TEMP",
                            detail = File(entry.path).parent ?: entry.path,
                            isReference = cand.isReference
                        )
                    }
            }
            KrokietScanMode.BAD_EXTENSIONS -> {
                flatItems = findBadExtensionsParallel(candidates, onProgress)
            }
            KrokietScanMode.BROKEN_FILES -> {
                flatItems = findBrokenFilesParallel(candidates, onProgress)
            }
        }

        val filteredGroups = if (config.onlyGroupsWithReference && config.referenceDirectories.isNotEmpty()) {
            rawGroups.filter { group ->
                group.referencePaths.isNotEmpty() && group.files.any { it.path !in group.referencePaths }
            }
        } else {
            rawGroups
        }

        val sortedGroups = sortGroups(filteredGroups, DuplicateSortOption.RECLAIMABLE_DESC)
        val totalDuplicateFiles = if (config.mode.isGrouped) {
            sortedGroups.sumOf { (it.files.size - 1).coerceAtLeast(0) }
        } else {
            flatItems.size
        }
        val totalReclaimable = if (config.mode.isGrouped) {
            sortedGroups.sumOf { it.reclaimableBytes }
        } else {
            flatItems.filterNot { it.isReference }.sumOf { it.entry.sizeBytes }
        }

        onProgress(
            DuplicateScanProgress(
                phase = DuplicateScanPhase.DONE,
                scannedFiles = candidates.size,
                processedCandidates = candidates.size,
                totalCandidates = candidates.size
            )
        )

        return DuplicateScanSummary(
            mode = config.mode,
            groups = sortedGroups,
            flatItems = flatItems,
            totalScannedFiles = candidates.size,
            totalDuplicateFiles = totalDuplicateFiles,
            totalReclaimableBytes = totalReclaimable,
            elapsedMillis = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
            cacheHits = cacheHits,
            prehashEliminated = prehashEliminated,
            workerThreads = workers
        )
    }

    private suspend fun collectCandidates(
        config: DuplicateScanConfig,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<ScannedCandidate> {
        val normalizedExcluded = config.excludedDirectories.mapNotNull { normalizeDirPath(it) }.distinct()
        val normalizedReference = config.referenceDirectories.mapNotNull { normalizeDirPath(it) }.distinct()
        val roots = (config.includedDirectories + config.referenceDirectories).mapNotNull { normalizeDirPath(it) }.distinct()

        val excludedRegexes = config.excludedNamePatterns
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { wildcardToRegex(it) }

        val allowedExts = config.allowedExtensions
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()

        val effectiveMinSize = when (config.mode) {
            KrokietScanMode.EMPTY_FILES -> 0L
            KrokietScanMode.TEMPORARY_FILES,
            KrokietScanMode.BAD_EXTENSIONS,
            KrokietScanMode.BROKEN_FILES -> 0L
            else -> config.minSizeBytes.coerceAtLeast(0L)
        }
        val maxSize = if (config.mode == KrokietScanMode.EMPTY_FILES) {
            0L
        } else {
            config.maxSizeBytes?.takeIf { it >= effectiveMinSize }
        }

        val candidates = ArrayList<ScannedCandidate>()
        val visitedDirs = HashSet<String>()
        val seenPaths = HashSet<String>()
        val seenInodes = HashSet<Pair<Long, Long>>()
        val stack = ArrayDeque<Pair<File, Int>>()

        for (rootPath in roots) {
            val rootFile = File(rootPath)
            if (rootFile.exists() && rootFile.isDirectory && FileExplorerHardening.isSafeToTraverse(rootFile, visitedDirs)) {
                stack.addLast(rootFile to 0)
            }
        }

        var scanned = 0
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (dir, depth) = stack.removeFirst()
            val dirCanon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (isUnderAny(dirCanon, normalizedExcluded)) continue

            val children = dir.listFiles() ?: continue
            for (child in children) {
                coroutineContext.ensureActive()
                val name = child.name
                if (!config.includeHidden && name.startsWith(".")) continue
                if (excludedRegexes.any { it.matches(name) }) continue

                if (child.isDirectory) {
                    if (!config.recursive && depth >= 0) continue
                    if (shouldSkipSystemDir(child)) continue
                    val childCanon = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
                    if (isUnderAny(childCanon, normalizedExcluded)) continue
                    if (FileExplorerHardening.isSafeToTraverse(child, visitedDirs)) {
                        stack.addLast(child to (depth + 1))
                    }
                    continue
                }
                if (!child.isFile) continue

                val canonPath = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
                if (!seenPaths.add(canonPath)) continue

                val size = child.length().coerceAtLeast(0L)
                if (size < effectiveMinSize) continue
                if (maxSize != null && size > maxSize) continue

                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                when (config.mode) {
                    KrokietScanMode.SIMILAR_IMAGES -> if (ext !in IMAGE_EXTENSIONS) continue
                    KrokietScanMode.SIMILAR_VIDEOS -> if (ext !in VIDEO_EXTENSIONS) continue
                    KrokietScanMode.SAME_MUSIC -> if (ext !in AUDIO_EXTENSIONS) continue
                    else -> Unit
                }
                if (allowedExts.isNotEmpty() && ext !in allowedExts) continue
                if (config.categoryFilter != null && config.categoryFilter != FileCategory.ALL) {
                    val matchesCategory = when (config.categoryFilter) {
                        FileCategory.LARGE_FILES -> size >= 50L * 1024L * 1024L
                        FileCategory.RECENT -> (System.currentTimeMillis() - child.lastModified()) <= 7L * 24L * 60L * 60L * 1000L
                        else -> FileExplorerEngine.classifyCategory(ext) == config.categoryFilter
                    }
                    if (!matchesCategory) continue
                }

                if (config.ignoreHardlinks && config.mode == KrokietScanMode.DUPLICATES) {
                    val inodeKey = readInodeKey(canonPath)
                    if (inodeKey != null && !seenInodes.add(inodeKey)) continue
                }

                val isRef = isUnderAny(canonPath, normalizedReference)
                candidates += ScannedCandidate(
                    file = child,
                    canonicalPath = canonPath,
                    sizeBytes = size,
                    lastModifiedMillis = child.lastModified(),
                    isReference = isRef
                )
                scanned++
                if (scanned % 300 == 0) {
                    onProgress(
                        DuplicateScanProgress(
                            phase = DuplicateScanPhase.WALKING,
                            scannedFiles = scanned,
                            detail = dir.name
                        )
                    )
                }
            }
        }
        return candidates
    }

    // -------------------------------------------------------------------------
    // Parallel 3-Phase Hash Deduplication (Size -> Prehash -> Full Hash)
    // -------------------------------------------------------------------------

    private suspend fun findHashDuplicatesParallel(
        candidates: List<ScannedCandidate>,
        algorithm: DuplicateHashAlgorithm,
        db: DuplicateHashCacheDb?,
        onProgress: (DuplicateScanProgress) -> Unit
    ): Triple<List<DuplicateGroup>, Int, Int> {
        val sizeGroups = candidates.groupBy { it.sizeBytes }.values.filter { it.size >= 2 }
        val prehashList = sizeGroups.flatten()
        if (prehashList.isEmpty()) return Triple(emptyList(), 0, 0)

        val cache = BulkCacheSession(db, algorithm.name)
        val cacheHits = AtomicInteger(0)
        val prehashDone = AtomicInteger(0)
        val prehashTotal = prehashList.size

        // Phase 2: Multi-core parallel prehash
        val prehashed = FastHashPrimitives.parallelMap(prehashList) { _, cand ->
            val hit = cache.getValid(cand.canonicalPath, cand.sizeBytes, cand.lastModifiedMillis)
            val prehash = if (!hit?.prehash.isNullOrEmpty()) {
                cacheHits.incrementAndGet()
                hit?.prehash
            } else {
                FastHashPrimitives.computePrehash(cand.file, algorithm)?.also { ph ->
                    cache.put(cand.canonicalPath, cand.sizeBytes, cand.lastModifiedMillis, prehash = ph, fullHash = null)
                }
            }
            val done = prehashDone.incrementAndGet()
            if (done % 40 == 0 || done == prehashTotal) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.PREHASHING,
                        scannedFiles = candidates.size,
                        processedCandidates = done,
                        totalCandidates = prehashTotal,
                        detail = cand.file.name
                    )
                )
            }
            cand to prehash
        }

        val bySizeAndPrehash = HashMap<Pair<Long, String>, MutableList<ScannedCandidate>>()
        for ((cand, ph) in prehashed) {
            if (ph != null) {
                bySizeAndPrehash.getOrPut(cand.sizeBytes to ph) { ArrayList() }.add(cand)
            }
        }

        val fullHashList = ArrayList<ScannedCandidate>()
        var prehashEliminated = 0
        for (bucket in bySizeAndPrehash.values) {
            if (bucket.size >= 2) {
                fullHashList.addAll(bucket)
            } else {
                prehashEliminated += bucket.size
            }
        }

        if (fullHashList.isEmpty()) {
            cache.flush()
            return Triple(emptyList(), cacheHits.get(), prehashEliminated)
        }

        // Phase 3: Multi-core parallel full hash
        val fullDone = AtomicInteger(0)
        val fullTotal = fullHashList.size
        val fullHashed = FastHashPrimitives.parallelMap(fullHashList) { _, cand ->
            val hit = cache.getValid(cand.canonicalPath, cand.sizeBytes, cand.lastModifiedMillis)
            val fullHash = if (!hit?.fullHash.isNullOrEmpty()) {
                cacheHits.incrementAndGet()
                hit?.fullHash
            } else {
                FastHashPrimitives.computeFullHash(cand.file, algorithm)?.also { fh ->
                    cache.put(cand.canonicalPath, cand.sizeBytes, cand.lastModifiedMillis, prehash = null, fullHash = fh)
                }
            }
            val done = fullDone.incrementAndGet()
            if (done % 15 == 0 || done == fullTotal) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.HASHING,
                        scannedFiles = candidates.size,
                        processedCandidates = done,
                        totalCandidates = fullTotal,
                        detail = cand.file.name
                    )
                )
            }
            cand to fullHash
        }

        cache.flush()

        val byFullHash = HashMap<Pair<Long, String>, MutableList<ScannedCandidate>>()
        for ((cand, fh) in fullHashed) {
            if (fh != null) {
                byFullHash.getOrPut(cand.sizeBytes to fh) { ArrayList() }.add(cand)
            }
        }

        val duplicateGroups = ArrayList<DuplicateGroup>()
        for ((key, groupCands) in byFullHash) {
            if (groupCands.size < 2) continue
            duplicateGroups += buildDuplicateGroup(
                groupKey = key.second,
                groupCands = groupCands,
                matchLabel = algorithm.label,
                similarityPercent = null
            )
        }
        return Triple(duplicateGroups, cacheHits.get(), prehashEliminated)
    }

    // -------------------------------------------------------------------------
    // Parallel Similar Images with BK-Tree Clustering (sub-linear at 50k+)
    // -------------------------------------------------------------------------

    private suspend fun findSimilarImagesParallel(
        candidates: List<ScannedCandidate>,
        algorithm: ImageHashAlgorithm,
        preset: ImageSimilarityPreset,
        db: DuplicateHashCacheDb?,
        onProgress: (DuplicateScanProgress) -> Unit
    ): Pair<List<DuplicateGroup>, Int> {
        val algoKey = "IMG_${algorithm.name}"
        val cache = BulkCacheSession(db, algoKey)
        val cacheHits = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val total = candidates.size

        val hashedPairs = FastHashPrimitives.parallelMap(candidates) { _, cand ->
            val hit = cache.getValid(cand.canonicalPath, cand.sizeBytes, cand.lastModifiedMillis)
            val hash: Long? = if (!hit?.fullHash.isNullOrEmpty()) {
                cacheHits.incrementAndGet()
                hit?.fullHash?.toLongOrNull(16)
            } else {
                FastHashPrimitives.computePerceptualHash64(cand.file, algorithm)?.also { bits ->
                    cache.put(
                        cand.canonicalPath,
                        cand.sizeBytes,
                        cand.lastModifiedMillis,
                        prehash = null,
                        fullHash = java.lang.Long.toHexString(bits)
                    )
                }
            }
            val done = doneCount.incrementAndGet()
            if (done % 25 == 0 || done == total) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.SIMILARITY,
                        scannedFiles = total,
                        processedCandidates = done,
                        totalCandidates = total,
                        detail = cand.file.name
                    )
                )
            }
            if (hash != null) cand to hash else null
        }.filterNotNull()

        cache.flush()

        val groups = clusterByHammingBkTree(
            items = hashedPairs,
            maxDistance = preset.maxHammingDistance,
            prefix = "img_${algorithm.name.lowercase(Locale.ROOT)}"
        )
        return groups to cacheHits.get()
    }

    // -------------------------------------------------------------------------
    // Parallel Similar Videos (3-frame MediaMetadataRetriever dHash + BK-Tree)
    // -------------------------------------------------------------------------

    private suspend fun findSimilarVideosParallel(
        candidates: List<ScannedCandidate>,
        preset: ImageSimilarityPreset,
        db: DuplicateHashCacheDb?,
        onProgress: (DuplicateScanProgress) -> Unit
    ): Pair<List<DuplicateGroup>, Int> {
        val cache = BulkCacheSession(db, "VID_DHASH64")
        val cacheHits = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val total = candidates.size

        val hashedPairs = FastHashPrimitives.parallelMap(candidates, concurrency = FastHashPrimitives.workerCount().coerceAtMost(4)) { _, cand ->
            val hit = cache.getValid(cand.canonicalPath, cand.sizeBytes, cand.lastModifiedMillis)
            val hash: Long? = if (!hit?.fullHash.isNullOrEmpty()) {
                cacheHits.incrementAndGet()
                hit?.fullHash?.toLongOrNull(16)
            } else {
                computeVideoFingerprint64(cand.file)?.also { bits ->
                    cache.put(
                        cand.canonicalPath,
                        cand.sizeBytes,
                        cand.lastModifiedMillis,
                        prehash = null,
                        fullHash = java.lang.Long.toHexString(bits)
                    )
                }
            }
            val done = doneCount.incrementAndGet()
            if (done % 5 == 0 || done == total) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.SIMILARITY,
                        scannedFiles = total,
                        processedCandidates = done,
                        totalCandidates = total,
                        detail = cand.file.name
                    )
                )
            }
            if (hash != null) cand to hash else null
        }.filterNotNull()

        cache.flush()

        val groups = clusterByHammingBkTree(
            items = hashedPairs,
            maxDistance = preset.maxHammingDistance,
            prefix = "vid"
        )
        return groups to cacheHits.get()
    }

    private fun computeVideoFingerprint64(file: File): Long? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val timestampsUs = if (durationMs > 1000L) {
                listOf((durationMs * 150L), (durationMs * 500L), (durationMs * 850L))
            } else {
                listOf(0L)
            }
            val frameHashes = ArrayList<Long>(3)
            for (us in timestampsUs) {
                val bmp = retriever.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (bmp != null) {
                    try {
                        frameHashes += FastHashPrimitives.computePerceptualHash64(bmp, ImageHashAlgorithm.GRADIENT)
                    } finally {
                        bmp.recycle()
                    }
                }
            }
            if (frameHashes.isEmpty()) return@runCatching null
            if (frameHashes.size == 1) return@runCatching frameHashes.first()
            // Majority-vote / interleaved 64-bit composite fingerprint across sampled frames
            var composite = 0L
            for (bit in 0 until 64) {
                var ones = 0
                for (fh in frameHashes) {
                    if (((fh ushr bit) and 1L) != 0L) ones++
                }
                if (ones * 2 >= frameHashes.size) {
                    composite = composite or (1L shl bit)
                }
            }
            composite
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()

    // -------------------------------------------------------------------------
    // Parallel Same Music (ID3 / Vorbis / MP4 Audio Tag Grouping)
    // -------------------------------------------------------------------------

    private suspend fun findSameMusicParallel(
        candidates: List<ScannedCandidate>,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<DuplicateGroup> {
        val doneCount = AtomicInteger(0)
        val total = candidates.size

        val tagged = FastHashPrimitives.parallelMap(candidates, concurrency = FastHashPrimitives.workerCount().coerceAtMost(4)) { _, cand ->
            val keyAndLabel = runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(cand.file.absolutePath)
                    val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim().orEmpty()
                    val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim().orEmpty()
                    if (title.isEmpty()) return@runCatching null
                    val normTitle = title.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
                    val normArtist = artist.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
                    val key = "$normArtist|$normTitle"
                    val label = if (artist.isNotEmpty()) "$artist – $title" else title
                    key to label
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()

            val done = doneCount.incrementAndGet()
            if (done % 15 == 0 || done == total) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.INSPECTING,
                        scannedFiles = total,
                        processedCandidates = done,
                        totalCandidates = total,
                        detail = cand.file.name
                    )
                )
            }
            if (keyAndLabel != null) Triple(cand, keyAndLabel.first, keyAndLabel.second) else null
        }.filterNotNull()

        val grouped = tagged.groupBy { it.second }
        val result = ArrayList<DuplicateGroup>()
        for ((key, items) in grouped) {
            if (items.size < 2) continue
            val label = items.first().third
            result += buildDuplicateGroup(
                groupKey = "music:$key",
                groupCands = items.map { it.first },
                matchLabel = label,
                similarityPercent = null
            )
        }
        return result
    }

    // -------------------------------------------------------------------------
    // Parallel Bad Extensions & Broken Files (Krokiet Diagnostic Modes)
    // -------------------------------------------------------------------------

    private suspend fun findBadExtensionsParallel(
        candidates: List<ScannedCandidate>,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<KrokietFlatItem> {
        val doneCount = AtomicInteger(0)
        val total = candidates.size

        return FastHashPrimitives.parallelMap(candidates) { _, cand ->
            val currentExt = cand.file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val sig = if (cand.sizeBytes >= 4L) FastHashPrimitives.detectSignature(cand.file) else null
            val done = doneCount.incrementAndGet()
            if (done % 60 == 0 || done == total) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.INSPECTING,
                        scannedFiles = total,
                        processedCandidates = done,
                        totalCandidates = total,
                        detail = cand.file.name
                    )
                )
            }
            if (sig != null && currentExt !in sig.validExtensions) {
                val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                val shownCurrent = if (currentExt.isEmpty()) "(none)" else ".$currentExt"
                KrokietFlatItem(
                    entry = entry,
                    badge = "$shownCurrent → .${sig.preferredExtension}",
                    detail = File(entry.path).parent ?: entry.path,
                    isReference = cand.isReference,
                    suggestedExtension = sig.preferredExtension
                )
            } else {
                null
            }
        }.filterNotNull().sortedBy { it.entry.name.lowercase(Locale.ROOT) }
    }

    private suspend fun findBrokenFilesParallel(
        candidates: List<ScannedCandidate>,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<KrokietFlatItem> {
        val doneCount = AtomicInteger(0)
        val total = candidates.size

        return FastHashPrimitives.parallelMap(candidates) { _, cand ->
            val reason = inspectFileCorruption(cand.file)
            val done = doneCount.incrementAndGet()
            if (done % 40 == 0 || done == total) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.INSPECTING,
                        scannedFiles = total,
                        processedCandidates = done,
                        totalCandidates = total,
                        detail = cand.file.name
                    )
                )
            }
            if (reason != null) {
                val entry = FileExplorerEngine.toFileEntry(cand.file, computeChildCount = false)
                KrokietFlatItem(
                    entry = entry,
                    badge = reason,
                    detail = File(entry.path).parent ?: entry.path,
                    isReference = cand.isReference
                )
            } else {
                null
            }
        }.filterNotNull().sortedBy { it.entry.name.lowercase(Locale.ROOT) }
    }

    private fun inspectFileCorruption(file: File): String? {
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (file.length() == 0L) {
            return if (ext in IMAGE_EXTENSIONS || ext in VIDEO_EXTENSIONS || ext in AUDIO_EXTENSIONS || ext in ARCHIVE_EXTENSIONS || ext == "pdf") {
                "Empty file"
            } else null
        }

        return when {
            ext in ARCHIVE_EXTENSIONS -> {
                runCatching {
                    ZipFile(file).use { zf ->
                        if (zf.size() < 0) "Invalid ZIP" else null
                    }
                }.getOrElse { "Corrupt archive" }
            }
            ext == "pdf" -> {
                runCatching {
                    RandomAccessFile(file, "r").use { raf ->
                        if (raf.length() < 10L) return@runCatching "Truncated PDF"
                        val head = ByteArray(5)
                        raf.readFully(head)
                        if (String(head, Charsets.US_ASCII) != "%PDF-") return@runCatching "Invalid PDF header"
                        val tailLen = minOf(1024L, raf.length()).toInt()
                        raf.seek(raf.length() - tailLen)
                        val tail = ByteArray(tailLen)
                        raf.readFully(tail)
                        if (!String(tail, Charsets.ISO_8859_1).contains("%%EOF")) "Truncated PDF" else null
                    }
                }.getOrElse { "Unreadable PDF" }
            }
            ext in IMAGE_EXTENSIONS -> {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    if (opts.outWidth <= 0 || opts.outHeight <= 0) "Corrupt image" else null
                }.getOrElse { "Corrupt image" }
            }
            ext in AUDIO_EXTENSIONS || ext in VIDEO_EXTENSIONS -> {
                runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                        if (dur == null && mime == null) "Unreadable media" else null
                    } finally {
                        runCatching { retriever.release() }
                    }
                }.getOrElse { "Corrupt media" }
            }
            else -> null
        }
    }

    private fun clusterByHammingBkTree(
        items: List<Pair<ScannedCandidate, Long>>,
        maxDistance: Int,
        prefix: String
    ): List<DuplicateGroup> {
        val n = items.size
        if (n < 2) return emptyList()

        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        val bkTree = FastHashPrimitives.HammingBkTree()
        for (i in 0 until n) {
            val h = items[i].second
            bkTree.queryWithin(h, maxDistance) { matchIdx, _ ->
                union(i, matchIdx)
            }
            bkTree.add(h, i)
        }

        val clusters = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            clusters.getOrPut(find(i)) { ArrayList() }.add(i)
        }

        val groups = ArrayList<DuplicateGroup>()
        for ((rootIdx, memberIndices) in clusters) {
            if (memberIndices.size < 2) continue
            val groupCands = memberIndices.map { items[it].first }
            val anchorHash = items[memberIndices.first()].second
            val avgDist = memberIndices.drop(1).map {
                java.lang.Long.bitCount(anchorHash xor items[it].second)
            }.average()
            val similarityPct = (((64.0 - avgDist) / 64.0) * 100.0).toInt().coerceIn(0, 100)
            groups += buildDuplicateGroup(
                groupKey = "${prefix}_${java.lang.Long.toHexString(anchorHash)}_$rootIdx",
                groupCands = groupCands,
                matchLabel = "~$similarityPct% similar",
                similarityPercent = similarityPct
            )
        }
        return groups
    }

    private fun findByKey(
        candidates: List<ScannedCandidate>,
        matchLabel: String,
        keySelector: (ScannedCandidate) -> String
    ): List<DuplicateGroup> {
        val grouped = candidates.groupBy(keySelector)
        val result = ArrayList<DuplicateGroup>()
        for ((key, groupCands) in grouped) {
            if (groupCands.size < 2) continue
            result += buildDuplicateGroup(
                groupKey = "$matchLabel:$key",
                groupCands = groupCands,
                matchLabel = matchLabel,
                similarityPercent = null
            )
        }
        return result
    }

    private fun buildDuplicateGroup(
        groupKey: String,
        groupCands: List<ScannedCandidate>,
        matchLabel: String,
        similarityPercent: Int?
    ): DuplicateGroup {
        val refPaths = groupCands.filter { it.isReference }.map { it.file.absolutePath }.toSet()
        val entries = groupCands.map {
            FileExplorerEngine.toFileEntry(it.file, computeChildCount = false)
        }.sortedWith(
            compareByDescending<FileEntry> { it.path in refPaths }
                .thenBy { it.path.lowercase(Locale.ROOT) }
        )
        val maxSize = entries.maxOfOrNull { it.sizeBytes } ?: 0L
        return DuplicateGroup(
            sha256 = groupKey,
            sizeBytes = maxSize,
            files = entries,
            matchLabel = matchLabel,
            referencePaths = refPaths,
            similarityPercent = similarityPercent
        )
    }

    // -------------------------------------------------------------------------
    // Sorting & Krokiet Smart Selection Rules
    // -------------------------------------------------------------------------

    fun sortGroups(
        groups: List<DuplicateGroup>,
        sortOption: DuplicateSortOption
    ): List<DuplicateGroup> = when (sortOption) {
        DuplicateSortOption.RECLAIMABLE_DESC -> groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                .thenByDescending { it.sizeBytes }
        )
        DuplicateSortOption.SIZE_DESC -> groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.sizeBytes }
                .thenByDescending { it.files.size }
        )
        DuplicateSortOption.COUNT_DESC -> groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.files.size }
                .thenByDescending { it.reclaimableBytes }
        )
        DuplicateSortOption.NAME_ASC -> groups.sortedBy {
            it.files.firstOrNull()?.name?.lowercase(Locale.ROOT).orEmpty()
        }
        DuplicateSortOption.NEWEST_DESC -> groups.sortedByDescending { group ->
            group.files.maxOfOrNull { it.lastModifiedMillis } ?: 0L
        }
        DuplicateSortOption.OLDEST_ASC -> groups.sortedBy { group ->
            group.files.minOfOrNull { it.lastModifiedMillis } ?: Long.MAX_VALUE
        }
    }

    fun applySelectionRule(
        groups: List<DuplicateGroup>,
        rule: DuplicateSelectionRule
    ): Set<String> {
        val selected = LinkedHashSet<String>()
        for (group in groups) {
            if (group.files.size < 2) continue
            if (group.referencePaths.isNotEmpty()) {
                group.files.forEach { entry ->
                    if (entry.path !in group.referencePaths) selected += entry.path
                }
                continue
            }

            val keeper = when (rule) {
                DuplicateSelectionRule.KEEP_OLDEST -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.lastModifiedMillis }.thenBy { it.path.length }
                )
                DuplicateSelectionRule.KEEP_NEWEST -> group.files.maxWithOrNull(
                    compareBy<FileEntry> { it.lastModifiedMillis }.thenByDescending { -it.path.length }
                )
                DuplicateSelectionRule.KEEP_SHORTEST_PATH -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.path.length }.thenBy { it.lastModifiedMillis }
                )
                DuplicateSelectionRule.KEEP_LONGEST_PATH -> group.files.maxWithOrNull(
                    compareBy<FileEntry> { it.path.length }.thenBy { -it.lastModifiedMillis }
                )
                DuplicateSelectionRule.KEEP_SHORTEST_NAME -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.name.length }.thenBy { it.path.length }
                )
                DuplicateSelectionRule.KEEP_LARGEST -> group.files.maxWithOrNull(
                    compareBy<FileEntry> { it.sizeBytes }.thenBy { -it.path.length }
                )
                DuplicateSelectionRule.KEEP_SMALLEST -> group.files.minWithOrNull(
                    compareBy<FileEntry> { it.sizeBytes }.thenBy { it.path.length }
                )
            }

            group.files.forEach { entry ->
                if (entry.path != keeper?.path) selected += entry.path
            }
        }
        return selected
    }

    fun selectByPathFilter(
        groups: List<DuplicateGroup>,
        query: String,
        useRegex: Boolean = false,
        protectAtLeastOnePerGroup: Boolean = true
    ): Set<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptySet()

        val regex = if (useRegex) {
            runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull() ?: return emptySet()
        } else if (trimmed.contains('*') || trimmed.contains('?')) {
            wildcardToRegex(trimmed)
        } else {
            null
        }

        fun matches(path: String): Boolean = when {
            regex != null -> regex.containsMatchIn(path)
            else -> path.contains(trimmed, ignoreCase = true)
        }

        val selected = LinkedHashSet<String>()
        for (group in groups) {
            val matching = group.files.filter { it.path !in group.referencePaths && matches(it.path) }
            if (matching.isEmpty()) continue
            val hasUnmatchedOrRef = group.files.size > matching.size
            if (!protectAtLeastOnePerGroup || hasUnmatchedOrRef) {
                matching.forEach { selected += it.path }
            } else {
                matching.drop(1).forEach { selected += it.path }
            }
        }
        return selected
    }

    fun selectFlatByPathFilter(
        items: List<KrokietFlatItem>,
        query: String,
        useRegex: Boolean = false
    ): Set<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptySet()
        val regex = if (useRegex) {
            runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull() ?: return emptySet()
        } else if (trimmed.contains('*') || trimmed.contains('?')) {
            wildcardToRegex(trimmed)
        } else {
            null
        }
        return items.asSequence()
            .filterNot { it.isReference }
            .map { it.entry.path }
            .filter { path ->
                if (regex != null) regex.containsMatchIn(path) else path.contains(trimmed, ignoreCase = true)
            }
            .toSet()
    }

    fun invertSelection(
        groups: List<DuplicateGroup>,
        currentSelected: Set<String>
    ): Set<String> {
        val inverted = LinkedHashSet<String>()
        for (group in groups) {
            val candidates = group.files.filter { it.path !in group.referencePaths }
            val newlySelected = candidates.filter { it.path !in currentSelected }
            if (group.referencePaths.isEmpty() && newlySelected.size == group.files.size) {
                newlySelected.drop(1).forEach { inverted += it.path }
            } else {
                newlySelected.forEach { inverted += it.path }
            }
        }
        return inverted
    }

    // -------------------------------------------------------------------------
    // Batch Actions: Fix Bad Extensions, Quarantine Move, Hardlinks, Export
    // -------------------------------------------------------------------------

    fun fixBadExtensions(
        items: List<KrokietFlatItem>,
        selectedPaths: Set<String>
    ): FileOperationResult {
        val targets = items.filter { it.entry.path in selectedPaths && !it.suggestedExtension.isNullOrBlank() }
        if (targets.isEmpty()) return FileOperationResult(0, 0, "No fixable extensions selected")

        var success = 0
        var failed = 0
        val affected = ArrayList<String>()

        for (item in targets) {
            val src = File(item.entry.path)
            val parent = src.parentFile
            val newExt = item.suggestedExtension ?: continue
            if (!src.exists() || parent == null) {
                failed++
                continue
            }
            val name = src.name
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val target = uniqueDestinationFile(parent, "$base.$newExt")
            if (src.renameTo(target)) {
                success++
                affected += src.absolutePath
                affected += target.absolutePath
            } else {
                failed++
            }
        }

        val msg = if (failed == 0) {
            "Fixed $success ${if (success == 1) "extension" else "extensions"}"
        } else {
            "Fixed $success, failed $failed"
        }
        return FileOperationResult(success, failed, msg, affected)
    }

    fun moveDuplicatesToFolder(
        paths: List<String>,
        destinationDirPath: String
    ): FileOperationResult {
        if (paths.isEmpty()) return FileOperationResult(0, 0, "No files selected")
        val destDir = File(destinationDirPath)
        if (!destDir.exists() && !destDir.mkdirs()) {
            return FileOperationResult(0, paths.size, "Could not create destination folder")
        }
        if (!destDir.isDirectory) {
            return FileOperationResult(0, paths.size, "Destination is not a folder")
        }

        var success = 0
        var failed = 0
        val affected = ArrayList<String>()

        for (path in paths) {
            val src = File(path)
            if (!src.exists() || !src.isFile) {
                failed++
                continue
            }
            val target = uniqueDestinationFile(destDir, src.name)
            val moved = runCatching {
                if (src.renameTo(target)) {
                    true
                } else {
                    src.copyTo(target, overwrite = false)
                    if (src.delete()) true else {
                        target.delete()
                        false
                    }
                }
            }.getOrDefault(false)

            if (moved) {
                success++
                affected += src.absolutePath
                affected += target.absolutePath
            } else {
                failed++
            }
        }

        val msg = if (failed == 0) {
            "Moved $success ${if (success == 1) "file" else "files"} to ${destDir.name}"
        } else {
            "Moved $success, failed $failed"
        }
        return FileOperationResult(success, failed, msg, affected)
    }

    fun replaceWithHardlinks(
        groups: List<DuplicateGroup>,
        selectedPaths: Set<String>
    ): FileOperationResult {
        if (selectedPaths.isEmpty()) return FileOperationResult(0, 0, "No files selected")
        var success = 0
        var failed = 0
        val affected = ArrayList<String>()

        for (group in groups) {
            val keeper = group.files.firstOrNull { it.path in group.referencePaths }
                ?: group.files.firstOrNull { it.path !in selectedPaths }
                ?: continue
            val keeperFile = File(keeper.path)
            if (!keeperFile.exists() || !keeperFile.isFile) continue

            val targets = group.files.filter { it.path in selectedPaths && it.path != keeper.path }
            for (targetEntry in targets) {
                val targetFile = File(targetEntry.path)
                val parentDir = targetFile.parentFile
                if (!targetFile.exists() || parentDir == null) {
                    failed++
                    continue
                }
                val tempLink = File(parentDir, ".eye_hl_${System.nanoTime()}_${targetFile.name}")
                val linked = runCatching {
                    Os.link(keeperFile.absolutePath, tempLink.absolutePath)
                    Os.rename(tempLink.absolutePath, targetFile.absolutePath)
                    true
                }.getOrElse {
                    tempLink.delete()
                    false
                }
                if (linked) {
                    success++
                    affected += targetFile.absolutePath
                } else {
                    failed++
                }
            }
        }

        val msg = when {
            success > 0 && failed == 0 -> "Hardlinked $success ${if (success == 1) "file" else "files"}"
            success > 0 -> "Hardlinked $success, $failed unsupported on this filesystem"
            else -> "Hardlinking is not supported on this storage volume"
        }
        return FileOperationResult(success, failed, msg, affected)
    }

    fun exportReport(
        summary: DuplicateScanSummary,
        destinationDirPath: String,
        asJson: Boolean
    ): Result<File> = runCatching {
        val dir = File(destinationDirPath)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create export folder: $destinationDirPath")
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val ext = if (asJson) "json" else "txt"
        val outFile = File(dir, "krokiet_${summary.mode.name.lowercase(Locale.ROOT)}_$stamp.$ext")

        if (asJson) {
            val root = JSONObject().apply {
                put("mode", summary.mode.label)
                put("generatedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
                put("totalScannedFiles", summary.totalScannedFiles)
                put("totalGroups", summary.groups.size)
                put("totalItems", summary.flatItems.size)
                put("totalReclaimableBytes", summary.totalReclaimableBytes)
                put("elapsedMillis", summary.elapsedMillis)
                put("workerThreads", summary.workerThreads)
                put("groups", JSONArray().apply {
                    summary.groups.forEach { group ->
                        put(JSONObject().apply {
                            put("match", group.matchLabel)
                            put("key", group.sha256)
                            put("sizeBytes", group.sizeBytes)
                            put("reclaimableBytes", group.reclaimableBytes)
                            put("files", JSONArray().apply {
                                group.files.forEach { f ->
                                    put(JSONObject().apply {
                                        put("path", f.path)
                                        put("sizeBytes", f.sizeBytes)
                                        put("lastModifiedMillis", f.lastModifiedMillis)
                                        put("isReference", f.path in group.referencePaths)
                                    })
                                }
                            })
                        })
                    }
                })
                put("items", JSONArray().apply {
                    summary.flatItems.forEach { item ->
                        put(JSONObject().apply {
                            put("path", item.entry.path)
                            put("sizeBytes", item.entry.sizeBytes)
                            put("badge", item.badge)
                            put("suggestedExtension", item.suggestedExtension)
                        })
                    }
                })
            }
            outFile.writeText(root.toString(2), Charsets.UTF_8)
        } else {
            val sb = StringBuilder()
            sb.appendLine("Duplicate Finder Report (${summary.mode.label})")
            sb.appendLine("Scanned files: ${summary.totalScannedFiles} (${summary.elapsedMillis} ms, ${summary.workerThreads} threads)")
            sb.appendLine("Reclaimable bytes: ${summary.totalReclaimableBytes}")
            sb.appendLine()
            if (summary.groups.isNotEmpty()) {
                summary.groups.forEachIndexed { idx, group ->
                    sb.appendLine("Group #${idx + 1} [${group.matchLabel}] - ${group.files.size} files, save ${group.reclaimableBytes} B")
                    group.files.forEach { f ->
                        val tag = if (f.path in group.referencePaths) "[REF] " else "      "
                        sb.appendLine("  $tag${f.path} (${f.sizeBytes} B)")
                    }
                    sb.appendLine()
                }
            }
            if (summary.flatItems.isNotEmpty()) {
                summary.flatItems.forEach { item ->
                    sb.appendLine("[${item.badge}] ${item.entry.path} (${item.entry.sizeBytes} B)")
                }
            }
            outFile.writeText(sb.toString(), Charsets.UTF_8)
        }
        outFile
    }

    // -------------------------------------------------------------------------
    // Internal Helpers
    // -------------------------------------------------------------------------

    private fun isTemporaryFile(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        if (lower in TEMP_EXACT_NAMES) return true
        if (lower.endsWith("~") || lower.startsWith("~$")) return true
        val ext = lower.substringAfterLast('.', "")
        return ext in TEMP_EXTENSIONS
    }

    private fun readInodeKey(canonicalPath: String): Pair<Long, Long>? = runCatching {
        val st = Os.stat(canonicalPath)
        if (st.st_ino != 0L) st.st_dev to st.st_ino else null
    }.getOrNull()

    private fun normalizeDirPath(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val file = File(trimmed)
        return runCatching { file.canonicalPath }.getOrDefault(file.absolutePath).trimEnd(File.separatorChar)
    }

    private fun isUnderAny(path: String, prefixes: List<String>): Boolean {
        if (prefixes.isEmpty()) return false
        return prefixes.any { prefix ->
            path == prefix || path.startsWith("$prefix${File.separator}")
        }
    }

    private fun shouldSkipSystemDir(dir: File): Boolean {
        val name = dir.name
        return name == ".trash" || name == ".emre_trash" || name == "lost+found"
    }

    private fun wildcardToRegex(pattern: String): Regex {
        val sb = StringBuilder("^")
        for (ch in pattern) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append(".")
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '[', ']', '{', '}', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    private fun uniqueDestinationFile(destDir: File, fileName: String): File {
        var candidate = File(destDir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(destDir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }
}
