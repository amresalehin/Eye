package com.amresalehin.emregallery.search

import com.amresalehin.emregallery.core.catalog.MediaItem
import java.util.Locale

/**
 * Matches EXIF camera/exposure (`camera:`, `lens:`, `iso:`, `aperture:`, `shutter:`, `focal:`, `flash:`),
 * IPTC/XMP (`author:`, `rating:`, `keyword:`, `city:`, `country:`), video (`codec:`, `fps:`, `hdr:`, `bitrate:`),
 * and provenance (`altitude:`, `datesource:`, `metadata:`) structured clauses.
 */
internal object StructuredExifAndMetadataMatcher {

    fun matches(
        item: MediaItem,
        key: SearchOperatorKey,
        v: String,
        lower: String,
        ctx: StructuredQueryContext
    ): Boolean? = when (key) {
            SearchOperatorKey.CAMERA -> {
                val exif = ctx.exifByUri[item.uri] ?: return false
                val display = exif.cameraDisplayName
                display.isNotBlank() && (
                    display.contains(v, ignoreCase = true) ||
                        FuzzySearchMatcher.matches(display, v) ||
                        FuzzySearchMatcher.matches(exif.make, v) ||
                        FuzzySearchMatcher.matches(exif.model, v)
                    )
            }

            SearchOperatorKey.MAKE -> {
                val make = ctx.exifByUri[item.uri]?.make.orEmpty()
                make.isNotBlank() && (make.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(make, v))
            }

            SearchOperatorKey.MODEL -> {
                val model = ctx.exifByUri[item.uri]?.model.orEmpty()
                model.isNotBlank() && (model.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(model, v))
            }

            SearchOperatorKey.LENS -> {
                val lens = ctx.exifByUri[item.uri]?.lens.orEmpty()
                lens.isNotBlank() && (lens.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(lens, v))
            }

            SearchOperatorKey.ISO -> {
                val iso = ctx.exifByUri[item.uri]?.iso ?: return false
                when (lower) {
                    "low" -> iso <= 200
                    "medium" -> iso in 201..1599
                    "high" -> iso >= 1600
                    else -> {
                        val range = ctx.parsedNumericRanges[key to v] ?: return false
                        range.matches(iso.toLong())
                    }
                }
            }

            SearchOperatorKey.APERTURE -> {
                val ap = ctx.exifByUri[item.uri]?.aperture ?: return false
                when (lower) {
                    "wide", "fast", "bokeh" -> ap <= 2.2
                    "narrow", "sharp" -> ap >= 8.0
                    else -> {
                        val range = ctx.parsedDoubleRanges[key to v] ?: return false
                        range.matches(ap)
                    }
                }
            }

            SearchOperatorKey.SHUTTER -> {
                val sec = ctx.exifByUri[item.uri]?.shutterSeconds ?: return false
                when (lower) {
                    "fast" -> sec <= 1.0 / 500.0
                    "slow", "long" -> sec >= 0.5
                    else -> {
                        val range = ctx.parsedDoubleRanges[key to v] ?: return false
                        range.matches(sec)
                    }
                }
            }

            SearchOperatorKey.FOCAL -> {
                val exif = ctx.exifByUri[item.uri] ?: return false
                val fl = exif.focalLength35mm?.toDouble() ?: exif.focalLengthMm ?: return false
                when (lower) {
                    "ultrawide" -> fl <= 18.0
                    "wide" -> fl <= 28.0
                    "normal", "standard" -> fl in 35.0..60.0
                    "tele", "telephoto", "zoom" -> fl >= 70.0
                    else -> {
                        val range = ctx.parsedDoubleRanges[key to v] ?: return false
                        range.matches(fl)
                    }
                }
            }

            SearchOperatorKey.FLASH -> {
                val fired = ctx.exifByUri[item.uri]?.flashFired ?: return false
                when (lower) {
                    "on", "yes", "true", "fired", "1" -> fired
                    "off", "no", "false", "0" -> !fired
                    else -> false
                }
            }

            SearchOperatorKey.SOFTWARE -> {
                val sw = ctx.exifByUri[item.uri]?.software.orEmpty()
                sw.isNotBlank() && (sw.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(sw, v))
            }

            SearchOperatorKey.AUTHOR -> {
                val a = ctx.unifiedMetaByUri[item.uri]?.author.orEmpty()
                a.isNotBlank() && (a.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(a, v))
            }

            SearchOperatorKey.COPYRIGHT -> {
                val c = ctx.unifiedMetaByUri[item.uri]?.copyright.orEmpty()
                c.isNotBlank() && (c.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(c, v))
            }

            SearchOperatorKey.RATING -> {
                val r = ctx.unifiedMetaByUri[item.uri]?.rating ?: return false
                val range = SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { it.toLongOrNull() }
                    ?: return false
                range.matches(r.toLong())
            }

            SearchOperatorKey.LABEL -> {
                val lbl = ctx.unifiedMetaByUri[item.uri]?.label.orEmpty()
                lbl.isNotBlank() && lbl.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.KEYWORD -> {
                val kws = ctx.unifiedMetaByUri[item.uri]?.keywords ?: return false
                kws.any { it.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(it, v) }
            }

            SearchOperatorKey.CITY -> {
                val c = ctx.unifiedMetaByUri[item.uri]?.city.orEmpty()
                c.isNotBlank() && (c.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(c, v))
            }

            SearchOperatorKey.COUNTRY -> {
                val c = ctx.unifiedMetaByUri[item.uri]?.country.orEmpty()
                c.isNotBlank() && (c.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(c, v))
            }

            SearchOperatorKey.CODEC -> {
                val vc = ctx.unifiedMetaByUri[item.uri]?.video?.videoCodec.orEmpty()
                vc.isNotBlank() && vc.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.FPS -> {
                val fps = ctx.unifiedMetaByUri[item.uri]?.video?.frameRate
                    ?: ctx.unifiedMetaByUri[item.uri]?.video?.captureFrameRate
                    ?: return false
                val range = SearchQueryParser.parseDoubleRange(v) { it.removeSuffix("fps").toDoubleOrNull() }
                    ?: return false
                range.matches(fps)
            }

            SearchOperatorKey.HDR -> {
                val hdrFmt = ctx.unifiedMetaByUri[item.uri]?.video?.hdrFormat.orEmpty()
                val ultra = ctx.unifiedMetaByUri[item.uri]?.computational?.isUltraHdr == true
                when (lower) {
                    "yes", "true", "any" -> (hdrFmt.isNotBlank() && !hdrFmt.equals("SDR", ignoreCase = true)) || ultra
                    "no", "false", "sdr" -> (hdrFmt.isBlank() || hdrFmt.equals("SDR", ignoreCase = true)) && !ultra
                    "dovi", "dolby", "dolbyvision" -> hdrFmt.contains("dolby", ignoreCase = true)
                    else -> hdrFmt.contains(v, ignoreCase = true)
                }
            }

            SearchOperatorKey.BITRATE -> {
                val bps = ctx.unifiedMetaByUri[item.uri]?.video?.bitrateBps ?: return false
                val mbps = bps / 1_000_000.0
                val range = SearchQueryParser.parseDoubleRange(v) {
                    it.lowercase(Locale.ROOT).removeSuffix("mbps").removeSuffix("m").toDoubleOrNull()
                } ?: return false
                range.matches(mbps)
            }

            SearchOperatorKey.AUDIOCODEC -> {
                val ac = ctx.unifiedMetaByUri[item.uri]?.video?.audioCodec.orEmpty()
                ac.isNotBlank() && ac.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.ALTITUDE -> {
                val alt = ctx.unifiedMetaByUri[item.uri]?.altitudeMeters ?: return false
                val range = SearchQueryParser.parseDoubleRange(v) {
                    it.lowercase(Locale.ROOT).removeSuffix("m").toDoubleOrNull()
                } ?: return false
                range.matches(alt)
            }

            SearchOperatorKey.DATESOURCE -> {
                val src = ctx.unifiedMetaByUri[item.uri]?.captureDateSource ?: return false
                src.name.contains(v, ignoreCase = true) || src.displayName.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.METADATA -> {
                val m = ctx.unifiedMetaByUri[item.uri] ?: return false
                when (lower) {
                    "conflict", "conflicts" -> m.hasConflict
                    "c2pa" -> m.c2pa.present
                    "ai", "c2pa-ai" -> m.c2pa.aiGenerated
                    "sidecar", "xmp" -> m.hasSidecarXmp
                    "takeout" -> m.hasTakeoutJson
                    "hdr" -> m.video?.isHdr == true || m.computational.isUltraHdr
                    "motion" -> m.computational.isMotionPhoto
                    "ultrahdr" -> m.computational.isUltraHdr
                    "rawpair" -> m.computational.hasRawCompanion
                    else -> false
                }
            }


        else -> null
    }
}
