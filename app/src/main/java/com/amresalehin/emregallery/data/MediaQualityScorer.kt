package com.amresalehin.emregallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.FaceClusterStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

data class MediaQualityScore(
    val uri: String,
    val sharpnessScore: Float,      // 0f..100f (Laplacian variance normalized)
    val exposureScore: Float,       // 0f..100f (penalizes blown highlights & crushed shadows)
    val resolutionScore: Float,     // 0f..100f
    val faceBonus: Float,           // 0f..20f
    val overallScore: Float,        // 0f..100f
    val isBlurry: Boolean,
    val reason: String
)

/**
 * Computes fast perceptual quality scores (Laplacian sharpness, exposure balance,
 * resolution, and face detection bonus) to power Best-Shot selection in [PhotoStackSheet]
 * and rapid cleanup in [CullStudioScreen].
 */
object MediaQualityScorer {
    private val cache = LruCache<String, MediaQualityScore>(600)

    suspend fun scoreItem(context: Context, item: MediaItem): MediaQualityScore = withContext(Dispatchers.IO) {
        cache.get(item.uri)?.let { return@withContext it }

        val bmp = decodeSmallBitmap(context, item.uri, maxDim = 256)
        if (bmp == null) {
            val fallback = MediaQualityScore(
                uri = item.uri,
                sharpnessScore = 50f,
                exposureScore = 50f,
                resolutionScore = computeResolutionScore(item.width, item.height),
                faceBonus = 0f,
                overallScore = 50f,
                isBlurry = false,
                reason = "Standard"
            )
            cache.put(item.uri, fallback)
            return@withContext fallback
        }

        val (sharpness, exposure) = try {
            analyzePixels(bmp)
        } finally {
            bmp.recycle()
        }

        val resScore = computeResolutionScore(item.width, item.height)
        val faceCount = runCatching {
            FaceClusterStore(context).facesForMedia(item.uri, BuffaloLFaceEngine.ENGINE_ID).size
        }.getOrDefault(0)
        val faceBonus = if (faceCount > 0) min(20f, 8f + faceCount * 4f) else 0f

        val overall = (sharpness * 0.50f + exposure * 0.25f + resScore * 0.25f + faceBonus * 0.4f)
            .coerceIn(0f, 100f)
        val isBlurry = sharpness < 22f
        val reason = when {
            isBlurry -> "Soft / Blurry"
            exposure < 35f -> "Poor exposure"
            overall >= 78f -> "Sharp & well-exposed"
            overall >= 60f -> "Good shot"
            else -> "Average"
        }

        val score = MediaQualityScore(
            uri = item.uri,
            sharpnessScore = sharpness,
            exposureScore = exposure,
            resolutionScore = resScore,
            faceBonus = faceBonus,
            overallScore = overall,
            isBlurry = isBlurry,
            reason = reason
        )
        cache.put(item.uri, score)
        score
    }

    suspend fun pickBestShot(context: Context, items: List<MediaItem>): Pair<MediaItem, Map<String, MediaQualityScore>> =
        withContext(Dispatchers.IO) {
            val map = LinkedHashMap<String, MediaQualityScore>(items.size)
            for (item in items) {
                map[item.uri] = scoreItem(context, item)
            }
            val best = items.maxByOrNull { map[it.uri]?.overallScore ?: 0f } ?: items.first()
            best to map
        }

    private fun decodeSmallBitmap(context: Context, uriString: String, maxDim: Int): Bitmap? {
        return runCatching {
            val uri = Uri.parse(uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return@runCatching null
            var sample = 1
            while (w / sample > maxDim * 2 || h / sample > maxDim * 2) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    private fun analyzePixels(bmp: Bitmap): Pair<Float, Float> {
        val w = bmp.width
        val h = bmp.height
        if (w < 4 || h < 4) return 50f to 50f
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)

        val lum = FloatArray(w * h)
        var clippedDark = 0
        var clippedBright = 0
        var meanLum = 0.0
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            lum[i] = y
            meanLum += y
            if (y < 12f) clippedDark++
            if (y > 243f) clippedBright++
        }
        meanLum /= pixels.size.toDouble()

        // Discrete 4-neighbor Laplacian variance for sharpness
        var lapSum = 0.0
        var lapSqSum = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val c = lum[row + x]
                val lap = (lum[row + x - 1] + lum[row + x + 1] + lum[row - w + x] + lum[row + w + x]) - 4f * c
                lapSum += lap
                lapSqSum += lap * lap
                count++
            }
        }
        val meanLap = if (count > 0) lapSum / count else 0.0
        val variance = if (count > 0) (lapSqSum / count) - (meanLap * meanLap) else 0.0
        // Typical sharp phone photo at ~256px has Laplacian variance 250..1200+
        val sharpnessScore = ((variance / 7.5).toFloat()).coerceIn(0f, 100f)

        val clipFraction = (clippedDark + clippedBright).toFloat() / pixels.size.toFloat()
        val centerPenalty = (abs(meanLum - 128.0) / 128.0).toFloat()
        val exposureScore = (100f - clipFraction * 120f - centerPenalty * 35f).coerceIn(0f, 100f)
        return sharpnessScore to exposureScore
    }

    private fun computeResolutionScore(width: Int, height: Int): Float {
        val mp = (width.toLong() * height.toLong()) / 1_000_000.0
        return when {
            mp >= 12.0 -> 100f
            mp >= 8.0 -> 90f
            mp >= 4.0 -> 78f
            mp >= 2.0 -> 65f
            mp >= 0.8 -> 50f
            else -> 30f
        }
    }
}
