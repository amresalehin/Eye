package com.amresalehin.emregallery.studio.batchorganizer

import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

/**
 * Pure-Kotlin GPX parser & timestamp matcher for geotagging photos from `.gpx` tracks.
 * Supports `<trkpt>` and `<wpt>`, linear interpolation, timezone offset correction,
 * and gracefully handles missing `<ele>` (altitude) elements.
 */
object BatchGpxEngine {

    data class GpxPoint(
        val latitude: Double,
        val longitude: Double,
        val altitudeMeters: Double?,
        val epochMillis: Long
    )

    data class GpxMatchResult(
        val latitude: Double,
        val longitude: Double,
        val altitudeMeters: Double?,
        val timeDeltaSeconds: Long,
        val interpolated: Boolean
    )

    fun parseFile(gpxFile: File): List<GpxPoint> {
        if (!gpxFile.isFile || !gpxFile.canRead()) return emptyList()
        return gpxFile.inputStream().buffered().use { parseStream(it) }
    }

    fun parseXml(xmlText: String): List<GpxPoint> {
        if (xmlText.isBlank()) return emptyList()
        return xmlText.byteInputStream(Charsets.UTF_8).use { parseStream(it) }
    }

    fun parseStream(input: InputStream): List<GpxPoint> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val doc = runCatching { factory.newDocumentBuilder().parse(input) }.getOrNull() ?: return emptyList()
        val points = ArrayList<GpxPoint>()

        for (tagName in listOf("trkpt", "wpt", "rtept")) {
            val nodes = doc.getElementsByTagName(tagName)
            for (i in 0 until nodes.length) {
                val node = nodes.item(i) ?: continue
                val attrs = node.attributes ?: continue
                val lat = attrs.getNamedItem("lat")?.nodeValue?.trim()?.toDoubleOrNull() ?: continue
                val lon = attrs.getNamedItem("lon")?.nodeValue?.trim()?.toDoubleOrNull() ?: continue
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

                var ele: Double? = null
                var timeText: String? = null
                val children = node.childNodes
                for (c in 0 until children.length) {
                    val child = children.item(c) ?: continue
                    when (child.nodeName?.lowercase(Locale.ROOT)?.substringAfterLast(':')) {
                        "ele" -> ele = child.textContent?.trim()?.toDoubleOrNull()
                        "time" -> timeText = child.textContent?.trim()
                    }
                }
                val epoch = timeText?.let(::parseIso8601Millis) ?: continue
                points += GpxPoint(
                    latitude = lat,
                    longitude = lon,
                    altitudeMeters = ele,
                    epochMillis = epoch
                )
            }
        }
        return points.sortedBy { it.epochMillis }
    }

    fun matchTimestamp(
        points: List<GpxPoint>,
        photoEpochMillis: Long,
        maxTimeGapSeconds: Long = 1_800L,
        cameraTimezoneOffsetSeconds: Long = 0L,
        interpolate: Boolean = true
    ): GpxMatchResult? {
        if (points.isEmpty()) return null
        val targetMillis = photoEpochMillis + (cameraTimezoneOffsetSeconds * 1_000L)
        val maxGapMillis = maxTimeGapSeconds.coerceAtLeast(1L) * 1_000L

        val idx = points.binarySearch { it.epochMillis.compareTo(targetMillis) }
        if (idx >= 0) {
            val exact = points[idx]
            return GpxMatchResult(
                latitude = exact.latitude,
                longitude = exact.longitude,
                altitudeMeters = exact.altitudeMeters,
                timeDeltaSeconds = 0L,
                interpolated = false
            )
        }

        val insertionPoint = -idx - 1
        val prev = points.getOrNull(insertionPoint - 1)
        val next = points.getOrNull(insertionPoint)

        if (interpolate && prev != null && next != null) {
            val span = next.epochMillis - prev.epochMillis
            val gapPrev = abs(targetMillis - prev.epochMillis)
            val gapNext = abs(next.epochMillis - targetMillis)
            if (span > 0L && gapPrev <= maxGapMillis && gapNext <= maxGapMillis) {
                val ratio = (targetMillis - prev.epochMillis).toDouble() / span.toDouble()
                val lat = prev.latitude + (next.latitude - prev.latitude) * ratio
                val lon = interpolateLongitude(prev.longitude, next.longitude, ratio)
                val alt = if (prev.altitudeMeters != null && next.altitudeMeters != null) {
                    prev.altitudeMeters + (next.altitudeMeters - prev.altitudeMeters) * ratio
                } else {
                    prev.altitudeMeters ?: next.altitudeMeters
                }
                return GpxMatchResult(
                    latitude = lat,
                    longitude = lon,
                    altitudeMeters = alt,
                    timeDeltaSeconds = minOf(gapPrev, gapNext) / 1_000L,
                    interpolated = true
                )
            }
        }

        val nearest = listOfNotNull(prev, next).minByOrNull { abs(it.epochMillis - targetMillis) } ?: return null
        val gap = abs(nearest.epochMillis - targetMillis)
        if (gap > maxGapMillis) return null
        return GpxMatchResult(
            latitude = nearest.latitude,
            longitude = nearest.longitude,
            altitudeMeters = nearest.altitudeMeters,
            timeDeltaSeconds = gap / 1_000L,
            interpolated = false
        )
    }

    private fun interpolateLongitude(lon1: Double, lon2: Double, ratio: Double): Double {
        var delta = lon2 - lon1
        if (delta > 180.0) delta -= 360.0
        if (delta < -180.0) delta += 360.0
        var result = lon1 + delta * ratio
        if (result > 180.0) result -= 360.0
        if (result < -180.0) result += 360.0
        return result
    }

    internal fun parseIso8601Millis(raw: String): Long? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        // Normalize trailing 'Z' to "+0000" and "+HH:MM" to "+HHMM" for SimpleDateFormat compatibility
        val normalized = cleaned
            .replace(Regex("Z$", RegexOption.IGNORE_CASE), "+0000")
            .replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
            // Clamp fractional seconds to 3 digits if >3 digits (e.g. microseconds)
            .replace(Regex("\\.(\\d{3})\\d+"), ".$1")

        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ssZ",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(normalized)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
