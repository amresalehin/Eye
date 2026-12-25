package com.amresalehin.emregallery.people.ui

import com.amresalehin.emregallery.search.FuzzySearchMatcher
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.search.NaturalLanguageKnownEntities
import com.amresalehin.emregallery.search.NaturalLanguageQueryParser
import com.amresalehin.emregallery.search.SearchOperatorClause
import com.amresalehin.emregallery.search.SearchOperatorKey
import com.amresalehin.emregallery.search.SearchQueryParser
import com.amresalehin.emregallery.people.data.PersonMediaIndex
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.people.data.StoredFace
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Date range filter for People search, supporting quick presets and exact custom ranges.
 */
sealed class PeopleDateRange {
    abstract val label: String

    abstract fun toMillisRange(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): LongRange

    data object Last7Days : PeopleDateRange() {
        override val label: String = "Last 7 days"
        override fun toMillisRange(nowMillis: Long, timeZone: TimeZone): LongRange =
            trailingDaysRange(days = 7, nowMillis = nowMillis, timeZone = timeZone)
    }

    data object Last30Days : PeopleDateRange() {
        override val label: String = "Last 30 days"
        override fun toMillisRange(nowMillis: Long, timeZone: TimeZone): LongRange =
            trailingDaysRange(days = 30, nowMillis = nowMillis, timeZone = timeZone)
    }

    data object Last90Days : PeopleDateRange() {
        override val label: String = "Last 90 days"
        override fun toMillisRange(nowMillis: Long, timeZone: TimeZone): LongRange =
            trailingDaysRange(days = 90, nowMillis = nowMillis, timeZone = timeZone)
    }

    data object ThisYear : PeopleDateRange() {
        override val label: String = "This year"
        override fun toMillisRange(nowMillis: Long, timeZone: TimeZone): LongRange {
            val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
            val start = (cal.clone() as Calendar).apply {
                set(Calendar.MONTH, Calendar.JANUARY)
                set(Calendar.DAY_OF_MONTH, 1)
                setToStartOfDay()
            }.timeInMillis
            val end = (cal.clone() as Calendar).apply { setToEndOfDay() }.timeInMillis
            return start..end
        }
    }

    data object LastYear : PeopleDateRange() {
        override val label: String = "Last year"
        override fun toMillisRange(nowMillis: Long, timeZone: TimeZone): LongRange {
            val cal = Calendar.getInstance(timeZone).apply {
                timeInMillis = nowMillis
                add(Calendar.YEAR, -1)
            }
            val start = (cal.clone() as Calendar).apply {
                set(Calendar.MONTH, Calendar.JANUARY)
                set(Calendar.DAY_OF_MONTH, 1)
                setToStartOfDay()
            }.timeInMillis
            val end = (cal.clone() as Calendar).apply {
                set(Calendar.MONTH, Calendar.DECEMBER)
                set(Calendar.DAY_OF_MONTH, 31)
                setToEndOfDay()
            }.timeInMillis
            return start..end
        }
    }

    data class Custom(
        val startMillis: Long,
        val endMillis: Long
    ) : PeopleDateRange() {
        override val label: String
            get() = formatDateRangeLabel(startMillis, endMillis)

        override fun toMillisRange(nowMillis: Long, timeZone: TimeZone): LongRange {
            val low = minOf(startMillis, endMillis)
            val high = maxOf(startMillis, endMillis)
            return low..high
        }
    }

    companion object {
        val presets: List<PeopleDateRange> = listOf(
            Last7Days,
            Last30Days,
            Last90Days,
            ThisYear,
            LastYear
        )

        /**
         * Converts UTC midnight timestamps returned by Material3 DateRangePicker into
         * inclusive local-timezone start-of-day .. end-of-day bounds.
         */
        fun fromUtcDatePickerSelection(
            startUtcMillis: Long,
            endUtcMillis: Long?,
            timeZone: TimeZone = TimeZone.getDefault()
        ): Custom {
            val utcStart = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = startUtcMillis
            }
            val utcEnd = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = endUtcMillis ?: startUtcMillis
            }
            val localStart = Calendar.getInstance(timeZone).apply {
                clear()
                set(
                    utcStart.get(Calendar.YEAR),
                    utcStart.get(Calendar.MONTH),
                    utcStart.get(Calendar.DAY_OF_MONTH),
                    0, 0, 0
                )
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val localEnd = Calendar.getInstance(timeZone).apply {
                clear()
                set(
                    utcEnd.get(Calendar.YEAR),
                    utcEnd.get(Calendar.MONTH),
                    utcEnd.get(Calendar.DAY_OF_MONTH),
                    23, 59, 59
                )
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis
            return Custom(
                startMillis = minOf(localStart, localEnd),
                endMillis = maxOf(localStart, localEnd)
            )
        }

        fun formatDateRangeLabel(
            startMillis: Long,
            endMillis: Long,
            locale: Locale = Locale.getDefault(),
            timeZone: TimeZone = TimeZone.getDefault()
        ): String {
            val low = minOf(startMillis, endMillis)
            val high = maxOf(startMillis, endMillis)
            val startCal = Calendar.getInstance(timeZone).apply { timeInMillis = low }
            val endCal = Calendar.getInstance(timeZone).apply { timeInMillis = high }
            val sameDay = startCal.get(Calendar.YEAR) == endCal.get(Calendar.YEAR) &&
                startCal.get(Calendar.DAY_OF_YEAR) == endCal.get(Calendar.DAY_OF_YEAR)
            val sameYear = startCal.get(Calendar.YEAR) == endCal.get(Calendar.YEAR)

            val fullFmt = SimpleDateFormat("MMM d, yyyy", locale).apply { this.timeZone = timeZone }
            if (sameDay) {
                return fullFmt.format(Date(low))
            }
            return if (sameYear) {
                val shortFmt = SimpleDateFormat("MMM d", locale).apply { this.timeZone = timeZone }
                "${shortFmt.format(Date(low))} – ${fullFmt.format(Date(high))}"
            } else {
                "${fullFmt.format(Date(low))} – ${fullFmt.format(Date(high))}"
            }
        }

        private fun trailingDaysRange(
            days: Int,
            nowMillis: Long,
            timeZone: TimeZone
        ): LongRange {
            val endCal = Calendar.getInstance(timeZone).apply {
                timeInMillis = nowMillis
                setToEndOfDay()
            }
            val startCal = Calendar.getInstance(timeZone).apply {
                timeInMillis = nowMillis
                add(Calendar.DAY_OF_YEAR, -(days - 1).coerceAtLeast(0))
                setToStartOfDay()
            }
            return startCal.timeInMillis..endCal.timeInMillis
        }

        private fun Calendar.setToStartOfDay() {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        private fun Calendar.setToEndOfDay() {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
    }
}

data class PeopleCoAppearance(
    val person: PersonSummary,
    val sharedPhotoCount: Int
)

data class PeopleLocationOption(
    val name: String,
    val photoCount: Int
)

data class PersonYearGroup(
    val year: Int,
    val label: String,
    val media: List<MediaItem>
)

/**
 * Structured interpretation of a free-text query entered in People search
 * (either on the main People screen or inside a specific person's page).
 */
data class ParsedPeopleSearch(
    val rawQuery: String,
    val matchedPeople: List<PersonSummary> = emptyList(),
    val locationQuery: String? = null,
    val dateRangeMillis: LongRange? = null,
    val dateRangeLabel: String? = null,
    val remainingText: String = "",
    val hasExplicitMultiPersonSeparator: Boolean = false
) {
    /**
     * True when the query expresses a photo-level search (2+ people together,
     * a person + location, or a person + date range) rather than a simple
     * person-name filter on the People grid.
     */
    val triggersPhotoSearch: Boolean
        get() = matchedPeople.size >= 2 ||
            (matchedPeople.isNotEmpty() && (locationQuery != null || dateRangeMillis != null)) ||
            (locationQuery != null && dateRangeMillis != null)
}

/**
 * Pure, deterministic search & filtering engine for the People screen:
 * 1. Search by person name (fuzzy + relevance ranked)
 * 2. Search by multiple people appearing together (exact photo intersection + co-appearance discovery)
 * 3. Search by person and location (reverse-geocoded place names + folder fallback)
 * 4. Search by person and date range (structured operators, natural language, presets, custom ranges)
 */
object PeopleSearchEngine {

    private val MULTI_PERSON_SPLIT_REGEX = Regex(
        """(?:\s+(?:and|with)\s+|\s*[&+,]\s*)""",
        RegexOption.IGNORE_CASE
    )
    private val EXPLICIT_DATE_BETWEEN_REGEX = Regex(
        """\b(?:between|from)\s+(\d{4}-\d{1,2}(?:-\d{1,2})?)\s+(?:and|to|-)\s+(\d{4}-\d{1,2}(?:-\d{1,2})?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val INLINE_DATE_RANGE_REGEX = Regex(
        """\b(\d{4}(?:-\d{1,2}(?:-\d{1,2})?)?)\s*\.\.\s*(\d{4}(?:-\d{1,2}(?:-\d{1,2})?)?)\b"""
    )
    private val EXPLICIT_LOCATION_PHRASE_REGEX = Regex(
        """\b(?:in|at|near)\s+([\p{L}][\p{L}\p{M}0-9\s'-]{1,36}?)(?=\s+(?:from|between|in|on|during|since|after|before|last|past|this|with|and|&|\+|,|\d{4})\b|$)""",
        RegexOption.IGNORE_CASE
    )
    private val LEADING_PREPOSITION_REGEX = Regex(
        """^(?:with|and|in|at|near|from|of|photos\s+of|pictures\s+of)\s+""",
        RegexOption.IGNORE_CASE
    )

    fun effectiveCaptureTimeMillis(item: MediaItem): Long =
        item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)

    /**
     * 1. Search by person name with exact/prefix/substring/fuzzy ranking.
     */
    fun filterPeopleByName(
        people: List<PersonSummary>,
        query: String
    ): List<PersonSummary> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return people
        return people.filter { it.allowSearch }.mapNotNull { person ->
            val score = scorePersonMatch(person, trimmed)
            if (score > 0) person to score else null
        }.sortedWith(
            compareByDescending<Pair<PersonSummary, Int>> { it.second }
                .thenByDescending { it.first.isPinned }
                .thenByDescending { it.first.faceCount }
                .thenBy { it.first.displayName.lowercase(Locale.getDefault()) }
                .thenBy { it.first.id }
        ).map { it.first }
    }

    /**
     * Selects top-quality highlight photos for a person, ranked by face quality & recognition confidence.
     */
    fun buildPersonHighlights(
        media: List<MediaItem>,
        faces: List<StoredFace>,
        maxItems: Int = 24
    ): List<MediaItem> {
        if (media.isEmpty() || maxItems <= 0) return emptyList()
        val bestScoreByUri = HashMap<String, Float>(faces.size)
        for (face in faces) {
            val safeQ = if (face.quality.isFinite()) face.quality.coerceIn(0f, 1f) else 0f
            val safeC = if (face.confidence.isFinite()) face.confidence.coerceIn(0f, 1f) else 0f
            val score = (safeQ * 0.65f) + (safeC * 0.35f)
            val prev = bestScoreByUri[face.mediaUri]
            if (prev == null || score > prev) {
                bestScoreByUri[face.mediaUri] = score
            }
        }
        return media
            .sortedWith(
                compareByDescending<MediaItem> { bestScoreByUri[it.uri] ?: -1f }
                    .thenByDescending { effectiveCaptureTimeMillis(it) }
            )
            .take(maxItems)
    }

    /**
     * Groups a person's photos by capture year descending for quick timeline navigation.
     */
    fun groupPersonMediaByYear(
        media: List<MediaItem>,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<PersonYearGroup> {
        if (media.isEmpty()) return emptyList()
        val cal = Calendar.getInstance(timeZone)
        val buckets = LinkedHashMap<Int, MutableList<MediaItem>>()
        for (item in media.sortedByDescending { effectiveCaptureTimeMillis(it) }) {
            val ts = effectiveCaptureTimeMillis(item)
            val year = if (ts > 0L) {
                cal.timeInMillis = ts
                cal.get(Calendar.YEAR)
            } else {
                0
            }
            buckets.getOrPut(year) { mutableListOf() }.add(item)
        }
        return buckets.entries
            .sortedByDescending { it.key }
            .map { (year, items) ->
                PersonYearGroup(
                    year = year,
                    label = if (year > 0) year.toString() else "Unknown",
                    media = items
                )
            }
    }

    /**
     * 2. Computes exact photo URIs where ALL [personIds] appear together.
     */
    fun intersectPersonMediaUris(
        personIds: Collection<String>,
        personMediaIndex: Map<String, PersonMediaIndex>,
        fallbackUriLookup: ((String) -> Set<String>)? = null
    ): Set<String> {
        val distinctIds = personIds.distinct()
        if (distinctIds.isEmpty()) return emptySet()

        var intersection: MutableSet<String>? = null
        for (id in distinctIds) {
            val uris = personMediaIndex[id]?.mediaUris
                ?.takeIf { it.isNotEmpty() }
                ?: fallbackUriLookup?.invoke(id).orEmpty()
            if (uris.isEmpty()) return emptySet()
            if (intersection == null) {
                intersection = LinkedHashSet(uris)
            } else {
                intersection.retainAll(uris)
                if (intersection.isEmpty()) return emptySet()
            }
        }
        return intersection.orEmpty()
    }

    /**
     * Finds all other people who co-appear in at least one photo with ALL [selectedPersonIds],
     * sorted by shared photo count descending.
     */
    fun findCoAppearingPeople(
        selectedPersonIds: Collection<String>,
        allPeople: List<PersonSummary>,
        personMediaIndex: Map<String, PersonMediaIndex>,
        availablePhotoUris: Set<String>? = null,
        fallbackUriLookup: ((String) -> Set<String>)? = null
    ): List<PeopleCoAppearance> {
        val selectedSet = selectedPersonIds.toSet()
        if (selectedSet.isEmpty()) return emptyList()

        val baseUris = intersectPersonMediaUris(selectedSet, personMediaIndex, fallbackUriLookup)
            .let { uris -> if (availablePhotoUris != null) uris.intersect(availablePhotoUris) else uris }
        if (baseUris.isEmpty()) return emptyList()

        return allPeople.mapNotNull { candidate ->
            if (candidate.id in selectedSet || !candidate.allowSearch) return@mapNotNull null
            val candidateUris = personMediaIndex[candidate.id]?.mediaUris ?: return@mapNotNull null
            var shared = 0
            for (uri in baseUris) {
                if (uri in candidateUris) shared++
            }
            if (shared > 0) PeopleCoAppearance(candidate, shared) else null
        }.sortedWith(
            compareByDescending<PeopleCoAppearance> { it.sharedPhotoCount }
                .thenByDescending { it.person.isNamed }
                .thenBy { it.person.displayName.lowercase(Locale.getDefault()) }
        )
    }

    /**
     * 3. Builds available reverse-geocoded place options for a set of photos.
     */
    fun buildLocationOptions(
        media: List<MediaItem>,
        placeByUri: Map<String, String>
    ): List<PeopleLocationOption> {
        if (media.isEmpty() || placeByUri.isEmpty()) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        for (item in media) {
            val place = placeByUri[item.uri]?.trim().orEmpty()
            if (place.isNotEmpty()) {
                counts[place] = (counts[place] ?: 0) + 1
            }
        }
        return counts.entries
            .map { PeopleLocationOption(name = it.key, photoCount = it.value) }
            .sortedWith(
                compareByDescending<PeopleLocationOption> { it.photoCount }
                    .thenBy { it.name.lowercase(Locale.getDefault()) }
            )
    }

    /**
     * Checks whether [item] matches [locationQuery] via reverse-geocoded place name
     * or (fallback) folder/relative path segment.
     */
    fun matchesLocation(
        item: MediaItem,
        placeByUri: Map<String, String>,
        locationQuery: String
    ): Boolean {
        val query = locationQuery.trim()
        if (query.isEmpty()) return true
        val resolvedPlace = placeByUri[item.uri]
        if (!resolvedPlace.isNullOrBlank() && FuzzySearchMatcher.matches(resolvedPlace, query)) {
            return true
        }
        val path = item.relativePath.trim().trim('/')
        if (path.isNotEmpty()) {
            val segments = path.split('/').filter { it.isNotBlank() }
            if (segments.any { FuzzySearchMatcher.matches(it, query) }) {
                return true
            }
        }
        return false
    }

    /**
     * Filters photos by any combination of:
     * - 1 or more people appearing together ([selectedPersonIds])
     * - Location ([locationQuery])
     * - Date range ([dateRangeMillis])
     */
    fun filterPeoplePhotos(
        photoByUri: Map<String, MediaItem>,
        personMediaIndex: Map<String, PersonMediaIndex>,
        placeByUri: Map<String, String>,
        selectedPersonIds: Collection<String>,
        locationQuery: String? = null,
        dateRangeMillis: LongRange? = null,
        fallbackUriLookup: ((String) -> Set<String>)? = null
    ): List<MediaItem> {
        val distinctIds = selectedPersonIds.distinct()
        val candidateMedia: List<MediaItem> = if (distinctIds.isNotEmpty()) {
            val uris = intersectPersonMediaUris(distinctIds, personMediaIndex, fallbackUriLookup)
            uris.mapNotNull { photoByUri[it] }
        } else {
            // Only return photos that contain at least one indexed face when no specific person is pinned.
            val anyPersonUris = LinkedHashSet<String>()
            personMediaIndex.values.forEach { anyPersonUris.addAll(it.mediaUris) }
            anyPersonUris.mapNotNull { photoByUri[it] }
        }

        val normalizedLocation = locationQuery?.trim()?.takeIf { it.isNotEmpty() }

        return candidateMedia
            .asSequence()
            .filter { item ->
                if (normalizedLocation != null && !matchesLocation(item, placeByUri, normalizedLocation)) {
                    return@filter false
                }
                if (dateRangeMillis != null) {
                    val ts = effectiveCaptureTimeMillis(item)
                    if (ts !in dateRangeMillis) return@filter false
                }
                true
            }
            .distinctBy { it.uri }
            .sortedByDescending { effectiveCaptureTimeMillis(it) }
            .toList()
    }

    /**
     * Parses a free-text or operator query typed into People search (both on the main
     * People screen and inside a specific person's detail page).
     *
     * Examples:
     * - `"Alice"` -> single person name
     * - `"Alice and Bob"` / `"Alice & Bob"` / `"Alice, Bob"` -> multiple people together
     * - `"Alice in Kolkata"` / `"Alice place:Kolkata"` -> person + location
     * - `"Alice 2025"` / `"Alice from 2024 to 2025"` / `"Alice 2025-01..2025-06"` -> person + date range
     * - `"Alice & Bob in Goa last year"` -> multiple people + location + date range
     * - Inside Alice's page: `"Bob"`, `"in Kolkata"`, `"2025"`, `"with Bob in Kolkata 2024..2025"`
     */
    fun parseQuery(
        rawQuery: String,
        people: List<PersonSummary>,
        knownPlaces: Set<String> = emptySet(),
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): ParsedPeopleSearch {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) {
            return ParsedPeopleSearch(rawQuery = rawQuery)
        }

        val namedPeople = people.filter {
            it.allowSearch && (
                (it.isNamed && it.displayName.isNotBlank()) ||
                    it.isMe ||
                    it.relationship.isNotBlank() ||
                    it.aliases.isNotBlank()
                )
        }
        val knownPeopleNames = namedPeople
            .flatMap { personSearchTerms(it) }
            .filter { it.isNotBlank() }
            .toSet()
        val hasMultiSeparator = MULTI_PERSON_SPLIT_REGEX.containsMatchIn(trimmed)

        val matchedPeople = LinkedHashMap<String, PersonSummary>()
        var locationQuery: String? = null
        var dateRangeMillis: LongRange? = null
        var dateRangeLabel: String? = null

        fun intersectDateRange(newRange: LongRange, label: String? = null) {
            val existing = dateRangeMillis
            dateRangeMillis = if (existing == null) {
                newRange
            } else {
                maxOf(existing.first, newRange.first)..minOf(existing.last, newRange.last)
            }
            if (dateRangeLabel == null && !label.isNullOrBlank()) {
                dateRangeLabel = label
            }
        }

        // 1. Parse explicit operators first (`person:`, `place:`, `location:`, `date:`, `year:`, `month:`, `after:`, `before:`)
        val structured = SearchQueryParser.parse(trimmed)
        var workingFreeText = structured.freeTextQuery

        val explicitSingleYear = structured.clauses
            .firstOrNull { !it.negated && it.key == SearchOperatorKey.YEAR }
            ?.let { SearchQueryParser.parseNumericRange(it.rawValue.trim()) { y -> y.toLongOrNull() } }
            ?.takeIf { it.min != null && it.min == it.max }
            ?.min
            ?.toInt()
            ?.coerceIn(1970, 2100)

        for (clause in structured.clauses) {
            if (clause.negated) continue
            when (clause.key) {
                SearchOperatorKey.PERSON -> {
                    for (alt in clause.alternatives) {
                        resolveBestPerson(alt, namedPeople)?.let { matchedPeople[it.id] = it }
                    }
                }
                SearchOperatorKey.PLACE -> {
                    if (locationQuery == null && clause.rawValue.isNotBlank()) {
                        locationQuery = clause.rawValue.trim()
                    }
                }
                SearchOperatorKey.DATE,
                SearchOperatorKey.YEAR,
                SearchOperatorKey.MONTH,
                SearchOperatorKey.AFTER,
                SearchOperatorKey.BEFORE -> {
                    extractDateRangeFromClause(clause, nowMillis, timeZone, explicitSingleYear)?.let { (range, label) ->
                        intersectDateRange(range, label)
                    }
                }
                else -> Unit
            }
        }

        // 2. Extract explicit ISO date ranges ("from 2024-01-01 to 2024-06-30" or "2024-01..2024-06")
        if (workingFreeText.isNotEmpty()) {
            workingFreeText = EXPLICIT_DATE_BETWEEN_REGEX.replace(workingFreeText) { m ->
                val startRange = SearchQueryParser.parseDateRangeMillis(m.groupValues[1], nowMillis, timeZone)
                val endRange = SearchQueryParser.parseDateRangeMillis(m.groupValues[2], nowMillis, timeZone)
                if (startRange != null && endRange != null) {
                    val low = minOf(startRange.first, endRange.first)
                    val high = maxOf(startRange.last, endRange.last)
                    intersectDateRange(low..high, PeopleDateRange.formatDateRangeLabel(low, high, timeZone = timeZone))
                    " "
                } else {
                    m.value
                }
            }.replace(Regex("\\s+"), " ").trim()

            workingFreeText = INLINE_DATE_RANGE_REGEX.replace(workingFreeText) { m ->
                val parsedRange = SearchQueryParser.parseDateRangeMillis(
                    "${m.groupValues[1]}..${m.groupValues[2]}",
                    nowMillis,
                    timeZone
                )
                if (parsedRange != null) {
                    intersectDateRange(
                        parsedRange,
                        PeopleDateRange.formatDateRangeLabel(parsedRange.first, parsedRange.last, timeZone = timeZone)
                    )
                    " "
                } else {
                    m.value
                }
            }.replace(Regex("\\s+"), " ").trim()
        }

        // 3. Natural language extraction (dates, relative periods, known people, known places)
        if (workingFreeText.isNotEmpty()) {
            val nl = NaturalLanguageQueryParser.parse(
                freeText = workingFreeText,
                nowMillis = nowMillis,
                timeZone = timeZone,
                knownEntities = NaturalLanguageKnownEntities(
                    peopleNames = knownPeopleNames,
                    placeNames = knownPlaces
                )
            )
            for (clause in nl.extractedClauses) {
                if (clause.negated) continue
                when (clause.key) {
                    SearchOperatorKey.PERSON -> {
                        for (alt in clause.alternatives) {
                            resolveBestPerson(alt, namedPeople)?.let { matchedPeople[it.id] = it }
                        }
                    }
                    SearchOperatorKey.PLACE -> {
                        if (locationQuery == null && clause.rawValue.isNotBlank()) {
                            locationQuery = clause.rawValue.trim()
                        }
                    }
                    SearchOperatorKey.DATE,
                    SearchOperatorKey.YEAR,
                    SearchOperatorKey.MONTH,
                    SearchOperatorKey.AFTER,
                    SearchOperatorKey.BEFORE -> {
                        extractDateRangeFromClause(clause, nowMillis, timeZone)?.let { (range, label) ->
                            intersectDateRange(range, label)
                        }
                    }
                    else -> Unit
                }
            }

            // Re-check explicit "in <Location>" / "at <Location>" for places not yet in knownPlaces cache
            var residual = workingFreeText
            if (locationQuery == null) {
                val locMatch = EXPLICIT_LOCATION_PHRASE_REGEX.find(residual)
                if (locMatch != null) {
                    val candidatePlace = locMatch.groupValues[1].trim()
                    val isKnownPerson = resolveExactOrPrefixPerson(candidatePlace, namedPeople) != null
                    if (candidatePlace.length >= 2 && !isKnownPerson && !looksLikeDateToken(candidatePlace)) {
                        locationQuery = candidatePlace
                        residual = residual.removeRange(locMatch.range).replace(Regex("\\s+"), " ").trim()
                    }
                }
            }

            // Use NL remaining keywords if NL extracted clauses, otherwise inspect residual segments
            val segmentSource = if (nl.hasExtractions) {
                // Remove extracted location phrase if it wasn't consumed by NL
                val nlRem = nl.remainingKeywordQuery
                if (locationQuery != null && nlRem.contains(locationQuery!!, ignoreCase = true)) {
                    nlRem.replace(Regex("""\b(?:in|at|near)?\s*${Regex.escape(locationQuery!!)}\b""", RegexOption.IGNORE_CASE), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                } else {
                    nlRem
                }
            } else {
                residual
            }

            // 4. Split remaining text by multi-person separators ("and", "&", "+", ",", "with")
            val unresolvedSegments = mutableListOf<String>()
            if (segmentSource.isNotEmpty()) {
                val rawParts = MULTI_PERSON_SPLIT_REGEX.split(segmentSource)
                    .map { it.replace(LEADING_PREPOSITION_REGEX, "").trim() }
                    .filter { it.isNotEmpty() }

                for (part in rawParts) {
                    val personMatch = resolveBestPerson(part, namedPeople)
                    if (personMatch != null) {
                        matchedPeople[personMatch.id] = personMatch
                    } else {
                        // Could be a known place typed directly (e.g. "Kolkata" inside a person's page)
                        val placeMatch = resolveKnownPlace(part, knownPlaces)
                        if (placeMatch != null && locationQuery == null) {
                            locationQuery = placeMatch
                        } else {
                            unresolvedSegments.add(part)
                        }
                    }
                }
            }

            workingFreeText = unresolvedSegments.joinToString(" ").trim()
        }

        val finalDateLabel = dateRangeMillis?.let { range ->
            dateRangeLabel ?: PeopleDateRange.formatDateRangeLabel(range.first, range.last, timeZone = timeZone)
        }

        return ParsedPeopleSearch(
            rawQuery = rawQuery,
            matchedPeople = matchedPeople.values.toList(),
            locationQuery = locationQuery,
            dateRangeMillis = dateRangeMillis,
            dateRangeLabel = finalDateLabel,
            remainingText = workingFreeText,
            hasExplicitMultiPersonSeparator = hasMultiSeparator
        )
    }

    internal fun personSearchTerms(person: PersonSummary): List<String> {
        val terms = mutableListOf<String>()
        if (person.isNamed && person.displayName.isNotBlank()) {
            terms.add(person.displayName.trim())
        }
        if (person.relationship.isNotBlank()) {
            terms.add(person.relationship.trim())
        }
        if (person.aliases.isNotBlank()) {
            person.aliases.split(',', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { terms.add(it) }
        }
        if (person.isMe) {
            terms.add("me")
            terms.add("myself")
        }
        return terms
    }

    internal fun scorePersonMatch(person: PersonSummary, query: String): Int {
        val clean = query.trim()
        if (clean.isEmpty()) return 0
        if (person.isMe && (clean.equals("me", ignoreCase = true) || clean.equals("myself", ignoreCase = true))) {
            return 100
        }
        var best = 0
        if (person.displayName.isNotBlank()) {
            best = maxOf(best, FuzzySearchMatcher.score(person.displayName, clean))
        }
        if (person.relationship.isNotBlank()) {
            best = maxOf(best, FuzzySearchMatcher.score(person.relationship, clean))
        }
        if (person.aliases.isNotBlank()) {
            for (alias in person.aliases.split(',', ';')) {
                val a = alias.trim()
                if (a.isNotEmpty()) {
                    best = maxOf(best, FuzzySearchMatcher.score(a, clean))
                }
            }
        }
        return best
    }

    private fun resolveBestPerson(
        query: String,
        namedPeople: List<PersonSummary>
    ): PersonSummary? {
        val clean = query.trim()
        if (clean.length < 2) return null
        return namedPeople.mapNotNull { person ->
            val score = scorePersonMatch(person, clean)
            if (score >= 50) person to score else null
        }.maxWithOrNull(
            compareBy<Pair<PersonSummary, Int>> { it.second }
                .thenBy { it.first.isPinned }
                .thenBy { it.first.faceCount }
        )?.first
    }

    private fun resolveExactOrPrefixPerson(
        query: String,
        namedPeople: List<PersonSummary>
    ): PersonSummary? {
        val clean = query.trim()
        if (clean.isEmpty()) return null
        return namedPeople.firstOrNull { person ->
            personSearchTerms(person).any { term ->
                term.equals(clean, ignoreCase = true) || term.startsWith(clean, ignoreCase = true)
            }
        }
    }

    private fun resolveKnownPlace(
        query: String,
        knownPlaces: Set<String>
    ): String? {
        val clean = query.trim()
        if (clean.length < 2 || knownPlaces.isEmpty()) return null
        return knownPlaces.mapNotNull { place ->
            val score = FuzzySearchMatcher.score(place, clean)
            if (score >= 60) place to score else null
        }.maxByOrNull { it.second }?.first
    }

    private fun looksLikeDateToken(text: String): Boolean {
        val lower = text.trim().lowercase(Locale.ROOT)
        if (lower.matches(Regex("""^\d{4}(?:-\d{1,2}(?:-\d{1,2})?)?$"""))) return true
        return SearchQueryParser.parseMonth(lower) != null ||
            lower in setOf("today", "yesterday", "week", "month", "year", "spring", "summer", "winter", "autumn", "fall", "monsoon")
    }

    private fun extractDateRangeFromClause(
        clause: SearchOperatorClause,
        nowMillis: Long,
        timeZone: TimeZone,
        explicitYear: Int? = null
    ): Pair<LongRange, String>? {
        val raw = clause.rawValue.trim()
        if (raw.isEmpty()) return null

        return when (clause.key) {
            SearchOperatorKey.DATE -> {
                val range = SearchQueryParser.parseDateRangeMillis(raw, nowMillis, timeZone) ?: return null
                range to PeopleDateRange.formatDateRangeLabel(range.first, range.last, timeZone = timeZone)
            }
            SearchOperatorKey.YEAR -> {
                val numRange = SearchQueryParser.parseNumericRange(raw) { it.toLongOrNull() } ?: return null
                val startYear = (numRange.min ?: 1970L).toInt().coerceIn(1970, 2100)
                val endYear = (numRange.max ?: 2100L).toInt().coerceIn(startYear, 2100)
                val startCal = Calendar.getInstance(timeZone).apply {
                    clear()
                    set(startYear, Calendar.JANUARY, 1, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val endCal = Calendar.getInstance(timeZone).apply {
                    clear()
                    set(endYear, Calendar.DECEMBER, 31, 23, 59, 59)
                    set(Calendar.MILLISECOND, 999)
                }
                val label = if (startYear == endYear) "$startYear" else "$startYear – $endYear"
                (startCal.timeInMillis..endCal.timeInMillis) to label
            }
            SearchOperatorKey.MONTH -> {
                val month = SearchQueryParser.parseMonth(raw) ?: return null
                val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
                val year = explicitYear ?: cal.get(Calendar.YEAR)
                val startCal = Calendar.getInstance(timeZone).apply {
                    clear()
                    set(year, month - 1, 1, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val endCal = Calendar.getInstance(timeZone).apply {
                    clear()
                    set(year, month - 1, startCal.getActualMaximum(Calendar.DAY_OF_MONTH), 23, 59, 59)
                    set(Calendar.MILLISECOND, 999)
                }
                (startCal.timeInMillis..endCal.timeInMillis) to "${SearchQueryParser.monthShortName(month)} $year"
            }
            SearchOperatorKey.AFTER -> {
                val after = SearchQueryParser.parseAfterMillis(raw, nowMillis, timeZone) ?: return null
                (after..Long.MAX_VALUE) to "After $raw"
            }
            SearchOperatorKey.BEFORE -> {
                val before = SearchQueryParser.parseBeforeMillis(raw, nowMillis, timeZone) ?: return null
                (0L..before) to "Before $raw"
            }
            else -> null
        }
    }
}
