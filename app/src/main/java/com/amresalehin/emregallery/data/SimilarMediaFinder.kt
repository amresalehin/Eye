package com.amresalehin.emregallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.LruCache
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticVectorMath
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
        maxResults: Int = 36,
        minSimilarity: Float = 0.62f
    ): List<SimilarMediaMatch> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val eligible = candidates.filter { !it.isVideo && it.uri != target.uri && !it.isTrashed }
        if (eligible.isEmpty()) return@withContext emptyList()

        // Tier 1: High-accuracy semantic visual embedding cosine similarity
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val embeddingStore = SemanticEmbeddingStore.getInstance(appCtx)
        val allEmbeddings = runCatching { embeddingStore.getAllVectors(profile.visionModelId) }.getOrDefault(emptyMap())
        val targetVec = allEmbeddings[target.uri]
        if (targetVec != null && allEmbeddings.size > 1) {
            val scored = ArrayList<SimilarMediaMatch>()
            for (item in eligible) {
                val vec = allEmbeddings[item.uri] ?: continue
                if (vec.size != targetVec.size) continue
                val sim = SemanticVectorMath.dotProduct(targetVec, vec)
                if (sim >= minSimilarity) {
                    scored.add(SimilarMediaMatch(item = item, similarity = sim, method = "Visual AI"))
                }
            }
            if (scored.isNotEmpty()) {
                return@withContext scored
                    .sortedByDescending { it.similarity }
                    .take(maxResults)
            }
        }

        // Tier 2: Fast perceptual dHash + color palette fallback (works immediately without ML models)
        val targetHash = computeDHash(appCtx, target.uri) ?: return@withContext emptyList()
        val colorStore = MediaColorPaletteStore.getInstance(appCtx)
        val targetColors = colorStore.getOrExtractPalette(appCtx, target)?.colorNames.orEmpty()
        val cachedPalettes = colorStore.getAllCachedPalettes()

        // Bound fallback scan to at most 400 nearest-in-time + same-folder photos for snappy UX
        val targetTime = if (target.dateTakenMillis > 0L) target.dateTakenMillis else target.dateAddedSeconds * 1000L
        val pool = eligible.sortedBy { candidate ->
            val sameFolderBonus = if (candidate.relativePath.equals(target.relativePath, ignoreCase = true)) 0L else 86_400_000L * 30L
            val t = if (candidate.dateTakenMillis > 0L) candidate.dateTakenMillis else candidate.dateAddedSeconds * 1000L
            kotlin.math.abs(t - targetTime) + sameFolderBonus
        }.take(400)

        val fallbackMatches = ArrayList<SimilarMediaMatch>()
        for (item in pool) {
            val hash = computeDHash(appCtx, item.uri) ?: continue
            val hamming = java.lang.Long.bitCount(targetHash xor hash)
            val hashSim = 1f - (hamming / 64f)
            val itemColors = cachedPalettes[item.uri]?.colorNames.orEmpty()
            val colorBonus = if (targetColors.isNotEmpty() && itemColors.isNotEmpty()) {
                val overlap = targetColors.intersect(itemColors).size.toFloat() / maxOf(targetColors.size, itemColors.size).toFloat()
                overlap * 0.12f
            } else 0f
            val score = (hashSim * 0.88f + colorBonus).coerceIn(0f, 1f)
            if (score >= 0.70f) {
                fallbackMatches.add(SimilarMediaMatch(item = item, similarity = score, method = "Perceptual"))
            }
        }
        fallbackMatches
            .sortedByDescending { it.similarity }
            .take(maxResults)
    }

    private fun computeDHash(context: Context, uriString: String): Long? {
        dHashCache.get(uriString)?.let { return it }
        val hash = runCatching {
            val uri = Uri.parse(uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / (sample * 2) >= 32) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return@runCatching null
            val small = Bitmap.createScaledBitmap(bmp, 9, 8, true)
            if (small !== bmp) bmp.recycle()
            try {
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
                small.recycle()
            }
        }.getOrNull()
        if (hash != null) dHashCache.put(uriString, hash)
        return hash
    }

    private fun luminance(argb: Int): Int =
        (Color.red(argb) * 299 + Color.green(argb) * 587 + Color.blue(argb) * 114) / 1000
}
