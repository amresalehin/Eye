package com.amresalehin.emregallery.search

import android.content.Context
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.people.data.FaceClusterStore
import java.util.Calendar
import java.util.Locale

/**
 * Evaluates structured power-search clauses and excluded terms against candidate media items,
 * delegating store loading to [StructuredQueryContextLoader], temporal/dimension matching to
 * [StructuredTemporalAndDimensionMatcher], and EXIF/video/metadata matching to
 * [StructuredExifAndMetadataMatcher].
 */
internal class StructuredQueryEvaluator(
    context: Context,
    paletteExtractor: BackgroundColorPaletteExtractor,
    faceStoreProvider: () -> FaceClusterStore,
    locationCacheProvider: () -> PhotoMapLocationCache,
    aiStoreProvider: () -> AiMetadataStore,
    exifCacheProvider: () -> ExifMetadataCache
) {
    private val contextLoader = StructuredQueryContextLoader(
        context = context,
        paletteExtractor = paletteExtractor,
        faceStoreProvider = faceStoreProvider,
        locationCacheProvider = locationCacheProvider,
        aiStoreProvider = aiStoreProvider,
        exifCacheProvider = exifCacheProvider
    )

    suspend fun applyStructuredQueryClauses(
        candidates: List<MediaItem>,
        parsed: ParsedSearchQuery,
        nowMillis: Long,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        existingAiAnalyses: Map<String, AiMediaAnalysis>,
        faceEngineId: String,
        includeHeavyEnrichment: Boolean = true,
        outColorOperatorScores: MutableMap<String, Float>? = null
    ): List<MediaItem> {
        if (candidates.isEmpty()) return emptyList()
        val clauses = parsed.filterClauses
        val excludedTerms = parsed.excludedTerms
        if (clauses.isEmpty() && excludedTerms.isEmpty()) return candidates

        val ctx = contextLoader.load(
            candidates = candidates,
            clauses = clauses,
            excludedTerms = excludedTerms,
            nowMillis = nowMillis,
            customAlbums = customAlbums,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap,
            favourites = favourites,
            existingAiAnalyses = existingAiAnalyses,
            faceEngineId = faceEngineId,
            includeHeavyEnrichment = includeHeavyEnrichment,
            outColorOperatorScores = outColorOperatorScores
        )

        val cal = Calendar.getInstance()

        return candidates.filter { item ->
            val timestamp = searchItemTimestamp(item)
            val hasTimestamp = timestamp > 0L
            if (hasTimestamp) {
                cal.timeInMillis = timestamp
            }
            val time = StructuredItemTime(
                timestamp = timestamp,
                hasTimestamp = hasTimestamp,
                year = if (hasTimestamp) cal.get(Calendar.YEAR) else -1,
                month = if (hasTimestamp) cal.get(Calendar.MONTH) + 1 else -1,
                day = if (hasTimestamp) cal.get(Calendar.DAY_OF_MONTH) else -1,
                dayOfWeek = if (hasTimestamp) cal.get(Calendar.DAY_OF_WEEK) else -1,
                hour = if (hasTimestamp) cal.get(Calendar.HOUR_OF_DAY) else -1
            )

            // 1. Evaluate all structured clauses (AND across clauses, OR across `|` alternatives)
            for (clause in clauses) {
                // Without ACCESS_MEDIA_LOCATION, leave candidates untouched for both `has:gps` and `-has:gps`
                if (!ctx.hasLocationPermission &&
                    clause.key == SearchOperatorKey.HAS &&
                    clause.alternatives.all {
                        val lower = it.trim().lowercase(Locale.ROOT)
                        lower == "gps" || lower == "location" || lower == "loc"
                    }
                ) {
                    continue
                }
                val matched = clause.alternatives.any { alt ->
                    matchesOperatorAlternative(item, clause.key, alt, time, ctx)
                }
                if (if (clause.negated) matched else !matched) {
                    return@filter false
                }
            }

            // 2. Evaluate negated free-text terms (e.g. `-receipt`)
            for (excluded in excludedTerms) {
                if (matchesExcludedTerm(item, excluded, ctx)) {
                    return@filter false
                }
            }

            true
        }
    }

    private fun matchesExcludedTerm(
        item: MediaItem,
        excluded: String,
        ctx: StructuredQueryContext
    ): Boolean {
        val matchesNameOrPath = FuzzySearchMatcher.matches(item.name, excluded) ||
            FuzzySearchMatcher.matches(item.relativePath, excluded)
        if (matchesNameOrPath) return true
        if (ctx.customTagsMap[item.uri]?.any { FuzzySearchMatcher.matches(it, excluded) } == true) return true
        if (ctx.customPeopleMap[item.uri]?.any { FuzzySearchMatcher.matches(it, excluded) } == true) return true
        if (ctx.customAlbums.any { item.uri in it.mediaUris && FuzzySearchMatcher.matches(it.name, excluded) }) return true
        val matchesPlace = (PlaceLocationResolver.getCachedPlace(item.uri)?.let {
            FuzzySearchMatcher.matches(it, excluded)
        } == true) || (ctx.customPlaceLocations[item.uri]?.point?.let { pt ->
            ctx.allCustomPlaces.any { cp ->
                FuzzySearchMatcher.matches(cp.name, excluded) && cp.contains(pt.latitude, pt.longitude)
            }
        } == true)
        if (matchesPlace) return true
        if (ctx.ocrQueryHitMap[excluded]?.contains(item.uri) == true) return true
        return ctx.aiQueryHitMap[excluded]?.contains(item.uri) == true
    }

    private fun matchesOperatorAlternative(
        item: MediaItem,
        key: SearchOperatorKey,
        alt: String,
        time: StructuredItemTime,
        ctx: StructuredQueryContext
    ): Boolean {
        val v = alt.trim()
        if (v.isEmpty()) return true
        val lower = v.lowercase(Locale.ROOT)

        StructuredTemporalAndDimensionMatcher.matches(item, key, v, lower, time, ctx)?.let { return it }
        StructuredExifAndMetadataMatcher.matches(item, key, v, lower, ctx)?.let { return it }

        return when (key) {
            SearchOperatorKey.TAG -> {
                val userTags = ctx.customTagsMap[item.uri].orEmpty()
                val aiTags = ctx.allAiAnalyses[item.uri]?.tags.orEmpty()
                userTags.any { FuzzySearchMatcher.matches(it, v) } ||
                    aiTags.any { FuzzySearchMatcher.matches(it, v) }
            }


            SearchOperatorKey.FOLDER -> {
                val path = item.relativePath.trim().trim('/')
                if (path.isBlank()) {
                    lower == "root" || lower == "internal"
                } else {
                    path.contains(v, ignoreCase = true) ||
                        path.split('/').any { segment -> FuzzySearchMatcher.matches(segment, v) }
                }
            }

            SearchOperatorKey.ALBUM -> {
                ctx.customAlbums.any { album ->
                    item.uri in album.mediaUris && FuzzySearchMatcher.matches(album.name, v)
                }
            }

            SearchOperatorKey.PERSON -> {
                val matchesManual = ctx.customPeopleMap[item.uri]?.any { FuzzySearchMatcher.matches(it, v) } == true
                if (matchesManual) return true
                ctx.personClusterUrisByName.any { (name, uris) ->
                    item.uri in uris && FuzzySearchMatcher.matches(name, v)
                }
            }

            SearchOperatorKey.FACES -> {
                val count = ctx.effectiveFaceCount(item.uri)
                when (lower) {
                    "none", "no" -> count == 0
                    "solo", "selfie", "one" -> count == 1
                    "couple", "pair", "two" -> count == 2
                    "group" -> count >= 3
                    "crowd" -> count >= 5
                    else -> {
                        val range = ctx.parsedNumericRanges[key to v] ?: return false
                        range.matches(count.toLong())
                    }
                }
            }

            SearchOperatorKey.PLACE -> {
                val point = ctx.cachedLocations[item.uri]?.point ?: ctx.customPlaceLocations[item.uri]?.point
                val matchingNamedCustomPlaces = ctx.allCustomPlaces.filter { cp ->
                    FuzzySearchMatcher.matches(cp.name, v)
                }
                if (matchingNamedCustomPlaces.isNotEmpty()) {
                    val pt = point ?: return false
                    return matchingNamedCustomPlaces.any { cp -> cp.contains(pt.latitude, pt.longitude) }
                }
                val place = PlaceLocationResolver.getCachedPlace(item.uri)
                    ?: point?.let { pt ->
                        PlaceLocationResolver.getCachedPlaceForPoint(pt.latitude, pt.longitude)?.also {
                            PlaceLocationResolver.bindCachedUriToPlace(item.uri, it)
                        }
                    }
                place != null && FuzzySearchMatcher.matches(place, v)
            }

            SearchOperatorKey.NOTE -> {
                val note = ctx.allNotesByUri[item.uri] ?: return false
                note.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(note, v)
            }

            SearchOperatorKey.COLOR -> {
                ctx.colorQueryHitMap[v]?.contains(item.uri) == true
            }

            SearchOperatorKey.COLLECTION -> {
                ctx.allAiAnalyses[item.uri]?.suggestedCollections?.any {
                    FuzzySearchMatcher.matches(it, v)
                } == true
            }

            SearchOperatorKey.TITLE -> {
                val aiTitle = ctx.allAiAnalyses[item.uri]?.title.orEmpty()
                aiTitle.isNotBlank() && FuzzySearchMatcher.matches(aiTitle, v)
            }

            SearchOperatorKey.DESC -> {
                val aiDesc = ctx.allAiAnalyses[item.uri]?.description.orEmpty()
                aiDesc.isNotBlank() && FuzzySearchMatcher.matches(aiDesc, v)
            }

            SearchOperatorKey.AIMODEL -> {
                val model = ctx.allAiAnalyses[item.uri]?.modelUsed.orEmpty()
                model.isNotBlank() && (model.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(model, v))
            }

            SearchOperatorKey.TEXT -> {
                ctx.ocrQueryHitMap[v]?.contains(item.uri) == true
            }

            SearchOperatorKey.AI -> {
                ctx.aiQueryHitMap[v]?.contains(item.uri) == true
            }

            SearchOperatorKey.NAME -> {
                item.name.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(item.name, v)
            }

            SearchOperatorKey.REGEX -> {
                val regex = ctx.compiledRegexMap[v] ?: return false
                regex.containsMatchIn(item.name) || regex.containsMatchIn(item.relativePath)
            }

            SearchOperatorKey.SOURCE -> SearchQueryParser.matchesSource(item, v)

            SearchOperatorKey.IS -> when (lower) {
                "fav", "favorite", "favorites", "favourite", "ctx.favourites", "starred" -> item.uri in ctx.favourites
                "solo", "selfie" -> ctx.effectiveFaceCount(item.uri) == 1
                "couple" -> ctx.effectiveFaceCount(item.uri) == 2
                "group" -> ctx.effectiveFaceCount(item.uri) >= 3
                "crowd" -> ctx.effectiveFaceCount(item.uri) >= 5
                "edited" -> SearchQueryParser.isEdited(item, ctx.exifByUri[item.uri]?.software.orEmpty())
                "burst" -> SearchQueryParser.isBurst(item)
                "motion", "live" -> SearchQueryParser.isMotionPhoto(item)
                "hdr" -> SearchQueryParser.isHdr(item)
                "raw" -> SearchQueryParser.isRawFormat(item)
                "rotated" -> ((item.orientationDegrees % 360) + 360) % 360 != 0
                "whatsapp", "camera", "downloaded", "downloads" -> SearchQueryParser.matchesSource(item, lower)
                else -> StructuredTemporalAndDimensionMatcher.matchesMediaTypeValue(item, lower)
            }

            SearchOperatorKey.HAS -> when (lower) {
                "gps", "location", "loc" -> {
                    if (!ctx.hasLocationPermission) true else ctx.cachedLocations[item.uri]?.point != null
                }
                "place" -> {
                    !PlaceLocationResolver.getCachedPlace(item.uri).isNullOrBlank() ||
                        (ctx.customPlaceLocations[item.uri]?.point?.let { pt ->
                            ctx.allCustomPlaces.any { cp -> cp.contains(pt.latitude, pt.longitude) }
                        } == true)
                }
                "text", "ocr" -> item.uri in ctx.ocrCachedUris
                "face", "faces", "person", "people" -> {
                    item.uri in ctx.mediaUrisWithFaces || ctx.customPeopleMap[item.uri]?.isNotEmpty() == true
                }
                "ai", "analyzed", "analysed" -> item.uri in ctx.allAiAnalyses
                "title" -> !ctx.allAiAnalyses[item.uri]?.title.isNullOrBlank()
                "tag", "tags" -> {
                    ctx.customTagsMap[item.uri]?.isNotEmpty() == true ||
                        ctx.allAiAnalyses[item.uri]?.tags?.isNotEmpty() == true
                }
                "album", "albums" -> item.uri in ctx.albumMemberUris
                "exif" -> ctx.exifByUri[item.uri]?.hasExif == true
                "camera" -> !ctx.exifByUri[item.uri]?.cameraDisplayName.isNullOrBlank()
                "lens" -> !ctx.exifByUri[item.uri]?.lens.isNullOrBlank()
                "flash" -> ctx.exifByUri[item.uri]?.flashFired == true
                "duration", "audio" -> item.isVideo && item.durationMillis > 0L
                "note", "notes" -> !ctx.allNotesByUri[item.uri].isNullOrBlank()
                "xmp" -> ctx.unifiedMetaByUri[item.uri]?.hasXmp == true
                "iptc" -> ctx.unifiedMetaByUri[item.uri]?.hasIptc == true
                "sidecar", "xmp-sidecar" -> ctx.unifiedMetaByUri[item.uri]?.hasSidecarXmp == true
                "takeout" -> ctx.unifiedMetaByUri[item.uri]?.hasTakeoutJson == true
                "c2pa", "credentials" -> ctx.unifiedMetaByUri[item.uri]?.c2pa?.present == true
                "hdr" -> ctx.unifiedMetaByUri[item.uri]?.video?.isHdr == true || ctx.unifiedMetaByUri[item.uri]?.computational?.isUltraHdr == true
                "makernote", "makernotes" -> ctx.unifiedMetaByUri[item.uri]?.hasMakerNotes == true
                "conflict", "conflicts" -> ctx.unifiedMetaByUri[item.uri]?.hasConflict == true
                "motion", "motionphoto" -> ctx.unifiedMetaByUri[item.uri]?.computational?.isMotionPhoto == true
                "ultrahdr" -> ctx.unifiedMetaByUri[item.uri]?.computational?.isUltraHdr == true
                else -> false
            }


            SearchOperatorKey.SORT, SearchOperatorKey.LIMIT -> true
            else -> false
        }
    }
}
