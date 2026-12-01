package com.amresalehin.emregallery

import kotlin.math.roundToInt

/**
 * Returns numerator/denominator for a PiP aspect ratio with a small safety margin inside
 * Android's strict 1:2.39–2.39:1 range. The margin avoids boundary rounding differences
 * between media metadata and the platform's ratio validation, especially for portrait videos.
 *
 * This helper is deliberately pure so JVM tests do not need Android's mocked Rational class.
 */
internal fun safePictureInPictureAspectRatio(videoWidth: Int, videoHeight: Int): Pair<Int, Int> {
    if (videoWidth <= 0 || videoHeight <= 0) return 16 to 9

    val ratio = videoWidth.toDouble() / videoHeight.toDouble()
    if (!ratio.isFinite() || ratio <= 0.0) return 16 to 9

    val safeRatio = ratio.coerceIn(0.42, 2.38)
    val denominator = 10_000
    val numerator = (safeRatio * denominator)
        .roundToInt()
        .coerceIn(4_200, 23_800)

    return numerator to denominator
}
