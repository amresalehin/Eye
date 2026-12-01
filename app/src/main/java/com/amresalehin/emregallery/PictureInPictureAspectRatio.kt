package com.amresalehin.emregallery

import android.util.Rational
import kotlin.math.roundToInt

/**
 * Returns a PiP aspect ratio with a small safety margin inside Android's strict 1:2.39–2.39:1
 * range. The margin avoids boundary rounding differences between media metadata and the
 * platform's ratio validation, especially for portrait videos.
 */
internal fun pictureInPictureAspectRatio(videoWidth: Int, videoHeight: Int): Rational {
    if (videoWidth <= 0 || videoHeight <= 0) return Rational(16, 9)

    val ratio = videoWidth.toDouble() / videoHeight.toDouble()
    if (!ratio.isFinite() || ratio <= 0.0) return Rational(16, 9)

    val safeRatio = ratio.coerceIn(0.42, 2.38)
    val denominator = 10_000
    val numerator = (safeRatio * denominator)
        .roundToInt()
        .coerceIn(4_200, 23_800)

    return Rational(numerator, denominator)
}
