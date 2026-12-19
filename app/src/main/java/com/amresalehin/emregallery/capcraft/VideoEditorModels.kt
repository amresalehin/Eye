package com.amresalehin.emregallery.capcraft

import com.amresalehin.emregallery.data.MediaItem

/** Host-owned model for a saved video editing project. */
data class VideoProjectSummary(
    val path: String,
    val name: String,
    val width: Int,
    val height: Int,
    val durationUs: Long,
    val modifiedMs: Long,
    val sizeBytes: Long,
    val coverPath: String? = null,
)

/** Launch payload for Emre Gallery's in-app Video Editor destination. */
data class VideoEditorRequest(
    val items: List<MediaItem> = emptyList(),
    val initialTool: String? = null,
)

/** Quick-action tools available from the native Video Editor hub. */
enum class VideoQuickTool(
    val engineKey: String?,
    val title: String,
    val subtitle: String,
    val videoOnly: Boolean = true,
) {
    NEW_VIDEO(null, "New Video", "Timeline & cuts", videoOnly = false),
    AUTO_CAPTIONS("captions", "Captions", "On-device speech"),
    SPEED("speed", "Speed", "Normal & curve"),
    REMOVE_BG("removebg", "Cutout", "Remove background", videoOnly = false),
    ENHANCE("enhance", "Enhance", "Denoise & quality"),
    STABILIZE("stabilize", "Stabilize", "Smooth shake"),
    NOISE_REDUCE("noise", "Clean Audio", "Reduce noise"),
    EXTRACT_AUDIO("extract", "Extract Audio", "Separate track"),
}
