package com.amresalehin.emre.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.LruCache
import com.amresalehin.emre.ai.embeddings.ClipOnnxEngine
import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticVectorMath
import com.amresalehin.emre.core.catalog.MediaColorPaletteStore
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.people.engine.FaceImageDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SimilarMediaMatch(
    val item: MediaItem,
    val similarity: Float,
    val method: String
)

/**
 * Finds visually similar images using:
 * 1. Semantic visual embeddings (CLIP / SigLIP 2) cosine similarity when indexed, with
 * 2. Instant perceptual dHash + dominant color fallback when embeddings are unavailable.
 */
object SimilarMediaFinder {
    private val dHashCache = LruCache<String, Long>(2048)

    suspend fun findSimilar(
        context: Context,
        target: MediaItem,
        candidates: List<MediaItem>,
        maxResults: Int = Int.MAX_VALUE,
        minSimilarity: Float = 0.62f
    ): List<SimilarMediaMatch> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val eligible = candidates.filter { !it.isVideo && it.uri != target.uri && !it.isTrashed }
        if (eligible.isEmpty()) return@withContext emptyList()

        // Tier 1: High-accuracy semantic visual embedding cosine similarity
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val embeddingStore = SemanticEmbeddingStore.getInstance(appCtx)
        val allEmbeddings = runCatching { embeddingStore.getAllQuantizedVectors(profile.visionModelId) }.getOrDefault(emptyMap())
        val targetVec = allEmbeddings[target.uri]
        if (targetVec != null && allEmbeddings.size > 1) {
            val scored = rankEmbeddingMatches(
                targetVec = targetVec,
                eligible = eligible,
                allEmbeddings = allEmbeddings,
                minSimilarity = minSimilarity,
                maxResults = maxResults
            )
            if (scored.isNotEmpty()) {
                return@withContext scored
            }
        }

        // Tier 2: Fast perceptual dHash + color palette fallback (works immediately without ML models)
        val targetHash = computeDHash(appCtx, target.uri) ?: return@withContext emptyList()
        val colorStore = MediaColorPaletteStore.getInstance(appCtx)
        val targetColors = colorStore.getOrExtractPalette(appCtx, target)?.colorNames.orEmpty()
        val cachedPalettes = colorStore.getAllCachedPalettes()

        val targetTime = if (target.dateTakenMillis > 0L) target.dateTakenMillis else target.dateAddedSeconds * 1000L
        val pool = eligible.sortedBy { candidate ->
            val sameFolderBonus = if (candidate.relativePath.equals(target.relativePath, ignoreCase = true)) 0L else 86_400_000L * 30L
            val t = if (candidate.dateTakenMillis > 0L) candidate.dateTakenMillis else candidate.dateAddedSeconds * 1000L
            kotlin.math.abs(t - targetTime) + sameFolderBonus
        }

        val fallbackMatches = ArrayList<SimilarMediaMatch>()
        for (item in pool) {
            val hash = computeDHash(appCtx, item.uri) ?: continue
            val itemColors = cachedPalettes[item.uri]?.colorNames.orEmpty()
            val score = scorePerceptualCandidate(
                targetHash = targetHash,
                candidateHash = hash,
                targetColors = targetColors,
                candidateColors = itemColors
            )
            if (score >= 0.70f) {
                fallbackMatches.add(SimilarMediaMatch(item = item, similarity = score, method = "Perceptual"))
            }
        }
        fallbackMatches
            .sortedByDescending { it.similarity }
            .take(maxResults)
    }

    /**
     * Reverse image search from any picked image URI (library photo or Android Photo Picker URI).
     *
     * Uses cached or live on-device CLIP/SigLIP2 visual embeddings when available, and falls back
     * seamlessly to perceptual dHash + dominant color similarity when embeddings are absent.
     */
    suspend fun findSimilarByUri(
        context: Context,
        imageUri: Uri,
        candidates: List<MediaItem>,
        maxResults: Int = Int.MAX_VALUE,
        minSimilarity: Float = 0.62f
    ): List<SimilarMediaMatch> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val uriString = imageUri.toString()
        val eligible = candidates.filter { !it.isVideo && !it.isTrashed }
        if (eligible.isEmpty()) return@withContext emptyList()

        val matchedLibraryItem = resolveMatchedCandidate(uriString, eligible)

        // Tier 1: High-accuracy semantic visual embedding cosine similarity
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val embeddingStore = SemanticEmbeddingStore.getInstance(appCtx)
        val allEmbeddings = runCatching {
            embeddingStore.getAllQuantizedVectors(profile.visionModelId)
        }.getOrDefault(emptyMap())

        if (allEmbeddings.isNotEmpty()) {
            val cachedVec = allEmbeddings[uriString]
                ?: matchedLibraryItem?.let { allEmbeddings[it.uri] }
            val targetVec = cachedVec ?: runCatching {
                ClipOnnxEngine.encodeImageUri(appCtx, imageUri, profile)
                    ?.let { SemanticVectorMath.quantizeInt8(it) }
            }.getOrNull()

            if (targetVec != null) {
                val scored = rankEmbeddingMatches(
                    targetVec = targetVec,
                    eligible = eligible,
                    allEmbeddings = allEmbeddings,
                    minSimilarity = minSimilarity,
                    maxResults = maxResults
                )
                if (scored.isNotEmpty()) {
                    return@withContext scored
                }
            }
        }

        // Tier 2: Perceptual dHash + dominant color fallback
        val targetHash = computeDHash(appCtx, uriString)
            ?: matchedLibraryItem?.let { computeDHash(appCtx, it.uri) }
            ?: return@withContext emptyList()

        val colorStore = MediaColorPaletteStore.getInstance(appCtx)
        val targetColors = matchedLibraryItem?.let {
            colorStore.getOrExtractPalette(appCtx, it)?.colorNames
        } ?: extractPaletteColorsForUri(appCtx, imageUri, uriString)
        val cachedPalettes = colorStore.getAllCachedPalettes()

        val pool = if (matchedLibraryItem != null) {
            val targetTime = if (matchedLibraryItem.dateTakenMillis > 0L) {
                matchedLibraryItem.dateTakenMillis
            } else {
                matchedLibraryItem.dateAddedSeconds * 1000L
            }
            eligible.sortedBy { candidate ->
                val sameFolderBonus = if (candidate.relativePath.equals(matchedLibraryItem.relativePath, ignoreCase = true)) {
                    0L
                } else {
                    86_400_000L * 30L
                }
                val t = if (candidate.dateTakenMillis > 0L) candidate.dateTakenMillis else candidate.dateAddedSeconds * 1000L
                kotlin.math.abs(t - targetTime) + sameFolderBonus
            }
        } else {
            eligible
        }

        val fallbackMatches = ArrayList<SimilarMediaMatch>()
        for (item in pool) {
            val hash = computeDHash(appCtx, item.uri) ?: continue
            val itemColors = cachedPalettes[item.uri]?.colorNames.orEmpty()
            val score = scorePerceptualCandidate(
                targetHash = targetHash,
                candidateHash = hash,
                targetColors = targetColors,
                candidateColors = itemColors
            )
            if (score >= 0.70f) {
                fallbackMatches.add(SimilarMediaMatch(item = item, similarity = score, method = "Perceptual"))
            }
        }
        fallbackMatches
            .sortedByDescending { it.similarity }
            .take(maxResults)
    }

    internal fun resolveMatchedCandidate(
        queryUri: String,
        candidates: List<MediaItem>
    ): MediaItem? {
        candidates.firstOrNull { it.uri == queryUri }?.let { return it }
        val trailingId = queryUri.substringAfterLast('/').toLongOrNull() ?: return null
        return candidates.firstOrNull { it.id == trailingId }
    }

    internal fun rankEmbeddingMatches(
        targetVec: QuantizedVector,
        eligible: List<MediaItem>,
        allEmbeddings: Map<String, QuantizedVector>,
        minSimilarity: Float,
        maxResults: Int
    ): List<SimilarMediaMatch> {
        val scored = ArrayList<SimilarMediaMatch>()
        for (item in eligible) {
            if (item.isVideo || item.isTrashed) continue
            val vec = allEmbeddings[item.uri] ?: continue
            if (vec.dim != targetVec.dim) continue
            val sim = SemanticVectorMath.dotProductQuantized(targetVec, vec)
            if (sim >= minSimilarity) {
                scored.add(SimilarMediaMatch(item = item, similarity = sim, method = "Visual AI"))
            }
        }
        return scored
            .sortedByDescending { it.similarity }
            .take(maxResults)
    }

    internal fun scorePerceptualCandidate(
        targetHash: Long,
        candidateHash: Long,
        targetColors: Set<String>,
        candidateColors: Set<String>
    ): Float {
        val hamming = java.lang.Long.bitCount(targetHash xor candidateHash)
        val hashSim = 1f - (hamming / 64f)
        val colorBonus = if (targetColors.isNotEmpty() && candidateColors.isNotEmpty()) {
            val overlap = targetColors.intersect(candidateColors).size.toFloat() /
                maxOf(targetColors.size, candidateColors.size).toFloat()
            overlap * 0.12f
        } else {
            0f
        }
        return (hashSim * 0.88f + colorBonus).coerceIn(0f, 1f)
    }

    private fun extractPaletteColorsForUri(
        context: Context,
        uri: Uri,
        uriString: String
    ): Set<String> = runCatching {
        val bmp = FaceImageDecoder.decodeOrientedImage(
            context = context,
            uri = uri,
            maxDimension = 128
        )?.bitmap ?: return@runCatching emptySet()
        try {
            MediaColorPaletteStore.extractPaletteFromBitmap(uriString, bmp).colorNames
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }.getOrDefault(emptySet())

    private fun computeDHash(context: Context, uriString: String): Long? {
        dHashCache.get(uriString)?.let { return it }
        val hash = runCatching {
            val uri = Uri.parse(uriString)
            val bmp = FaceImageDecoder.decodeOrientedImage(
                context = context,
                uri = uri,
                maxDimension = 64
            )?.bitmap ?: return@runCatching null
            var small: Bitmap? = null
            try {
                small = Bitmap.createScaledBitmap(bmp, 9, 8, true)
                var bits = 0L
                var bitIndex = 0
                for (y in 0 until 8) {
                    for (x in 0 until 8) {
                        val left = luminance(small.getPixel(x, y))
                        val right = luminance(small.getPixel(x + 1, y))
                        if (left > right) {
                            bits = bits or (1L shl bitIndex)
                        }
                        bitIndex++
                    }
                }
                bits
            } finally {
                if (small != null && small !== bmp && !small.isRecycled) small.recycle()
                if (!bmp.isRecycled) bmp.recycle()
            }
        }.getOrNull()
        if (hash != null) dHashCache.put(uriString, hash)
        return hash
    }

    private fun luminance(argb: Int): Int =
        (Color.red(argb) * 299 + Color.green(argb) * 587 + Color.blue(argb) * 114) / 1000
}
