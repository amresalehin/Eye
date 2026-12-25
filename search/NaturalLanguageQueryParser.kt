package com.amresalehin.emregallery.search

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Library entities supplied to [NaturalLanguageQueryParser] so conversational
 * phrases like "photos of Mom in Kolkata" or "videos from Goa Trip" resolve
 * directly to structured `person:`, `place:`, `album:`, `folder:`, or `tag:` clauses.
 */
data class NaturalLanguageKnownEntities(
    val peopleNames: Set<String> = emptySet(),
    val placeNames: Set<String> = emptySet(),
    val albumNames: Set<String> = emptySet(),
    val folderNames: Set<String> = emptySet(),
    val tagNames: Set<String> = emptySet()
)

data class NaturalLanguageParseResult(
    val extractedClauses: List<SearchOperatorClause>,
    val excludedTerms: List<String>,
    val remainingKeywords: List<String>,
    val semanticQuery: String
) {
    val hasExtractions: Boolean
        get() = extractedClauses.isNotEmpty() || excludedTerms.isNotEmpty()

    val remainingKeywordQuery: String
        get() = remainingKeywords.joinToString(" ").trim()
}

/**
 * Fast, deterministic, zero-download on-device natural language query parser.
 *
 * Converts everyday English queries (e.g. "videos of Mom in Kolkata last March over 1 minute",
 * "favorite screenshots without faces from last week", "sunset over ocean") into structured
 * [SearchOperatorClause]s compatible with [SearchEngine] plus a clean visual/keyword remainder
 * for FTS, AI metadata, OCR, and CLIP semantic search.
 */
object NaturalLanguageQueryParser {

    private val STOPWORDS = setOf(
        "a", "an", "the", "my", "our", "your", "me", "i",
        "show", "find", "get", "search", "list", "give", "see", "view", "display",
        "all", "any", "some", "only", "just", "please",
        "of", "from", "in", "at", "on", "to", "for", "by", "with", "into", "about", "around", "during", "near",
        "and", "or", "that", "which", "who", "where", "when",
        "is", "are", "was", "were", "be", "been", "being", "have", "has", "had",
        "taken", "shot", "captured", "recorded", "saved", "clicked", "made",
        "showing", "featuring", "containing", "including", "having"
    )

    private val GENERIC_MEDIA_WORDS = setOf(
        "photo", "photos", "picture", "pictures", "pic", "pics", "image", "images", "img", "imgs", "snapshot", "snapshots"
    )

    private val VIDEO_WORDS = setOf("video", "videos", "vid", "vids", "clip", "clips", "movie", "movies", "recording", "recordings")
    private val GIF_WORDS = setOf("gif", "gifs")
    private val SCREENSHOT_WORDS = setOf("screenshot", "screenshots", "screengrab", "screengrabs")
    private val FAVORITE_WORDS = setOf("favorite", "favorites", "favourite", "favourites", "starred", "liked")
    private val SELFIE_WORDS = setOf("selfie", "selfies")
    private val SOURCE_WORDS = setOf(
        "whatsapp", "telegram", "instagram", "reddit", "snapchat",
        "messenger", "discord", "facebook", "pinterest", "tiktok",
        "snapseed", "lightroom", "downloads", "downloaded"
    )

    private val MONTHS_PATTERN =
        "(?:january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sept|sep|october|oct|november|nov|december|dec)"
    private val SEASONS_PATTERN = "(?:spring|summer|monsoon|rainy|autumn|fall|winter)"
    private val FULL_WEEKDAYS_PATTERN = "(?:sunday|monday|tuesday|wednesday|thursday|friday|saturday|weekends|weekend|weekdays|weekday)"
    private val SHORT_WEEKDAYS_PATTERN = "(?:sun|mon|tues|tue|wed|thurs|thur|thu|fri|sat)"
    private val PUNCT_REGEX = Regex("[?!;()\\[\\]{}]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val DURATION_MIN_REGEX = Regex(
        """\b(longer\s+than|over|more\s+than|above|at\s+least)\s+(\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)\b""",
        RegexOption.IGNORE_CASE
    )
    private val DURATION_MAX_REGEX = Regex(
        """\b(shorter\s+than|under|less\s+than|below|at\s+most)\s+(\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SIZE_MIN_REGEX = Regex(
        """\b(larger\s+than|bigger\s+than|over|more\s+than|above|at\s+least)\s+(\d+(?:\.\d+)?)\s*(kb|mb|gb|b)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SIZE_MAX_REGEX = Regex(
        """\b(smaller\s+than|under|less\s+than|below|at\s+most)\s+(\d+(?:\.\d+)?)\s*(kb|mb|gb|b)\b""",
        RegexOption.IGNORE_CASE
    )
    private val FULL_WEEKDAY_REGEX = Regex("""\b(?:on\s+|during\s+|every\s+)?($FULL_WEEKDAYS_PATTERN)\b""", RegexOption.IGNORE_CASE)
    private val SHORT_WEEKDAY_REGEX = Regex("""\b(?:on|during|every)\s+($SHORT_WEEKDAYS_PATTERN)\b""", RegexOption.IGNORE_CASE)

    private fun clause(key: SearchOperatorKey, value: String, negated: Boolean = false): SearchOperatorClause =
        SearchOperatorClause(
            key = key,
            rawKey = key.primaryName,
            rawValue = value,
            alternatives = value.split('|').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(value) },
            negated = negated
        )

    fun parse(
        freeText: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        knownEntities: NaturalLanguageKnownEntities = NaturalLanguageKnownEntities()
    ): NaturalLanguageParseResult {
        val original = freeText.trim()
        if (original.isEmpty()) {
            return NaturalLanguageParseResult(emptyList(), emptyList(), emptyList(), "")
        }

        val clauses = mutableListOf<SearchOperatorClause>()
        val excludedTerms = mutableListOf<String>()

        // Normalize punctuation while keeping dots inside decimals/extensions, hyphens, and apostrophes.
        var working = original
            .replace(PUNCT_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val currentYear = cal.get(Calendar.YEAR)
        val currentMonth = cal.get(Calendar.MONTH) + 1 // 1..12

        fun consume(regex: Regex, handler: (MatchResult) -> Boolean) {
            working = regex.replace(working) { match ->
                if (handler(match)) " " else match.value
            }.replace(MULTI_SPACE_REGEX, " ").trim()
        }

        // ---- 1. Sorting & Limits ----
        consume(Regex("""\b(?:top|first)\s+(\d{1,4})\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.LIMIT, m.groupValues[1]))
            true
        }
        val mediaSortNouns = "(?:photos?|pictures?|pics?|images?|videos?|clips?|files?|shots?|items?|recordings?)"
        val mediaSortQualifiers = "(?:(?:favorite|favourite|starred|liked)\\s+)*"
        consume(Regex("""\b(?:most\s+recent|newest|latest)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.SORT, "newest"))
            true
        }
        consume(Regex("""\b(?:oldest|earliest)(?=\s+$mediaSortQualifiers$mediaSortNouns\b|\s*$)""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.SORT, "oldest"))
            true
        }
        consume(Regex("""\b(?:largest|biggest)(?=\s+$mediaSortQualifiers$mediaSortNouns\b|\s*$)""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.SORT, "largest"))
            true
        }
        consume(Regex("""\b(?:smallest)(?=\s+$mediaSortQualifiers$mediaSortNouns\b|\s*$)""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.SORT, "smallest"))
            true
        }
        consume(Regex("""\b(?:longest)(?=\s+$mediaSortQualifiers$mediaSortNouns\b|\s*$)""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.SORT, "longest"))
            true
        }
        consume(Regex("""\b(?:shortest)(?=\s+$mediaSortQualifiers$mediaSortNouns\b|\s*$)""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.SORT, "shortest"))
            true
        }

        // ---- 2. Explicit Negations ("without ...", "no ...", "not ...", "exclude ...") ----
        consume(Regex("""\b(?:without|no|exclude|excluding)\s+(?:any\s+)?(?:faces|face|people|persons?)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.HAS, "face", negated = true))
            true
        }
        consume(Regex("""\b(?:without|no|exclude|excluding)\s+(?:any\s+)?(?:text|ocr|words)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.HAS, "text", negated = true))
            true
        }
        consume(Regex("""\b(?:without|no|exclude|excluding)\s+(?:any\s+)?(?:location|gps|geotag|map)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.HAS, "gps", negated = true))
            true
        }
        consume(Regex("""\b(?:without|no)\s+flash\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.FLASH, "off"))
            true
        }
        consume(Regex("""\b(?:without|no|not|exclude|excluding)\s+(?:videos?|clips?|movies?)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.TYPE, "video", negated = true))
            true
        }
        consume(Regex("""\b(?:without|no|not|exclude|excluding)\s+(?:screenshots?|screengrabs?)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.TYPE, "screenshot", negated = true))
            true
        }
        consume(Regex("""\b(?:without|no|not|exclude|excluding)\s+(?:gifs?)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.TYPE, "gif", negated = true))
            true
        }

        // ---- 3. Presence Phrases ("with faces", "with text", "with location", "with flash") ----
        consume(Regex("""\b(?:with|having|containing)\s+(?:faces|a\s+face|people)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.HAS, "face"))
            true
        }
        consume(Regex("""\b(?:with|having|containing)\s+(?:text|words|ocr)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.HAS, "text"))
            true
        }
        consume(Regex("""\b(?:with|having)\s+(?:location|gps)\b|\bgeotagged\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.HAS, "gps"))
            true
        }
        consume(Regex("""\bwith\s+flash\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.FLASH, "on"))
            true
        }

        // ---- 4. Duration & Size Ranges ----
        consume(DURATION_MIN_REGEX) { m ->
            val op = if (m.groupValues[1].lowercase(Locale.ROOT).startsWith("at")) ">=" else ">"
            val num = m.groupValues[2]
            val unit = normalizeDurationUnit(m.groupValues[3])
            clauses.add(clause(SearchOperatorKey.DURATION, "$op$num$unit"))
            true
        }
        consume(DURATION_MAX_REGEX) { m ->
            val op = if (m.groupValues[1].lowercase(Locale.ROOT).startsWith("at")) "<=" else "<"
            val num = m.groupValues[2]
            val unit = normalizeDurationUnit(m.groupValues[3])
            clauses.add(clause(SearchOperatorKey.DURATION, "$op$num$unit"))
            true
        }
        consume(SIZE_MIN_REGEX) { m ->
            val op = if (m.groupValues[1].lowercase(Locale.ROOT).startsWith("at")) ">=" else ">"
            clauses.add(clause(SearchOperatorKey.SIZE, "$op${m.groupValues[2]}${m.groupValues[3].lowercase(Locale.ROOT)}"))
            true
        }
        consume(SIZE_MAX_REGEX) { m ->
            val op = if (m.groupValues[1].lowercase(Locale.ROOT).startsWith("at")) "<=" else "<"
            clauses.add(clause(SearchOperatorKey.SIZE, "$op${m.groupValues[2]}${m.groupValues[3].lowercase(Locale.ROOT)}"))
            true
        }
        consume(Regex("""\bshort\s+(?:videos?|clips?)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.TYPE, "video"))
            clauses.add(clause(SearchOperatorKey.DURATION, "short"))
            true
        }
        consume(Regex("""\blong\s+(?:videos?|clips?)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.TYPE, "video"))
            clauses.add(clause(SearchOperatorKey.DURATION, "long"))
            true
        }
        consume(Regex("""\b(?:large|big|heavy)\s+(?:files?|photos?|pictures?|images?|videos?)\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.SIZE, "large"))
            val noun = m.value.lowercase(Locale.ROOT)
            if (noun.contains("video")) clauses.add(clause(SearchOperatorKey.TYPE, "video"))
            true
        }

        // ---- 5. Dates, Relative Time, Seasons, Weekdays, Time of Day ----
        // "between 2022 and 2024" / "from 2022 to 2024"
        consume(Regex("""\b(?:between|from)\s+((?:19|20)\d{2})\s+(?:and|to|-)\s+((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.YEAR, "${m.groupValues[1]}..${m.groupValues[2]}"))
            true
        }

        // "last 7 days", "past 2 weeks", "last 3 months", "past 1 year"
        consume(
            Regex(
                """\b(?:in\s+the\s+|from\s+the\s+)?(?:last|past)\s+(\d+)\s+(days?|weeks?|months?|years?)\b""",
                RegexOption.IGNORE_CASE
            )
        ) { m ->
            val n = m.groupValues[1]
            val unit = when (m.groupValues[2].lowercase(Locale.ROOT).first()) {
                'd' -> "d"
                'w' -> "w"
                'm' -> "m"
                'y' -> "y"
                else -> return@consume false
            }
            clauses.add(clause(SearchOperatorKey.AGE, "<=$n$unit"))
            true
        }

        // Relative calendar phrases
        consume(Regex("""\b(?:from\s+|taken\s+|in\s+)?today\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.DATE, "today"))
            true
        }
        consume(Regex("""\b(?:from\s+|taken\s+|in\s+)?yesterday\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.DATE, "yesterday"))
            true
        }
        consume(Regex("""\b(?:from\s+|in\s+)?this\s+week\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.DATE, "thisweek"))
            true
        }
        consume(Regex("""\b(?:from\s+|in\s+)?last\s+week\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.DATE, "lastweek"))
            true
        }
        consume(Regex("""\b(?:from\s+|in\s+)?this\s+month\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.DATE, "thismonth"))
            true
        }
        consume(Regex("""\b(?:from\s+|in\s+)?last\s+month\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.DATE, "lastmonth"))
            true
        }
        consume(Regex("""\b(?:from\s+|in\s+)?this\s+year\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.YEAR, currentYear.toString()))
            true
        }
        consume(Regex("""\b(?:from\s+|in\s+)?last\s+year\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.YEAR, (currentYear - 1).toString()))
            true
        }

        // "before March 2025" / "after 2023" / "since Jan 2026"
        consume(Regex("""\b(?:before|prior\s+to)\s+($MONTHS_PATTERN)\s+((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            val monthNum = SearchQueryParser.parseMonth(m.groupValues[1]) ?: return@consume false
            clauses.add(clause(SearchOperatorKey.BEFORE, "${m.groupValues[2]}-${"%02d".format(monthNum)}"))
            true
        }
        consume(Regex("""\b(?:after|since)\s+($MONTHS_PATTERN)\s+((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            val monthNum = SearchQueryParser.parseMonth(m.groupValues[1]) ?: return@consume false
            clauses.add(clause(SearchOperatorKey.AFTER, "${m.groupValues[2]}-${"%02d".format(monthNum)}"))
            true
        }
        consume(Regex("""\b(?:before|prior\s+to)\s+((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.BEFORE, m.groupValues[1]))
            true
        }
        consume(Regex("""\b(?:after|since)\s+((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.AFTER, m.groupValues[1]))
            true
        }

        // "last summer", "this winter", "summer 2025", "in spring"
        consume(Regex("""\b(last|this)\s+($SEASONS_PATTERN)\b""", RegexOption.IGNORE_CASE)) { m ->
            val modifier = m.groupValues[1].lowercase(Locale.ROOT)
            val season = m.groupValues[2].lowercase(Locale.ROOT)
            val resolvedYear = resolveSeasonYear(season, modifier == "last", currentYear, currentMonth)
            clauses.add(clause(SearchOperatorKey.SEASON, season))
            clauses.add(clause(SearchOperatorKey.YEAR, resolvedYear.toString()))
            true
        }
        consume(Regex("""\b(?:in\s+|from\s+|during\s+)?($SEASONS_PATTERN)\s+(?:of\s+)?((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.SEASON, m.groupValues[1].lowercase(Locale.ROOT)))
            clauses.add(clause(SearchOperatorKey.YEAR, m.groupValues[2]))
            true
        }
        consume(Regex("""\b(?:in|during|from)\s+($SEASONS_PATTERN)\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.SEASON, m.groupValues[1].lowercase(Locale.ROOT)))
            true
        }

        // "March 2026" / "in Mar 2025" / "last March" / "in December"
        consume(Regex("""\b(?:in\s+|from\s+|during\s+)?($MONTHS_PATTERN)\s+((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            val monthNum = SearchQueryParser.parseMonth(m.groupValues[1]) ?: return@consume false
            clauses.add(clause(SearchOperatorKey.MONTH, SearchQueryParser.monthShortName(monthNum).lowercase(Locale.ROOT)))
            clauses.add(clause(SearchOperatorKey.YEAR, m.groupValues[2]))
            true
        }
        consume(Regex("""\blast\s+($MONTHS_PATTERN)\b""", RegexOption.IGNORE_CASE)) { m ->
            val monthNum = SearchQueryParser.parseMonth(m.groupValues[1]) ?: return@consume false
            val targetYear = if (monthNum < currentMonth) currentYear else currentYear - 1
            clauses.add(clause(SearchOperatorKey.MONTH, SearchQueryParser.monthShortName(monthNum).lowercase(Locale.ROOT)))
            clauses.add(clause(SearchOperatorKey.YEAR, targetYear.toString()))
            true
        }
        consume(Regex("""\b(?:in|from|during)\s+($MONTHS_PATTERN)\b""", RegexOption.IGNORE_CASE)) { m ->
            val monthNum = SearchQueryParser.parseMonth(m.groupValues[1]) ?: return@consume false
            clauses.add(clause(SearchOperatorKey.MONTH, SearchQueryParser.monthShortName(monthNum).lowercase(Locale.ROOT)))
            true
        }

        // Standalone 4-digit year ("in 2025", "from 2024", or bare "2025" when other tokens exist)
        consume(Regex("""\b(?:in|from|during|year)\s+((?:19|20)\d{2})\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.YEAR, m.groupValues[1]))
            true
        }
        if (working.split(' ').size > 1) {
            consume(Regex("""\b((?:19|20)\d{2})\b""")) { m ->
                clauses.add(clause(SearchOperatorKey.YEAR, m.groupValues[1]))
                true
            }
        }

        // Weekdays & weekends ("on weekends", "on Sunday", "weekend").
        // Short 3-letter abbreviations ("sun", "mon", ...) require an explicit preposition so words like "sun" aren't hijacked.
        consume(FULL_WEEKDAY_REGEX) { m ->
            val raw = m.groupValues[1].lowercase(Locale.ROOT)
            if (SearchQueryParser.parseDayOfWeek(raw) != null) {
                clauses.add(clause(SearchOperatorKey.DAY, raw))
                true
            } else false
        }
        consume(SHORT_WEEKDAY_REGEX) { m ->
            val raw = m.groupValues[1].lowercase(Locale.ROOT)
            if (SearchQueryParser.parseDayOfWeek(raw) != null) {
                clauses.add(clause(SearchOperatorKey.DAY, raw))
                true
            } else false
        }

        // Time of day ("at night", "in the morning", "golden hour", "evening", "afternoon")
        consume(Regex("""\b(?:at|in\s+the|during\s+the)\s+(morning|afternoon|evening|night|midnight|dawn|dusk|noon)\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.TIME, m.groupValues[1].lowercase(Locale.ROOT)))
            true
        }
        consume(Regex("""\bgolden\s+hour\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.TIME, "goldenhour"))
            true
        }

        // ---- 6. Resolution, Orientation, Traits, Sources ----
        consume(Regex("""\b(4k|uhd|2160p|1080p|fhd)\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.RESOLUTION, m.groupValues[1].lowercase(Locale.ROOT)))
            true
        }
        consume(Regex("""\b(portrait|vertical|landscape|horizontal|panorama|pano)\s+(?:photos?|pictures?|pics?|images?|videos?|shots?)\b""", RegexOption.IGNORE_CASE)) { m ->
            val orient = m.groupValues[1].lowercase(Locale.ROOT)
            clauses.add(clause(SearchOperatorKey.ORIENTATION, orient))
            if (m.value.lowercase(Locale.ROOT).contains("video")) {
                clauses.add(clause(SearchOperatorKey.TYPE, "video"))
            }
            true
        }
        consume(Regex("""\b(?:group\s+(?:photos?|pictures?|pics?|shots?))\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.IS, "group"))
            true
        }
        consume(Regex("""\b(?:solo\s+(?:photos?|pictures?|pics?|shots?))\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.IS, "solo"))
            true
        }
        consume(Regex("""\b(?:couple\s+(?:photos?|pictures?|pics?|shots?))\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.IS, "couple"))
            true
        }
        consume(Regex("""\b(?:edited|hdr|burst)\s+(?:photos?|pictures?|pics?|images?|shots?)\b""", RegexOption.IGNORE_CASE)) { m ->
            clauses.add(clause(SearchOperatorKey.IS, m.value.substringBefore(' ').lowercase(Locale.ROOT)))
            true
        }
        consume(Regex("""\braw\s+(?:photos?|images?|files?)\b""", RegexOption.IGNORE_CASE)) {
            clauses.add(clause(SearchOperatorKey.IS, "raw"))
            true
        }

        // ---- 7. Entity Resolution against Real Library People, Places, Albums, Folders, Tags ----
        val ubStart = """(?<![\p{L}\p{N}_])"""
        val ubEnd = """(?![\p{L}\p{N}_])"""
        val hasMultipleWords = original.split(Regex("\\s+")).size > 1
        if (knownEntities.peopleNames.isNotEmpty()) {
            val sortedPeople = knownEntities.peopleNames
                .map { it.trim() }
                .filter { it.length >= 2 }
                .sortedByDescending { it.length }
            val matchedPersonClauses = mutableListOf<Pair<Int, SearchOperatorClause>>()
            for (person in sortedPeople) {
                val escaped = Regex.escape(person)
                // Negated person: "without Mom" / "not Mom"
                val negRegex = Regex("""\b(?:without|not|no|excluding)\s+$escaped$ubEnd""", RegexOption.IGNORE_CASE)
                val negMatch = negRegex.find(working)
                if (negMatch != null) {
                    val pos = negRegex.find(original)?.range?.first ?: negMatch.range.first
                    working = negRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                    matchedPersonClauses.add(pos to clause(SearchOperatorKey.PERSON, person, negated = true))
                    continue
                }
                // Prepositional or multi-word person mention: "of Mom", "with Mom", or "Mom beach"
                val prepRegex = Regex("""\b(?:of|with|featuring|by)\s+$escaped$ubEnd""", RegexOption.IGNORE_CASE)
                val bareRegex = Regex("""$ubStart$escaped$ubEnd""", RegexOption.IGNORE_CASE)
                val prepMatch = prepRegex.find(working)
                val bareMatch = if (prepMatch == null && hasMultipleWords) bareRegex.find(working) else null
                when {
                    prepMatch != null -> {
                        val pos = prepRegex.find(original)?.range?.first ?: prepMatch.range.first
                        working = prepRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                        matchedPersonClauses.add(pos to clause(SearchOperatorKey.PERSON, person))
                    }
                    bareMatch != null -> {
                        val pos = bareRegex.find(original)?.range?.first ?: bareMatch.range.first
                        working = bareRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                        matchedPersonClauses.add(pos to clause(SearchOperatorKey.PERSON, person))
                    }
                }
            }
            val orderedPersons = matchedPersonClauses.sortedBy { it.first }.map { it.second }
            val positivePersons = orderedPersons.filter { !it.negated }
            val negatedPersons = orderedPersons.filter { it.negated }
            if (positivePersons.size >= 2 && Regex("""\bor\b""", RegexOption.IGNORE_CASE).containsMatchIn(original)) {
                clauses.add(clause(SearchOperatorKey.PERSON, positivePersons.joinToString("|") { it.rawValue }))
            } else {
                positivePersons.forEach { clauses.add(it) }
            }
            negatedPersons.forEach { clauses.add(it) }
        }

        if (knownEntities.placeNames.isNotEmpty()) {
            val sortedPlaces = knownEntities.placeNames
                .map { it.trim() }
                .filter { it.length >= 2 }
                .sortedByDescending { it.length }
            val positivePlaces = mutableListOf<String>()
            for (place in sortedPlaces) {
                val escaped = Regex.escape(place)
                val negRegex = Regex("""\b(?:not\s+in|without|outside|excluding)\s+$escaped$ubEnd""", RegexOption.IGNORE_CASE)
                val prepRegex = Regex("""\b(?:in|at|from|near)\s+$escaped$ubEnd""", RegexOption.IGNORE_CASE)
                val bareRegex = Regex("""$ubStart$escaped$ubEnd""", RegexOption.IGNORE_CASE)
                when {
                    negRegex.containsMatchIn(working) -> {
                        working = negRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                        clauses.add(clause(SearchOperatorKey.PLACE, place, negated = true))
                    }
                    prepRegex.containsMatchIn(working) -> {
                        working = prepRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                        positivePlaces.add(place)
                    }
                    hasMultipleWords && bareRegex.containsMatchIn(working) -> {
                        working = bareRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                        positivePlaces.add(place)
                    }
                }
            }
            if (positivePlaces.size >= 2 && Regex("""\bor\b""", RegexOption.IGNORE_CASE).containsMatchIn(original)) {
                clauses.add(clause(SearchOperatorKey.PLACE, positivePlaces.joinToString("|")))
            } else {
                positivePlaces.forEach { clauses.add(clause(SearchOperatorKey.PLACE, it)) }
            }
        }

        if (knownEntities.albumNames.isNotEmpty()) {
            val sortedAlbums = knownEntities.albumNames
                .map { it.trim() }
                .filter { it.length >= 2 }
                .sortedByDescending { it.length }
            for (album in sortedAlbums) {
                val escaped = Regex.escape(album)
                val prepRegex = Regex("""\b(?:in|from)\s+(?:album\s+)?$escaped(?:\s+album)?$ubEnd""", RegexOption.IGNORE_CASE)
                if (prepRegex.containsMatchIn(working)) {
                    working = prepRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                    clauses.add(clause(SearchOperatorKey.ALBUM, album))
                }
            }
        }

        if (knownEntities.folderNames.isNotEmpty()) {
            val sortedFolders = knownEntities.folderNames
                .map { it.trim() }
                .filter { it.length >= 2 }
                .sortedByDescending { it.length }
            for (folder in sortedFolders) {
                val escaped = Regex.escape(folder)
                val prepRegex = Regex("""\b(?:in|from)\s+(?:folder\s+)?$escaped(?:\s+folder)?$ubEnd""", RegexOption.IGNORE_CASE)
                if (prepRegex.containsMatchIn(working)) {
                    working = prepRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                    clauses.add(clause(SearchOperatorKey.FOLDER, folder))
                }
            }
        }

        if (knownEntities.tagNames.isNotEmpty()) {
            val sortedTags = knownEntities.tagNames
                .map { it.trim() }
                .filter { it.length >= 2 }
                .sortedByDescending { it.length }
            for (tag in sortedTags) {
                val escaped = Regex.escape(tag)
                val prepRegex = Regex("""\b(?:tagged|with\s+tag)\s+$escaped$ubEnd""", RegexOption.IGNORE_CASE)
                if (prepRegex.containsMatchIn(working)) {
                    working = prepRegex.replace(working, " ").replace(Regex("\\s+"), " ").trim()
                    clauses.add(clause(SearchOperatorKey.TAG, tag))
                }
            }
        }

        // ---- 7b. Generic Negated Free-Text Terms ("without sunset", "excluding receipt") ----
        consume(Regex("""\b(?:without|excluding|except)\s+([\p{L}\p{M}\p{N}_-]{2,})""", RegexOption.IGNORE_CASE)) { m ->
            val term = m.groupValues[1].lowercase(Locale.ROOT)
            if (term !in STOPWORDS) {
                excludedTerms.add(term)
                true
            } else false
        }

        // ---- 8. Token-level Media Type, Trait, Source & Stopword Filtering ----
        val rawTokens = working.split(Regex("\\s+")).filter { it.isNotBlank() }
        val remaining = mutableListOf<String>()
        var extractedPhotoHint = false

        for (tok in rawTokens) {
            val lower = tok.lowercase(Locale.ROOT).trim(',', '.', ':', '\'', '"')
            if (lower.isEmpty()) continue

            when {
                lower in VIDEO_WORDS -> {
                    if (clauses.none { it.key == SearchOperatorKey.TYPE && !it.negated }) {
                        clauses.add(clause(SearchOperatorKey.TYPE, "video"))
                    }
                }
                lower in GIF_WORDS -> {
                    if (clauses.none { it.key == SearchOperatorKey.TYPE && !it.negated }) {
                        clauses.add(clause(SearchOperatorKey.TYPE, "gif"))
                    }
                }
                lower in SCREENSHOT_WORDS -> {
                    clauses.add(clause(SearchOperatorKey.TYPE, "screenshot"))
                }
                lower in FAVORITE_WORDS -> {
                    clauses.add(clause(SearchOperatorKey.IS, "favorite"))
                }
                lower in SELFIE_WORDS -> {
                    clauses.add(clause(SearchOperatorKey.IS, "selfie"))
                }
                lower in SOURCE_WORDS -> {
                    val normalizedSource = if (lower == "downloaded") "downloads" else lower
                    clauses.add(clause(SearchOperatorKey.SOURCE, normalizedSource))
                }
                lower in GENERIC_MEDIA_WORDS -> {
                    // Only treat "photos"/"images" as a type filter when accompanied by other criteria
                    // or descriptive words; a lone query "photo" remains a normal keyword.
                    if (rawTokens.size > 1 || clauses.isNotEmpty()) {
                        extractedPhotoHint = true
                    } else {
                        remaining.add(tok)
                    }
                }
                lower in STOPWORDS -> {
                    // Drop conversational filler when there are other clauses or content words.
                }
                else -> remaining.add(tok)
            }
        }

        if (extractedPhotoHint && clauses.none { it.key == SearchOperatorKey.TYPE }) {
            clauses.add(clause(SearchOperatorKey.TYPE, "photo"))
        }

        // If everything was dropped as stopwords (e.g., user typed just "the"), keep original tokens.
        val finalKeywords = if (clauses.isEmpty() && excludedTerms.isEmpty() && remaining.isEmpty()) {
            original.split(Regex("\\s+")).filter { it.isNotBlank() }
        } else {
            remaining
        }

        val semanticQuery = finalKeywords.joinToString(" ").trim()

        return NaturalLanguageParseResult(
            extractedClauses = clauses,
            excludedTerms = excludedTerms,
            remainingKeywords = finalKeywords,
            semanticQuery = semanticQuery
        )
    }

    private fun normalizeDurationUnit(rawUnit: String): String = when (rawUnit.lowercase(Locale.ROOT).first()) {
        's' -> "s"
        'm' -> "m"
        'h' -> "h"
        else -> "s"
    }

    private fun resolveSeasonYear(
        season: String,
        isLast: Boolean,
        currentYear: Int,
        currentMonth: Int
    ): Int {
        if (!isLast) return currentYear
        val seasonEndMonth = when (season) {
            "spring" -> 5
            "summer" -> 8
            "monsoon", "rainy" -> 9
            "autumn", "fall" -> 11
            "winter" -> 2
            else -> 12
        }
        // If that season already finished earlier this calendar year, "last <season>" is this year;
        // otherwise it refers to the previous calendar year.
        return if (currentMonth > seasonEndMonth) currentYear else currentYear - 1
    }
}
