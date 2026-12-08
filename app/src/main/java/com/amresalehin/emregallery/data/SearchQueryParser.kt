package com.amresalehin.emregallery.data

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min

/**
 * Canonical structured search operators supported by Emre Gallery's power search.
 */
enum class SearchOperatorKey(
    val primaryName: String,
    val displayLabel: String,
    val aliases: Set<String>,
    val supportsUnquotedMultiWordInCommaSegment: Boolean = false
) {
    YEAR("year", "Year", setOf("year", "y")),
    MONTH("month", "Month", setOf("month", "m")),
    DAY("day", "Day", setOf("day", "d")),
    DATE("date", "Date", setOf("date")),
    BEFORE("before", "Before", setOf("before")),
    AFTER("after", "After", setOf("after", "since")),
    TAG("tag", "Tag", setOf("tag", "tags"), supportsUnquotedMultiWordInCommaSegment = true),
    TYPE("type", "Type", setOf("type", "media")),
    EXT("ext", "Format", setOf("ext", "format", "mime")),
    FOLDER("folder", "Folder", setOf("folder", "path", "in"), supportsUnquotedMultiWordInCommaSegment = true),
    ALBUM("album", "Album", setOf("album"), supportsUnquotedMultiWordInCommaSegment = true),
    PERSON("person", "Person", setOf("person", "people", "who"), supportsUnquotedMultiWordInCommaSegment = true),
    PLACE("place", "Place", setOf("place", "location", "loc"), supportsUnquotedMultiWordInCommaSegment = true),
    COLLECTION("collection", "Collection", setOf("collection", "col"), supportsUnquotedMultiWordInCommaSegment = true),
    TEXT("text", "Text", setOf("text", "ocr"), supportsUnquotedMultiWordInCommaSegment = true),
    AI("ai", "AI", setOf("ai"), supportsUnquotedMultiWordInCommaSegment = true),
    NAME("name", "Name", setOf("name", "file", "filename"), supportsUnquotedMultiWordInCommaSegment = true),
    IS("is", "Is", setOf("is")),
    HAS("has", "Has", setOf("has")),
    SIZE("size", "Size", setOf("size")),
    DURATION("duration", "Duration", setOf("duration", "dur")),
    WIDTH("width", "Width", setOf("width", "w")),
    HEIGHT("height", "Height", setOf("height", "h")),
    ORIENTATION("orientation", "Orientation", setOf("orientation", "orient")),
    RESOLUTION("resolution", "Resolution", setOf("resolution", "res")),
    MP("mp", "Megapixels", setOf("mp", "megapixels"));

    companion object {
        private val aliasLookup: Map<String, SearchOperatorKey> = buildMap {
            for (op in entries) {
                for (alias in op.aliases) {
                    put(alias, op)
                }
            }
        }

        fun fromAlias(raw: String): SearchOperatorKey? =
            aliasLookup[raw.trim().lowercase(Locale.ROOT)]
    }
}

data class SearchOperatorClause(
    val key: SearchOperatorKey,
    val rawKey: String,
    val rawValue: String,
    val alternatives: List<String>,
    val negated: Boolean = false
)

data class ParsedSearchQuery(
    val rawQuery: String,
    val clauses: List<SearchOperatorClause>,
    val freeTextTerms: List<String>,
    val excludedTerms: List<String>
) {
    val hasStructuredOperators: Boolean
        get() = clauses.isNotEmpty() || excludedTerms.isNotEmpty()

    val freeTextQuery: String
        get() = freeTextTerms.joinToString(" ").trim()

    fun formatSummary(): String {
        if (!hasStructuredOperators) return ""
        val parts = mutableListOf<String>()
        for (clause in clauses) {
            val prefix = if (clause.negated) "Not " else ""
            val valueText = when (clause.key) {
                SearchOperatorKey.MONTH -> clause.alternatives.joinToString(" / ") { alt ->
                    SearchQueryParser.formatMonthValue(alt)
                }
                else -> clause.rawValue
            }
            parts.add("$prefix${clause.key.displayLabel}: $valueText")
        }
        for (excluded in excludedTerms) {
            parts.add("Not \"$excluded\"")
        }
        if (freeTextQuery.isNotBlank()) {
            parts.add("\"$freeTextQuery\"")
        }
        return parts.joinToString(" · ")
    }
}

data class OperatorCompletionContext(
    val prefixBeforeClause: String,
    val negated: Boolean,
    val rawKey: String,
    val canonicalKey: SearchOperatorKey?,
    val partialValue: String?,
    val hasColon: Boolean
)

data class NumericRange(
    val min: Long? = null,
    val max: Long? = null,
    val minInclusive: Boolean = true,
    val maxInclusive: Boolean = true
) {
    fun matches(value: Long): Boolean {
        if (min != null) {
            if (minInclusive && value < min) return false
            if (!minInclusive && value <= min) return false
        }
        if (max != null) {
            if (maxInclusive && value > max) return false
            if (!maxInclusive && value >= max) return false
        }
        return true
    }
}

/**
 * Parses powerful structured gallery search queries while remaining 100% backward compatible
 * with ordinary free-text queries.
 *
 * Supported syntax examples:
 * - `year:2026`
 * - `month: mar` (spaces after `:` are allowed)
 * - `year:2026, month: mar` (commas or spaces separate clauses)
 * - `tag: book` or `#book`
 * - `year:2024..2026`, `year:>=2025`, `ext:jpg|png`
 * - `-type:video`, `!has:text`, `-receipt`
 * - `album:"Mountains Trip" year:2026`
 * - `person: John Doe, year: 2026`
 * - `size:>5mb`, `duration:10s..1m`, `date:2026-03`, `before:2026-06-01`, `after:2026-01`
 */
object SearchQueryParser {

    private val MONTH_MAP = mapOf(
        "1" to 1, "01" to 1, "jan" to 1, "january" to 1,
        "2" to 2, "02" to 2, "feb" to 2, "february" to 2,
        "3" to 3, "03" to 3, "mar" to 3, "march" to 3,
        "4" to 4, "04" to 4, "apr" to 4, "april" to 4,
        "5" to 5, "05" to 5, "may" to 5,
        "6" to 6, "06" to 6, "jun" to 6, "june" to 6,
        "7" to 7, "07" to 7, "jul" to 7, "july" to 7,
        "8" to 8, "08" to 8, "aug" to 8, "august" to 8,
        "9" to 9, "09" to 9, "sep" to 9, "sept" to 9, "september" to 9,
        "10" to 10, "oct" to 10, "october" to 10,
        "11" to 11, "nov" to 11, "november" to 11,
        "12" to 12, "dec" to 12, "december" to 12
    )

    private val MONTH_SHORT_NAMES = arrayOf(
        "", "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    private val MONTH_FULL_NAMES = arrayOf(
        "", "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
    )

    private val OPERATOR_LEAD_REGEX = Regex(
        """^\s*([-!]?)([A-Za-z]+)\s*:\s*(.*)$"""
    )

    private val INLINE_OPERATOR_REGEX = Regex(
        """(^|[\s,])[-!]?[A-Za-z]+\s*:"""
    )

    fun parse(query: String): ParsedSearchQuery {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return ParsedSearchQuery(
                rawQuery = query,
                clauses = emptyList(),
                freeTextTerms = emptyList(),
                excludedTerms = emptyList()
            )
        }

        val clauses = mutableListOf<SearchOperatorClause>()
        val freeTextTerms = mutableListOf<String>()
        val excludedTerms = mutableListOf<String>()

        val commaSegments = splitTopLevelCommas(trimmed)
        val hasMultipleCommaSegments = commaSegments.size > 1

        for (segment in commaSegments) {
            val seg = segment.trim()
            if (seg.isEmpty()) continue

            // In comma-separated queries like `person: John Doe, year: 2026`, allow an unquoted
            // multi-word value for entity/text operators if there is no other operator in the segment.
            if (hasMultipleCommaSegments) {
                val leadMatch = OPERATOR_LEAD_REGEX.matchEntire(seg)
                if (leadMatch != null) {
                    val neg = leadMatch.groupValues[1].isNotEmpty()
                    val rawKey = leadMatch.groupValues[2]
                    val rest = leadMatch.groupValues[3].trim()
                    val canonical = SearchOperatorKey.fromAlias(rawKey)
                    if (
                        canonical != null &&
                        canonical.supportsUnquotedMultiWordInCommaSegment &&
                        rest.isNotEmpty() &&
                        !containsAnotherOperator(rest)
                    ) {
                        val cleanedValue = unquote(rest)
                        if (cleanedValue.isNotBlank()) {
                            clauses.add(buildClause(canonical, rawKey, cleanedValue, neg))
                            continue
                        }
                    }
                }
            }

            parseSpaceSeparatedSegment(seg, clauses, freeTextTerms, excludedTerms)
        }

        return ParsedSearchQuery(
            rawQuery = query,
            clauses = clauses,
            freeTextTerms = freeTextTerms,
            excludedTerms = excludedTerms
        )
    }

    private fun parseSpaceSeparatedSegment(
        segment: String,
        clauses: MutableList<SearchOperatorClause>,
        freeTextTerms: MutableList<String>,
        excludedTerms: MutableList<String>
    ) {
        val len = segment.length
        var i = 0

        while (i < len) {
            while (i < len && segment[i].isWhitespace()) i++
            if (i >= len) break

            // Quoted free-text phrase (e.g. "base camp")
            if (segment[i] == '"' || segment[i] == '\'') {
                val (quoted, nextIndex) = readQuoted(segment, i)
                if (quoted.isNotBlank()) freeTextTerms.add(quoted)
                i = nextIndex
                continue
            }

            // Check optional leading negation `-` or `!`
            val startOfToken = i
            var negated = false
            if ((segment[i] == '-' || segment[i] == '!') && i + 1 < len && !segment[i + 1].isWhitespace()) {
                negated = true
                i++
            }

            // Negated quoted phrase: -"receipt"
            if (negated && i < len && (segment[i] == '"' || segment[i] == '\'')) {
                val (quoted, nextIndex) = readQuoted(segment, i)
                if (quoted.isNotBlank()) excludedTerms.add(quoted)
                i = nextIndex
                continue
            }

            // Hashtag shorthand: `#book` or `-#book` -> `tag:book`
            if (i < len && segment[i] == '#') {
                i++
                val (tagVal, nextIndex) = readValueToken(segment, i)
                if (tagVal.isNotBlank()) {
                    clauses.add(buildClause(SearchOperatorKey.TAG, "#", tagVal, negated))
                    i = nextIndex
                    continue
                } else {
                    i = startOfToken
                }
            }

            // Try reading an operator key (`letters` followed by optional spaces + `:`)
            val keyStart = i
            while (i < len && segment[i].isLetter()) i++
            val candidateKey = segment.substring(keyStart, i)
            val afterLetters = i

            var colonPos = afterLetters
            while (colonPos < len && segment[colonPos].isWhitespace()) colonPos++

            val canonicalKey = if (
                candidateKey.isNotEmpty() &&
                colonPos < len &&
                segment[colonPos] == ':'
            ) {
                SearchOperatorKey.fromAlias(candidateKey)
            } else {
                null
            }

            if (canonicalKey != null) {
                var valStart = colonPos + 1
                while (valStart < len && segment[valStart].isWhitespace()) valStart++
                if (valStart < len) {
                    val (rawVal, nextIndex) = readValueToken(segment, valStart)
                    if (rawVal.isNotBlank()) {
                        clauses.add(buildClause(canonicalKey, candidateKey, rawVal, negated))
                        i = nextIndex
                        continue
                    }
                }
                // Trailing empty operator like `year:` -> consume without adding a broken free-text term
                i = valStart
                continue
            }

            // Not a recognized operator: read the full unquoted token as free text or excluded term.
            i = if (negated) startOfToken + 1 else startOfToken
            val (word, nextIndex) = readPlainToken(segment, i)
            if (word.isNotBlank()) {
                if (negated) {
                    excludedTerms.add(word)
                } else {
                    freeTextTerms.add(word)
                }
            }
            i = nextIndex
        }
    }

    private fun buildClause(
        key: SearchOperatorKey,
        rawKey: String,
        rawValue: String,
        negated: Boolean
    ): SearchOperatorClause {
        val alternatives = rawValue.split('|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf(rawValue.trim()) }
        return SearchOperatorClause(
            key = key,
            rawKey = rawKey,
            rawValue = rawValue.trim(),
            alternatives = alternatives,
            negated = negated
        )
    }

    private fun containsAnotherOperator(text: String): Boolean {
        val matches = INLINE_OPERATOR_REGEX.findAll(text)
        for (m in matches) {
            val token = m.value.trimStart(',', ' ', '\t', '-', '!').trimEnd(':', ' ', '\t')
            if (SearchOperatorKey.fromAlias(token) != null) return true
        }
        return false
    }

    private fun splitTopLevelCommas(input: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoteChar: Char? = null
        for (ch in input) {
            if (quoteChar != null) {
                if (ch == quoteChar) quoteChar = null
                current.append(ch)
            } else {
                when (ch) {
                    '"', '\'' -> {
                        quoteChar = ch
                        current.append(ch)
                    }
                    ',' -> {
                        result.add(current.toString())
                        current.clear()
                    }
                    else -> current.append(ch)
                }
            }
        }
        result.add(current.toString())
        return result
    }

    private fun readQuoted(input: String, start: Int): Pair<String, Int> {
        val quote = input[start]
        var i = start + 1
        val sb = StringBuilder()
        while (i < input.length) {
            val ch = input[i]
            if (ch == '\\' && i + 1 < input.length && input[i + 1] == quote) {
                sb.append(quote)
                i += 2
                continue
            }
            if (ch == quote) {
                i++
                break
            }
            sb.append(ch)
            i++
        }
        return sb.toString().trim() to i
    }

    private fun readValueToken(input: String, start: Int): Pair<String, Int> {
        if (start >= input.length) return "" to start
        return if (input[start] == '"' || input[start] == '\'') {
            readQuoted(input, start)
        } else {
            readPlainToken(input, start)
        }
    }

    private fun readPlainToken(input: String, start: Int): Pair<String, Int> {
        var i = start
        while (i < input.length && !input[i].isWhitespace() && input[i] != ',') {
            i++
        }
        return input.substring(start, i) to i
    }

    private fun unquote(value: String): String {
        val t = value.trim()
        if (t.length >= 2 && ((t.startsWith('"') && t.endsWith('"')) || (t.startsWith('\'') && t.endsWith('\'')))) {
            return t.substring(1, t.length - 1).trim()
        }
        return t
    }

    /**
     * Inspects the trailing clause of a live typing query to provide operator autocomplete.
     */
    fun inspectCompletion(query: String): OperatorCompletionContext? {
        if (query.isBlank()) return null

        // Determine the start of the active trailing clause (after the last comma or whitespace outside quotes).
        val lastComma = findLastTopLevelChar(query, ',')
        val tailStart = if (lastComma >= 0) lastComma + 1 else 0
        val tail = query.substring(tailStart)
        val leadingSpacesInTail = tail.takeWhile { it.isWhitespace() }.length
        val activeSegment = tail.substring(leadingSpacesInTail)

        if (activeSegment.isEmpty()) return null

        // Case 1: Active segment contains a colon -> check if it's `<op>: <partialValue>`
        val colonIdx = activeSegment.lastIndexOf(':')
        if (colonIdx > 0) {
            // Find the token immediately preceding the colon
            val beforeColon = activeSegment.substring(0, colonIdx)
            val keyTokenStart = beforeColon.lastIndexOfAny(charArrayOf(' ', '\t')).let { if (it < 0) 0 else it + 1 }
            val rawPrefixInSegment = activeSegment.substring(0, keyTokenStart)
            var rawKey = beforeColon.substring(keyTokenStart).trim()
            var negated = false
            if (rawKey.startsWith("-") || rawKey.startsWith("!")) {
                negated = true
                rawKey = rawKey.substring(1)
            }
            val canonical = SearchOperatorKey.fromAlias(rawKey)
            if (canonical != null) {
                val partialVal = activeSegment.substring(colonIdx + 1).trimStart()
                // Only autocomplete if the user hasn't already started another space-separated word after a complete value
                // (unless the operator supports spaces or we are still typing the first value token).
                val prefixBeforeClause = query.substring(0, tailStart + leadingSpacesInTail) + rawPrefixInSegment
                return OperatorCompletionContext(
                    prefixBeforeClause = prefixBeforeClause,
                    negated = negated,
                    rawKey = rawKey,
                    canonicalKey = canonical,
                    partialValue = unquote(partialVal),
                    hasColon = true
                )
            }
        }

        // Case 2: No colon on the last word -> check if the last word is a prefix of an operator key (min 2 chars).
        val lastSpace = activeSegment.lastIndexOfAny(charArrayOf(' ', '\t'))
        val wordStart = if (lastSpace < 0) 0 else lastSpace + 1
        var lastWord = activeSegment.substring(wordStart)
        var negated = false
        if (lastWord.startsWith("-") || lastWord.startsWith("!")) {
            negated = true
            lastWord = lastWord.substring(1)
        }
        if (lastWord.length >= 2 && lastWord.all { it.isLetter() }) {
            val lower = lastWord.lowercase(Locale.ROOT)
            val hasOperatorMatch = SearchOperatorKey.entries.any { op ->
                op.primaryName.startsWith(lower) || op.aliases.any { it.startsWith(lower) }
            }
            if (hasOperatorMatch) {
                val prefixBeforeClause = query.substring(0, tailStart + leadingSpacesInTail + wordStart)
                return OperatorCompletionContext(
                    prefixBeforeClause = prefixBeforeClause,
                    negated = negated,
                    rawKey = lastWord,
                    canonicalKey = SearchOperatorKey.fromAlias(lastWord),
                    partialValue = null,
                    hasColon = false
                )
            }
        }

        return null
    }

    private fun findLastTopLevelChar(input: String, target: Char): Int {
        var quote: Char? = null
        var last = -1
        for (i in input.indices) {
            val ch = input[i]
            if (quote != null) {
                if (ch == quote) quote = null
            } else {
                if (ch == '"' || ch == '\'') {
                    quote = ch
                } else if (ch == target) {
                    last = i
                }
            }
        }
        return last
    }

    // ---- Value Parsers ----

    fun parseMonth(value: String): Int? = MONTH_MAP[value.trim().lowercase(Locale.ROOT)]

    fun formatMonthValue(value: String): String {
        val m = parseMonth(value)
        return if (m != null && m in 1..12) MONTH_SHORT_NAMES[m] else value
    }

    fun monthShortName(month1Based: Int): String =
        if (month1Based in 1..12) MONTH_SHORT_NAMES[month1Based] else month1Based.toString()

    fun monthFullName(month1Based: Int): String =
        if (month1Based in 1..12) MONTH_FULL_NAMES[month1Based] else month1Based.toString()

    fun parseDayOfWeek(value: String): Set<Int>? = when (value.trim().lowercase(Locale.ROOT)) {
        "sun", "sunday" -> setOf(Calendar.SUNDAY)
        "mon", "monday" -> setOf(Calendar.MONDAY)
        "tue", "tues", "tuesday" -> setOf(Calendar.TUESDAY)
        "wed", "wednesday" -> setOf(Calendar.WEDNESDAY)
        "thu", "thur", "thurs", "thursday" -> setOf(Calendar.THURSDAY)
        "fri", "friday" -> setOf(Calendar.FRIDAY)
        "sat", "saturday" -> setOf(Calendar.SATURDAY)
        "weekend", "weekends" -> setOf(Calendar.SATURDAY, Calendar.SUNDAY)
        "weekday", "weekdays" -> setOf(
            Calendar.MONDAY,
            Calendar.TUESDAY,
            Calendar.WEDNESDAY,
            Calendar.THURSDAY,
            Calendar.FRIDAY
        )
        else -> null
    }

    fun parseNumericRange(
        rawValue: String,
        allowHyphenRange: Boolean = false,
        parseNumber: (String) -> Long?
    ): NumericRange? {
        val v = rawValue.trim()
        if (v.isEmpty()) return null

        return when {
            v.startsWith(">=") -> parseNumber(v.substring(2).trim())?.let { NumericRange(min = it, minInclusive = true) }
            v.startsWith("<=") -> parseNumber(v.substring(2).trim())?.let { NumericRange(max = it, maxInclusive = true) }
            v.startsWith(">") -> parseNumber(v.substring(1).trim())?.let { NumericRange(min = it, minInclusive = false) }
            v.startsWith("<") -> parseNumber(v.substring(1).trim())?.let { NumericRange(max = it, maxInclusive = false) }
            v.contains("..") -> {
                val parts = v.split("..", limit = 2)
                val left = parts[0].trim().takeIf { it.isNotEmpty() }?.let(parseNumber)
                val right = parts[1].trim().takeIf { it.isNotEmpty() }?.let(parseNumber)
                if (left == null && right == null) null else NumericRange(min = left, max = right)
            }
            allowHyphenRange && v.contains('-') && !v.startsWith('-') -> {
                val parts = v.split('-', limit = 2)
                val left = parseNumber(parts[0].trim())
                val right = parseNumber(parts[1].trim())
                if (left != null && right != null) NumericRange(min = left, max = right) else null
            }
            else -> parseNumber(v)?.let { NumericRange(min = it, max = it) }
        }
    }

    fun parseSizeBytes(raw: String): Long? {
        val s = raw.trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return null
        val match = Regex("""^(\d+(?:\.\d+)?)\s*(b|kb|k|mb|m|gb|g)?$""").matchEntire(s) ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2]) {
            "", "b" -> 1.0
            "k", "kb" -> 1024.0
            "m", "mb" -> 1024.0 * 1024.0
            "g", "gb" -> 1024.0 * 1024.0 * 1024.0
            else -> return null
        }
        return (num * multiplier).toLong()
    }

    fun parseDurationMillis(raw: String): Long? {
        val s = raw.trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return null
        // Support mm:ss or hh:mm:ss
        if (s.contains(':')) {
            val parts = s.split(':')
            if (parts.size == 2) {
                val mins = parts[0].toLongOrNull() ?: return null
                val secs = parts[1].toLongOrNull() ?: return null
                return (mins * 60L + secs) * 1000L
            } else if (parts.size == 3) {
                val hrs = parts[0].toLongOrNull() ?: return null
                val mins = parts[1].toLongOrNull() ?: return null
                val secs = parts[2].toLongOrNull() ?: return null
                return (hrs * 3600L + mins * 60L + secs) * 1000L
            }
            return null
        }
        val match = Regex("""^(\d+(?:\.\d+)?)\s*(ms|s|sec|secs|m|min|mins|h|hr|hrs)?$""").matchEntire(s)
            ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2]) {
            "ms" -> 1.0
            "", "s", "sec", "secs" -> 1000.0
            "m", "min", "mins" -> 60_000.0
            "h", "hr", "hrs" -> 3_600_000.0
            else -> return null
        }
        return (num * multiplier).toLong()
    }

    fun parseDateRangeMillis(
        raw: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): LongRange? {
        val s = raw.trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return null

        if (s.contains("..")) {
            val parts = s.split("..", limit = 2)
            val leftRange = parts[0].trim().takeIf { it.isNotEmpty() }
                ?.let { parseSingleDateRange(it, nowMillis, timeZone) }
            val rightRange = parts[1].trim().takeIf { it.isNotEmpty() }
                ?.let { parseSingleDateRange(it, nowMillis, timeZone) }
            val start = leftRange?.first ?: Long.MIN_VALUE
            val end = rightRange?.last ?: Long.MAX_VALUE
            if (leftRange == null && rightRange == null) return null
            return start..end
        }

        return parseSingleDateRange(s, nowMillis, timeZone)
    }

    fun parseBeforeMillis(
        raw: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long? = parseSingleDateRange(raw.trim().lowercase(Locale.ROOT), nowMillis, timeZone)?.first

    fun parseAfterMillis(
        raw: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long? = parseSingleDateRange(raw.trim().lowercase(Locale.ROOT), nowMillis, timeZone)?.last

    private fun parseSingleDateRange(
        s: String,
        nowMillis: Long,
        timeZone: TimeZone
    ): LongRange? {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }

        fun startOfDay(c: Calendar): Long = (c.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        fun endOfDay(c: Calendar): Long = (c.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis

        when (s) {
            "today" -> return startOfDay(cal)..endOfDay(cal)
            "yesterday" -> {
                val y = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
                return startOfDay(y)..endOfDay(y)
            }
            "thisweek", "week" -> {
                val start = (cal.clone() as Calendar).apply { set(Calendar.DAY_OF_WEEK, firstDayOfWeek) }
                return startOfDay(start)..endOfDay(cal)
            }
            "lastweek" -> {
                val start = (cal.clone() as Calendar).apply {
                    add(Calendar.WEEK_OF_YEAR, -1)
                    set(Calendar.DAY_OF_WEEK, firstDayOfWeek)
                }
                val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
                return startOfDay(start)..endOfDay(end)
            }
            "thismonth" -> {
                val start = (cal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
                val end = (cal.clone() as Calendar).apply {
                    set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
                }
                return startOfDay(start)..endOfDay(end)
            }
            "lastmonth" -> {
                val start = (cal.clone() as Calendar).apply {
                    add(Calendar.MONTH, -1)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                val end = (start.clone() as Calendar).apply {
                    set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
                }
                return startOfDay(start)..endOfDay(end)
            }
            "thisyear" -> {
                val start = (cal.clone() as Calendar).apply {
                    set(Calendar.MONTH, Calendar.JANUARY)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                val end = (cal.clone() as Calendar).apply {
                    set(Calendar.MONTH, Calendar.DECEMBER)
                    set(Calendar.DAY_OF_MONTH, 31)
                }
                return startOfDay(start)..endOfDay(end)
            }
            "lastyear" -> {
                val start = (cal.clone() as Calendar).apply {
                    add(Calendar.YEAR, -1)
                    set(Calendar.MONTH, Calendar.JANUARY)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                val end = (start.clone() as Calendar).apply {
                    set(Calendar.MONTH, Calendar.DECEMBER)
                    set(Calendar.DAY_OF_MONTH, 31)
                }
                return startOfDay(start)..endOfDay(end)
            }
        }

        // Relative shorthand like `last7d`, `last30d`, `last90d`, `7d`, `30d`
        val relMatch = Regex("""^(?:last)?(\d+)d$""").matchEntire(s)
        if (relMatch != null) {
            val days = relMatch.groupValues[1].toIntOrNull() ?: return null
            val start = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -days) }
            return startOfDay(start)..endOfDay(cal)
        }

        // ISO-like `YYYY`, `YYYY-MM`, `YYYY-MM-DD` (also accepts `/` separator)
        val normalized = s.replace('/', '-')
        val parts = normalized.split('-')
        val year = parts.getOrNull(0)?.toIntOrNull()
        if (year != null && parts[0].length == 4) {
            return when (parts.size) {
                1 -> {
                    val start = Calendar.getInstance(timeZone).apply { set(year, Calendar.JANUARY, 1) }
                    val end = Calendar.getInstance(timeZone).apply { set(year, Calendar.DECEMBER, 31) }
                    startOfDay(start)..endOfDay(end)
                }
                2 -> {
                    val month = parseMonth(parts[1]) ?: return null
                    val start = Calendar.getInstance(timeZone).apply { set(year, month - 1, 1) }
                    val end = (start.clone() as Calendar).apply {
                        set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
                    }
                    startOfDay(start)..endOfDay(end)
                }
                3 -> {
                    val month = parseMonth(parts[1]) ?: return null
                    val day = parts[2].toIntOrNull() ?: return null
                    if (day !in 1..31) return null
                    val c = Calendar.getInstance(timeZone).apply { set(year, month - 1, day) }
                    startOfDay(c)..endOfDay(c)
                }
                else -> null
            }
        }

        return null
    }

    // ---- MediaItem Inspection Helpers ----

    fun effectiveDimensions(item: MediaItem): Pair<Int, Int> {
        val rot = ((item.orientationDegrees % 360) + 360) % 360
        return if (rot == 90 || rot == 270) {
            item.height to item.width
        } else {
            item.width to item.height
        }
    }

    fun isPortrait(item: MediaItem): Boolean {
        val (w, h) = effectiveDimensions(item)
        return w > 0 && h > 0 && h > w
    }

    fun isLandscape(item: MediaItem): Boolean {
        val (w, h) = effectiveDimensions(item)
        return w > 0 && h > 0 && w > h
    }

    fun isSquare(item: MediaItem): Boolean {
        val (w, h) = effectiveDimensions(item)
        return w > 0 && h > 0 && w == h
    }

    fun isPanorama(item: MediaItem): Boolean {
        val (w, h) = effectiveDimensions(item)
        if (w <= 0 || h <= 0) return false
        val longSide = max(w, h).toFloat()
        val shortSide = min(w, h).toFloat()
        return longSide / shortSide >= 2.2f
    }

    fun isScreenshot(item: MediaItem): Boolean {
        val pathLower = item.relativePath.lowercase(Locale.ROOT)
        val nameLower = item.name.lowercase(Locale.ROOT)
        return pathLower.contains("screenshot") || nameLower.contains("screenshot")
    }

    fun extractExtension(item: MediaItem): String {
        val fromName = item.name.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
        if (fromName.isNotEmpty() && fromName.length <= 6 && fromName != item.name.lowercase(Locale.ROOT)) {
            return fromName
        }
        val mime = item.mimeType?.lowercase(Locale.ROOT).orEmpty()
        return when {
            mime.contains("jpeg") -> "jpg"
            mime.contains("png") -> "png"
            mime.contains("gif") -> "gif"
            mime.contains("webp") -> "webp"
            mime.contains("heic") -> "heic"
            mime.contains("heif") -> "heif"
            mime.contains("mp4") -> "mp4"
            mime.contains("webm") -> "webm"
            mime.contains("quicktime") -> "mov"
            mime.contains("x-matroska") -> "mkv"
            mime.contains("dng") -> "dng"
            else -> mime.substringAfter('/', "")
        }
    }
}
