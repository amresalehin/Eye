package com.amresalehin.emregallery.ai.research

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

data class ResearchDateBounds(
    val startInclusiveMillis: Long?,
    val endExclusiveMillis: Long?
) {
    fun matches(timestampMillis: Long): Boolean {
        if (startInclusiveMillis != null && timestampMillis < startInclusiveMillis) return false
        if (endExclusiveMillis != null && timestampMillis >= endExclusiveMillis) return false
        return true
    }

    fun matchesAny(timestampsMillis: Collection<Long>): Boolean {
        if (timestampsMillis.isEmpty()) return false
        return timestampsMillis.any { matches(it) }
    }
}

data class ParsedResearchQuery(
    val rawQuery: String,
    val cleanQuery: String,
    val dateBounds: ResearchDateBounds?,
    val requiredFileGlobs: List<String>,
    val excludedFileGlobs: List<String>,
    val requiredTerms: List<String>,
    val excludedTerms: List<String>,
    val filterTerms: List<String>
) {
    val hasFilters: Boolean
        get() = dateBounds != null ||
            requiredFileGlobs.isNotEmpty() ||
            excludedFileGlobs.isNotEmpty() ||
            requiredTerms.isNotEmpty() ||
            excludedTerms.isNotEmpty()
}

/**
 * Native Kotlin port of Khoj's search filter suite (`DateFilter`, `FileFilter`, `WordFilter`),
 * optimized for zero-allocation-overhead on-device Vault & knowledge filtering.
 *
 * Supported syntax:
 * - Date filters: `dt>="last week"`, `dt<"tomorrow"`, `dt:"2025-12"`, `dt>="2 years ago"`
 * - File filters: `file:"notes/<glob>.md"`, `-file:"archive/<glob>"`
 * - Word/phrase filters: `+"exact phrase"`, `-"blocked"`
 */
object ResearchQueryFilters {

    private val DATE_FILTER_REGEX = Regex("""dt([:><=]{1,2})["'‘’](.*?)["'‘’]""")
    private val REQUIRED_FILE_REGEX = Regex("""(?<!-)file:["'‘’](.+?)["'‘’]""")
    private val EXCLUDED_FILE_REGEX = Regex("""-file:["'‘’](.+?)["'‘’]""")
    private val REQUIRED_WORD_REGEX = Regex("""\+["'‘’]([^"'‘’]+)["'‘’]""")
    private val EXCLUDED_WORD_REGEX = Regex("""-["'‘’]([^"'‘’]+)["'‘’]""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
    private val ORDINAL_REGEX = Regex("""\b(\d{1,2})(?:st|nd|rd|th)\b""", RegexOption.IGNORE_CASE)
    private val RELATIVE_OFFSET_REGEX = Regex(
        """\b(\d+)\s+(day|days|week|weeks|month|months|year|years)\s+(ago|later|from now|from today)\b""",
        RegexOption.IGNORE_CASE
    )

    private val MONTHS_FULL = listOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december"
    )
    private val MONTHS_ABBR = listOf(
        "jan", "feb", "mar", "apr", "may", "jun",
        "jul", "aug", "sep", "oct", "nov", "dec"
    )
    private val MONTH_ALTERNATION = (MONTHS_FULL + MONTHS_ABBR).distinct().joinToString("|")

    private val ISO_DATE_REGEX = Regex("""\b(\d{4})[-/](\d{2})[-/](\d{2})\b""")
    private val DMY_DATE_REGEX = Regex("""\b(\d{2})[-/.](\d{2})[-/.](\d{4})\b""")
    private val YEAR_MONTH_REGEX = Regex("""\b(\d{4})-(\d{2})\b""")
    private val NATURAL_DMY_REGEX = Regex(
        """\b(\d{1,2})(?:st|nd|rd|th)?\s+($MONTH_ALTERNATION)\s+(\d{4})\b""",
        RegexOption.IGNORE_CASE
    )
    private val NATURAL_MDY_REGEX = Regex(
        """\b($MONTH_ALTERNATION)\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})\b""",
        RegexOption.IGNORE_CASE
    )
    private val NATURAL_MY_REGEX = Regex(
        """\b($MONTH_ALTERNATION)\s+(\d{4})\b""",
        RegexOption.IGNORE_CASE
    )

    private val PARSE_FORMATTERS: List<DateTimeFormatter> = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.US),
        DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.US),
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.US),
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMMM yyyy").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d MMM yyyy").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMMM d yyyy").toFormatter(Locale.US),
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMM d yyyy").toFormatter(Locale.US)
    )

    fun parse(
        rawQuery: String,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ParsedResearchQuery {
        val filterTerms = ArrayList<String>()

        val dateMatches = DATE_FILTER_REGEX.findAll(rawQuery).toList()
        dateMatches.forEach { filterTerms += "dt${it.groupValues[1]}'${it.groupValues[2]}'" }
        val dateBounds = computeEffectiveDateBounds(dateMatches, nowMillis, zoneId)

        val excludedFiles = EXCLUDED_FILE_REGEX.findAll(rawQuery).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        excludedFiles.forEach { filterTerms += "-file:\"$it\"" }

        val withoutExcludedFiles = EXCLUDED_FILE_REGEX.replace(rawQuery, " ")
        val requiredFiles = REQUIRED_FILE_REGEX.findAll(withoutExcludedFiles).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        requiredFiles.forEach { filterTerms += "file:\"$it\"" }

        val withoutFiles = REQUIRED_FILE_REGEX.replace(withoutExcludedFiles, " ")
        val withoutDates = DATE_FILTER_REGEX.replace(withoutFiles, " ")

        val requiredTerms = REQUIRED_WORD_REGEX.findAll(withoutDates).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        requiredTerms.forEach { filterTerms += "+\"$it\"" }

        val excludedTerms = EXCLUDED_WORD_REGEX.findAll(withoutDates).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        excludedTerms.forEach { filterTerms += "-\"$it\"" }

        val cleanQuery = EXCLUDED_WORD_REGEX.replace(REQUIRED_WORD_REGEX.replace(withoutDates, " "), " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

        return ParsedResearchQuery(
            rawQuery = rawQuery,
            cleanQuery = cleanQuery,
            dateBounds = dateBounds,
            requiredFileGlobs = requiredFiles,
            excludedFileGlobs = excludedFiles,
            requiredTerms = requiredTerms,
            excludedTerms = excludedTerms,
            filterTerms = filterTerms
        )
    }

    fun matches(
        parsed: ParsedResearchQuery,
        filePath: String,
        content: String,
        modifiedAtMillis: Long? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (!parsed.hasFilters) return true

        val normalizedPath = filePath.replace('\\', '/')
        if (parsed.requiredFileGlobs.isNotEmpty()) {
            val anyRequired = parsed.requiredFileGlobs.any { glob ->
                globToRegex(glob).containsMatchIn(normalizedPath)
            }
            if (!anyRequired) return false
        }
        if (parsed.excludedFileGlobs.isNotEmpty()) {
            val anyExcluded = parsed.excludedFileGlobs.any { glob ->
                globToRegex(glob).containsMatchIn(normalizedPath)
            }
            if (anyExcluded) return false
        }

        val lowerContent = content.lowercase(Locale.ROOT)
        for (req in parsed.requiredTerms) {
            if (!lowerContent.contains(req.lowercase(Locale.ROOT))) return false
        }
        for (exc in parsed.excludedTerms) {
            if (lowerContent.contains(exc.lowercase(Locale.ROOT))) return false
        }

        val bounds = parsed.dateBounds
        if (bounds != null) {
            val contentDates = extractDatesMillis(content, zoneId)
            val contentMatched = bounds.matchesAny(contentDates)
            val mtimeMatched = modifiedAtMillis != null && bounds.matches(modifiedAtMillis)
            if (!contentMatched && !mtimeMatched) return false
        }

        return true
    }

    fun globToRegex(glob: String): Regex {
        val sb = StringBuilder()
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '(', ')', '+', '|', '^', '$', '[', ']', '{', '}', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    /**
     * Extract structured and natural dates from text content (ported from Khoj `DateFilter.extract_dates`).
     */
    fun extractDatesMillis(
        content: String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<Long> {
        if (content.isBlank()) return emptyList()
        val found = LinkedHashSet<Long>()

        fun addDate(date: LocalDate) {
            found += date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        }

        ISO_DATE_REGEX.findAll(content).forEach { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mo = m.groupValues[2].toIntOrNull() ?: return@forEach
            val d = m.groupValues[3].toIntOrNull() ?: return@forEach
            runCatching { addDate(LocalDate.of(y, mo, d)) }
        }
        DMY_DATE_REGEX.findAll(content).forEach { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mo = m.groupValues[2].toIntOrNull() ?: return@forEach
            val y = m.groupValues[3].toIntOrNull() ?: return@forEach
            runCatching { addDate(LocalDate.of(y, mo, d)) }
        }
        NATURAL_DMY_REGEX.findAll(content).forEach { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return@forEach
            val mo = parseMonthNumber(m.groupValues[2]) ?: return@forEach
            val y = m.groupValues[3].toIntOrNull() ?: return@forEach
            runCatching { addDate(LocalDate.of(y, mo, d)) }
        }
        NATURAL_MDY_REGEX.findAll(content).forEach { m ->
            val mo = parseMonthNumber(m.groupValues[1]) ?: return@forEach
            val d = m.groupValues[2].toIntOrNull() ?: return@forEach
            val y = m.groupValues[3].toIntOrNull() ?: return@forEach
            runCatching { addDate(LocalDate.of(y, mo, d)) }
        }
        NATURAL_MY_REGEX.findAll(content).forEach { m ->
            val mo = parseMonthNumber(m.groupValues[1]) ?: return@forEach
            val y = m.groupValues[2].toIntOrNull() ?: return@forEach
            runCatching { addDate(LocalDate.of(y, mo, 1)) }
        }
        return found.toList()
    }

    private fun computeEffectiveDateBounds(
        matches: List<MatchResult>,
        nowMillis: Long,
        zoneId: ZoneId
    ): ResearchDateBounds? {
        if (matches.isEmpty()) return null
        var effectiveStart: Long? = null
        var effectiveEnd: Long? = null
        var anyParsed = false

        for (match in matches) {
            val op = match.groupValues[1]
            val expr = match.groupValues[2].trim()
            val (rangeStart, rangeEnd) = parseDateExpressionRange(expr, nowMillis, zoneId) ?: continue
            anyParsed = true
            val (candStart, candEnd) = when (op) {
                ">" -> rangeEnd to null
                ">=" -> rangeStart to null
                "<" -> null to rangeStart
                "<=" -> null to rangeEnd
                ":", "=", "==" -> rangeStart to rangeEnd
                else -> continue
            }
            if (candStart != null) {
                effectiveStart = if (effectiveStart == null) candStart else maxOf(effectiveStart, candStart)
            }
            if (candEnd != null) {
                effectiveEnd = if (effectiveEnd == null) candEnd else minOf(effectiveEnd, candEnd)
            }
        }

        if (!anyParsed) return null
        if (effectiveStart != null && effectiveEnd != null && effectiveStart > effectiveEnd) {
            return null
        }
        return ResearchDateBounds(effectiveStart, effectiveEnd)
    }

    internal fun parseDateExpressionRange(
        rawExpr: String,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<Long, Long>? {
        val expr = rawExpr.trim().lowercase(Locale.ROOT).replace(",", "")
        if (expr.isEmpty()) return null
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()

        fun dayRange(date: LocalDate): Pair<Long, Long> =
            date.atStartOfDay(zoneId).toInstant().toEpochMilli() to
                date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        fun monthRange(ym: YearMonth): Pair<Long, Long> =
            ym.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli() to
                ym.plusMonths(1).atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        fun yearRange(year: Int): Pair<Long, Long> =
            LocalDate.of(year, 1, 1).atStartOfDay(zoneId).toInstant().toEpochMilli() to
                LocalDate.of(year + 1, 1, 1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        when (expr) {
            "today", "now" -> return dayRange(today)
            "yesterday" -> return dayRange(today.minusDays(1))
            "tomorrow" -> return dayRange(today.plusDays(1))
            "this week" -> return today.minusDays(6).atStartOfDay(zoneId).toInstant().toEpochMilli() to
                today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            "last week" -> return today.minusDays(7).atStartOfDay(zoneId).toInstant().toEpochMilli() to
                today.atStartOfDay(zoneId).toInstant().toEpochMilli()
            "next week" -> return today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() to
                today.plusDays(8).atStartOfDay(zoneId).toInstant().toEpochMilli()
            "this month" -> return monthRange(YearMonth.from(today))
            "last month" -> return monthRange(YearMonth.from(today).minusMonths(1))
            "next month" -> return monthRange(YearMonth.from(today).plusMonths(1))
            "this year" -> return yearRange(today.year)
            "last year" -> return yearRange(today.year - 1)
            "next year" -> return yearRange(today.year + 1)
        }

        val relMatch = RELATIVE_OFFSET_REGEX.find(expr)
        if (relMatch != null) {
            val amount = relMatch.groupValues[1].toLongOrNull() ?: return null
            val unit = relMatch.groupValues[2].lowercase(Locale.ROOT)
            val direction = relMatch.groupValues[3].lowercase(Locale.ROOT)
            val isFuture = direction != "ago"
            val signed = if (isFuture) amount else -amount
            return when {
                unit.startsWith("day") -> dayRange(today.plusDays(signed))
                unit.startsWith("week") -> {
                    val anchor = today.plusWeeks(signed)
                    anchor.minusDays(7).atStartOfDay(zoneId).toInstant().toEpochMilli() to
                        anchor.atStartOfDay(zoneId).toInstant().toEpochMilli()
                }
                unit.startsWith("month") -> monthRange(YearMonth.from(today.plusMonths(signed)))
                unit.startsWith("year") -> yearRange(today.plusYears(signed).year)
                else -> null
            }
        }

        // Pure 4-digit year e.g. "2025"
        if (expr.length == 4 && expr.all { it.isDigit() }) {
            val year = expr.toIntOrNull() ?: return null
            if (year in 1900..2200) return yearRange(year)
        }

        // YYYY-MM
        val ymMatch = YEAR_MONTH_REGEX.matchEntire(expr)
        if (ymMatch != null) {
            val y = ymMatch.groupValues[1].toIntOrNull() ?: return null
            val m = ymMatch.groupValues[2].toIntOrNull() ?: return null
            return runCatching { monthRange(YearMonth.of(y, m)) }.getOrNull()
        }

        // Month YYYY
        val myMatch = NATURAL_MY_REGEX.matchEntire(expr)
        if (myMatch != null) {
            val m = parseMonthNumber(myMatch.groupValues[1]) ?: return null
            val y = myMatch.groupValues[2].toIntOrNull() ?: return null
            return runCatching { monthRange(YearMonth.of(y, m)) }.getOrNull()
        }

        // Structured or natural exact dates
        val cleaned = ORDINAL_REGEX.replace(expr, "$1")
        for (formatter in PARSE_FORMATTERS) {
            val parsed = runCatching { LocalDate.parse(cleaned, formatter) }.getOrNull()
            if (parsed != null) return dayRange(parsed)
        }

        return null
    }

    private fun parseMonthNumber(token: String): Int? {
        val lower = token.lowercase(Locale.ROOT)
        val fullIdx = MONTHS_FULL.indexOf(lower)
        if (fullIdx >= 0) return fullIdx + 1
        val abbrIdx = MONTHS_ABBR.indexOf(lower)
        if (abbrIdx >= 0) return abbrIdx + 1
        return null
    }
}
