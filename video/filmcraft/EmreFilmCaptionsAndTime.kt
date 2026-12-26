package com.amresalehin.emregallery.studio.video.filmcraft

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pure-Kotlin FilmCraft Captions (`.srt` / `.vtt`), SMPTE Timecode, and Cinema Overlay Renderer
 * (Letterbox, Vignette, Timed Captions Burn-in, and Dip-to-Black / Dip-to-White Video Fades).
 */
object EmreFilmCaptionsAndTime {

    // =========================================================================
    // 1. SMPTE Timecode (FilmCraft crates/time)
    // =========================================================================

    /**
     * Formats [timeMs] as SMPTE Timecode `HH:MM:SS:FF` (or `HH:MM:SS;FF` for 29.97 Drop-Frame).
     */
    fun formatTimecode(timeMs: Long, rate: FilmFrameRate): String {
        val safeMs = timeMs.coerceAtLeast(0L)
        val totalFrames = floor((safeMs / 1000.0) * rate.fps + 1e-6).toLong().coerceAtLeast(0L)
        if (rate.dropFrame) {
            // SMPTE 29.97 Drop-Frame: drop frame numbers 0 and 1 at the start of every minute
            // except every 10th minute (17982 frames per 10 minutes, 1798 frames per non-10th minute).
            val tenMinBlocks = totalFrames / 17982L
            val rem = totalFrames % 17982L
            val extraMinutes = if (rem < 1800L) 0L else 1L + (rem - 1800L) / 1798L
            val dropped = 18L * tenMinBlocks + 2L * extraMinutes
            val adjusted = totalFrames + dropped
            val f = (adjusted % 30L).toInt()
            val totalSec = adjusted / 30L
            val s = (totalSec % 60L).toInt()
            val m = ((totalSec / 60L) % 60L).toInt()
            val h = (totalSec / 3600L).toInt()
            return String.format(Locale.US, "%02d:%02d:%02d;%02d", h, m, s, f)
        } else {
            val nominalFps = kotlin.math.ceil(rate.fps - 1e-3).toLong().coerceAtLeast(1L)
            val f = (totalFrames % nominalFps).toInt()
            val totalSec = totalFrames / nominalFps
            val s = (totalSec % 60L).toInt()
            val m = ((totalSec / 60L) % 60L).toInt()
            val h = (totalSec / 3600L).toInt()
            return String.format(Locale.US, "%02d:%02d:%02d:%02d", h, m, s, f)
        }
    }

    /** Steps [timeMs] by [deltaFrames] at [rate], clamped to [0, durationMs]. */
    fun stepFrames(timeMs: Long, deltaFrames: Int, rate: FilmFrameRate, durationMs: Long): Long {
        val frameMs = 1000.0 / rate.fps
        val next = (timeMs + deltaFrames * frameMs).roundToLong()
        return next.coerceIn(0L, durationMs.coerceAtLeast(0L))
    }

    // =========================================================================
    // 2. SRT & WebVTT Caption Parser & Writer (FilmCraft crates/captions)
    // =========================================================================

    private val TIME_LINE_REGEX = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})"""
    )

    private fun parseTimestampMs(hGroup: String?, mStr: String, sStr: String, msStr: String): Long {
        val h = hGroup?.trimEnd(':')?.toLongOrNull() ?: 0L
        val m = mStr.toLongOrNull() ?: 0L
        val s = sStr.toLongOrNull() ?: 0L
        val ms = msStr.toLongOrNull() ?: 0L
        return ((h * 3600L + m * 60L + s) * 1000L) + ms
    }

    /** Parses SubRip (`.srt`) or WebVTT (`.vtt`) text into sorted [FilmCaptionCue] items. */
    fun parseSubtitles(text: String): List<FilmCaptionCue> {
        val normalized = text.replace("\r\n", "\n").replace("\r", "\n").removePrefix("\uFEFF")
        val blocks = normalized.split(Regex("\n\\s*\n"))
        val cues = ArrayList<FilmCaptionCue>()
        var nextId = 1L

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (lines[0].startsWith("WEBVTT", ignoreCase = true) || lines[0].startsWith("NOTE")) continue

            val timeIdx = lines.indexOfFirst { TIME_LINE_REGEX.containsMatchIn(it) }
            if (timeIdx < 0) continue
            val match = TIME_LINE_REGEX.find(lines[timeIdx]) ?: continue
            val startMs = parseTimestampMs(
                match.groupValues[1].ifEmpty { null },
                match.groupValues[2],
                match.groupValues[3],
                match.groupValues[4],
            )
            val endMs = parseTimestampMs(
                match.groupValues[5].ifEmpty { null },
                match.groupValues[6],
                match.groupValues[7],
                match.groupValues[8],
            )
            if (endMs <= startMs) continue

            val rawText = lines.drop(timeIdx + 1)
                .joinToString("\n")
                .replace(Regex("<[^>]+>"), "") // strip HTML/VTT tags
                .trim()
            if (rawText.isEmpty()) continue

            cues.add(FilmCaptionCue(id = nextId++, startMs = startMs, endMs = endMs, text = rawText))
        }
        return cues.sortedBy { it.startMs }
    }

    /** Exports cues to standard SubRip (`.srt`) format. */
    fun writeSrt(cues: List<FilmCaptionCue>): String = buildString {
        cues.sortedBy { it.startMs }.forEachIndexed { idx, cue ->
            appendLine(idx + 1)
            appendLine("${formatSrtTime(cue.startMs)} --> ${formatSrtTime(cue.endMs)}")
            appendLine(cue.text.trim())
            appendLine()
        }
    }

    private fun formatSrtTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val h = safe / 3_600_000L
        val m = (safe % 3_600_000L) / 60_000L
        val s = (safe % 60_000L) / 1000L
        val rem = safe % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, rem)
    }

    fun loadSubtitlesFromUri(context: Context, uri: Uri): List<FilmCaptionCue> = runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            parseSubtitles(reader.readText())
        }.orEmpty()
    }.getOrDefault(emptyList())

    fun activeCueAt(cues: List<FilmCaptionCue>, positionMs: Long): FilmCaptionCue? =
        cues.firstOrNull { positionMs in it.startMs..it.endMs }

    // =========================================================================
    // 3. Cinema Overlay Renderers (Letterbox, Vignette, Timed Captions, Fades)
    // =========================================================================

    /** Renders static cinema letterbox bars + optical radial vignette onto a transparent ARGB_8888 frame. */
    fun renderStaticVfxOverlayBitmap(
        vfx: FilmVfxSpec,
        frameWidth: Int,
        frameHeight: Int,
    ): Bitmap? {
        if (vfx.vignetteAmount < 0.5f && vfx.letterbox == FilmLetterboxAspect.OFF) return null
        val scale = if (frameWidth > 0 && frameHeight > 0) {
            (1080f / max(frameWidth, frameHeight)).coerceAtMost(1f)
        } else 1f
        val safeW = if (frameWidth > 0) (frameWidth * scale).toInt().coerceIn(360, 1080) else 1080
        val safeH = if (frameHeight > 0) (frameHeight * scale).toInt().coerceIn(360, 1080) else 608

        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1. Optical radial vignette
        if (vfx.vignetteAmount >= 0.5f) {
            val alpha = ((vfx.vignetteAmount / 100f).coerceIn(0f, 1f) * 210f).toInt()
            val radius = max(safeW, safeH) * 0.72f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    safeW * 0.5f,
                    safeH * 0.5f,
                    radius,
                    intArrayOf(Color.TRANSPARENT, Color.argb(alpha / 3, 0, 0, 0), Color.argb(alpha, 0, 0, 0)),
                    floatArrayOf(0.42f, 0.76f, 1.0f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, safeW.toFloat(), safeH.toFloat(), paint)
        }

        // 2. Cinema Anamorphic Letterbox bars
        vfx.letterbox.ratio?.let { targetRatio ->
            val currentRatio = safeW.toFloat() / safeH.toFloat()
            if (targetRatio > currentRatio + 0.02f) {
                val activeH = safeW / targetRatio
                val barH = ((safeH - activeH) * 0.5f).coerceAtLeast(0f)
                val barPaint = Paint().apply { color = Color.BLACK }
                canvas.drawRect(0f, 0f, safeW.toFloat(), barH, barPaint)
                canvas.drawRect(0f, safeH - barH, safeW.toFloat(), safeH.toFloat(), barPaint)
            }
        }
        return bitmap
    }

    /** Renders a single caption cue bitmap for Media3 timed burn-in. */
    fun renderCaptionBitmap(
        text: String,
        style: FilmCaptionStyle,
        frameWidth: Int,
        frameHeight: Int,
    ): Bitmap {
        val scale = if (frameWidth > 0 && frameHeight > 0) {
            (1080f / max(frameWidth, frameHeight)).coerceAtMost(1f)
        } else 1f
        val safeW = if (frameWidth > 0) (frameWidth * scale).toInt().coerceIn(360, 1080) else 1080
        val safeH = if (frameHeight > 0) (frameHeight * scale).toInt().coerceIn(360, 1080) else 608
        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        if (text.isBlank()) return bitmap

        val canvas = Canvas(bitmap)
        val baseSize = (min(safeW, safeH) * 0.044f).coerceIn(22f, 44f)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = baseSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            if (style == FilmCaptionStyle.CINEMA_SUB) {
                setShadowLayer(6f, 0f, 2f, Color.argb(230, 0, 0, 0))
            }
        }
        val lines = text.trim().lines().take(3)
        val fm = textPaint.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 1.15f
        val maxLineW = lines.maxOfOrNull { textPaint.measureText(it) } ?: 40f
        val padH = baseSize * 0.55f
        val padV = baseSize * 0.30f
        val blockW = (maxLineW + padH * 2f).coerceAtMost(safeW * 0.90f)
        val blockH = lines.size * lineH + padV * 2f
        val top = (safeH * 0.86f - blockH * 0.5f).coerceIn(16f, safeH - blockH - 16f)
        val left = (safeW - blockW) * 0.5f

        when (style) {
            FilmCaptionStyle.MINIMAL_PILL -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 16, 16, 16) }
                canvas.drawRoundRect(RectF(left, top, left + blockW, top + blockH), 14f, 14f, bg)
            }
            FilmCaptionStyle.BROADCAST_BOX -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 0, 0, 0) }
                canvas.drawRect(RectF(left, top, left + blockW, top + blockH), bg)
            }
            FilmCaptionStyle.CINEMA_SUB -> Unit
        }

        lines.forEachIndexed { i, line ->
            val y = top + padV - fm.ascent + i * lineH
            canvas.drawText(line, safeW * 0.5f, y, textPaint)
        }
        return bitmap
    }

    /**
     * Media3 timed [BitmapOverlay] that renders synchronized `.srt`/`.vtt` captions by
     * `presentationTimeUs` during Transformer export (caches the active cue bitmap).
     */
    @OptIn(UnstableApi::class)
    class TimedCaptionBitmapOverlay(
        private val cues: List<FilmCaptionCue>,
        private val style: FilmCaptionStyle,
        private val frameWidth: Int,
        private val frameHeight: Int,
        private val clipStartOffsetMs: Long = 0L,
    ) : BitmapOverlay() {

        private val emptyBitmap: Bitmap by lazy {
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        }
        private var cachedCueId: Long = -1L
        private var cachedBitmap: Bitmap? = null

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val posMs = (presentationTimeUs / 1000L) + clipStartOffsetMs
            val cue = activeCueAt(cues, posMs) ?: return emptyBitmap
            if (cue.id == cachedCueId && cachedBitmap != null) {
                return cachedBitmap!!
            }
            cachedBitmap?.recycle()
            val rendered = renderCaptionBitmap(cue.text, style, frameWidth, frameHeight)
            cachedCueId = cue.id
            cachedBitmap = rendered
            return rendered
        }

        override fun release() {
            super.release()
            cachedBitmap?.recycle()
            cachedBitmap = null
            emptyBitmap.recycle()
        }
    }

    /**
     * Media3 timed [BitmapOverlay] implementing Dip-to-Black / Dip-to-White video fade-in & fade-out.
     */
    @OptIn(UnstableApi::class)
    class TimedFadeBitmapOverlay(
        private val fadeInMs: Long,
        private val fadeOutMs: Long,
        private val clipDurationMs: Long,
        private val fadeToWhite: Boolean,
    ) : BitmapOverlay() {

        private val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        private var lastAlpha = -1

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val posMs = presentationTimeUs / 1000L
            var opacity = 0f
            if (fadeInMs > 0L && posMs < fadeInMs) {
                opacity = max(opacity, 1f - (posMs.toFloat() / fadeInMs.toFloat()).coerceIn(0f, 1f))
            }
            if (fadeOutMs > 0L && clipDurationMs > fadeOutMs) {
                val rem = clipDurationMs - posMs
                if (rem in 0..fadeOutMs) {
                    opacity = max(opacity, 1f - (rem.toFloat() / fadeOutMs.toFloat()).coerceIn(0f, 1f))
                }
            }
            val alpha = (opacity.coerceIn(0f, 1f) * 255f).toInt()
            if (alpha != lastAlpha) {
                val rgb = if (fadeToWhite) 255 else 0
                bitmap.eraseColor(Color.argb(alpha, rgb, rgb, rgb))
                lastAlpha = alpha
            }
            return bitmap
        }

        override fun release() {
            super.release()
            bitmap.recycle()
        }
    }
}
