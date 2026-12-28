package com.amresalehin.emregallery.search

import android.content.Context
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.people.data.PersonSummary
import java.util.Calendar
import java.util.Locale
import java.io.File
import java.util.Date

/**
 * Generates contextual power-search operator key and value autocomplete suggestions.
 */
internal class SearchOperatorSuggestionProvider(
    private val context: Context,
    private val snapshotCache: LibrarySnapshotCache,
    private val exifCacheProvider: () -> ExifMetadataCache
) {
    private val exifCache get() = exifCacheProvider()

    fun buildOperatorKeySuggestions(
        completion: OperatorCompletionContext
    ): List<SearchSuggestion> {
        val lower = completion.rawKey.lowercase(Locale.ROOT)
        val negPrefix = if (completion.negated) "-" else ""
        val hints = listOf(
            Triple(SearchOperatorKey.YEAR, "year:", "Filter by year (e.g. year:2026)"),
            Triple(SearchOperatorKey.MONTH, "month:", "Filter by month (e.g. month:mar)"),
            Triple(SearchOperatorKey.TAG, "tag:", "Filter by tag (e.g. tag:book)"),
            Triple(SearchOperatorKey.TYPE, "type:", "photo, video, gif, screenshot, portrait"),
            Triple(SearchOperatorKey.DATE, "date:", "today, last30d, 2026-03, 2026-03-15"),
            Triple(SearchOperatorKey.TIME, "time:", "morning, evening, night, golden, 9..17"),
            Triple(SearchOperatorKey.SEASON, "season:", "spring, summer, monsoon, autumn, winter"),
            Triple(SearchOperatorKey.QUARTER, "quarter:", "q1, q2, q3, q4"),
            Triple(SearchOperatorKey.BEFORE, "before:", "Items before a date (e.g. before:2026-06)"),
            Triple(SearchOperatorKey.AFTER, "after:", "Items after a date (e.g. after:2026-01)"),
            Triple(SearchOperatorKey.ADDED, "added:", "When added to device (e.g. added:last7d)"),
            Triple(SearchOperatorKey.MODIFIED, "modified:", "When last modified (e.g. modified:today)"),
            Triple(SearchOperatorKey.AGE, "age:", "How old (e.g. age:<7d, age:>1y)"),
            Triple(SearchOperatorKey.FOLDER, "folder:", "Device folder (e.g. folder:Camera)"),
            Triple(SearchOperatorKey.SOURCE, "source:", "camera, whatsapp, instagram, screenshots"),
            Triple(SearchOperatorKey.ALBUM, "album:", "Filter by custom album"),
            Triple(SearchOperatorKey.PERSON, "person:", "Filter by person name"),
            Triple(SearchOperatorKey.FACES, "faces:", "Face count (0, 1, >=2, solo, group)"),
            Triple(SearchOperatorKey.PLACE, "place:", "Filter by location / city"),
            Triple(SearchOperatorKey.COLOR, "color:", "Dominant color (red, blue, green, black, white)"),
            Triple(SearchOperatorKey.EXT, "ext:", "File format (jpg, png, mp4, gif, raw)"),
            Triple(SearchOperatorKey.RATIO, "ratio:", "Aspect ratio (16:9, 4:3, 9:16, 1:1, cinema)"),
            Triple(SearchOperatorKey.CAMERA, "camera:", "EXIF camera make/model (e.g. camera:pixel)"),
            Triple(SearchOperatorKey.MAKE, "make:", "Camera brand (e.g. make:sony)"),
            Triple(SearchOperatorKey.MODEL, "model:", "Camera model"),
            Triple(SearchOperatorKey.LENS, "lens:", "EXIF lens model (e.g. lens:50mm)"),
            Triple(SearchOperatorKey.ISO, "iso:", "EXIF ISO (e.g. iso:>800, iso:low)"),
            Triple(SearchOperatorKey.APERTURE, "aperture:", "EXIF f-stop (e.g. aperture:<=2.0)"),
            Triple(SearchOperatorKey.SHUTTER, "shutter:", "EXIF shutter speed (e.g. shutter:<1/500)"),
            Triple(SearchOperatorKey.FOCAL, "focal:", "EXIF focal length (e.g. focal:>=50mm)"),
            Triple(SearchOperatorKey.FLASH, "flash:", "Flash fired (flash:on or flash:off)"),
            Triple(SearchOperatorKey.SOFTWARE, "software:", "Editing app (lightroom, snapseed)"),
            Triple(SearchOperatorKey.AUTHOR, "author:", "Creator / photographer (IPTC/XMP)"),
            Triple(SearchOperatorKey.COPYRIGHT, "copyright:", "Copyright notice (EXIF/IPTC/XMP)"),
            Triple(SearchOperatorKey.RATING, "rating:", "Star rating (e.g. rating:>=4)"),
            Triple(SearchOperatorKey.LABEL, "label:", "XMP color label (red, green, approved)"),
            Triple(SearchOperatorKey.KEYWORD, "keyword:", "IPTC/XMP keyword"),
            Triple(SearchOperatorKey.CODEC, "codec:", "Video codec (hevc, av1, h264, vp9)"),
            Triple(SearchOperatorKey.FPS, "fps:", "Video frame rate (e.g. fps:>=60)"),
            Triple(SearchOperatorKey.HDR, "hdr:", "HDR format (hdr10, hlg, dovi, yes)"),
            Triple(SearchOperatorKey.ALTITUDE, "altitude:", "GPS altitude in meters (e.g. altitude:>1000m)"),
            Triple(SearchOperatorKey.DATESOURCE, "datesource:", "Date provenance (exif, xmp, takeout, mediastore)"),
            Triple(SearchOperatorKey.METADATA, "metadata:", "conflict, c2pa, sidecar, hdr, motion, ultrahdr"),
            Triple(SearchOperatorKey.IS, "is:", "favorite, screenshot, edited, hdr, solo, group"),
            Triple(SearchOperatorKey.HAS, "has:", "text, face, location, ai, exif, flash"),
            Triple(SearchOperatorKey.TEXT, "text:", "Search text inside images (OCR)"),
            Triple(SearchOperatorKey.TITLE, "title:", "Search AI-generated titles"),
            Triple(SearchOperatorKey.DESC, "desc:", "Search AI-generated descriptions"),
            Triple(SearchOperatorKey.REGEX, "regex:", "Regex match on filename/path"),
            Triple(SearchOperatorKey.SIZE, "size:", "File size (e.g. size:>5mb, size:<500kb)"),
            Triple(SearchOperatorKey.DURATION, "duration:", "Video length (e.g. duration:>30s)"),
            Triple(SearchOperatorKey.SORT, "sort:", "newest, oldest, largest, longest, pixels"),
            Triple(SearchOperatorKey.LIMIT, "limit:", "Cap result count (e.g. limit:20)"),
            Triple(SearchOperatorKey.DAY, "day:", "Day of month or weekday (e.g. day:weekend)")
        )
        return hints.filter { (op, _, _) ->
            op.primaryName.startsWith(lower) || op.aliases.any { it.startsWith(lower) }
        }.take(4).map { (op, token, desc) ->
            val target = "${completion.prefixBeforeClause}$negPrefix$token"
            SearchSuggestion(
                id = "op_key_${op.primaryName}",
                type = SuggestionType.OPERATOR,
                title = "$negPrefix$token",
                subtitle = desc,
                targetQuery = target
            )
        }
    }

    fun buildOperatorSuggestions(
        completion: OperatorCompletionContext,
        media: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        personSummaries: List<PersonSummary>
    ): List<SearchSuggestion> {
        val op = completion.canonicalKey ?: return emptyList()
        val partial = completion.partialValue.orEmpty().trim()
        val partialLower = partial.lowercase(Locale.ROOT)
        val negPrefix = if (completion.negated) "-" else ""
        val keyPrefix = "$negPrefix${completion.rawKey}:"
        val nonTrash = snapshotCache.getOrBuild(media).nonTrashMedia

        fun makeQuery(value: String): String {
            val formattedVal = if (value.contains(' ') || value.contains(',')) "\"$value\"" else value
            return "${completion.prefixBeforeClause}$keyPrefix$formattedVal"
        }

        val results = mutableListOf<SearchSuggestion>()

        fun addStaticOptions(prefixId: String, options: List<Pair<String, String>>) {
            options.filter { (v, _) -> partialLower.isEmpty() || v.startsWith(partialLower) }
                .take(6)
                .forEach { (v, desc) ->
                    results.add(
                        SearchSuggestion(
                            id = "${prefixId}_$v",
                            type = SuggestionType.OPERATOR,
                            title = "$keyPrefix$v",
                            subtitle = desc,
                            targetQuery = makeQuery(v)
                        )
                    )
                }
        }

        when (op) {
            SearchOperatorKey.YEAR -> {
                val cal = Calendar.getInstance()
                val yearCounts = mutableMapOf<Int, Int>()
                for (item in nonTrash) {
                    val ts = searchItemTimestamp(item)
                    if (ts > 0L) {
                        cal.timeInMillis = ts
                        val y = cal.get(Calendar.YEAR)
                        yearCounts[y] = (yearCounts[y] ?: 0) + 1
                    }
                }
                yearCounts.entries
                    .sortedByDescending { it.key }
                    .filter { (y, _) -> partialLower.isEmpty() || y.toString().startsWith(partialLower) }
                    .take(6)
                    .forEach { (y, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_year_$y",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$y",
                                subtitle = "$count items in $y",
                                targetQuery = makeQuery(y.toString())
                            )
                        )
                    }
            }

            SearchOperatorKey.MONTH -> {
                val cal = Calendar.getInstance()
                val monthCounts = IntArray(13)
                for (item in nonTrash) {
                    val ts = searchItemTimestamp(item)
                    if (ts > 0L) {
                        cal.timeInMillis = ts
                        val m = cal.get(Calendar.MONTH) + 1
                        if (m in 1..12) monthCounts[m]++
                    }
                }
                (1..12).filter { m ->
                    val shortName = SearchQueryParser.monthShortName(m).lowercase(Locale.ROOT)
                    val fullName = SearchQueryParser.monthFullName(m).lowercase(Locale.ROOT)
                    partialLower.isEmpty() ||
                        shortName.startsWith(partialLower) ||
                        fullName.startsWith(partialLower) ||
                        m.toString().startsWith(partialLower)
                }.sortedByDescending { monthCounts[it] > 0 }.take(6).forEach { m ->
                    val shortLower = SearchQueryParser.monthShortName(m).lowercase(Locale.ROOT)
                    val full = SearchQueryParser.monthFullName(m)
                    val count = monthCounts[m]
                    results.add(
                        SearchSuggestion(
                            id = "op_month_$m",
                            type = SuggestionType.OPERATOR,
                            title = "$keyPrefix$shortLower",
                            subtitle = if (count > 0) "$full · $count items" else full,
                            targetQuery = makeQuery(shortLower)
                        )
                    )
                }
            }

            SearchOperatorKey.TAG -> {
                val tagCounts = mutableMapOf<String, Int>()
                for (item in nonTrash) {
                    customTagsMap[item.uri]?.forEach { t ->
                        if (t.isNotBlank()) tagCounts[t] = (tagCounts[t] ?: 0) + 1
                    }
                }
                tagCounts.entries
                    .filter { (t, _) -> partialLower.isEmpty() || FuzzySearchMatcher.matches(t, partial) }
                    .sortedByDescending { it.value }
                    .take(6)
                    .forEach { (tag, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_tag_$tag",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$tag",
                                subtitle = "$count items · Tag",
                                targetQuery = makeQuery(tag)
                            )
                        )
                    }
            }

            SearchOperatorKey.FOLDER -> {
                val folderCounts = nonTrash
                    .groupBy { it.relativePath.trim().trim('/') }
                    .filter { it.key.isNotBlank() }
                folderCounts.entries
                    .filter { (path, _) ->
                        val leaf = path.substringAfterLast('/')
                        partialLower.isEmpty() ||
                            path.contains(partial, ignoreCase = true) ||
                            FuzzySearchMatcher.matches(leaf, partial)
                    }
                    .sortedByDescending { it.value.size }
                    .take(6)
                    .forEach { (path, items) ->
                        val leaf = path.substringAfterLast('/')
                        results.add(
                            SearchSuggestion(
                                id = "op_folder_$path",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$leaf",
                                subtitle = "${items.size} items · $path",
                                targetQuery = makeQuery(leaf)
                            )
                        )
                    }
            }

            SearchOperatorKey.ALBUM -> {
                customAlbums
                    .filter { it.mediaUris.isNotEmpty() }
                    .filter { partialLower.isEmpty() || FuzzySearchMatcher.matches(it.name, partial) }
                    .take(6)
                    .forEach { album ->
                        results.add(
                            SearchSuggestion(
                                id = "op_album_${album.id}",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix${album.name}",
                                subtitle = "${album.mediaUris.size} items · Album",
                                targetQuery = makeQuery(album.name)
                            )
                        )
                    }
            }

            SearchOperatorKey.PERSON -> {
                val names = LinkedHashSet<String>()
                personSummaries.filter { it.isNamed && it.displayName.isNotBlank() }.forEach { names.add(it.displayName) }
                customPeopleMap.values.forEach { set -> set.filter { it.isNotBlank() }.forEach { names.add(it) } }
                names
                    .filter { partialLower.isEmpty() || FuzzySearchMatcher.matches(it, partial) }
                    .take(6)
                    .forEach { name ->
                        results.add(
                            SearchSuggestion(
                                id = "op_person_$name",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$name",
                                subtitle = "Person",
                                targetQuery = makeQuery(name)
                            )
                        )
                    }
            }

            SearchOperatorKey.PLACE -> {
                PlaceLocationResolver.hydrateFromDisk(context)
                val knownPlaces = PlaceLocationResolver.getAllKnownPlaceNames(context)
                knownPlaces
                    .filter { partialLower.isEmpty() || FuzzySearchMatcher.matches(it, partial) }
                    .take(6)
                    .forEach { placeName ->
                        results.add(
                            SearchSuggestion(
                                id = "op_place_$placeName",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$placeName",
                                subtitle = "Place",
                                targetQuery = makeQuery(placeName)
                            )
                        )
                    }
            }

            SearchOperatorKey.EXT -> {
                val extCounts = mutableMapOf<String, Int>()
                for (item in nonTrash) {
                    val ext = SearchQueryParser.extractExtension(item)
                    if (ext.isNotBlank()) extCounts[ext] = (extCounts[ext] ?: 0) + 1
                }
                extCounts.entries
                    .filter { (ext, _) -> partialLower.isEmpty() || ext.startsWith(partialLower) }
                    .sortedByDescending { it.value }
                    .take(6)
                    .forEach { (ext, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_ext_$ext",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$ext",
                                subtitle = "$count items",
                                targetQuery = makeQuery(ext)
                            )
                        )
                    }
            }

            SearchOperatorKey.CAMERA, SearchOperatorKey.MAKE, SearchOperatorKey.MODEL,
            SearchOperatorKey.LENS, SearchOperatorKey.SOFTWARE -> {
                val cached = runCatching { exifCache.loadAll() }.getOrDefault(emptyMap())
                val counts = mutableMapOf<String, Int>()
                for (entry in cached.values) {
                    val value = when (op) {
                        SearchOperatorKey.CAMERA -> entry.cameraDisplayName
                        SearchOperatorKey.MAKE -> entry.make
                        SearchOperatorKey.MODEL -> entry.model
                        SearchOperatorKey.LENS -> entry.lens
                        SearchOperatorKey.SOFTWARE -> entry.software
                        else -> ""
                    }
                    if (value.isNotBlank()) counts[value] = (counts[value] ?: 0) + 1
                }
                counts.entries
                    .filter { (v, _) -> partialLower.isEmpty() || v.contains(partial, ignoreCase = true) || FuzzySearchMatcher.matches(v, partial) }
                    .sortedByDescending { it.value }
                    .take(6)
                    .forEach { (v, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_${op.primaryName}_$v",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$v",
                                subtitle = "$count cached photos",
                                targetQuery = makeQuery(v)
                            )
                        )
                    }
            }

            SearchOperatorKey.COLOR -> {
                MediaColorPaletteStore.NAMED_COLORS
                    .filter {
                        partialLower.isEmpty() ||
                            it.key.startsWith(partialLower) ||
                            it.label.lowercase(Locale.ROOT).startsWith(partialLower)
                    }
                    .take(6)
                    .forEach { color ->
                        results.add(
                            SearchSuggestion(
                                id = "op_color_${color.key}",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix${color.key}",
                                subtitle = "${color.label} dominant color",
                                targetQuery = makeQuery(color.key)
                            )
                        )
                    }
            }

            SearchOperatorKey.TYPE -> addStaticOptions(
                "op_type",
                listOf(
                    "photo" to "Photos only",
                    "video" to "Videos only",
                    "gif" to "Animated GIFs",
                    "screenshot" to "Screenshots",
                    "portrait" to "Vertical / portrait items",
                    "landscape" to "Horizontal / landscape items"
                )
            )

            SearchOperatorKey.IS -> addStaticOptions(
                "op_is",
                listOf(
                    "favorite" to "Starred / favorite items",
                    "screenshot" to "Screenshots",
                    "edited" to "Edited photos (Lightroom, Snapseed, etc.)",
                    "solo" to "Single-person photos",
                    "group" to "Group photos (3+ faces)",
                    "hdr" to "HDR photos"
                )
            )

            SearchOperatorKey.HAS -> addStaticOptions(
                "op_has",
                listOf(
                    "text" to "Images with extracted OCR text",
                    "face" to "Photos containing detected faces",
                    "location" to "Items with GPS coordinates",
                    "ai" to "AI Vision analyzed items",
                    "exif" to "Photos with camera EXIF data",
                    "flash" to "Photos taken with flash"
                )
            )

            SearchOperatorKey.DATE, SearchOperatorKey.ADDED, SearchOperatorKey.MODIFIED -> addStaticOptions(
                "op_${op.primaryName}",
                listOf(
                    "today" to "Today",
                    "yesterday" to "Yesterday",
                    "thisweek" to "This week",
                    "thismonth" to "This month",
                    "last30d" to "Last 30 days",
                    "thisyear" to "This year"
                )
            )

            SearchOperatorKey.TIME -> addStaticOptions(
                "op_time",
                listOf(
                    "morning" to "5:00 AM – 11:59 AM",
                    "afternoon" to "12:00 PM – 5:59 PM",
                    "golden" to "Golden hour (sunrise & sunset)",
                    "evening" to "5:00 PM – 9:59 PM",
                    "night" to "9:00 PM – 4:59 AM",
                    "noon" to "11:00 AM – 2:59 PM"
                )
            )

            SearchOperatorKey.SEASON -> addStaticOptions(
                "op_season",
                listOf(
                    "spring" to "March – May",
                    "summer" to "June – August",
                    "monsoon" to "June – September",
                    "autumn" to "September – November",
                    "winter" to "December – February"
                )
            )

            SearchOperatorKey.QUARTER -> addStaticOptions(
                "op_quarter",
                listOf(
                    "q1" to "Jan – Mar",
                    "q2" to "Apr – Jun",
                    "q3" to "Jul – Sep",
                    "q4" to "Oct – Dec"
                )
            )

            SearchOperatorKey.RATIO -> addStaticOptions(
                "op_ratio",
                listOf(
                    "16:9" to "Widescreen (16:9)",
                    "9:16" to "Vertical story / reel (9:16)",
                    "4:3" to "Classic camera (4:3)",
                    "3:4" to "Vertical camera (3:4)",
                    "1:1" to "Square (1:1)",
                    "cinema" to "Ultrawide / cinematic (2:1+)"
                )
            )

            SearchOperatorKey.SOURCE -> addStaticOptions(
                "op_source",
                listOf(
                    "camera" to "Camera photos & videos",
                    "whatsapp" to "WhatsApp media",
                    "screenshots" to "Screenshots",
                    "downloads" to "Downloaded files",
                    "instagram" to "Instagram media",
                    "telegram" to "Telegram media"
                )
            )

            SearchOperatorKey.FACES -> addStaticOptions(
                "op_faces",
                listOf(
                    "solo" to "Exactly 1 face",
                    "couple" to "Exactly 2 faces",
                    "group" to "3 or more faces",
                    "crowd" to "5 or more faces",
                    "0" to "No faces detected",
                    ">=2" to "2 or more faces"
                )
            )

            SearchOperatorKey.ISO -> addStaticOptions(
                "op_iso",
                listOf(
                    "low" to "Low ISO (<= 200)",
                    "high" to "High ISO (>= 1600)",
                    ">800" to "ISO above 800",
                    "<=200" to "ISO 200 or lower"
                )
            )

            SearchOperatorKey.APERTURE -> addStaticOptions(
                "op_aperture",
                listOf(
                    "wide" to "Wide aperture (f/2.2 or wider)",
                    "<=2.0" to "f/2.0 or wider",
                    "<=2.8" to "f/2.8 or wider",
                    ">=8" to "f/8 or narrower"
                )
            )

            SearchOperatorKey.SHUTTER -> addStaticOptions(
                "op_shutter",
                listOf(
                    "fast" to "Fast shutter (<= 1/500s)",
                    "long" to "Long exposure (>= 0.5s)",
                    "<1/500" to "Faster than 1/500s",
                    ">1s" to "Longer than 1 second"
                )
            )

            SearchOperatorKey.FOCAL -> addStaticOptions(
                "op_focal",
                listOf(
                    "wide" to "Wide angle (<= 28mm)",
                    "normal" to "Standard (35–60mm)",
                    "tele" to "Telephoto (>= 70mm)",
                    ">=50mm" to "50mm or longer"
                )
            )

            SearchOperatorKey.FLASH -> addStaticOptions(
                "op_flash",
                listOf(
                    "on" to "Flash fired",
                    "off" to "No flash"
                )
            )

            SearchOperatorKey.SIZE -> addStaticOptions(
                "op_size",
                listOf(
                    ">5mb" to "Larger than 5 MB",
                    ">10mb" to "Larger than 10 MB",
                    "<500kb" to "Smaller than 500 KB",
                    "large" to "Large files (5 MB+)"
                )
            )

            SearchOperatorKey.DURATION -> addStaticOptions(
                "op_dur",
                listOf(
                    "short" to "Short clips (<= 15s)",
                    ">30s" to "Longer than 30 seconds",
                    ">1m" to "Longer than 1 minute",
                    "<10s" to "Under 10 seconds"
                )
            )

            SearchOperatorKey.AGE -> addStaticOptions(
                "op_age",
                listOf(
                    "<7d" to "Under 7 days old",
                    "<30d" to "Under 30 days old",
                    ">1y" to "Over 1 year old",
                    ">2y" to "Over 2 years old"
                )
            )

            SearchOperatorKey.SORT -> addStaticOptions(
                "op_sort",
                listOf(
                    "largest" to "Largest file size first",
                    "smallest" to "Smallest file size first",
                    "longest" to "Longest videos first",
                    "oldest" to "Oldest items first",
                    "newest" to "Newest items first",
                    "pixels" to "Highest resolution first"
                )
            )

            SearchOperatorKey.LIMIT -> addStaticOptions(
                "op_limit",
                listOf(
                    "10" to "Top 10 results",
                    "20" to "Top 20 results",
                    "50" to "Top 50 results",
                    "100" to "Top 100 results"
                )
            )

            SearchOperatorKey.ORIENTATION -> addStaticOptions(
                "op_orient",
                listOf(
                    "portrait" to "Vertical / portrait",
                    "landscape" to "Horizontal / landscape",
                    "square" to "Square",
                    "panorama" to "Wide panorama"
                )
            )

            SearchOperatorKey.RESOLUTION -> addStaticOptions(
                "op_res",
                listOf(
                    "4k" to "3840x2160 or higher",
                    "1080p" to "Full HD (1920x1080+)",
                    "720p" to "HD (1280x720+)",
                    "sd" to "Standard definition"
                )
            )

            else -> Unit
        }

        return results
    }
}
