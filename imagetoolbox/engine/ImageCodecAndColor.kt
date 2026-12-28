package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.util.Base64
import com.amresalehin.emregallery.studio.imagetoolbox.ImageToolboxEngine.EncodedImageBytes
import com.amresalehin.emregallery.studio.imagetoolbox.OutputImageFormat
import com.amresalehin.emregallery.studio.imagetoolbox.PaletteColorSwatch
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Bitmap encoding, target-KB binary-search compression, Base64 data-URI conversion,
 * pixel color sampling, dominant palette quantization, and byte-size formatting.
 */
internal object ImageCodecAndColor {

    fun encodeBitmap(
        bitmap: Bitmap,
        format: OutputImageFormat,
        quality: Int,
        alphaBackgroundArgb: Int = Color.WHITE
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        val compressFormat = resolveCompressFormat(format)
        val effectiveQuality = if (format.supportsQuality) quality.coerceIn(1, 100) else 100
        val soft = ImageBitmapIO.ensureSoftware(bitmap)
        var flattened: Bitmap? = null
        try {
            val toCompress = if (format == OutputImageFormat.JPEG && (soft.hasAlpha() || soft.config == Bitmap.Config.ARGB_8888)) {
                val w = soft.width
                val h = soft.height
                val pixels = IntArray(w * h)
                soft.getPixels(pixels, 0, w, 0, 0, w, h)
                val bgR = (alphaBackgroundArgb ushr 16) and 0xFF
                val bgG = (alphaBackgroundArgb ushr 8) and 0xFF
                val bgB = alphaBackgroundArgb and 0xFF
                for (i in pixels.indices) {
                    val c = pixels[i]
                    val a = (c ushr 24) and 0xFF
                    if (a == 255) continue
                    if (a == 0) {
                        pixels[i] = (0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB
                    } else {
                        val inv = 255 - a
                        val r = (((c ushr 16) and 0xFF) * a + bgR * inv + 127) / 255
                        val g = (((c ushr 8) and 0xFF) * a + bgG * inv + 127) / 255
                        val b = ((c and 0xFF) * a + bgB * inv + 127) / 255
                        pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { flat ->
                    flat.setPixels(pixels, 0, w, 0, 0, w, h)
                    flat.setHasAlpha(false)
                    flattened = flat
                }
            } else {
                soft
            }
            toCompress.compress(compressFormat, effectiveQuality, baos)
            return baos.toByteArray()
        } finally {
            flattened?.recycle()
            if (soft !== bitmap) soft.recycle()
        }
    }

    fun compressToTargetSize(
        bitmap: Bitmap,
        format: OutputImageFormat,
        targetSizeKb: Int,
        alphaBackgroundArgb: Int = Color.WHITE
    ): EncodedImageBytes {
        val targetBytes = (targetSizeKb.coerceAtLeast(8) * 1024L)
        val effectiveFormat = if (format.supportsQuality) format else OutputImageFormat.JPEG

        // 1. Binary search quality at original resolution
        val fullRes = binarySearchQuality(bitmap, effectiveFormat, targetBytes, 5, 98, alphaBackgroundArgb)
        if (fullRes != null) {
            return EncodedImageBytes(
                bytes = fullRes.first,
                finalQuality = fullRes.second,
                finalWidth = bitmap.width,
                finalHeight = bitmap.height,
                format = effectiveFormat,
                targetMet = true
            )
        }

        // 2. If even quality=5 exceeds targetBytes, progressively scale down by a steady 0.80x per step
        var working = bitmap
        var ownsWorking = false
        val stepFactor = 0.80f
        repeat(8) {
            val nextW = (working.width * stepFactor).roundToInt().coerceAtLeast(64)
            val nextH = (working.height * stepFactor).roundToInt().coerceAtLeast(64)
            if (nextW == working.width && nextH == working.height) return@repeat
            val resized = Bitmap.createScaledBitmap(working, nextW, nextH, true)
            if (ownsWorking && working !== resized) working.recycle()
            working = resized
            ownsWorking = true

            val stepMatch = binarySearchQuality(working, effectiveFormat, targetBytes, 15, 82, alphaBackgroundArgb)
            if (stepMatch != null) {
                val res = EncodedImageBytes(
                    bytes = stepMatch.first,
                    finalQuality = stepMatch.second,
                    finalWidth = working.width,
                    finalHeight = working.height,
                    format = effectiveFormat,
                    targetMet = true
                )
                working.recycle()
                return res
            }
        }
        val fallback = encodeBitmap(working, effectiveFormat, 10, alphaBackgroundArgb)
        val fw = working.width
        val fh = working.height
        if (ownsWorking) working.recycle()
        return EncodedImageBytes(
            bytes = fallback,
            finalQuality = 10,
            finalWidth = fw,
            finalHeight = fh,
            format = effectiveFormat,
            targetMet = fallback.size.toLong() <= targetBytes
        )
    }

    private fun binarySearchQuality(
        bitmap: Bitmap,
        format: OutputImageFormat,
        targetBytes: Long,
        minQuality: Int,
        maxQuality: Int,
        alphaBackgroundArgb: Int
    ): Pair<ByteArray, Int>? {
        var lo = minQuality
        var hi = maxQuality
        var bestBytes: ByteArray? = null
        var bestQuality = minQuality
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val candidate = encodeBitmap(bitmap, format, mid, alphaBackgroundArgb)
            if (candidate.size.toLong() <= targetBytes) {
                bestBytes = candidate
                bestQuality = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return bestBytes?.let { it to bestQuality }
    }

    @Suppress("DEPRECATION")
    private fun resolveCompressFormat(format: OutputImageFormat): Bitmap.CompressFormat {
        return when (format) {
            OutputImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
            OutputImageFormat.PNG -> Bitmap.CompressFormat.PNG
            OutputImageFormat.WEBP_LOSSY -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    Bitmap.CompressFormat.WEBP
                }
            }
            OutputImageFormat.WEBP_LOSSLESS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSLESS
                } else {
                    Bitmap.CompressFormat.WEBP
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Color Picker & Dominant Palette Extractor
    // -------------------------------------------------------------------------

    fun samplePixelColor(bitmap: Bitmap, normX: Float, normY: Float): PaletteColorSwatch {
        val soft = ImageBitmapIO.ensureSoftware(bitmap)
        try {
            val x = (normX.coerceIn(0f, 1f) * (soft.width - 1)).roundToInt().coerceIn(0, soft.width - 1)
            val y = (normY.coerceIn(0f, 1f) * (soft.height - 1)).roundToInt().coerceIn(0, soft.height - 1)
            val argb = soft.getPixel(x, y)
            return argbToSwatch(argb, population = 1)
        } finally {
            if (soft !== bitmap) soft.recycle()
        }
    }

    fun extractDominantPalette(bitmap: Bitmap, maxColors: Int = 8): List<PaletteColorSwatch> {
        val soft = ImageBitmapIO.ensureSoftware(bitmap)
        val scaled = if (max(soft.width, soft.height) > 96) {
            val scale = 96f / max(soft.width, soft.height).toFloat()
            Bitmap.createScaledBitmap(
                soft,
                (soft.width * scale).roundToInt().coerceAtLeast(1),
                (soft.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            soft
        }

        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        if (scaled !== soft) scaled.recycle()
        if (soft !== bitmap) soft.recycle()

        // 4-bit per channel quantization (4096 buckets)
        val counts = HashMap<Int, Int>(256)
        val sumR = HashMap<Int, Long>(256)
        val sumG = HashMap<Int, Long>(256)
        val sumB = HashMap<Int, Long>(256)
        for (c in pixels) {
            if ((c ushr 24) < 128) continue
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val key = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            counts[key] = (counts[key] ?: 0) + 1
            sumR[key] = (sumR[key] ?: 0L) + r
            sumG[key] = (sumG[key] ?: 0L) + g
            sumB[key] = (sumB[key] ?: 0L) + b
        }

        val sortedBuckets = counts.entries.sortedByDescending { it.value }
        val result = mutableListOf<PaletteColorSwatch>()
        for ((key, count) in sortedBuckets) {
            val r = (sumR[key]!! / count).toInt().coerceIn(0, 255)
            val g = (sumG[key]!! / count).toInt().coerceIn(0, 255)
            val b = (sumB[key]!! / count).toInt().coerceIn(0, 255)
            val argb = Color.rgb(r, g, b)
            // Keep visually distinct swatches
            val tooClose = result.any { existing ->
                val dr = Color.red(existing.argb) - r
                val dg = Color.green(existing.argb) - g
                val db = Color.blue(existing.argb) - b
                sqrt((dr * dr + dg * dg + db * db).toDouble()) < 34.0
            }
            if (!tooClose) {
                result += argbToSwatch(argb, count)
                if (result.size >= maxColors) break
            }
        }
        return result
    }

    fun argbToSwatch(argb: Int, population: Int = 1): PaletteColorSwatch {
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        val hex = String.format(Locale.US, "#%02X%02X%02X", r, g, b)
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f
        val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
        val h = when {
            delta == 0f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return PaletteColorSwatch(
            argb = Color.rgb(r, g, b),
            hex = hex,
            rgbLabel = "RGB($r, $g, $b)",
            hslLabel = "HSL(${h.roundToInt()}°, ${(s * 100f).roundToInt()}%, ${(l * 100f).roundToInt()}%)",
            population = population
        )
    }

    // -------------------------------------------------------------------------
    // Base64 Encode / Decode & Byte Formatting
    // -------------------------------------------------------------------------

    fun encodeToBase64DataUri(
        bitmap: Bitmap,
        format: OutputImageFormat = OutputImageFormat.JPEG,
        quality: Int = 85
    ): String {
        val bytes = encodeBitmap(bitmap, format, quality)
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "data:${format.mimeType};base64,$encoded"
    }

    fun decodeFromBase64(rawInput: String, maxEdgePx: Int = 4096): Bitmap? {
        val cleaned = rawInput.trim().substringAfter("base64,", rawInput.trim())
        if (cleaned.isBlank()) return null
        val bytes = runCatching { Base64.decode(cleaned, Base64.DEFAULT) }.getOrNull() ?: return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null
        val effectiveMax = if (maxEdgePx > 0) maxEdgePx else 4096
        var sample = 1
        val longest = max(rawW, rawH)
        while ((longest / (sample * 2)) >= effectiveMax) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }

    fun formatByteCount(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1_048_576L -> String.format(Locale.US, "%.2f MB", b / 1_048_576.0)
            b >= 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            else -> "$b B"
        }
    }
}
