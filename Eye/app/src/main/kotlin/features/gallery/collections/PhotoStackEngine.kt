package com.amresalehin.emregallery.gallery.collections

import com.amresalehin.emregallery.ai.embeddings.QuantizedVector
import com.amresalehin.emregallery.ai.embeddings.SemanticVectorMath
import kotlin.math.abs
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.locked.*

data class PhotoStack(
    val id: String,
    val topPick: MediaItem,
    val items: List<MediaItem>
) {
    val count: Int get() = items.size
}

data class StackedMediaProjection(
    val displayMedia: List<MediaItem>,
    val stackByTopUri: Map<String, PhotoStack>,
    val stackByMemberUri: Map<String, PhotoStack>
)

/**
 * Compact multi-cue visual fingerprint used to verify visual similarity when stacking photos:
 * - [hHash]: 64-bit horizontal gradient dHash (9x8 luminance).
 * - [vHash]: 64-bit vertical gradient dHash (8x9 luminance).
 * - [colorGrid]: 48-byte 4x4 RGB spatial color layout (16 cells x 3 unsigned channels 0..255).
 * - [colorHist]: 16-byte normalized hue (12 bins) + achromatic luminance (4 bins) histogram (0..255).
 */
class PerceptualFingerprint(
    val hHash: Long,
    val vHash: Long,
    val colorGrid: ByteArray,
    val colorHist: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PerceptualFingerprint) return false
        return hHash == other.hHash &&
            vHash == other.vHash &&
            colorGrid.contentEquals(other.colorGrid) &&
            colorHist.contentEquals(other.colorHist)
    }

    override fun hashCode(): Int {
        var result = hHash.hashCode()
        result = 31 * result + vHash.hashCode()
        result = 31 * result + colorGrid.contentHashCode()
        result = 31 * result + colorHist.contentHashCode()
        return result
    }

    companion object {
        const val COLOR_GRID_BYTES = 48
        const val COLOR_HIST_BYTES = 16
    }
}

data class PhotoStackVisualSignals(
    val embeddings: Map<String, QuantizedVector> = emptyMap(),
    val fingerprints: Map<String, PerceptualFingerprint> = emptyMap()
) {
    val isEmpty: Boolean get() = embeddings.isEmpty() && fingerprints.isEmpty()

    companion object {
        val EMPTY = PhotoStackVisualSignals()
    }
}

/**
 * Groups visually similar burst / retake shots into collapsible photo stacks using:
 * 1. Semantic visual embeddings (CLIP / SigLIP 2) when indexed, and/or
 * 2. Dual-axis 128-bit perceptual dHash + 4x4 spatial RGB grid + hue/luma histogram.
 *
 * Key properties:
 * - Never stacks unrelated images purely because they were saved or captured close in time.
 * - Looks ahead across intervening videos, screenshots, or unrelated photos within a bounded
 *   time window (default 10 minutes) so retakes taken further apart are not missed.
 * - Matches every candidate against the stack anchor (preventing transitive chain drift) and
 *   normalizes aspect ratio for EXIF/video orientation.
 * - Preserves exact original timeline ordering when stacks are collapsed or unstacked.
 */
object PhotoStackEngine {
    const val DEFAULT_MAX_WINDOW_MILLIS = 10L * 60_000L
    const val DEFAULT_MAX_GAP_MILLIS = DEFAULT_MAX_WINDOW_MILLIS
    const val DEFAULT_MAX_TOTAL_SPAN_MILLIS = 15L * 60_000L
    const val CROSS_FOLDER_MAX_GAP_MILLIS = 5L * 60_000L
    const val MAX_LOOKAHEAD_ITEMS = 256
    const val MAX_STACK_SIZE = Int.MAX_VALUE

    private const val MAX_ASPECT_RATIO_FACTOR = 1.30f

    internal data class PerceptualMatch(
        val score: Float,
        val structSim: Float,
        val gridSim: Float,
        val histSim: Float
    )

    fun project(
        sortedMedia: List<MediaItem>,
        unstackedIds: Set<String> = emptySet(),
        customTopPicks: Map<String, String> = emptyMap(),
        favourites: Set<String> = emptySet(),
        maxGapMillis: Long = DEFAULT_MAX_WINDOW_MILLIS,
        visualSignals: PhotoStackVisualSignals = PhotoStackVisualSignals.EMPTY
    ): StackedMediaProjection {
        if (sortedMedia.size < 2 || visualSignals.isEmpty) {
            return StackedMediaProjection(sortedMedia, emptyMap(), emptyMap())
        }

        val effectiveMaxWindow = maxGapMillis.coerceAtLeast(1_000L)
        val effectiveMaxTotalSpan = maxOf(effectiveMaxWindow, DEFAULT_MAX_TOTAL_SPAN_MILLIS)
        val consumed = BooleanArray(sortedMedia.size)
        val emitted = ArrayList<Pair<Int, MediaItem>>(sortedMedia.size)
        val stackByTopUri = HashMap<String, PhotoStack>()
        val stackByMemberUri = HashMap<String, PhotoStack>()

        for (i in sortedMedia.indices) {
            if (consumed[i]) continue
            val anchor = sortedMedia[i]
            if (anchor.isVideo || anchor.isTrashed) {
                consumed[i] = true
                emitted.add(i to anchor)
                continue
            }

            consumed[i] = true
            val anchorTime = effectiveTimeMillis(anchor)
            val groupIndices = ArrayList<Int>(4)
            val groupItems = ArrayList<MediaItem>(4)
            groupIndices.add(i)
            groupItems.add(anchor)

            if (anchorTime > 0L && hasVisualSignal(anchor.uri, visualSignals)) {
                var minTime = anchorTime
                var maxTime = anchorTime
                val lookaheadEnd = minOf(sortedMedia.lastIndex, i + MAX_LOOKAHEAD_ITEMS)

                for (j in (i + 1)..lookaheadEnd) {
                    if (groupItems.size >= MAX_STACK_SIZE) break
                    if (consumed[j]) continue
                    val candidate = sortedMedia[j]
                    if (canStackWithAnchor(
                            anchor = anchor,
                            candidate = candidate,
                            anchorTime = anchorTime,
                            currentMinTime = minTime,
                            currentMaxTime = maxTime,
                            maxWindowMillis = effectiveMaxWindow,
                            maxTotalSpanMillis = effectiveMaxTotalSpan,
                            visualSignals = visualSignals
                        )
                    ) {
                        consumed[j] = true
                        groupIndices.add(j)
                        groupItems.add(candidate)
                        val tCand = effectiveTimeMillis(candidate)
                        if (tCand < minTime) minTime = tCand
                        if (tCand > maxTime) maxTime = tCand
                    }
                }
            }

            if (groupItems.size >= 2) {
                val stackId = computeStackId(groupItems)
                if (stackId in unstackedIds) {
                    for (k in groupItems.indices) {
                        emitted.add(groupIndices[k] to groupItems[k])
                    }
                } else {
                    val topPick = selectTopPick(groupItems, customTopPicks[stackId], favourites)
                    val stack = PhotoStack(id = stackId, topPick = topPick, items = groupItems)
                    emitted.add(i to topPick)
                    stackByTopUri[topPick.uri] = stack
                    for (member in groupItems) {
                        stackByMemberUri[member.uri] = stack
                    }
                }
            } else {
                emitted.add(i to anchor)
            }
        }

        emitted.sortBy { it.first }
        val displayMedia = ArrayList<MediaItem>(emitted.size)
        for (entry in emitted) {
            displayMedia.add(entry.second)
        }

        return StackedMediaProjection(
            displayMedia = displayMedia,
            stackByTopUri = stackByTopUri,
            stackByMemberUri = stackByMemberUri
        )
    }

    /**
     * Identifies non-video items that have at least one temporal neighbor within [maxWindowMillis]
     * and therefore benefit from having a perceptual fingerprint computed.
     * Isolated photos far from any neighbor can never be stacked and are skipped.
     */
    fun findFingerprintCandidates(
        sortedMedia: List<MediaItem>,
        existingEmbeddings: Map<String, QuantizedVector> = emptyMap(),
        maxWindowMillis: Long = DEFAULT_MAX_WINDOW_MILLIS,
        includeEmbeddedItems: Boolean = false
    ): List<MediaItem> {
        if (sortedMedia.size < 2) return emptyList()
        val hasNeighbor = BooleanArray(sortedMedia.size)
        for (i in sortedMedia.indices) {
            val a = sortedMedia[i]
            if (a.isVideo || a.isTrashed) continue
            val ta = effectiveTimeMillis(a)
            if (ta <= 0L) continue
            val lookaheadEnd = minOf(sortedMedia.lastIndex, i + MAX_LOOKAHEAD_ITEMS)
            for (j in (i + 1)..lookaheadEnd) {
                val b = sortedMedia[j]
                if (b.isVideo || b.isTrashed) continue
                val tb = effectiveTimeMillis(b)
                if (tb <= 0L) continue
                val gap = abs(ta - tb)
                if (gap > maxWindowMillis) continue
                val sameFolder = a.relativePath.equals(b.relativePath, ignoreCase = true)
                if (!sameFolder && gap > CROSS_FOLDER_MAX_GAP_MILLIS) continue
                if (!aspectRatiosCompatible(a, b)) continue
                hasNeighbor[i] = true
                hasNeighbor[j] = true
            }
        }

        val candidates = ArrayList<MediaItem>()
        for (i in sortedMedia.indices) {
            if (!hasNeighbor[i]) continue
            val item = sortedMedia[i]
            if (!includeEmbeddedItems && existingEmbeddings.containsKey(item.uri)) continue
            candidates.add(item)
        }
        return candidates
    }

    private fun hasVisualSignal(uri: String, signals: PhotoStackVisualSignals): Boolean =
        signals.embeddings.containsKey(uri) || signals.fingerprints.containsKey(uri)

    private fun canStackWithAnchor(
        anchor: MediaItem,
        candidate: MediaItem,
        anchorTime: Long,
        currentMinTime: Long,
        currentMaxTime: Long,
        maxWindowMillis: Long,
        maxTotalSpanMillis: Long,
        visualSignals: PhotoStackVisualSignals
    ): Boolean {
        if (anchor.isVideo || candidate.isVideo || anchor.isTrashed || candidate.isTrashed) return false
        val candidateTime = effectiveTimeMillis(candidate)
        if (candidateTime <= 0L) return false

        val gap = abs(anchorTime - candidateTime)
        if (gap > maxWindowMillis) return false

        val newMin = minOf(currentMinTime, candidateTime)
        val newMax = maxOf(currentMaxTime, candidateTime)
        if (newMax - newMin > maxTotalSpanMillis) return false

        val sameFolder = anchor.relativePath.equals(candidate.relativePath, ignoreCase = true)
        if (!sameFolder && gap > CROSS_FOLDER_MAX_GAP_MILLIS) return false

        if (!aspectRatiosCompatible(anchor, candidate)) return false

        return isVisuallySimilar(
            uriA = anchor.uri,
            uriB = candidate.uri,
            gapMillis = gap,
            sameFolder = sameFolder,
            visualSignals = visualSignals
        )
    }

    internal fun isVisuallySimilar(
        uriA: String,
        uriB: String,
        gapMillis: Long,
        sameFolder: Boolean,
        visualSignals: PhotoStackVisualSignals
    ): Boolean {
        val embA = visualSignals.embeddings[uriA]
        val embB = visualSignals.embeddings[uriB]
        val semSim = if (embA != null && embB != null && embA.dim > 0 && embA.dim == embB.dim) {
            SemanticVectorMath.dotProductQuantized(embA, embB).coerceIn(-1f, 1f)
        } else {
            null
        }

        val fpA = visualSignals.fingerprints[uriA]
        val fpB = visualSignals.fingerprints[uriB]
        val perceptual = if (fpA != null && fpB != null) {
            compareFingerprints(fpA, fpB)
        } else {
            null
        }

        if (semSim != null && perceptual != null) {
            val semThreshold = semanticThreshold(gapMillis, sameFolder, hasPerceptualBackup = true)
            // Guard against visually distinct UI screenshots / documents that share a generic semantic class.
            if (perceptual.score < 0.50f && perceptual.gridSim < 0.55f) {
                return semSim >= 0.91f
            }
            if (semSim >= semThreshold) return true
            // Rescue tight bursts where perceptual layout is near-identical even if semantic embedding jitters.
            return sameFolder &&
                gapMillis <= 15_000L &&
                semSim >= 0.72f &&
                perceptual.score >= 0.86f &&
                perceptual.structSim >= 0.78f &&
                perceptual.gridSim >= 0.84f
        }

        if (semSim != null) {
            val semThreshold = semanticThreshold(gapMillis, sameFolder, hasPerceptualBackup = false)
            return semSim >= semThreshold
        }

        if (perceptual != null) {
            return meetsPerceptualThreshold(perceptual, gapMillis, sameFolder)
        }

        // Never blindly stack without visual verification.
        return false
    }

    private fun semanticThreshold(
        gapMillis: Long,
        sameFolder: Boolean,
        hasPerceptualBackup: Boolean
    ): Float {
        if (!sameFolder) return 0.94f
        val base = when {
            gapMillis <= 5_000L -> 0.80f
            gapMillis <= 60_000L -> 0.84f
            gapMillis <= 300_000L -> 0.87f
            else -> 0.90f
        }
        return if (!hasPerceptualBackup && gapMillis <= 5_000L) base + 0.02f else base
    }

    private fun meetsPerceptualThreshold(
        match: PerceptualMatch,
        gapMillis: Long,
        sameFolder: Boolean
    ): Boolean {
        if (!sameFolder) {
            return match.score >= 0.91f && match.structSim >= 0.84f && match.gridSim >= 0.88f
        }
        return when {
            gapMillis <= 5_000L ->
                match.score >= 0.74f && match.structSim >= 0.64f && match.gridSim >= 0.72f
            gapMillis <= 60_000L ->
                match.score >= 0.78f && match.structSim >= 0.68f && match.gridSim >= 0.76f
            gapMillis <= 300_000L ->
                match.score >= 0.82f && match.structSim >= 0.72f && match.gridSim >= 0.80f
            else ->
                match.score >= 0.86f && match.structSim >= 0.76f && match.gridSim >= 0.84f
        }
    }

    internal fun compareFingerprints(a: PerceptualFingerprint, b: PerceptualFingerprint): PerceptualMatch {
        val hDist = java.lang.Long.bitCount(a.hHash xor b.hHash)
        val vDist = java.lang.Long.bitCount(a.vHash xor b.vHash)
        val structSim = (1f - (hDist + vDist) / 128f).coerceIn(0f, 1f)

        val gridSim = if (a.colorGrid.size == PerceptualFingerprint.COLOR_GRID_BYTES &&
            b.colorGrid.size == PerceptualFingerprint.COLOR_GRID_BYTES
        ) {
            var diffSum = 0
            for (idx in 0 until PerceptualFingerprint.COLOR_GRID_BYTES) {
                val va = a.colorGrid[idx].toInt() and 0xFF
                val vb = b.colorGrid[idx].toInt() and 0xFF
                diffSum += abs(va - vb)
            }
            val meanDiff = diffSum.toFloat() / (PerceptualFingerprint.COLOR_GRID_BYTES * 255f)
            (1f - meanDiff).coerceIn(0f, 1f)
        } else {
            0f
        }

        val histSim = if (a.colorHist.size == PerceptualFingerprint.COLOR_HIST_BYTES &&
            b.colorHist.size == PerceptualFingerprint.COLOR_HIST_BYTES
        ) {
            var intersect = 0
            var totalA = 0
            var totalB = 0
            for (idx in 0 until PerceptualFingerprint.COLOR_HIST_BYTES) {
                val va = a.colorHist[idx].toInt() and 0xFF
                val vb = b.colorHist[idx].toInt() and 0xFF
                intersect += minOf(va, vb)
                totalA += va
                totalB += vb
            }
            val denom = maxOf(totalA, totalB)
            if (denom > 0) (intersect.toFloat() / denom.toFloat()).coerceIn(0f, 1f) else 0f
        } else {
            0f
        }

        val score = (0.45f * structSim + 0.35f * gridSim + 0.20f * histSim).coerceIn(0f, 1f)
        return PerceptualMatch(
            score = score,
            structSim = structSim,
            gridSim = gridSim,
            histSim = histSim
        )
    }

    internal fun aspectRatiosCompatible(a: MediaItem, b: MediaItem): Boolean {
        val arA = orientedAspectRatio(a) ?: return true
        val arB = orientedAspectRatio(b) ?: return true
        val ratio = maxOf(arA, arB) / minOf(arA, arB)
        return ratio <= MAX_ASPECT_RATIO_FACTOR
    }

    internal fun orientedAspectRatio(item: MediaItem): Float? {
        if (item.width <= 0 || item.height <= 0) return null
        val normalizedRotation = ((item.orientationDegrees % 360) + 360) % 360
        val rotated = normalizedRotation == 90 || normalizedRotation == 270
        val effW = if (rotated) item.height else item.width
        val effH = if (rotated) item.width else item.height
        return effW.toFloat() / effH.toFloat()
    }

    internal fun effectiveTimeMillis(item: MediaItem): Long =
        if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L

    private fun computeStackId(items: List<MediaItem>): String {
        val sortedUris = items.map { it.uri }.sorted()
        return "stack_${sortedUris.first().hashCode()}_${sortedUris.last().hashCode()}_${items.size}"
    }

    private fun selectTopPick(
        items: List<MediaItem>,
        customTopPickUri: String?,
        favourites: Set<String>
    ): MediaItem {
        if (!customTopPickUri.isNullOrBlank()) {
            items.firstOrNull { it.uri == customTopPickUri }?.let { return it }
        }
        return items.maxWithOrNull(
            compareBy<MediaItem> { it.uri in favourites }
                .thenBy { it.width.toLong() * it.height.toLong() }
                .thenBy { it.sizeBytes }
                .thenBy { effectiveTimeMillis(it) }
        ) ?: items.first()
    }
}
