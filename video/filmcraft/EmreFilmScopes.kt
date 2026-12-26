package com.amresalehin.emregallery.studio.video.filmcraft

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin Video Scopes engine ported from FilmCraft `crates/scopes`:
 * - BT.709 Y'CbCr Luma & RGB Waveform
 * - RGB Parade
 * - YUV Vectorscope (Cb/Cr ±0.6 with Rec.709 75% color targets & 123° skin-tone I-line)
 * - 256-bin R, G, B, Luma Histogram + IRE clipping summary
 */
object EmreFilmScopes {

    const val VECTOR_EXTENT = 0.6f
    const val SKIN_TONE_DEG = 123f

    data class ScopeTarget(val label: String, val cb: Float, val cr: Float, val argb: Long)

    /** Rec.709 75% saturation color bar targets in (Cb, Cr) plane. */
    val REC709_TARGETS_75: List<ScopeTarget> = listOf(
        rgb75Target("R", 0.75f, 0f, 0f, 0xFFFF5252),
        rgb75Target("Mg", 0.75f, 0f, 0.75f, 0xFFE040FB),
        rgb75Target("B", 0f, 0f, 0.75f, 0xFF448AFF),
        rgb75Target("Cy", 0f, 0.75f, 0.75f, 0xFF18FFFF),
        rgb75Target("G", 0f, 0.75f, 0f, 0xFF69F0AE),
        rgb75Target("Yl", 0.75f, 0.75f, 0f, 0xFFFFFF00),
    )

    private fun rgb75Target(label: String, r: Float, g: Float, b: Float, argb: Long): ScopeTarget {
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val cb = (b - y) / 1.8556f
        val cr = (r - y) / 1.5748f
        return ScopeTarget(label, cb, cr, argb)
    }

    data class ScopeSnapshot(
        val waveCols: Int,
        val waveRows: Int,
        val lumaWave: IntArray,     // waveCols * waveRows
        val rWave: IntArray,        // waveCols * waveRows
        val gWave: IntArray,        // waveCols * waveRows
        val bWave: IntArray,        // waveCols * waveRows
        val vecSize: Int,
        val vecGrid: IntArray,      // vecSize * vecSize
        val histR: IntArray,        // 256
        val histG: IntArray,        // 256
        val histB: IntArray,        // 256
        val histY: IntArray,        // 256
        val avgIre: Float,
        val minIre: Float,
        val maxIre: Float,
        val clippedHighlightsPct: Float,
        val crushedShadowsPct: Float,
    )

    /**
     * Computes all FilmCraft video scopes from a frame bitmap in a single decimated pass
     * (nearest-sample picking, matching FilmCraft `crates/scopes/src/lib.rs`).
     */
    fun analyze(
        bitmap: Bitmap,
        waveCols: Int = 128,
        waveRows: Int = 64,
        vecSize: Int = 96,
    ): ScopeSnapshot {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val sampleW = min(w, waveCols)
        val sampleH = min(h, 96)

        val lumaWave = IntArray(waveCols * waveRows)
        val rWave = IntArray(waveCols * waveRows)
        val gWave = IntArray(waveCols * waveRows)
        val bWave = IntArray(waveCols * waveRows)
        val vecGrid = IntArray(vecSize * vecSize)
        val histR = IntArray(256)
        val histG = IntArray(256)
        val histB = IntArray(256)
        val histY = IntArray(256)

        var sumY = 0.0
        var minY = 1f
        var maxY = 0f
        var clipHi = 0
        var clipLo = 0
        var total = 0

        val rowPixels = IntArray(w)
        val stepY = max(1f, h.toFloat() / sampleH.toFloat())
        val stepX = max(1f, w.toFloat() / sampleW.toFloat())
        val inv255 = 1f / 255f

        var fy = 0f
        while (fy < h) {
            val y = fy.toInt().coerceIn(0, h - 1)
            bitmap.getPixels(rowPixels, 0, w, 0, y, w, 1)
            var fx = 0f
            while (fx < w) {
                val x = fx.toInt().coerceIn(0, w - 1)
                val px = rowPixels[x]
                val ri = Color.red(px)
                val gi = Color.green(px)
                val bi = Color.blue(px)

                val r = ri * inv255
                val g = gi * inv255
                val b = bi * inv255

                // BT.709 Y'CbCr
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                val cb = (b - luma) / 1.8556f
                val cr = (r - luma) / 1.5748f

                val yi = (luma * 255f).roundToInt().coerceIn(0, 255)
                histR[ri]++
                histG[gi]++
                histB[bi]++
                histY[yi]++

                val col = ((x.toFloat() / w.toFloat()) * waveCols).toInt().coerceIn(0, waveCols - 1)
                val rRow = ((1f - r) * (waveRows - 1)).roundToInt().coerceIn(0, waveRows - 1)
                val gRow = ((1f - g) * (waveRows - 1)).roundToInt().coerceIn(0, waveRows - 1)
                val bRow = ((1f - b) * (waveRows - 1)).roundToInt().coerceIn(0, waveRows - 1)
                val yRow = ((1f - luma) * (waveRows - 1)).roundToInt().coerceIn(0, waveRows - 1)
                rWave[rRow * waveCols + col]++
                gWave[gRow * waveCols + col]++
                bWave[bRow * waveCols + col]++
                lumaWave[yRow * waveCols + col]++

                // Vectorscope: Cb horizontal (-extent..+extent), Cr up (+extent..-extent)
                val vx = (((cb / VECTOR_EXTENT) * 0.5f + 0.5f) * (vecSize - 1)).roundToInt()
                val vy = (((-cr / VECTOR_EXTENT) * 0.5f + 0.5f) * (vecSize - 1)).roundToInt()
                if (vx in 0 until vecSize && vy in 0 until vecSize) {
                    vecGrid[vy * vecSize + vx]++
                }

                sumY += luma
                if (luma < minY) minY = luma
                if (luma > maxY) maxY = luma
                if (luma >= 0.985f) clipHi++
                if (luma <= 0.015f) clipLo++
                total++

                fx += stepX
            }
            fy += stepY
        }

        val denom = total.coerceAtLeast(1).toFloat()
        return ScopeSnapshot(
            waveCols = waveCols,
            waveRows = waveRows,
            lumaWave = lumaWave,
            rWave = rWave,
            gWave = gWave,
            bWave = bWave,
            vecSize = vecSize,
            vecGrid = vecGrid,
            histR = histR,
            histG = histG,
            histB = histB,
            histY = histY,
            avgIre = ((sumY / denom) * 100.0).toFloat(),
            minIre = minY * 100f,
            maxIre = maxY * 100f,
            clippedHighlightsPct = (clipHi * 100f) / denom,
            crushedShadowsPct = (clipLo * 100f) / denom,
        )
    }

    /** Normalized endpoint of the 123° NTSC Skin-Tone I-line inside the vectorscope circle. */
    fun skinToneDirection(): Pair<Float, Float> {
        val rad = SKIN_TONE_DEG * (PI / 180.0)
        return cos(rad).toFloat() to (-sin(rad)).toFloat()
    }
}
