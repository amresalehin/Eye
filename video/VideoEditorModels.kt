package com.amresalehin.emregallery.studio.video

import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.studio.video.filmcraft.EmreFilmEditSpec

/** Launch payload for Emre's built-in Video Editor destination. */
data class VideoEditorRequest(
    val items: List<MediaItem> = emptyList(),
    val returnToViewerOnSave: Boolean = false,
)

/** Aspect-ratio crop presets applied in normalized Media3 NDC coordinates. */
enum class VideoCropPreset(val label: String, val ratio: Float?) {
    ORIGINAL("Original", null),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_9_16("9:16", 9f / 16f),
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_1_1("1:1", 1f),
}

/** Built-in OpenGL color filter presets powered by Media3 media3-effect. */
enum class VideoFilterPreset(val label: String) {
    ORIGINAL("Original"),
    MONO("Mono"),
    NOIR("Noir"),
    WARM("Warm"),
    COOL("Cool"),
    VIVID("Vivid"),
    INVERT("Invert"),
}

/** Vertical anchor for baked text/watermark overlays. */
enum class VideoOverlayPosition(val label: String, val ndcY: Float) {
    TOP("Top", 0.72f),
    CENTER("Center", 0f),
    BOTTOM("Bottom", -0.72f),
}

/** Output height targets for Media3 Transformer export. */
enum class VideoExportResolution(val label: String, val heightPx: Int?) {
    ORIGINAL("Original", null),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480),
}

/** Output video codec choices supported by Android hardware MediaCodec encoders. */
enum class VideoExportCodec(val label: String, val mimeType: String) {
    H264("H.264", "video/avc"),
    H265("HEVC", "video/hevc"),
}

/** Complete non-destructive edit specification for a video or multi-clip sequence. */
data class VideoEditSpec(
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    val cutStartMs: Long? = null,
    val cutEndMs: Long? = null,
    val rotationDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropPreset: VideoCropPreset = VideoCropPreset.ORIGINAL,
    val speed: Float = 1f,
    val muteAudio: Boolean = false,
    val backgroundAudioUri: Uri? = null,
    val backgroundAudioName: String? = null,
    val overlayText: String = "",
    val overlayPosition: VideoOverlayPosition = VideoOverlayPosition.BOTTOM,
    val overlayDarkPill: Boolean = true,
    val filterPreset: VideoFilterPreset = VideoFilterPreset.ORIGINAL,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val hue: Float = 0f,
    val resolution: VideoExportResolution = VideoExportResolution.ORIGINAL,
    val codec: VideoExportCodec = VideoExportCodec.H264,
    val film: EmreFilmEditSpec = EmreFilmEditSpec(),
) {
    fun hasEdits(durationMs: Long): Boolean {
        val trimmed = durationMs > 0L && (startMs > 50L || (endMs > 0L && endMs < durationMs - 50L))
        return trimmed ||
            (cutStartMs != null && cutEndMs != null) ||
            rotationDegrees % 360 != 0 ||
            flipHorizontal ||
            flipVertical ||
            cropPreset != VideoCropPreset.ORIGINAL ||
            kotlin.math.abs(speed - 1f) > 0.01f ||
            muteAudio ||
            backgroundAudioUri != null ||
            overlayText.isNotBlank() ||
            filterPreset != VideoFilterPreset.ORIGINAL ||
            kotlin.math.abs(brightness) > 0.01f ||
            kotlin.math.abs(contrast) > 0.01f ||
            kotlin.math.abs(saturation) > 0.01f ||
            kotlin.math.abs(hue) > 0.5f ||
            resolution != VideoExportResolution.ORIGINAL ||
            codec != VideoExportCodec.H264 ||
            film.hasEdits
    }
}

/** Probed source video metadata from MediaMetadataRetriever. */
data class VideoMetadataInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
) {
    val displayWidth: Int
        get() = if (rotationDegrees % 180 == 90) height else width

    val displayHeight: Int
        get() = if (rotationDegrees % 180 == 90) width else height
}

/** Result of saving an exported video, audio track, or captured frame into MediaStore. */
data class VideoSaveResult(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
)
