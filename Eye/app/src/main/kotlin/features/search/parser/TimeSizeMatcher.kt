package com.amresalehin.emregallery.search

import com.amresalehin.emregallery.core.catalog.MediaItem
import java.util.Locale

/**
 * Matches structured temporal (`year:`, `month:`, `date:`, `season:`, `age:`, etc.)
 * and file/dimension (`type:`, `ext:`, `size:`, `duration:`, `width:`, `ratio:`, `mp:`) clauses.
 */
internal object StructuredTemporalAndDimensionMatcher {

    fun matches(
        item: MediaItem,
        key: SearchOperatorKey,
        v: String,
        lower: String,
        time: StructuredItemTime,
        ctx: StructuredQueryContext
    ): Boolean? = when (key) {
            SearchOperatorKey.YEAR -> {
                if (!time.hasTimestamp) return false
                val range = ctx.parsedNumericRanges[key to v] ?: return false
                range.matches(time.year.toLong())
            }

            SearchOperatorKey.MONTH -> {
                if (!time.hasTimestamp) return false
                val range = ctx.parsedNumericRanges[key to v] ?: return false
                range.matches(time.month.toLong())
            }

            SearchOperatorKey.DAY -> {
                if (!time.hasTimestamp) return false
                val weekdays = ctx.parsedWeekdays[v]
                if (weekdays != null) {
                    time.dayOfWeek in weekdays
                } else {
                    val range = ctx.parsedNumericRanges[key to v] ?: return false
                    range.matches(time.day.toLong())
                }
            }

            SearchOperatorKey.DATE -> {
                if (!time.hasTimestamp) return false
                val range = ctx.parsedDateRanges[v] ?: return false
                time.timestamp in range
            }

            SearchOperatorKey.BEFORE -> {
                if (!time.hasTimestamp) return false
                val cutoff = ctx.parsedBeforeCutoffs[v] ?: return false
                time.timestamp < cutoff
            }

            SearchOperatorKey.AFTER -> {
                if (!time.hasTimestamp) return false
                val cutoff = ctx.parsedAfterCutoffs[v] ?: return false
                time.timestamp > cutoff
            }

            SearchOperatorKey.TIME -> {
                if (!time.hasTimestamp || time.hour !in 0..23) return false
                SearchQueryParser.matchesTimeOfDay(time.hour, v)
            }

            SearchOperatorKey.SEASON -> {
                if (!time.hasTimestamp || time.month !in 1..12) return false
                SearchQueryParser.matchesSeason(time.month, v)
            }

            SearchOperatorKey.QUARTER -> {
                if (!time.hasTimestamp || time.month !in 1..12) return false
                val q = ctx.parsedQuarters[v] ?: return false
                val itemQuarter = ((time.month - 1) / 3) + 1
                itemQuarter == q
            }

            SearchOperatorKey.ADDED -> {
                val addedMillis = item.dateAddedSeconds * 1000L
                if (addedMillis <= 0L) return false
                val range = ctx.parsedDateRanges[v] ?: return false
                addedMillis in range
            }

            SearchOperatorKey.MODIFIED -> {
                val modMillis = item.dateModifiedSeconds * 1000L
                if (modMillis <= 0L) return false
                val range = ctx.parsedDateRanges[v] ?: return false
                modMillis in range
            }

            SearchOperatorKey.AGE -> {
                if (!time.hasTimestamp) return false
                val ageMillis = (ctx.nowMillis - time.timestamp).coerceAtLeast(0L)
                val range = ctx.parsedNumericRanges[key to v] ?: return false
                range.matches(ageMillis)
            }


            SearchOperatorKey.TYPE -> matchesMediaTypeValue(item, lower)

            SearchOperatorKey.EXT -> {
                val cleanExt = lower.removePrefix(".")
                val itemExt = SearchQueryParser.extractExtension(item)
                val mime = item.mimeType?.lowercase(Locale.ROOT).orEmpty()
                when (cleanExt) {
                    "jpg", "jpeg" -> itemExt == "jpg" || itemExt == "jpeg" || mime == "image/jpeg"
                    "raw" -> SearchQueryParser.isRawFormat(item)
                    else -> itemExt == cleanExt || mime.contains(cleanExt)
                }
            }


            SearchOperatorKey.SIZE -> {
                when (lower) {
                    "large", "big" -> item.sizeBytes >= 5L * 1024L * 1024L
                    "medium" -> item.sizeBytes in (500L * 1024L)..(5L * 1024L * 1024L)
                    "small", "tiny" -> item.sizeBytes in 1L until (500L * 1024L)
                    else -> {
                        val range = ctx.parsedNumericRanges[key to v] ?: return false
                        range.matches(item.sizeBytes)
                    }
                }
            }

            SearchOperatorKey.DURATION -> {
                if (!item.isVideo) return false
                when (lower) {
                    "short" -> item.durationMillis in 1L..15_000L
                    "medium" -> item.durationMillis in 15_001L..60_000L
                    "long" -> item.durationMillis >= 60_000L
                    else -> {
                        val range = ctx.parsedNumericRanges[key to v] ?: return false
                        range.matches(item.durationMillis)
                    }
                }
            }

            SearchOperatorKey.WIDTH -> {
                val (w, _) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0) return false
                val range = ctx.parsedNumericRanges[key to v] ?: return false
                range.matches(w.toLong())
            }

            SearchOperatorKey.HEIGHT -> {
                val (_, h) = SearchQueryParser.effectiveDimensions(item)
                if (h <= 0) return false
                val range = ctx.parsedNumericRanges[key to v] ?: return false
                range.matches(h.toLong())
            }

            SearchOperatorKey.ORIENTATION -> when (lower) {
                "portrait", "vertical" -> SearchQueryParser.isPortrait(item)
                "landscape", "horizontal" -> SearchQueryParser.isLandscape(item)
                "square" -> SearchQueryParser.isSquare(item)
                "panorama", "pano" -> SearchQueryParser.isPanorama(item)
                else -> false
            }

            SearchOperatorKey.RATIO -> {
                val (w, h) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0 || h <= 0) return false
                val actual = w.toDouble() / h.toDouble()
                when (lower) {
                    "square" -> actual in 0.96..1.04
                    "widescreen", "wide" -> actual in 1.70..1.85
                    "story", "reel", "reels" -> actual in 0.53..0.59
                    "cinema", "cinematic", "ultrawide" -> actual >= 2.0
                    "tall" -> actual <= 0.65
                    else -> {
                        val range = ctx.parsedDoubleRanges[key to v] ?: return false
                        range.matches(actual)
                    }
                }
            }

            SearchOperatorKey.RESOLUTION -> {
                val (w, h) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0 || h <= 0) return false
                val longSide = maxOf(w, h)
                val shortSide = minOf(w, h)
                when (lower) {
                    "4k", "uhd", "2160p" -> longSide >= 3840 && shortSide >= 2160
                    "2k", "1440p", "qhd" -> longSide >= 2560 && shortSide >= 1440
                    "hd", "fhd", "1080p" -> longSide >= 1920 && shortSide >= 1080
                    "720p" -> longSide >= 1280 && shortSide >= 720
                    "sd" -> shortSide < 720
                    else -> false
                }
            }

            SearchOperatorKey.MP -> {
                val (w, h) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0 || h <= 0) return false
                val itemDeciMp = (w.toLong() * h.toLong()) / 100_000L
                val range = ctx.parsedNumericRanges[key to v] ?: return false
                range.matches(itemDeciMp)
            }


        else -> null
    }

    fun matchesMediaTypeValue(item: MediaItem, lower: String): Boolean = when (lower) {
        "photo", "photos", "image", "images", "img", "pic", "pics", "picture", "pictures" ->
            !item.isVideo && !isSearchGif(item)
        "video", "videos", "vid", "vids", "movie", "clip" -> item.isVideo
        "gif", "gifs", "animated" -> isSearchGif(item)
        "screenshot", "screenshots", "ss" -> SearchQueryParser.isScreenshot(item)
        "portrait", "vertical" -> SearchQueryParser.isPortrait(item)
        "landscape", "horizontal" -> SearchQueryParser.isLandscape(item)
        "square" -> SearchQueryParser.isSquare(item)
        "panorama", "pano" -> SearchQueryParser.isPanorama(item)
        else -> false
    }
}
