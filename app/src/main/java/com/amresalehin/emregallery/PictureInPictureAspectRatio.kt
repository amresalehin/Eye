package com.amresalehin.emregallery

import kotlin.math.roundToInt

/**
 * Converts encoded video dimensions into the dimensions seen by the viewer.
 * MediaStore WIDTH/HEIGHT describe the video track; ORIENTATION is a separate rotation.
 */
internal fun displayOrientedVideoDimensions(
    videoWidth: Int,
    videoHeight: Int,
    rotationDegrees: Int = 0
): Pair<Int, Int> {
    if (videoWidth <= 0 || videoHeight <= 0) return videoWidth to videoHeight

    val normalizedRotation = ((rotationDegrees % 360) + 360) % 360
    return if (normalizedRotation == 90 || normalizedRotation == 270) {
        videoHeight to videoWidth
    } else {
        videoWidth to videoHeight
    }
}

/**
 * Returns numerator/denominator for a PiP aspect ratio with a safety margin inside
 * Android's 1:2.39–2.39:1 limit. Rotation is applied before clamping so portrait recordings
 * with landscape-encoded tracks still receive a portrait PiP window.
 *
 * This helper is deliberately pure so JVM tests do not need Android's mocked Rational class.
 */
internal fun safePictureInPictureAspectRatio(
    videoWidth: Int,
    videoHeight: Int,
    rotationDegrees: Int = 0
): Pair<Int, Int> {
    val (displayWidth, displayHeight) =
        displayOrientedVideoDimensions(videoWidth, videoHeight, rotationDegrees)
    if (displayWidth <= 0 || displayHeight <= 0) return 16 to 9

    val ratio = displayWidth.toDouble() / displayHeight.toDouble()
    if (!ratio.isFinite() || ratio <= 0.0) return 16 to 9

    val safeRatio = ratio.coerceIn(0.42, 2.38)
    val denominator = 10_000
    val numerator = (safeRatio * denominator)
        .roundToInt()
        .coerceIn(4_200, 23_800)

    return numerator to denominator
}

/**
 * Android 12+ should only auto-enter PiP while a visible video frame is ready and playback
 * is actively running (never in audio-only mode). Manual PiP entry is intentionally governed
 * by a less restrictive predicate in PlayerPipActivity so paused videos can still enter PiP.
 */
internal fun shouldAutoEnterPictureInPicture(
    isPlaying: Boolean,
    isFirstFrameRendered: Boolean,
    isPreparing: Boolean,
    isHighResolutionPlaybackBlocked: Boolean,
    manualTranscodeInProgress: Boolean,
    isAudioOnly: Boolean = false
): Boolean =
    isPlaying &&
        isFirstFrameRendered &&
        !isPreparing &&
        !isHighResolutionPlaybackBlocked &&
        !manualTranscodeInProgress &&
        !isAudioOnly
