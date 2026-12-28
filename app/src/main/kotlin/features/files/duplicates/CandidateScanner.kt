package com.amresalehin.emregallery.files.duplicates

import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import com.amresalehin.emregallery.files.explorer.DuplicateGroup
import com.amresalehin.emregallery.files.explorer.FileCategory
import com.amresalehin.emregallery.files.explorer.FileEntry
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.explorer.FileExplorerHardening
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.disktree.*

/** Directory traversal, inode deduplication, parallel prehash/full-hash grouping, and key clustering. */
internal object DuplicateCandidateScanner {

    suspend fun collectCandidates(
        config: DuplicateScanConfig,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<ScannedCandidate> {
        val normalizedExcluded = config.excludedDirectories.mapNotNull { DuplicateFinderConstants.normalizeDirPath(it) }.distinct()
        val normalizedReference = config.referenceDirectories.mapNotNull { DuplicateFinderConstants.normalizeDirPath(it) }.distinct()
        val roots = (config.includedDirectories + config.referenceDirectories).mapNotNull { DuplicateFinderConstants.normalizeDirPath(it) }.distinct()

        val excludedRegexes = config.excludedNamePatterns
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { DuplicateFinderConstants.wildcardToRegex(it) }

        val allowedExts = config.allowedExtensions
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()

        val effectiveMinSize = when (config.mode) {
            CleanupScanMode.EMPTY_FILES -> 0L
            CleanupScanMode.TEMPORARY_FILES,
            CleanupScanMode.BAD_EXTENSIONS,
            CleanupScanMode.BROKEN_FILES -> 0L
            else -> config.minSizeBytes.coerceAtLeast(0L)
        }
        val maxSize = if (config.mode == CleanupScanMode.EMPTY_FILES) {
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
            if (DuplicateFinderConstants.isUnderAny(dirCanon, normalizedExcluded)) continue

            val children = dir.listFiles() ?: continue
            for (child in children) {
                coroutineContext.ensureActive()
                val name = child.name
                if (!config.includeHidden && name.startsWith(".")) continue
                if (excludedRegexes.any { it.matches(name) }) continue

                if (child.isDirectory) {
                    if (!config.recursive && depth >= 0) continue
                    if (DuplicateFinderConstants.shouldSkipSystemDir(child)) continue
                    val childCanon = runCatching { child.canonicalPath }.getOrDefault(child.absolutePath)
                    if (DuplicateFinderConstants.isUnderAny(childCanon, normalizedExcluded)) continue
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
                    CleanupScanMode.SIMILAR_IMAGES -> if (ext !in DuplicateFinderConstants.IMAGE_EXTENSIONS) continue
                    CleanupScanMode.SIMILAR_VIDEOS -> if (ext !in DuplicateFinderConstants.VIDEO_EXTENSIONS) continue
                    CleanupScanMode.SAME_MUSIC -> if (ext !in DuplicateFinderConstants.AUDIO_EXTENSIONS) continue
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

                if (config.ignoreHardlinks && config.mode == CleanupScanMode.DUPLICATES) {
                    val inodeKey = DuplicateFinderConstants.readInodeKey(canonPath)
                    if (inodeKey != null && !seenInodes.add(inodeKey)) continue
                }

                val isRef = DuplicateFinderConstants.isUnderAny(canonPath, normalizedReference)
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

    suspend fun findHashDuplicatesParallel(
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

    fun findByKey(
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

    fun buildDuplicateGroup(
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
}
