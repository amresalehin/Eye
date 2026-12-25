package com.amresalehin.emregallery.studio.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem as Media3MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.Crop
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmAudioDsp
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmCaptionsAndTime
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmColorPipeline
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmScopes
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Pure-Kotlin hardware-accelerated video editing engine powered by AndroidX Media3 Transformer
 * and Emre's bundled ONNX Runtime (zero extra third-party native .so libraries).
 */
object VideoEditorEngine {

    /** Computes normalized Media3 NDC crop bounds (-1..1) for a target aspect ratio. */
    fun computeCenterCropNdc(
        sourceWidth: Int,
        sourceHeight: Int,
        targetRatio: Float,
    ): FloatArray? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || targetRatio <= 0f) return null
        val currentRatio = sourceWidth.toFloat() / sourceHeight.toFloat()
        if (abs(currentRatio - targetRatio) < 0.01f) return null
        return if (currentRatio > targetRatio) {
            val halfWidth = (targetRatio / currentRatio).coerceIn(0.1f, 1f)
            floatArrayOf(-halfWidth, halfWidth, -1f, 1f)
        } else {
            val halfHeight = (currentRatio / targetRatio).coerceIn(0.1f, 1f)
            floatArrayOf(-1f, 1f, -halfHeight, halfHeight)
        }
    }

    /** Clamps trim start/end safely within [0, durationMs] with a minimum 250ms span. */
    fun sanitizeTrimRange(startMs: Long, endMs: Long, durationMs: Long): Pair<Long, Long> {
        if (durationMs <= 0L) return 0L to 0L
        val safeStart = startMs.coerceIn(0L, (durationMs - 250L).coerceAtLeast(0L))
        val requestedEnd = if (endMs <= 0L) durationMs else endMs
        val safeEnd = requestedEnd.coerceIn((safeStart + 250L).coerceAtMost(durationMs), durationMs)
        return safeStart to safeEnd
    }

    /**
     * Splits [startMs..endMs] into 1 or 2 kept segments when a middle cut-out [cutStartMs..cutEndMs]
     * is defined strictly inside the trimmed clip.
     */
    fun buildKeepSegments(
        startMs: Long,
        endMs: Long,
        cutStartMs: Long?,
        cutEndMs: Long?,
        durationMs: Long,
    ): List<Pair<Long, Long>> {
        val (safeStart, safeEnd) = sanitizeTrimRange(startMs, endMs, durationMs)
        if (cutStartMs == null || cutEndMs == null) return listOf(safeStart to safeEnd)
        val cs = cutStartMs.coerceIn(safeStart, safeEnd)
        val ce = cutEndMs.coerceIn(cs, safeEnd)
        if (ce - cs < 200L) return listOf(safeStart to safeEnd)
        val parts = mutableListOf<Pair<Long, Long>>()
        if (cs - safeStart >= 200L) parts.add(safeStart to cs)
        if (safeEnd - ce >= 200L) parts.add(ce to safeEnd)
        return if (parts.isEmpty()) listOf(safeStart to safeEnd) else parts
    }

    fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "0:00"
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
        } else {
            "%d:%02d".format(Locale.US, minutes, seconds)
        }
    }

    fun formatSize(sizeBytes: Long): String {
        if (sizeBytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            sizeBytes >= gb -> "%.1f GB".format(Locale.US, sizeBytes / gb)
            sizeBytes >= mb -> "%.1f MB".format(Locale.US, sizeBytes / mb)
            sizeBytes >= kb -> "%.0f KB".format(Locale.US, sizeBytes / kb)
            else -> "$sizeBytes B"
        }
    }

    suspend fun probeMetadata(context: Context, uri: Uri): VideoMetadataInfo = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            VideoMetadataInfo(
                durationMs = durationMs,
                width = width,
                height = height,
                rotationDegrees = ((rotation % 360) + 360) % 360,
            )
        } catch (_: Throwable) {
            VideoMetadataInfo(0L, 0, 0, 0)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Renders a crisp monochrome text/watermark pill positioned at Top/Center/Bottom onto a
     * transparent full-frame ARGB_8888 canvas for 1-arg Media3 BitmapOverlay.createStaticBitmapOverlay.
     */
    private fun renderTextOverlayBitmap(
        text: String,
        darkPill: Boolean,
        position: VideoOverlayPosition,
        frameWidth: Int,
        frameHeight: Int,
    ): Bitmap {
        val safeW = if (frameWidth > 0 && frameHeight > 0) {
            val scale = (1080f / maxOf(frameWidth, frameHeight)).coerceAtMost(1f)
            (frameWidth * scale).toInt().coerceIn(480, 1080)
        } else {
            1080
        }
        val safeH = if (frameWidth > 0 && frameHeight > 0) {
            val scale = (1080f / maxOf(frameWidth, frameHeight)).coerceAtMost(1f)
            (frameHeight * scale).toInt().coerceIn(480, 1080)
        } else {
            1080
        }
        val baseSize = (minOf(safeW, safeH) * 0.052f).coerceIn(28f, 56f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkPill) Color.WHITE else Color.rgb(20, 20, 20)
            textSize = baseSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val maxTextW = safeW * 0.84f
        val measured = paint.measureText(text).coerceAtLeast(40f)
        if (measured > maxTextW) {
            paint.textSize = (paint.textSize * (maxTextW / measured)).coerceAtLeast(20f)
        }
        val finalTextW = paint.measureText(text).coerceAtLeast(40f)
        val fm = paint.fontMetrics
        val textH = fm.descent - fm.ascent
        val padH = paint.textSize * 0.65f
        val padV = paint.textSize * 0.38f
        val pillW = (finalTextW + padH * 2f).coerceAtMost(safeW * 0.92f)
        val pillH = textH + padV * 2f

        val centerY = when (position) {
            VideoOverlayPosition.TOP -> (safeH * 0.12f).coerceAtLeast(pillH / 2f + 16f)
            VideoOverlayPosition.CENTER -> safeH * 0.5f
            VideoOverlayPosition.BOTTOM -> (safeH * 0.88f).coerceAtMost(safeH - pillH / 2f - 16f)
        }
        val left = (safeW - pillW) / 2f
        val top = centerY - pillH / 2f

        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkPill) Color.argb(195, 18, 18, 18) else Color.argb(220, 245, 245, 245)
        }
        canvas.drawRoundRect(RectF(left, top, left + pillW, top + pillH), pillH * 0.36f, pillH * 0.36f, bgPaint)
        canvas.drawText(text, safeW / 2f, top + padV - fm.ascent, paint)
        return bitmap
    }

    /** Builds only the live OpenGL color & filter effects for real-time ExoPlayer canvas preview. */
    @OptIn(UnstableApi::class)
    fun buildPreviewColorEffects(
        spec: VideoEditSpec,
        customLut: EmreFilmColorPipeline.ParsedLut? = null,
    ): List<Effect> {
        val effects = mutableListOf<Effect>()
        when (spec.filterPreset) {
            VideoFilterPreset.ORIGINAL -> Unit
            VideoFilterPreset.MONO -> effects.add(RgbFilter.createGrayscaleFilter())
            VideoFilterPreset.NOIR -> {
                effects.add(RgbFilter.createGrayscaleFilter())
                effects.add(Contrast(0.28f))
            }
            VideoFilterPreset.WARM -> effects.add(
                RgbAdjustment.Builder()
                    .setRedScale(1.12f)
                    .setGreenScale(1.03f)
                    .setBlueScale(0.88f)
                    .build()
            )
            VideoFilterPreset.COOL -> effects.add(
                RgbAdjustment.Builder()
                    .setRedScale(0.90f)
                    .setGreenScale(1.00f)
                    .setBlueScale(1.14f)
                    .build()
            )
            VideoFilterPreset.VIVID -> {
                effects.add(HslAdjustment.Builder().adjustSaturation(32f).build())
                effects.add(Contrast(0.12f))
            }
            VideoFilterPreset.INVERT -> effects.add(RgbFilter.createInvertedFilter())
        }
        if (abs(spec.brightness) > 0.01f) {
            effects.add(Brightness(spec.brightness.coerceIn(-0.8f, 0.8f)))
        }
        if (abs(spec.contrast) > 0.01f) {
            effects.add(Contrast(spec.contrast.coerceIn(-0.8f, 0.8f)))
        }
        if (abs(spec.saturation) > 0.01f || abs(spec.hue) > 0.5f) {
            effects.add(
                HslAdjustment.Builder()
                    .adjustHue(spec.hue.coerceIn(-180f, 180f))
                    .adjustSaturation((spec.saturation * 100f).coerceIn(-100f, 100f))
                    .build()
            )
        }
        EmreFilmColorPipeline.buildMedia3LutEffect(spec.film.grade, customLut, forExport = false)?.let {
            effects.add(it)
        }
        return effects
    }

    @OptIn(UnstableApi::class)
    fun buildVideoEffects(
        spec: VideoEditSpec,
        metadata: VideoMetadataInfo,
        customLut: EmreFilmColorPipeline.ParsedLut? = null,
        clipDurationMs: Long = metadata.durationMs,
        clipStartOffsetMs: Long = 0L,
    ): List<Effect> {
        val effects = mutableListOf<Effect>()

        // 1. Speed
        if (abs(spec.speed - 1f) > 0.01f) {
            effects.add(SpeedChangeEffect(spec.speed.coerceIn(0.25f, 4f)))
        }

        // 2. Rotation & Flip
        val normRot = ((spec.rotationDegrees % 360) + 360) % 360
        val sx = if (spec.flipHorizontal) -1f else 1f
        val sy = if (spec.flipVertical) -1f else 1f
        if (normRot != 0 || sx != 1f || sy != 1f) {
            effects.add(
                ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees((-normRot).toFloat())
                    .setScale(sx, sy)
                    .build()
            )
        }

        // 3. Aspect Crop (after rotation)
        spec.cropPreset.ratio?.let { targetRatio ->
            val effW = if (normRot % 180 == 90) metadata.displayHeight else metadata.displayWidth
            val effH = if (normRot % 180 == 90) metadata.displayWidth else metadata.displayHeight
            computeCenterCropNdc(effW, effH, targetRatio)?.let { ndc ->
                effects.add(Crop(ndc[0], ndc[1], ndc[2], ndc[3]))
            }
        }

        // 4. Filter Preset
        when (spec.filterPreset) {
            VideoFilterPreset.ORIGINAL -> Unit
            VideoFilterPreset.MONO -> effects.add(RgbFilter.createGrayscaleFilter())
            VideoFilterPreset.NOIR -> {
                effects.add(RgbFilter.createGrayscaleFilter())
                effects.add(Contrast(0.28f))
            }
            VideoFilterPreset.WARM -> effects.add(
                RgbAdjustment.Builder()
                    .setRedScale(1.12f)
                    .setGreenScale(1.03f)
                    .setBlueScale(0.88f)
                    .build()
            )
            VideoFilterPreset.COOL -> effects.add(
                RgbAdjustment.Builder()
                    .setRedScale(0.90f)
                    .setGreenScale(1.00f)
                    .setBlueScale(1.14f)
                    .build()
            )
            VideoFilterPreset.VIVID -> {
                effects.add(HslAdjustment.Builder().adjustSaturation(32f).build())
                effects.add(Contrast(0.12f))
            }
            VideoFilterPreset.INVERT -> effects.add(RgbFilter.createInvertedFilter())
        }

        // 5. Fine Color Adjustments
        if (abs(spec.brightness) > 0.01f) {
            effects.add(Brightness(spec.brightness.coerceIn(-0.8f, 0.8f)))
        }
        if (abs(spec.contrast) > 0.01f) {
            effects.add(Contrast(spec.contrast.coerceIn(-0.8f, 0.8f)))
        }
        if (abs(spec.saturation) > 0.01f || abs(spec.hue) > 0.5f) {
            effects.add(
                HslAdjustment.Builder()
                    .adjustHue(spec.hue.coerceIn(-180f, 180f))
                    .adjustSaturation((spec.saturation * 100f).coerceIn(-100f, 100f))
                    .build()
            )
        }

        // 5b. Emre Cinema (FilmCraft) 33^3 Hardware 3D LUT (Log De-Log + Grade + Wheels + Curves + .cube/.3dl)
        EmreFilmColorPipeline.buildMedia3LutEffect(spec.film.grade, customLut, forExport = true)?.let {
            effects.add(it)
        }

        val effW = if (normRot % 180 == 90) metadata.displayHeight else metadata.displayWidth
        val effH = if (normRot % 180 == 90) metadata.displayWidth else metadata.displayHeight

        // 6. Baked Text / Watermark, Cinema Letterbox/Vignette, Timed Captions, and Video Fades
        val overlays = mutableListOf<androidx.media3.effect.TextureOverlay>()
        EmreFilmCaptionsAndTime.renderStaticVfxOverlayBitmap(spec.film.vfx, effW, effH)?.let { vfxBmp ->
            overlays.add(BitmapOverlay.createStaticBitmapOverlay(vfxBmp))
        }
        val trimmedOverlay = spec.overlayText.trim()
        if (trimmedOverlay.isNotEmpty()) {
            val bitmap = renderTextOverlayBitmap(
                text = trimmedOverlay,
                darkPill = spec.overlayDarkPill,
                position = spec.overlayPosition,
                frameWidth = effW,
                frameHeight = effH,
            )
            overlays.add(BitmapOverlay.createStaticBitmapOverlay(bitmap))
        }
        if (spec.film.burnInCaptions && spec.film.captions.isNotEmpty()) {
            overlays.add(
                EmreFilmCaptionsAndTime.TimedCaptionBitmapOverlay(
                    cues = spec.film.captions,
                    style = spec.film.captionStyle,
                    frameWidth = effW,
                    frameHeight = effH,
                    clipStartOffsetMs = clipStartOffsetMs,
                )
            )
        }
        if (spec.film.vfx.fadeInVideoMs > 0L || spec.film.vfx.fadeOutVideoMs > 0L) {
            overlays.add(
                EmreFilmCaptionsAndTime.TimedFadeBitmapOverlay(
                    fadeInMs = spec.film.vfx.fadeInVideoMs,
                    fadeOutMs = spec.film.vfx.fadeOutVideoMs,
                    clipDurationMs = clipDurationMs,
                    fadeToWhite = spec.film.vfx.fadeToWhite,
                )
            )
        }
        if (overlays.isNotEmpty()) {
            effects.add(OverlayEffect(overlays))
        }

        // 7. Target Export Resolution
        spec.resolution.heightPx?.let { targetHeight ->
            val currentHeight = if (normRot % 180 == 90) metadata.displayWidth else metadata.displayHeight
            if (currentHeight <= 0 || targetHeight < currentHeight) {
                effects.add(Presentation.createForHeight(targetHeight))
            }
        }

        return effects
    }

    @OptIn(UnstableApi::class)
    fun buildAudioProcessors(spec: VideoEditSpec, clipDurationMs: Long = 0L): List<AudioProcessor> {
        if (spec.muteAudio) return emptyList()
        val processors = mutableListOf<AudioProcessor>()
        if (abs(spec.speed - 1f) > 0.01f) {
            val factor = spec.speed.coerceIn(0.25f, 4f)
            val provider = object : SpeedProvider {
                override fun getSpeed(timeUs: Long): Float = factor
                override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
            }
            processors.add(SpeedChangingAudioProcessor(provider))
        }
        if (!spec.film.audioDsp.isIdentity) {
            processors.add(EmreFilmAudioDsp.EmreFilmAudioProcessor(spec.film.audioDsp, clipDurationMs))
        }
        return processors
    }

    /**
     * Exports a trimmed/split/edited video or merged multi-clip sequence with optional background
     * music track into Movies/EmreGallery via MediaStore.
     */
    @OptIn(UnstableApi::class)
    suspend fun exportVideo(
        context: Context,
        uris: List<Uri>,
        spec: VideoEditSpec,
        primaryMetadata: VideoMetadataInfo,
        onProgress: (Float) -> Unit,
        customLut: EmreFilmColorPipeline.ParsedLut? = null,
    ): VideoSaveResult {
        require(uris.isNotEmpty()) { "No video clips selected." }
        val exportDir = File(context.cacheDir, "video_exports").apply { mkdirs() }
        val tempFile = File(exportDir, "emre_export_${System.currentTimeMillis()}.mp4")
        val effectiveDur = if (spec.endMs > spec.startMs) (spec.endMs - spec.startMs) else primaryMetadata.durationMs
        val resolvedLut = customLut ?: spec.film.grade.customLutUri?.let {
            EmreFilmColorPipeline.loadLutFromUri(context, it, spec.film.grade.customLutName)
        }
        val videoEffects = buildVideoEffects(spec, primaryMetadata, resolvedLut, effectiveDur, spec.startMs)
        val audioProcessors = buildAudioProcessors(spec, effectiveDur)
        val effects = Effects(audioProcessors, videoEffects)

        val editedItems: List<EditedMediaItem> = if (uris.size == 1 && primaryMetadata.durationMs > 0L) {
            val segments = buildKeepSegments(
                startMs = spec.startMs,
                endMs = spec.endMs,
                cutStartMs = spec.cutStartMs,
                cutEndMs = spec.cutEndMs,
                durationMs = primaryMetadata.durationMs,
            )
            segments.map { (segStart, segEnd) ->
                val itemBuilder = Media3MediaItem.Builder().setUri(uris.first())
                if (segStart > 0L || segEnd < primaryMetadata.durationMs) {
                    itemBuilder.setClippingConfiguration(
                        Media3MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(segStart)
                            .setEndPositionMs(segEnd)
                            .build()
                    )
                }
                EditedMediaItem.Builder(itemBuilder.build())
                    .setRemoveAudio(spec.muteAudio)
                    .setEffects(effects)
                    .build()
            }
        } else {
            uris.map { uri ->
                EditedMediaItem.Builder(Media3MediaItem.fromUri(uri))
                    .setRemoveAudio(spec.muteAudio)
                    .setEffects(effects)
                    .build()
            }
        }

        val sequences = mutableListOf(EditedMediaItemSequence.Builder().addItems(editedItems).build())
        spec.backgroundAudioUri?.let { bgUri ->
            val bgItem = EditedMediaItem.Builder(Media3MediaItem.fromUri(bgUri))
                .setRemoveVideo(true)
                .build()
            sequences.add(
                EditedMediaItemSequence.Builder().addItem(bgItem)
                    .setIsLooping(true)
                    .build()
            )
        }

        try {
            runTransformer(
                context = context,
                composition = if (sequences.size == 1 && editedItems.size == 1) null else Composition.Builder(sequences).build(),
                singleItem = if (sequences.size == 1 && editedItems.size == 1) editedItems.first() else null,
                videoMimeType = spec.codec.mimeType,
                outputPath = tempFile.absolutePath,
                onProgress = onProgress,
            )
            return saveVideoToGallery(context, tempFile)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    /** Extracts the audio track from the selected video as an AAC .m4a file in Music/EmreGallery. */
    @OptIn(UnstableApi::class)
    suspend fun extractAudio(
        context: Context,
        uri: Uri,
        spec: VideoEditSpec,
        metadata: VideoMetadataInfo,
        onProgress: (Float) -> Unit,
    ): VideoSaveResult {
        val exportDir = File(context.cacheDir, "video_exports").apply { mkdirs() }
        val tempFile = File(exportDir, "emre_audio_${System.currentTimeMillis()}.m4a")
        val itemBuilder = Media3MediaItem.Builder().setUri(uri)
        if (metadata.durationMs > 0L) {
            val (safeStart, safeEnd) = sanitizeTrimRange(spec.startMs, spec.endMs, metadata.durationMs)
            if (safeStart > 0L || safeEnd < metadata.durationMs) {
                itemBuilder.setClippingConfiguration(
                    Media3MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(safeStart)
                        .setEndPositionMs(safeEnd)
                        .build()
                )
            }
        }
        val audioOnly = EditedMediaItem.Builder(itemBuilder.build())
            .setRemoveVideo(true)
            .build()
        try {
            runTransformer(
                context = context,
                composition = null,
                singleItem = audioOnly,
                videoMimeType = null,
                outputPath = tempFile.absolutePath,
                onProgress = onProgress,
            )
            return saveAudioToGallery(context, tempFile)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun runTransformer(
        context: Context,
        composition: Composition?,
        singleItem: EditedMediaItem?,
        videoMimeType: String?,
        outputPath: String,
        onProgress: (Float) -> Unit,
    ) {
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val mainHandler = Handler(Looper.getMainLooper())
                val progressHolder = ProgressHolder()
                var completed = false

                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        completed = true
                        mainHandler.removeCallbacksAndMessages(null)
                        onProgress(1f)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        completed = true
                        mainHandler.removeCallbacksAndMessages(null)
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                }

                val builder = Transformer.Builder(context)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(listener)
                if (videoMimeType != null) {
                    builder.setVideoMimeType(videoMimeType)
                }
                val transformer = builder.build()

                cont.invokeOnCancellation {
                    mainHandler.post {
                        completed = true
                        mainHandler.removeCallbacksAndMessages(null)
                        runCatching { transformer.cancel() }
                    }
                }

                if (composition != null) {
                    transformer.start(composition, outputPath)
                } else {
                    transformer.start(requireNotNull(singleItem), outputPath)
                }

                val pollRunnable = object : Runnable {
                    override fun run() {
                        if (completed || !cont.isActive) return
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress((progressHolder.progress / 100f).coerceIn(0f, 0.99f))
                        }
                        if (state != Transformer.PROGRESS_STATE_NOT_STARTED) {
                            mainHandler.postDelayed(this, 200L)
                        }
                    }
                }
                mainHandler.postDelayed(pollRunnable, 200L)
            }
        }
    }

    /** Decodes a preview frame at [positionMs], applies the active FilmCraft grade, and computes live video scopes. */
    suspend fun sampleVideoScopes(
        context: Context,
        uri: Uri,
        positionMs: Long,
        spec: VideoEditSpec,
        customLut: EmreFilmColorPipeline.ParsedLut? = null,
    ): EmreFilmScopes.ScopeSnapshot? = withContext(Dispatchers.IO) {
        runCatching {
            val raw = decodeFrameBitmap(context, uri, positionMs)
            try {
                val grade = spec.film.grade
                if (grade.isIdentity && customLut == null) {
                    EmreFilmScopes.analyze(raw)
                } else {
                    val sw = 192
                    val sh = ((raw.height.toFloat() / raw.width.coerceAtLeast(1)) * sw).toInt().coerceIn(64, 192)
                    val scaled = Bitmap.createScaledBitmap(raw, sw, sh, true)
                    try {
                        val pixels = IntArray(sw * sh)
                        scaled.getPixels(pixels, 0, sw, 0, 0, sw, sh)
                        val out = FloatArray(3)
                        for (i in pixels.indices) {
                            val px = pixels[i]
                            EmreFilmColorPipeline.evaluatePixel(
                                Color.red(px) / 255f,
                                Color.green(px) / 255f,
                                Color.blue(px) / 255f,
                                grade,
                                customLut,
                                out,
                            )
                            pixels[i] = Color.rgb(
                                (out[0] * 255f).toInt().coerceIn(0, 255),
                                (out[1] * 255f).toInt().coerceIn(0, 255),
                                (out[2] * 255f).toInt().coerceIn(0, 255),
                            )
                        }
                        scaled.setPixels(pixels, 0, sw, 0, 0, sw, sh)
                        EmreFilmScopes.analyze(scaled)
                    } finally {
                        if (scaled !== raw) scaled.recycle()
                    }
                }
            } finally {
                raw.recycle()
            }
        }.getOrNull()
    }

    /** Captures a still JPEG frame at [positionMs] into Pictures/EmreGallery. */
    suspend fun captureFrame(
        context: Context,
        uri: Uri,
        positionMs: Long,
    ): VideoSaveResult = withContext(Dispatchers.IO) {
        val bitmap = decodeFrameBitmap(context, uri, positionMs)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val displayName = "EmreFrame_$timestamp.jpg"
        try {
            saveBitmapToGallery(context, bitmap, displayName, isPng = false)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Captures the current video frame and isolates the subject with transparent background
     * using Emre's bundled ONNX Runtime (onnxruntime-android:1.24.2), saved as PNG.
     */
    /** Decodes the frame at [positionMs] and runs ONNX subject cutout for live canvas preview. */
    suspend fun generateAiCutoutBitmap(
        context: Context,
        uri: Uri,
        positionMs: Long,
        onStatus: (String) -> Unit = {},
    ): Bitmap {
        val rawFrame = withContext(Dispatchers.IO) { decodeFrameBitmap(context, uri, positionMs) }
        return try {
            VideoOnnxCutoutEngine.removeBackground(context, rawFrame, onStatus)
        } finally {
            rawFrame.recycle()
        }
    }

    /** Saves a previewed transparent AI cutout bitmap as PNG into Pictures/EmreGallery. */
    suspend fun saveCutoutBitmap(
        context: Context,
        cutout: Bitmap,
    ): VideoSaveResult = withContext(Dispatchers.IO) {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val displayName = "EmreCutout_$timestamp.png"
        saveBitmapToGallery(context, cutout, displayName, isPng = true)
    }

    suspend fun captureAiCutoutFrame(
        context: Context,
        uri: Uri,
        positionMs: Long,
        onStatus: (String) -> Unit = {},
    ): VideoSaveResult {
        val rawFrame = withContext(Dispatchers.IO) { decodeFrameBitmap(context, uri, positionMs) }
        val cutout = try {
            VideoOnnxCutoutEngine.removeBackground(context, rawFrame, onStatus)
        } finally {
            rawFrame.recycle()
        }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val displayName = "EmreCutout_$timestamp.png"
        return withContext(Dispatchers.IO) {
            try {
                saveBitmapToGallery(context, cutout, displayName, isPng = true)
            } finally {
                cutout.recycle()
            }
        }
    }

    private fun decodeFrameBitmap(context: Context, uri: Uri, positionMs: Long): Bitmap {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.getFrameAtTime(positionMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(positionMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: error("Could not decode frame at ${formatDuration(positionMs)}.")
        } finally {
            runCatching { retriever.release() }
        }
    }

    private suspend fun saveVideoToGallery(context: Context, sourceFile: File): VideoSaveResult =
        withContext(Dispatchers.IO) {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "EmreVideo_$timestamp.mp4"
            val sizeBytes = sourceFile.length()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/EmreGallery")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: error("Could not create MediaStore entry for exported video.")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                    } ?: error("Could not open output stream for exported video.")
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
                VideoSaveResult(uri = uri, displayName = displayName, sizeBytes = sizeBytes)
            } else {
                @Suppress("DEPRECATION")
                val moviesDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "EmreGallery",
                ).apply { mkdirs() }
                val destFile = File(moviesDir, displayName)
                sourceFile.copyTo(destFile, overwrite = true)
                MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf("video/mp4"), null)
                VideoSaveResult(uri = Uri.fromFile(destFile), displayName = displayName, sizeBytes = sizeBytes)
            }
        }

    private suspend fun saveAudioToGallery(context: Context, sourceFile: File): VideoSaveResult =
        withContext(Dispatchers.IO) {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "EmreAudio_$timestamp.m4a"
            val sizeBytes = sourceFile.length()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/EmreGallery")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: error("Could not create MediaStore entry for extracted audio.")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                    } ?: error("Could not open output stream for extracted audio.")
                    values.clear()
                    values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
                VideoSaveResult(uri = uri, displayName = displayName, sizeBytes = sizeBytes)
            } else {
                @Suppress("DEPRECATION")
                val musicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "EmreGallery",
                ).apply { mkdirs() }
                val destFile = File(musicDir, displayName)
                sourceFile.copyTo(destFile, overwrite = true)
                MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf("audio/mp4"), null)
                VideoSaveResult(uri = Uri.fromFile(destFile), displayName = displayName, sizeBytes = sizeBytes)
            }
        }

    private fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        displayName: String,
        isPng: Boolean,
    ): VideoSaveResult {
        val mime = if (isPng) "image/png" else "image/jpeg"
        val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = if (isPng) 100 else 95
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/EmreGallery")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: error("Could not create MediaStore entry for captured image.")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(format, quality, out)
                } ?: error("Could not write captured image.")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            VideoSaveResult(uri = uri, displayName = displayName, sizeBytes = 0L)
        } else {
            @Suppress("DEPRECATION")
            val picsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "EmreGallery",
            ).apply { mkdirs() }
            val destFile = File(picsDir, displayName)
            FileOutputStream(destFile).use { out ->
                bitmap.compress(format, quality, out)
            }
            MediaScannerConnection.scanFile(context, arrayOf(destFile.absolutePath), arrayOf(mime), null)
            VideoSaveResult(uri = Uri.fromFile(destFile), displayName = displayName, sizeBytes = destFile.length())
        }
    }
}
