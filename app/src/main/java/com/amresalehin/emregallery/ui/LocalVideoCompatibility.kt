package com.amresalehin.emregallery.ui

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import java.util.Locale

internal data class LocalVideoFormat(
    val mimeType: String,
    val width: Int,
    val height: Int,
    val frameRate: Double
)

internal data class LocalVideoCompatibilityResult(
    val videoFormat: LocalVideoFormat?,
    val isHighResolution: Boolean,
    val hasCompatibleHardwareDecoder: Boolean?
) {
    val shouldBlockPlayback: Boolean
        get() = videoFormat != null && isHighResolution && hasCompatibleHardwareDecoder == false
}

internal fun shouldBlockHighResolutionVideo(
    isVideo: Boolean,
    isLocalMedia: Boolean,
    isHighResolution: Boolean,
    hasCompatibleHardwareDecoder: Boolean?,
    isAudioOnly: Boolean,
    forcePlay: Boolean
): Boolean = isVideo && isLocalMedia && isHighResolution &&
    hasCompatibleHardwareDecoder == false && !isAudioOnly && !forcePlay

internal fun isHighResolutionVideo(width: Int, height: Int): Boolean {
    if (width <= 0 || height <= 0) return false
    return width >= 3840 || height >= 2160 ||
        width.toLong() * height.toLong() >= 8_294_400L
}

internal class LocalVideoCompatibilityProbe {
    companion object {
        fun inspect(context: Context, uriString: String): LocalVideoCompatibilityResult {
            val extractor = MediaExtractor()
            return try {
                val uri = Uri.parse(uriString)
                when (uri.scheme?.lowercase(Locale.ROOT)) {
                    "content", "file", "android.resource" -> extractor.setDataSource(context, uri, null)
                    else -> extractor.setDataSource(uriString)
                }
                val trackFormat = (0 until extractor.trackCount)
                    .asSequence()
                    .map { extractor.getTrackFormat(it) }
                    .firstOrNull {
                        runCatching { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                            .getOrDefault(false)
                    } ?: return LocalVideoCompatibilityResult(null, false, null)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME)
                    ?: return LocalVideoCompatibilityResult(null, false, null)
                val width = runCatching { trackFormat.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)
                val height = runCatching { trackFormat.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)
                val frameRate = runCatching {
                    trackFormat.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
                }.recoverCatching {
                    trackFormat.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble()
                }.getOrDefault(30.0).coerceIn(1.0, 240.0)
                if (width <= 0 || height <= 0) return LocalVideoCompatibilityResult(null, false, null)

                val highResolution = isHighResolutionVideo(width, height)
                val format = LocalVideoFormat(mime, width, height, frameRate)
                if (!highResolution) {
                    LocalVideoCompatibilityResult(format, false, null)
                } else {
                    LocalVideoCompatibilityResult(
                        format, true, hasHardwareDecoder(mime, width, height, frameRate)
                    )
                }
            } catch (_: Throwable) {
                // A metadata probe must never prevent VLC from attempting ordinary playback.
                LocalVideoCompatibilityResult(null, false, null)
            } finally {
                runCatching { extractor.release() }
            }
        }

        private fun hasHardwareDecoder(mime: String, width: Int, height: Int, frameRate: Double): Boolean {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            return codecList.codecInfos.any { codecInfo ->
                if (codecInfo.isEncoder || !isHardwareDecoder(codecInfo)) false
                else codecInfo.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                    runCatching {
                        val capabilities = codecInfo.getCapabilitiesForType(mime)
                        val videoCapabilities = capabilities.videoCapabilities
                        videoCapabilities != null &&
                            videoCapabilities.areSizeAndRateSupported(width, height, frameRate)
                    }.getOrDefault(false)
            }
        }

        private fun isHardwareDecoder(codecInfo: MediaCodecInfo): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return codecInfo.isHardwareAccelerated && !codecInfo.isSoftwareOnly
            }
            val name = codecInfo.name.lowercase(Locale.ROOT)
            return !name.startsWith("omx.google.") &&
                !name.startsWith("c2.android.") &&
                !name.contains("ffmpeg")
        }
    }
}
