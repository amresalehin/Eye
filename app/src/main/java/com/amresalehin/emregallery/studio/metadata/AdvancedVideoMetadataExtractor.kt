package com.amresalehin.emregallery.studio.metadata

import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Extracts deep video, audio, HDR/color, and ISO-BMFF (MP4/MOV) container metadata
 * beyond what MediaStore or basic MediaMetadataRetriever expose.
 */
object AdvancedVideoMetadataExtractor {

    private val ISO_6709_PATTERN = Regex(
        """([+-]\d{1,2}(?:\.\d+)?)([+-]\d{1,3}(?:\.\d+)?)([+-]\d+(?:\.\d+)?)?/"""
    )

    fun extract(context: Context, uriString: String): VideoStreamMetadata {
        val uri = Uri.parse(uriString)
        val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == ContentResolver.SCHEME_CONTENT) {
            try {
                MediaStore.setRequireOriginal(uri)
            } catch (_: SecurityException) {
                uri
            } catch (_: Throwable) {
                uri
            }
        } else {
            uri
        }
        var videoCodec = ""
        var videoProfile = ""
        var width = 0
        var height = 0
        var frameRate: Double? = null
        var captureFrameRate: Double? = null
        var bitrateBps: Long? = null
        var colorStandard = ""
        var colorTransfer = ""
        var colorRange = ""
        var hdrFormat = "SDR"
        var bitDepth: Int? = null
        var rotationDegrees: Int? = null
        var audioCodec = ""
        var audioChannels: Int? = null
        var audioSampleRateHz: Int? = null
        var audioBitrateBps: Long? = null
        var audioLanguage = ""
        var containerFormat = ""
        var trackCount: Int? = null
        var durationMs: Long? = null
        var creationTimeIso = ""
        var isoLat: Double? = null
        var isoLon: Double? = null
        var isoAlt: Double? = null
        var qtMake = ""
        var qtModel = ""
        var qtSoftware = ""

        // 1. MediaExtractor for exact track-level video/audio codec, HDR colorimetry, FPS, sample rate
        val extractor = MediaExtractor()
        runCatching {
            extractor.setDataSource(context, uri, null)
            trackCount = extractor.trackCount
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && videoCodec.isBlank()) {
                    videoCodec = friendlyCodecName(mime)
                    if (fmt.containsKey(MediaFormat.KEY_WIDTH)) {
                        width = fmt.getInteger(MediaFormat.KEY_WIDTH)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) {
                        height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        frameRate = runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }
                            .getOrElse { runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrNull() }
                    }
                    if (fmt.containsKey(MediaFormat.KEY_CAPTURE_RATE)) {
                        captureFrameRate = runCatching { fmt.getFloat(MediaFormat.KEY_CAPTURE_RATE).toDouble() }
                            .getOrElse { runCatching { fmt.getInteger(MediaFormat.KEY_CAPTURE_RATE).toDouble() }.getOrNull() }
                    }
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    if (fmt.containsKey(MediaFormat.KEY_ROTATION)) {
                        rotationDegrees = fmt.getInteger(MediaFormat.KEY_ROTATION)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        bitrateBps = fmt.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                    }
                    if (fmt.containsKey(MediaFormat.KEY_PROFILE)) {
                        videoProfile = formatCodecProfile(mime, fmt.getInteger(MediaFormat.KEY_PROFILE))
                        if (videoProfile.contains("10", ignoreCase = true) ||
                            mime.equals("video/dolby-vision", ignoreCase = true)
                        ) {
                            bitDepth = 10
                        }
                    }
                    if (fmt.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                        colorStandard = formatColorStandard(fmt.getInteger(MediaFormat.KEY_COLOR_STANDARD))
                    }
                    if (fmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                        val transfer = fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
                        colorTransfer = formatColorTransfer(transfer)
                        hdrFormat = inferHdrFormat(mime, transfer, colorStandard)
                        if (hdrFormat != "SDR" && bitDepth == null) bitDepth = 10
                    } else if (mime.equals("video/dolby-vision", ignoreCase = true)) {
                        hdrFormat = "Dolby Vision"
                        bitDepth = 10
                    }
                    if (fmt.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
                        colorRange = when (fmt.getInteger(MediaFormat.KEY_COLOR_RANGE)) {
                            MediaFormat.COLOR_RANGE_FULL -> "Full"
                            MediaFormat.COLOR_RANGE_LIMITED -> "Limited"
                            else -> ""
                        }
                    }
                } else if (mime.startsWith("audio/") && audioCodec.isBlank()) {
                    audioCodec = friendlyCodecName(mime)
                    if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        audioChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        audioSampleRateHz = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        audioBitrateBps = fmt.getInteger(MediaFormat.KEY_BIT_RATE).toLong()
                    }
                    if (fmt.containsKey(MediaFormat.KEY_LANGUAGE)) {
                        audioLanguage = fmt.getString(MediaFormat.KEY_LANGUAGE).orEmpty()
                    }
                }
            }
        }
        runCatching { extractor.release() }

        // 2. MediaMetadataRetriever for container-level tags (bitrate, capture FPS, date, location, color)
        val retriever = MediaMetadataRetriever()
        runCatching {
            try {
                retriever.setDataSource(context, targetUri)
            } catch (e: SecurityException) {
                if (targetUri != uri) {
                    retriever.setDataSource(context, uri)
                } else {
                    throw e
                }
            }
            fun get(key: Int): String? =
                runCatching { retriever.extractMetadata(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

            if (durationMs == null) durationMs = get(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            if (width <= 0) width = get(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            if (height <= 0) height = get(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (bitrateBps == null) bitrateBps = get(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
            if (captureFrameRate == null) {
                captureFrameRate = get(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull()
            }
            if (rotationDegrees == null) {
                rotationDegrees = get(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
            }
            if (trackCount == null) {
                trackCount = get(MediaMetadataRetriever.METADATA_KEY_NUM_TRACKS)?.toIntOrNull()
            }
            containerFormat = get(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
            creationTimeIso = get(MediaMetadataRetriever.METADATA_KEY_DATE).orEmpty()

            get(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let { loc ->
                val parsed = parseIso6709(loc)
                if (parsed != null) {
                    isoLat = parsed.first
                    isoLon = parsed.second
                    isoAlt = parsed.third
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (colorStandard.isBlank()) {
                    get(MediaMetadataRetriever.METADATA_KEY_COLOR_STANDARD)?.toIntOrNull()?.let {
                        colorStandard = formatColorStandard(it)
                    }
                }
                if (colorTransfer.isBlank()) {
                    get(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()?.let {
                        colorTransfer = formatColorTransfer(it)
                        if (hdrFormat == "SDR") hdrFormat = inferHdrFormat(videoCodec, it, colorStandard)
                    }
                }
            }
        }
        runCatching { retriever.release() }

        // 3. Lightweight ISO-BMFF atom scan for QuickTime/Android camera make/model/software & ISO-6709 altitude
        runCatching {
            val inputStream = try {
                context.contentResolver.openInputStream(targetUri)
            } catch (e: SecurityException) {
                if (targetUri != uri) {
                    context.contentResolver.openInputStream(uri)
                } else {
                    throw e
                }
            }
            inputStream?.use { stream ->
                val header = readBounded(stream, 512 * 1024)
                val atomInfo = parseIsoBmffMetadataHints(header)
                if (atomInfo.make.isNotBlank()) qtMake = atomInfo.make
                if (atomInfo.model.isNotBlank()) qtModel = atomInfo.model
                if (atomInfo.software.isNotBlank()) qtSoftware = atomInfo.software
                if (isoLat == null && atomInfo.lat != null && atomInfo.lon != null) {
                    isoLat = atomInfo.lat
                    isoLon = atomInfo.lon
                    isoAlt = atomInfo.alt
                }
                if (containerFormat.isBlank() && atomInfo.majorBrand.isNotBlank()) {
                    containerFormat = atomInfo.majorBrand
                }
            }
        }

        return VideoStreamMetadata(
            videoCodec = videoCodec,
            videoProfile = videoProfile,
            width = width,
            height = height,
            frameRate = frameRate,
            captureFrameRate = captureFrameRate,
            bitrateBps = bitrateBps,
            hdrFormat = hdrFormat,
            colorStandard = colorStandard,
            colorTransfer = colorTransfer,
            colorRange = colorRange,
            bitDepth = bitDepth,
            rotationDegrees = rotationDegrees,
            audioCodec = audioCodec,
            audioChannels = audioChannels,
            audioSampleRateHz = audioSampleRateHz,
            audioBitrateBps = audioBitrateBps,
            audioLanguage = audioLanguage,
            containerFormat = containerFormat,
            trackCount = trackCount,
            durationMs = durationMs,
            quickTimeMake = qtMake,
            quickTimeModel = qtModel,
            quickTimeSoftware = qtSoftware,
            creationTimeIso = creationTimeIso,
            iso6709Latitude = isoLat,
            iso6709Longitude = isoLon,
            iso6709AltitudeMeters = isoAlt
        )
    }

    internal data class IsoBmffHints(
        val majorBrand: String = "",
        val make: String = "",
        val model: String = "",
        val software: String = "",
        val lat: Double? = null,
        val lon: Double? = null,
        val alt: Double? = null
    )

    internal fun parseIsoBmffMetadataHints(bytes: ByteArray): IsoBmffHints {
        if (bytes.size < 16) return IsoBmffHints()
        val isIso = bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
        if (!isIso) return IsoBmffHints()

        val majorBrand = String(bytes, 8, 4, StandardCharsets.ISO_8859_1).trim()
        val text = String(bytes, StandardCharsets.ISO_8859_1)

        var lat: Double? = null
        var lon: Double? = null
        var alt: Double? = null
        ISO_6709_PATTERN.find(text)?.let { match ->
            val p = parseIso6709(match.value)
            if (p != null) {
                lat = p.first; lon = p.second; alt = p.third
            }
        }

        val make = extractAtomStringAfterKey(text, "com.apple.quicktime.make")
            ?: extractAtomStringAfterKey(text, "com.android.manufacturer")
            ?: ""
        val model = extractAtomStringAfterKey(text, "com.apple.quicktime.model")
            ?: extractAtomStringAfterKey(text, "com.android.model")
            ?: ""
        val software = extractAtomStringAfterKey(text, "com.apple.quicktime.software")
            ?: extractAtomStringAfterKey(text, "com.android.version")
            ?: ""

        return IsoBmffHints(
            majorBrand = majorBrand,
            make = make,
            model = model,
            software = software,
            lat = lat,
            lon = lon,
            alt = alt
        )
    }

    private fun extractAtomStringAfterKey(latin1: String, key: String): String? {
        val idx = latin1.indexOf(key)
        if (idx < 0) return null
        val start = idx + key.length
        val windowEnd = minOf(latin1.length, start + 128)
        val sb = StringBuilder()
        var started = false
        for (i in start until windowEnd) {
            val ch = latin1[i]
            if (ch.code in 32..126) {
                if (!started && (ch == 'd' || ch == 'a' || ch == 't' || ch == 'm')) {
                    // Skip 'data' or 'mdta' box markers
                }
                started = true
                sb.append(ch)
            } else if (started && sb.length >= 2) {
                val candidate = sb.toString().trim()
                if (!candidate.equals("data", ignoreCase = true) &&
                    !candidate.equals("mdta", ignoreCase = true) &&
                    !candidate.startsWith("com.", ignoreCase = true)
                ) {
                    return candidate
                }
                sb.setLength(0)
                started = false
            } else {
                sb.setLength(0)
                started = false
            }
        }
        return sb.toString().trim().takeIf {
            it.length >= 2 && !it.equals("data", ignoreCase = true) && !it.startsWith("com.", ignoreCase = true)
        }
    }

    internal fun parseIso6709(raw: String): Triple<Double, Double, Double?>? {
        val match = ISO_6709_PATTERN.find(raw.trim()) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        val alt = match.groupValues.getOrNull(3)?.takeIf { it.isNotBlank() }?.toDoubleOrNull()
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (lat == 0.0 && lon == 0.0) return null
        return Triple(lat, lon, alt)
    }

    internal fun friendlyCodecName(mime: String): String = when (mime.lowercase(Locale.ROOT)) {
        "video/avc" -> "H.264 (AVC)"
        "video/hevc" -> "H.265 (HEVC)"
        "video/av01" -> "AV1"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/dolby-vision" -> "Dolby Vision"
        "video/mp4v-es" -> "MPEG-4"
        "audio/mp4a-latm" -> "AAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        "audio/mpeg" -> "MP3"
        "audio/raw" -> "PCM"
        else -> mime.substringAfter('/').uppercase(Locale.ROOT)
    }

    private fun formatCodecProfile(mime: String, profile: Int): String {
        val lower = mime.lowercase(Locale.ROOT)
        return when {
            lower == "video/hevc" -> when (profile) {
                1 -> "Main"
                2 -> "Main 10"
                4096 -> "Main 10 HDR10"
                8192 -> "Main 10 HDR10+"
                else -> "Profile $profile"
            }
            lower == "video/avc" -> when (profile) {
                1 -> "Baseline"
                2 -> "Main"
                8 -> "High"
                16 -> "High 10"
                else -> "Profile $profile"
            }
            lower == "video/av01" -> when (profile) {
                1 -> "Main 8-bit"
                2 -> "Main 10-bit"
                else -> "Profile $profile"
            }
            else -> "Profile $profile"
        }
    }

    private fun formatColorStandard(std: Int): String = when (std) {
        MediaFormat.COLOR_STANDARD_BT709 -> "BT.709"
        MediaFormat.COLOR_STANDARD_BT601_PAL -> "BT.601 PAL"
        MediaFormat.COLOR_STANDARD_BT601_NTSC -> "BT.601 NTSC"
        MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020"
        else -> ""
    }

    private fun formatColorTransfer(transfer: Int): String = when (transfer) {
        MediaFormat.COLOR_TRANSFER_LINEAR -> "Linear"
        MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"
        MediaFormat.COLOR_TRANSFER_ST2084 -> "PQ (ST.2084)"
        MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
        else -> ""
    }

    private fun inferHdrFormat(mimeOrCodec: String, transfer: Int, colorStandard: String): String {
        if (mimeOrCodec.contains("dolby", ignoreCase = true)) return "Dolby Vision"
        return when (transfer) {
            MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR10"
            MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
            else -> if (colorStandard == "BT.2020") "HDR (BT.2020)" else "SDR"
        }
    }

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }
}
