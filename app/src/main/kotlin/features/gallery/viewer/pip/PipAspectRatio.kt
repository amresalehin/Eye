package com.amresalehin.emregallery.gallery.viewer.pip

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlin.math.roundToInt
import com.amresalehin.emregallery.ai.indexing.service.*

internal fun Context.supportsPictureInPicture(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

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
 * by a less restrictive predicate so paused videos can still enter PiP.
 */
internal data class PictureInPictureVideoGeometry(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int
)

/**
 * Resolves the effective video dimensions and rotation without double-rotating portrait videos.
 * MediaStore rotation is only inherited when LibVLC reports the exact same unrotated track
 * dimensions with 0° orientation; already-oriented decoded dimensions keep their own rotation.
 */
internal fun resolvePictureInPictureVideoGeometry(
    stateWidth: Int,
    stateHeight: Int,
    stateRotationDegrees: Int,
    fallbackWidth: Int,
    fallbackHeight: Int,
    fallbackRotationDegrees: Int
): PictureInPictureVideoGeometry {
    if (stateWidth > 0 && stateHeight > 0) {
        val normalizedStateRotation = ((stateRotationDegrees % 360) + 360) % 360
        val normalizedFallbackRotation = ((fallbackRotationDegrees % 360) + 360) % 360
        val resolvedRotation = when {
            normalizedStateRotation != 0 -> normalizedStateRotation
            fallbackWidth > 0 &&
                fallbackHeight > 0 &&
                stateWidth == fallbackWidth &&
                stateHeight == fallbackHeight &&
                normalizedFallbackRotation != 0 -> normalizedFallbackRotation
            else -> 0
        }
        return PictureInPictureVideoGeometry(stateWidth, stateHeight, resolvedRotation)
    }
    return PictureInPictureVideoGeometry(fallbackWidth, fallbackHeight, fallbackRotationDegrees)
}

internal data class IntRectBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

/**
 * Computes the aspect-fitted video frame inside a window container so PiP seamless resize
 * animates from the actual video rectangle instead of letterbox/pillarbox bars.
 */
internal fun computeFittedSourceRect(
    containerLeft: Int,
    containerTop: Int,
    containerWidth: Int,
    containerHeight: Int,
    videoWidth: Int,
    videoHeight: Int,
    rotationDegrees: Int = 0
): IntRectBounds {
    if (containerWidth <= 0 || containerHeight <= 0) {
        return IntRectBounds(containerLeft, containerTop, containerLeft, containerTop)
    }
    val (displayWidth, displayHeight) = displayOrientedVideoDimensions(
        videoWidth,
        videoHeight,
        rotationDegrees
    )
    if (displayWidth <= 0 || displayHeight <= 0) {
        return IntRectBounds(
            containerLeft,
            containerTop,
            containerLeft + containerWidth,
            containerTop + containerHeight
        )
    }
    val videoAspect = displayWidth.toDouble() / displayHeight.toDouble()
    val containerAspect = containerWidth.toDouble() / containerHeight.toDouble()
    if (!videoAspect.isFinite() || videoAspect <= 0.0 || !containerAspect.isFinite() || containerAspect <= 0.0) {
        return IntRectBounds(
            containerLeft,
            containerTop,
            containerLeft + containerWidth,
            containerTop + containerHeight
        )
    }
    val fittedWidth: Int
    val fittedHeight: Int
    if (videoAspect >= containerAspect) {
        fittedWidth = containerWidth
        fittedHeight = (containerWidth / videoAspect).roundToInt().coerceIn(1, containerHeight)
    } else {
        fittedHeight = containerHeight
        fittedWidth = (containerHeight * videoAspect).roundToInt().coerceIn(1, containerWidth)
    }
    val offsetX = (containerWidth - fittedWidth) / 2
    val offsetY = (containerHeight - fittedHeight) / 2
    val left = containerLeft + offsetX
    val top = containerTop + offsetY
    return IntRectBounds(left, top, left + fittedWidth, top + fittedHeight)
}

internal fun shouldAutoEnterPictureInPicture(
    isPlaying: Boolean,
    isFirstFrameRendered: Boolean,
    isPreparing: Boolean,
    isAudioOnly: Boolean = false
): Boolean =
    isPlaying &&
        isFirstFrameRendered &&
        !isPreparing &&
        !isAudioOnly

/**
 * PiP is a multi-window state. Do not treat it as ordinary backgrounding and pause the player.
 */
internal fun shouldPausePlaybackForLifecycle(
    isInPictureInPictureMode: Boolean,
    isInMultiWindowMode: Boolean
): Boolean = !isInPictureInPictureMode && !isInMultiWindowMode

/**
 * When Android dismisses a PiP window (user drags to X or taps close), it moves the Activity
 * below STARTED before dispatching onPictureInPictureModeChanged(false). Finish and remove
 * the dedicated PiP task instead of leaving a stopped background player alive.
 */
internal fun shouldFinishPipActivityOnModeChange(
    isInPictureInPictureMode: Boolean,
    isLifecycleAtLeastStarted: Boolean
): Boolean = !isInPictureInPictureMode && !isLifecycleAtLeastStarted
