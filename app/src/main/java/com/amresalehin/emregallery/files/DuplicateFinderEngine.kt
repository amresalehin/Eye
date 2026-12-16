package com.amresalehin.emregallery.files

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.BitmapFactory
import android.system.Os
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import kotlin.coroutines.coroutineContext

enum class DuplicateCheckMethod(val label: String) {
    HASH("Hash"),
    NAME("Name"),
    SIZE("Size"),
    SIZE_AND_NAME("Size + Name"),
    SIMILAR_IMAGES("Similar Images")
}

enum class DuplicateHashAlgorithm(val label: String) {
    SHA256("SHA-256"),
    SHA1("SHA-1"),
    MD5("MD5"),
    CRC32("CRC32")
}

enum class ImageSimilarityPreset(val label: String, val maxHammingDistance: Int) {
    EXACT("Exact", 0),
    VERY_HIGH("Very High", 4),
    HIGH("High", 8),
    MEDIUM("Medium", 12)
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
    SIMILARITY("Comparing visual fingerprints…"),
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
data class DuplicateScanConfig(
    val includedDirectories: List<String>,
    val excludedDirectories: List<String> = emptyList(),
    val referenceDirectories: List<String> = emptyList(),
    val excludedNamePatterns: List<String> = emptyList(),
    val allowedExtensions: Set<String> = emptySet(),
    val categoryFilter: FileCategory? = null,
    val checkMethod: DuplicateCheckMethod = DuplicateCheckMethod.HASH,
    val hashAlgorithm: DuplicateHashAlgorithm = DuplicateHashAlgorithm.SHA256,
    val imageSimilarityPreset: ImageSimilarityPreset = ImageSimilarityPreset.HIGH,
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
    val groups: List<DuplicateGroup>,
    val totalScannedFiles: Int,
    val totalDuplicateFiles: Int,
    val totalReclaimableBytes: Long,
    val elapsedMillis: Long,
    val cacheHits: Int = 0,
    val prehashEliminated: Int = 0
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS hash_cache")
        onCreate(db)
    }

    fun get(path: String, algo: String): CachedHashEntry? {
        return runCatching {
            readableDatabase.query(
                "hash_cache",
                arrayOf("size_bytes", "mtime_ms", "prehash", "full_hash"),
                "path = ? AND algo = ?",
                arrayOf(path, algo),
                null,
                null,
                null
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    CachedHashEntry(
                        sizeBytes = cursor.getLong(0),
                        mtimeMillis = cursor.getLong(1),
                        prehash = if (cursor.isNull(2)) null else cursor.getString(2),
                        fullHash = if (cursor.isNull(3)) null else cursor.getString(3)
                    )
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun put(
        path: String,
        algo: String,
        sizeBytes: Long,
        mtimeMillis: Long,
        prehash: String?,
        fullHash: String?
    ) {
        runCatching {
            val values = ContentValues().apply {
                put("path", path)
                put("algo", algo)
                put("size_bytes", sizeBytes)
                put("mtime_ms", mtimeMillis)
                put("prehash", prehash)
                put("full_hash", fullHash)
            }
            writableDatabase.insertWithOnConflict(
                "hash_cache",
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    fun clearAll() {
        runCatching {
            writableDatabase.delete("hash_cache", null, null)
        }
    }

    companion object {
        private const val DB_NAME = "eye_duplicate_hash_cache.db"
        private const val DB_VERSION = 1
    }
}

object DuplicateFinderEngine {

    private const val PREHASH_CHUNK_BYTES = 4096
    private const val DHASH_ALGO_KEY = "DHASH64"

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif"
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

        // 1. Walk included & reference directories
        onProgress(DuplicateScanProgress(phase = DuplicateScanPhase.WALKING))
        val candidates = collectCandidates(config, onProgress)
        if (candidates.isEmpty()) {
            onProgress(DuplicateScanProgress(phase = DuplicateScanPhase.DONE))
            return DuplicateScanSummary(
                groups = emptyList(),
                totalScannedFiles = 0,
                totalDuplicateFiles = 0,
                totalReclaimableBytes = 0L,
                elapsedMillis = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
            )
        }

        var cacheHits = 0
        var prehashEliminated = 0

        val rawGroups: List<DuplicateGroup> = when (config.checkMethod) {
            DuplicateCheckMethod.HASH -> {
                val (groups, hits, eliminated) = findHashDuplicates(
                    candidates = candidates,
                    algorithm = config.hashAlgorithm,
                    db = db,
                    onProgress = onProgress
                )
                cacheHits = hits
                prehashEliminated = eliminated
                groups
            }
            DuplicateCheckMethod.NAME -> findByKey(
                candidates = candidates,
                matchLabel = if (config.caseSensitiveName) "Same name (case)" else "Same name",
                keySelector = {
                    val name = it.file.name
                    if (config.caseSensitiveName) name else name.lowercase(Locale.ROOT)
                }
            )
            DuplicateCheckMethod.SIZE -> findByKey(
                candidates = candidates,
                matchLabel = "Same size",
                keySelector = { it.sizeBytes.toString() }
            )
            DuplicateCheckMethod.SIZE_AND_NAME -> findByKey(
                candidates = candidates,
                matchLabel = "Same size & name",
                keySelector = {
                    val name = if (config.caseSensitiveName) it.file.name else it.file.name.lowercase(Locale.ROOT)
                    "${it.sizeBytes}|$name"
                }
            )
            DuplicateCheckMethod.SIMILAR_IMAGES -> {
                val (groups, hits) = findSimilarImages(
                    candidates = candidates,
                    preset = config.imageSimilarityPreset,
                    db = db,
                    onProgress = onProgress
                )
                cacheHits = hits
                groups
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
        val totalDuplicateFiles = sortedGroups.sumOf { (it.files.size - 1).coerceAtLeast(0) }
        val totalReclaimable = sortedGroups.sumOf { it.reclaimableBytes }

        onProgress(
            DuplicateScanProgress(
                phase = DuplicateScanPhase.DONE,
                scannedFiles = candidates.size,
                processedCandidates = candidates.size,
                totalCandidates = candidates.size
            )
        )

        return DuplicateScanSummary(
            groups = sortedGroups,
            totalScannedFiles = candidates.size,
            totalDuplicateFiles = totalDuplicateFiles,
            totalReclaimableBytes = totalReclaimable,
            elapsedMillis = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
            cacheHits = cacheHits,
            prehashEliminated = prehashEliminated
        )
    }

    private suspend fun collectCandidates(
        config: DuplicateScanConfig,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<ScannedCandidate> {
        val normalizedExcluded = config.excludedDirectories
            .mapNotNull { normalizeDirPath(it) }
            .distinct()
        val normalizedReference = config.referenceDirectories
            .mapNotNull { normalizeDirPath(it) }
            .distinct()
        val roots = (config.includedDirectories + config.referenceDirectories)
            .mapNotNull { normalizeDirPath(it) }
            .distinct()

        val excludedRegexes = config.excludedNamePatterns
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { wildcardToRegex(it) }

        val allowedExts = config.allowedExtensions
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()

        val minSize = config.minSizeBytes.coerceAtLeast(0L)
        val maxSize = config.maxSizeBytes?.takeIf { it >= minSize }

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
                if (size < minSize) continue
                if (maxSize != null && size > maxSize) continue

                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (config.checkMethod == DuplicateCheckMethod.SIMILAR_IMAGES && ext !in IMAGE_EXTENSIONS) {
                    continue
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

                if (config.ignoreHardlinks) {
                    val inodeKey = readInodeKey(canonPath)
                    if (inodeKey != null && !seenInodes.add(inodeKey)) {
                        continue
                    }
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
                if (scanned % 250 == 0) {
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

    private suspend fun findHashDuplicates(
        candidates: List<ScannedCandidate>,
        algorithm: DuplicateHashAlgorithm,
        db: DuplicateHashCacheDb?,
        onProgress: (DuplicateScanProgress) -> Unit
    ): Triple<List<DuplicateGroup>, Int, Int> {
        // Phase 1: Group by exact byte size
        val sizeGroups = candidates.groupBy { it.sizeBytes }.values.filter { it.size >= 2 }
        val prehashCandidates = sizeGroups.sumOf { it.size }
        if (prehashCandidates == 0) return Triple(emptyList(), 0, 0)

        var cacheHits = 0
        var prehashEliminated = 0
        var processedPrehash = 0
        val algoKey = algorithm.name

        // Phase 2: Fast prehash (first 4 KB + last 4 KB)
        val prehashBuckets = ArrayList<List<ScannedCandidate>>()
        for (group in sizeGroups) {
            val byPrehash = HashMap<String, MutableList<ScannedCandidate>>()
            for (cand in group) {
                coroutineContext.ensureActive()
                val cached = db?.get(cand.canonicalPath, algoKey)
                val prehash = if (
                    cached != null &&
                    cached.sizeBytes == cand.sizeBytes &&
                    cached.mtimeMillis == cand.lastModifiedMillis &&
                    !cached.prehash.isNullOrEmpty()
                ) {
                    cacheHits++
                    cached.prehash
                } else {
                    computePrehash(cand.file, algorithm)?.also { ph ->
                        db?.put(
                            path = cand.canonicalPath,
                            algo = algoKey,
                            sizeBytes = cand.sizeBytes,
                            mtimeMillis = cand.lastModifiedMillis,
                            prehash = ph,
                            fullHash = null
                        )
                    }
                }
                processedPrehash++
                if (processedPrehash % 40 == 0 || processedPrehash == prehashCandidates) {
                    onProgress(
                        DuplicateScanProgress(
                            phase = DuplicateScanPhase.PREHASHING,
                            scannedFiles = candidates.size,
                            processedCandidates = processedPrehash,
                            totalCandidates = prehashCandidates,
                            detail = cand.file.name
                        )
                    )
                }
                if (prehash != null) {
                    byPrehash.getOrPut(prehash) { ArrayList() }.add(cand)
                }
            }
            for (bucket in byPrehash.values) {
                if (bucket.size >= 2) {
                    prehashBuckets += bucket
                } else {
                    prehashEliminated += bucket.size
                }
            }
        }

        // Phase 3: Full hash on prehash-colliding buckets
        val fullHashTotal = prehashBuckets.sumOf { it.size }
        if (fullHashTotal == 0) return Triple(emptyList(), cacheHits, prehashEliminated)

        var processedFull = 0
        val duplicateGroups = ArrayList<DuplicateGroup>()

        for (bucket in prehashBuckets) {
            val byFullHash = HashMap<String, MutableList<ScannedCandidate>>()
            for (cand in bucket) {
                coroutineContext.ensureActive()
                val cached = db?.get(cand.canonicalPath, algoKey)
                val fullHash = if (
                    cached != null &&
                    cached.sizeBytes == cand.sizeBytes &&
                    cached.mtimeMillis == cand.lastModifiedMillis &&
                    !cached.fullHash.isNullOrEmpty()
                ) {
                    cacheHits++
                    cached.fullHash
                } else {
                    computeFullHash(cand.file, algorithm)?.also { fh ->
                        db?.put(
                            path = cand.canonicalPath,
                            algo = algoKey,
                            sizeBytes = cand.sizeBytes,
                            mtimeMillis = cand.lastModifiedMillis,
                            prehash = cached?.prehash,
                            fullHash = fh
                        )
                    }
                }
                processedFull++
                if (processedFull % 15 == 0 || processedFull == fullHashTotal) {
                    onProgress(
                        DuplicateScanProgress(
                            phase = DuplicateScanPhase.HASHING,
                            scannedFiles = candidates.size,
                            processedCandidates = processedFull,
                            totalCandidates = fullHashTotal,
                            detail = cand.file.name
                        )
                    )
                }
                if (fullHash != null) {
                    byFullHash.getOrPut(fullHash) { ArrayList() }.add(cand)
                }
            }

            for ((hash, groupCands) in byFullHash) {
                if (groupCands.size < 2) continue
                duplicateGroups += buildDuplicateGroup(
                    groupKey = hash,
                    groupCands = groupCands,
                    matchLabel = algorithm.label,
                    similarityPercent = null
                )
            }
        }

        return Triple(duplicateGroups, cacheHits, prehashEliminated)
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
                groupKey = "${matchLabel}:$key",
                groupCands = groupCands,
                matchLabel = matchLabel,
                similarityPercent = null
            )
        }
        return result
    }

    private suspend fun findSimilarImages(
        candidates: List<ScannedCandidate>,
        preset: ImageSimilarityPreset,
        db: DuplicateHashCacheDb?,
        onProgress: (DuplicateScanProgress) -> Unit
    ): Pair<List<DuplicateGroup>, Int> {
        val total = candidates.size
        var cacheHits = 0
        val hashed = ArrayList<Pair<ScannedCandidate, Long>>(total)

        for ((idx, cand) in candidates.withIndex()) {
            coroutineContext.ensureActive()
            val cached = db?.get(cand.canonicalPath, DHASH_ALGO_KEY)
            val dhash: Long? = if (
                cached != null &&
                cached.sizeBytes == cand.sizeBytes &&
                cached.mtimeMillis == cand.lastModifiedMillis &&
                !cached.fullHash.isNullOrEmpty()
            ) {
                cacheHits++
                cached.fullHash.toLongOrNull(16)
            } else {
                computeImageDHash64(cand.file)?.also { bits ->
                    db?.put(
                        path = cand.canonicalPath,
                        algo = DHASH_ALGO_KEY,
                        sizeBytes = cand.sizeBytes,
                        mtimeMillis = cand.lastModifiedMillis,
                        prehash = null,
                        fullHash = java.lang.Long.toHexString(bits)
                    )
                }
            }
            if (dhash != null) {
                hashed += cand to dhash
            }
            if ((idx + 1) % 20 == 0 || idx + 1 == total) {
                onProgress(
                    DuplicateScanProgress(
                        phase = DuplicateScanPhase.SIMILARITY,
                        scannedFiles = total,
                        processedCandidates = idx + 1,
                        totalCandidates = total,
                        detail = cand.file.name
                    )
                )
            }
        }

        if (hashed.size < 2) return emptyList<DuplicateGroup>() to cacheHits

        val n = hashed.size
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

        val maxDist = preset.maxHammingDistance
        if (maxDist == 0) {
            // O(N) exact dHash bucket clustering
            val byBits = HashMap<Long, Int>()
            for (i in 0 until n) {
                val bits = hashed[i].second
                val prev = byBits.putIfAbsent(bits, i)
                if (prev != null) union(prev, i)
            }
        } else {
            for (i in 0 until n) {
                coroutineContext.ensureActive()
                val h1 = hashed[i].second
                for (j in (i + 1) until n) {
                    val dist = java.lang.Long.bitCount(h1 xor hashed[j].second)
                    if (dist <= maxDist) {
                        union(i, j)
                    }
                }
            }
        }

        val clusters = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            clusters.getOrPut(find(i)) { ArrayList() }.add(i)
        }

        val groups = ArrayList<DuplicateGroup>()
        for ((rootIdx, memberIndices) in clusters) {
            if (memberIndices.size < 2) continue
            val groupCands = memberIndices.map { hashed[it].first }
            val anchorHash = hashed[memberIndices.first()].second
            val avgDist = memberIndices.drop(1).map {
                java.lang.Long.bitCount(anchorHash xor hashed[it].second)
            }.average()
            val similarityPct = (((64.0 - avgDist) / 64.0) * 100.0).toInt().coerceIn(0, 100)
            groups += buildDuplicateGroup(
                groupKey = "dhash_${java.lang.Long.toHexString(anchorHash)}_$rootIdx",
                groupCands = groupCands,
                matchLabel = "~$similarityPct% similar",
                similarityPercent = similarityPct
            )
        }

        return groups to cacheHits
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
            // Reference folder protection: never select reference files.
            // If a group has at least one reference file, all non-reference copies are selectable.
            if (group.referencePaths.isNotEmpty()) {
                group.files.forEach { entry ->
                    if (entry.path !in group.referencePaths) {
                        selected += entry.path
                    }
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
                if (entry.path != keeper?.path) {
                    selected += entry.path
                }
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
                // Every file in this group matched; keep the first one safe.
                matching.drop(1).forEach { selected += it.path }
            }
        }
        return selected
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
                // Avoid selecting every single copy in a group
                newlySelected.drop(1).forEach { inverted += it.path }
            } else {
                newlySelected.forEach { inverted += it.path }
            }
        }
        return inverted
    }

    // -------------------------------------------------------------------------
    // Batch Actions: Quarantine Move, Hardlink Replacement, Report Export
    // -------------------------------------------------------------------------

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
                    if (src.delete()) {
                        true
                    } else {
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
        val outFile = File(dir, "duplicates_$stamp.$ext")

        if (asJson) {
            val root = JSONObject().apply {
                put("generatedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
                put("totalScannedFiles", summary.totalScannedFiles)
                put("totalGroups", summary.groups.size)
                put("totalDuplicateFiles", summary.totalDuplicateFiles)
                put("totalReclaimableBytes", summary.totalReclaimableBytes)
                put("elapsedMillis", summary.elapsedMillis)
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
            }
            outFile.writeText(root.toString(2), Charsets.UTF_8)
        } else {
            val sb = StringBuilder()
            sb.appendLine("Duplicate Finder Report")
            sb.appendLine("Scanned files: ${summary.totalScannedFiles}")
            sb.appendLine("Duplicate groups: ${summary.groups.size}")
            sb.appendLine("Reclaimable bytes: ${summary.totalReclaimableBytes}")
            sb.appendLine()
            summary.groups.forEachIndexed { idx, group ->
                sb.appendLine("Group #${idx + 1} [${group.matchLabel}] - ${group.files.size} files, ${group.sizeBytes} B, save ${group.reclaimableBytes} B")
                group.files.forEach { f ->
                    val tag = if (f.path in group.referencePaths) "[REF] " else "      "
                    sb.appendLine("  $tag${f.path} (${f.sizeBytes} B)")
                }
                sb.appendLine()
            }
            outFile.writeText(sb.toString(), Charsets.UTF_8)
        }
        outFile
    }

    // -------------------------------------------------------------------------
    // Hashing, Perceptual Image dHash & Helpers
    // -------------------------------------------------------------------------

    private fun computePrehash(file: File, algorithm: DuplicateHashAlgorithm): String? = runCatching {
        val len = file.length()
        if (len <= PREHASH_CHUNK_BYTES * 2L) {
            return@runCatching computeFullHash(file, algorithm)
        }
        val head = ByteArray(PREHASH_CHUNK_BYTES)
        val tail = ByteArray(PREHASH_CHUNK_BYTES)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(head)
            raf.seek(len - PREHASH_CHUNK_BYTES)
            raf.readFully(tail)
        }
        hashBytes(algorithm, head, tail)
    }.getOrNull()

    private fun computeFullHash(file: File, algorithm: DuplicateHashAlgorithm): String? = runCatching {
        if (algorithm == DuplicateHashAlgorithm.CRC32) {
            val crc = CRC32()
            val buf = ByteArray(65536)
            FileInputStream(file).use { input ->
                var read = input.read(buf)
                while (read != -1) {
                    crc.update(buf, 0, read)
                    read = input.read(buf)
                }
            }
            "%08x".format(Locale.US, crc.value)
        } else {
            val md = MessageDigest.getInstance(digestName(algorithm))
            val buf = ByteArray(65536)
            FileInputStream(file).use { input ->
                var read = input.read(buf)
                while (read != -1) {
                    md.update(buf, 0, read)
                    read = input.read(buf)
                }
            }
            md.digest().joinToString("") { "%02x".format(Locale.US, it) }
        }
    }.getOrNull()

    private fun hashBytes(algorithm: DuplicateHashAlgorithm, vararg chunks: ByteArray): String {
        return if (algorithm == DuplicateHashAlgorithm.CRC32) {
            val crc = CRC32()
            chunks.forEach { crc.update(it) }
            "%08x".format(Locale.US, crc.value)
        } else {
            val md = MessageDigest.getInstance(digestName(algorithm))
            chunks.forEach { md.update(it) }
            md.digest().joinToString("") { "%02x".format(Locale.US, it) }
        }
    }

    private fun digestName(algorithm: DuplicateHashAlgorithm): String = when (algorithm) {
        DuplicateHashAlgorithm.SHA256 -> "SHA-256"
        DuplicateHashAlgorithm.SHA1 -> "SHA-1"
        DuplicateHashAlgorithm.MD5 -> "MD5"
        DuplicateHashAlgorithm.CRC32 -> "SHA-256"
    }

    private fun computeImageDHash64(file: File): Long? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= 32 && bounds.outHeight / (sampleSize * 2) >= 32) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
        try {
            val scaled = android.graphics.Bitmap.createScaledBitmap(decoded, 9, 8, true)
            try {
                var hash = 0L
                var bit = 0
                for (y in 0 until 8) {
                    for (x in 0 until 8) {
                        val left = luma(scaled.getPixel(x, y))
                        val right = luma(scaled.getPixel(x + 1, y))
                        if (left > right) {
                            hash = hash or (1L shl bit)
                        }
                        bit++
                    }
                }
                hash
            } finally {
                if (scaled !== decoded) scaled.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }.getOrNull()

    private fun luma(pixel: Int): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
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
