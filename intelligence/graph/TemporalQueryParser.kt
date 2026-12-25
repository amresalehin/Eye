package com.amresalehin.emregallery.intelligence.graph

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class TemporalDateRange(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val matchedExpression: String
) {
    fun toIsoDateSet(): Set<String> {
        val out = LinkedHashSet<String>()
        var cursor = startDate
        // Guard against pathological multi-decade ranges on mobile
        var count = 0
        while (!cursor.isAfter(endDate) && count < 3660) {
            out.add(cursor.toString())
            cursor = cursor.plusDays(1)
            count++
        }
        return out
    }

    fun startEpochMillis(zoneId: ZoneId = ZoneId.systemDefault()): Long =
        startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()

    fun endEpochMillisExclusive(zoneId: ZoneId = ZoneId.systemDefault()): Long =
        endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
}

/**
 * Pure-Kotlin port and mobile optimization of paulvisciano/knowledge-graph's
 * natural-language date-range, single-date, and EXIF timestamp parsers
 * (from `mcp-services/src/knowledge_graph_mcp/server.py` and `ui/.../Layout.ts`).
 *
 * Used by:
 * 1. `VaultGroundedQaEngine` for structured temporal graph filtering ("last month", "August 2026").
 * 2. `KnowledgeGraphStore` for linking notes/journal entries to explicit `Date` hub nodes.
 * 3. `TimeDepthGraphLayout` / `ConstellationScreen` for AI-driven camera navigation.
 */
object TemporalQueryParser {

    private val MONTH_MAP: Map<String, Int> = mapOf(
        "january" to 1, "jan" to 1,
        "february" to 2, "feb" to 2,
        "march" to 3, "mar" to 3,
        "april" to 4, "apr" to 4,
        "may" to 5,
        "june" to 6, "jun" to 6,
        "july" to 7, "jul" to 7,
        "august" to 8, "aug" to 8,
        "september" to 9, "sep" to 9, "sept" to 9,
        "october" to 10, "oct" to 10,
        "november" to 11, "nov" to 11,
        "december" to 12, "dec" to 12
    )

    private val MONTH_ALT = MONTH_MAP.keys.sortedByDescending { it.length }.joinToString("|")

    private val RE_MONTH_YEAR = Regex(
        "\\b($MONTH_ALT)\\s+(\\d{4})\\b",
        RegexOption.IGNORE_CASE
    )
    private val RE_BARE_MONTH = Regex(
        "\\b($MONTH_ALT)\\b(?!\\s+\\d)",
        RegexOption.IGNORE_CASE
    )
    private val RE_ISO_DATE = Regex("\\b(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})\\b")
    private val RE_NUMERIC_DATE = Regex("\\b(\\d{1,2})[-/](\\d{1,2})[-/](\\d{2,4})\\b")
    private val RE_MONTH_DAY_YEAR = Regex(
        "\\b($MONTH_ALT)\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?\\b",
        RegexOption.IGNORE_CASE
    )
    private val RE_DAY_MONTH_YEAR = Regex(
        "\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+($MONTH_ALT)(?:,?\\s+(\\d{4}))?\\b",
        RegexOption.IGNORE_CASE
    )
    private val RE_EXIF_COLON = Regex("^(\\d{4}):(\\d{2}):(\\d{2})\\s+(\\d{2}):(\\d{2})(?::(\\d{2}))?$")
    private val RE_EXIF_FRIENDLY = Regex("^(\\d{4})-(\\d{2})-(\\d{2})\\s+at\\s+(\\d{2}):(\\d{2})$")

    /**
     * Scans query or navigation text for a date range expression.
     * Supports relative expressions ("today", "yesterday", "this week", "last week",
     * "this month", "last month", "this year", "last year"), Month + Year, and bare months.
     */
    fun scanDateRange(
        text: String,
        today: LocalDate = LocalDate.now()
    ): TemporalDateRange? {
        if (text.isBlank()) return null
        val low = text.lowercase(Locale.ROOT)

        fun hasPhrase(phrase: String): Boolean =
            Regex("\\b${Regex.escape(phrase)}\\b").containsMatchIn(low)

        if (hasPhrase("this month")) {
            return TemporalDateRange(today.withDayOfMonth(1), today, "this month")
        }
        if (hasPhrase("last month")) {
            val firstLast = today.withDayOfMonth(1).minusMonths(1)
            val endLast = today.withDayOfMonth(1).minusDays(1)
            return TemporalDateRange(firstLast, endLast, "last month")
        }
        if (hasPhrase("this week")) {
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return TemporalDateRange(monday, today, "this week")
        }
        if (hasPhrase("last week")) {
            val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return TemporalDateRange(thisMonday.minusWeeks(1), thisMonday.minusDays(1), "last week")
        }
        if (hasPhrase("this year")) {
            return TemporalDateRange(LocalDate.of(today.year, 1, 1), today, "this year")
        }
        if (hasPhrase("last year")) {
            val y = today.year - 1
            return TemporalDateRange(LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31), "last year")
        }
        if (hasPhrase("today")) {
            return TemporalDateRange(today, today, "today")
        }
        if (hasPhrase("yesterday")) {
            val y = today.minusDays(1)
            return TemporalDateRange(y, y, "yesterday")
        }

        // Month + Year (e.g., "August 2026", "Aug 2026")
        RE_MONTH_YEAR.find(text)?.let { m ->
            val month = MONTH_MAP[m.groupValues[1].lowercase(Locale.ROOT)] ?: return@let
            val year = m.groupValues[2].toIntOrNull() ?: return@let
            val start = safeDate(year, month, 1) ?: return@let
            val end = start.withDayOfMonth(start.lengthOfMonth())
            return TemporalDateRange(start, end, m.value)
        }

        // Single explicit date promoted to a 1-day range if present before bare month
        scanSingleDate(text, today)?.let { single ->
            return TemporalDateRange(single, single, single.toString())
        }

        // Bare month name (e.g., "August") -> current year, capped at today if current month
        RE_BARE_MONTH.find(text)?.let { m ->
            val month = MONTH_MAP[m.groupValues[1].lowercase(Locale.ROOT)] ?: return@let
            val start = safeDate(today.year, month, 1) ?: return@let
            val rawEnd = start.withDayOfMonth(start.lengthOfMonth())
            val end = if (month == today.monthValue && rawEnd.isAfter(today)) today else rawEnd
            return TemporalDateRange(start, end, m.value)
        }

        return null
    }

    /**
     * Scans note or query text for the first explicit calendar date mention.
     * Supports ISO (`2026-07-22`), numeric (`07/22/2026`), and natural language
     * (`July 22`, `July 22nd, 2026`, `22 July 2026`).
     */
    fun scanSingleDate(
        text: String,
        today: LocalDate = LocalDate.now()
    ): LocalDate? {
        if (text.isBlank()) return null

        RE_ISO_DATE.find(text)?.let { m ->
            val d = safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            if (d != null) return d
        }

        RE_NUMERIC_DATE.find(text)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val rawY = m.groupValues[3].toInt()
            val year = if (rawY < 100) 2000 + rawY else rawY
            // Try MM/DD/YYYY first, then DD/MM/YYYY if first component > 12
            val d = if (a > 12) safeDate(year, b, a) else safeDate(year, a, b)
            if (d != null) return d
        }

        RE_MONTH_DAY_YEAR.find(text)?.let { m ->
            val month = MONTH_MAP[m.groupValues[1].lowercase(Locale.ROOT)] ?: return@let
            val day = m.groupValues[2].toInt()
            val year = m.groupValues[3].toIntOrNull() ?: today.year
            val d = safeDate(year, month, day)
            if (d != null) return d
        }

        RE_DAY_MONTH_YEAR.find(text)?.let { m ->
            val day = m.groupValues[1].toInt()
            val month = MONTH_MAP[m.groupValues[2].lowercase(Locale.ROOT)] ?: return@let
            val year = m.groupValues[3].toIntOrNull() ?: today.year
            val d = safeDate(year, month, day)
            if (d != null) return d
        }

        return null
    }

    /**
     * Parses EXIF date strings (`YYYY:MM:DD HH:MM:SS` or `YYYY-MM-DD at HH:MM`)
     * or epoch timestamps into a [LocalDate].
     */
    fun parseExifOrEpochDate(
        exifDateString: String? = null,
        epochMillis: Long = 0L,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): LocalDate? {
        if (!exifDateString.isNullOrBlank()) {
            val trimmed = exifDateString.trim()
            RE_EXIF_COLON.matchEntire(trimmed)?.let { m ->
                safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                    ?.let { return it }
            }
            RE_EXIF_FRIENDLY.matchEntire(trimmed)?.let { m ->
                safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                    ?.let { return it }
            }
            runCatching { LocalDateTime.parse(trimmed).toLocalDate() }.getOrNull()?.let { return it }
            scanSingleDate(trimmed)?.let { return it }
        }
        if (epochMillis > 0L) {
            val ms = if (epochMillis > 1_000_000_000_000L) epochMillis else epochMillis * 1000L
            return Instant.ofEpochMilli(ms).atZone(zoneId).toLocalDate()
        }
        return null
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? =
        runCatching { LocalDate.of(year, month, day) }.getOrNull()
}
