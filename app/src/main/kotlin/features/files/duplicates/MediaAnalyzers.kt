package com.amresalehin.emregallery.files.duplicates

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import com.amresalehin.emregallery.files.explorer.DuplicateGroup
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.disktree.*

/** Perceptual image/video similarity, audio tag matching, bad-extension detection, and corruption checks. */
internal object DuplicateMediaAnalyzers {

    suspend fun findSimilarImagesParallel(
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

    suspend fun findSimilarVideosParallel(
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

    suspend fun findSameMusicParallel(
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
            result += DuplicateCandidateScanner.buildDuplicateGroup(
                groupKey = "music:$key",
                groupCands = items.map { it.first },
                matchLabel = label,
                similarityPercent = null
            )
        }
        return result
    }

    suspend fun findBadExtensionsParallel(
        candidates: List<ScannedCandidate>,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<CleanupFlatItem> {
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
                CleanupFlatItem(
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

    suspend fun findBrokenFilesParallel(
        candidates: List<ScannedCandidate>,
        onProgress: (DuplicateScanProgress) -> Unit
    ): List<CleanupFlatItem> {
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
                CleanupFlatItem(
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
            return if (ext in DuplicateFinderConstants.IMAGE_EXTENSIONS || ext in DuplicateFinderConstants.VIDEO_EXTENSIONS || ext in DuplicateFinderConstants.AUDIO_EXTENSIONS || ext in DuplicateFinderConstants.ARCHIVE_EXTENSIONS || ext == "pdf") {
                "Empty file"
            } else null
        }

        return when {
            ext in DuplicateFinderConstants.ARCHIVE_EXTENSIONS -> {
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
            ext in DuplicateFinderConstants.IMAGE_EXTENSIONS -> {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    if (opts.outWidth <= 0 || opts.outHeight <= 0) "Corrupt image" else null
                }.getOrElse { "Corrupt image" }
            }
            ext in DuplicateFinderConstants.AUDIO_EXTENSIONS || ext in DuplicateFinderConstants.VIDEO_EXTENSIONS -> {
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
            groups += DuplicateCandidateScanner.buildDuplicateGroup(
                groupKey = "${prefix}_${java.lang.Long.toHexString(anchorHash)}_$rootIdx",
                groupCands = groupCands,
                matchLabel = "~$similarityPct% similar",
                similarityPercent = similarityPct
            )
        }
        return groups
    }
}
