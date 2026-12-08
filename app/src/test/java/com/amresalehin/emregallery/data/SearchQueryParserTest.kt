package com.amresalehin.emregallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class SearchQueryParserTest {

    @Test
    fun parsesYearMonthAndTagWithOptionalColonSpacingAndCommas() {
        val parsed = SearchQueryParser.parse("year:2026, month: mar, tag: book")
        assertTrue(parsed.hasStructuredOperators)
        assertEquals("", parsed.freeTextQuery)
        assertEquals(3, parsed.clauses.size)

        assertEquals(SearchOperatorKey.YEAR, parsed.clauses[0].key)
        assertEquals("2026", parsed.clauses[0].rawValue)
        assertFalse(parsed.clauses[0].negated)

        assertEquals(SearchOperatorKey.MONTH, parsed.clauses[1].key)
        assertEquals("mar", parsed.clauses[1].rawValue)

        assertEquals(SearchOperatorKey.TAG, parsed.clauses[2].key)
        assertEquals("book", parsed.clauses[2].rawValue)

        assertEquals("Year: 2026 · Month: Mar · Tag: book", parsed.formatSummary())
    }

    @Test
    fun parsesSpaceSeparatedOperatorsAndFreeText() {
        val parsed = SearchQueryParser.parse("year:2026 month:mar sunset -receipt -type:video")
        assertEquals(3, parsed.clauses.size)
        assertEquals(SearchOperatorKey.YEAR, parsed.clauses[0].key)
        assertEquals(SearchOperatorKey.MONTH, parsed.clauses[1].key)
        assertEquals(SearchOperatorKey.TYPE, parsed.clauses[2].key)
        assertTrue(parsed.clauses[2].negated)
        assertEquals("video", parsed.clauses[2].rawValue)

        assertEquals("sunset", parsed.freeTextQuery)
        assertEquals(listOf("receipt"), parsed.excludedTerms)
    }

    @Test
    fun parsesUnquotedMultiWordValuesInCommaSeparatedClausesAndQuotedValues() {
        val commaParsed = SearchQueryParser.parse("person: John Doe, album: Mountains Trip, year: 2026")
        assertEquals(3, commaParsed.clauses.size)
        assertEquals("John Doe", commaParsed.clauses[0].rawValue)
        assertEquals("Mountains Trip", commaParsed.clauses[1].rawValue)
        assertEquals("2026", commaParsed.clauses[2].rawValue)

        val quotedParsed = SearchQueryParser.parse("""album:"Mountains Trip" text:"base camp" #book""")
        assertEquals(3, quotedParsed.clauses.size)
        assertEquals("Mountains Trip", quotedParsed.clauses[0].rawValue)
        assertEquals("base camp", quotedParsed.clauses[1].rawValue)
        assertEquals(SearchOperatorKey.TAG, quotedParsed.clauses[2].key)
        assertEquals("book", quotedParsed.clauses[2].rawValue)
    }

    @Test
    fun preservesUnknownColonTokensAsFreeText() {
        val parsed = SearchQueryParser.parse("10:30 meeting")
        assertFalse(parsed.hasStructuredOperators)
        assertTrue(parsed.clauses.isEmpty())
        assertEquals("10:30 meeting", parsed.freeTextQuery)
    }

    @Test
    fun parsesOrAlternativesAndRanges() {
        val parsed = SearchQueryParser.parse("ext:jpg|png year:2024..2026")
        assertEquals(listOf("jpg", "png"), parsed.clauses[0].alternatives)

        val yearRange = SearchQueryParser.parseNumericRange("2024..2026", allowHyphenRange = true) { it.toLongOrNull() }
        assertNotNull(yearRange)
        assertTrue(yearRange!!.matches(2024))
        assertTrue(yearRange.matches(2025))
        assertTrue(yearRange.matches(2026))
        assertFalse(yearRange.matches(2023))
    }

    @Test
    fun parsesSizeDurationAndDateRanges() {
        assertEquals(5L * 1024L * 1024L, SearchQueryParser.parseSizeBytes("5mb"))
        assertEquals(500L * 1024L, SearchQueryParser.parseSizeBytes("500kb"))
        assertEquals(90_000L, SearchQueryParser.parseDurationMillis("1:30"))
        assertEquals(30_000L, SearchQueryParser.parseDurationMillis("30s"))

        val tz = TimeZone.getTimeZone("UTC")
        val marchRange = SearchQueryParser.parseDateRangeMillis("2026-03", timeZone = tz)
        assertNotNull(marchRange)
        val cal = Calendar.getInstance(tz).apply { set(2026, Calendar.MARCH, 15, 12, 0, 0) }
        assertTrue(cal.timeInMillis in marchRange!!)
        cal.set(2026, Calendar.APRIL, 1, 12, 0, 0)
        assertFalse(cal.timeInMillis in marchRange)
    }

    @Test
    fun inspectsOperatorCompletionPreservingPriorClauses() {
        val ctx1 = SearchQueryParser.inspectCompletion("year:2026, month: m")
        assertNotNull(ctx1)
        assertEquals("year:2026, ", ctx1!!.prefixBeforeClause)
        assertEquals(SearchOperatorKey.MONTH, ctx1.canonicalKey)
        assertEquals("m", ctx1.partialValue)
        assertTrue(ctx1.hasColon)

        val ctx2 = SearchQueryParser.inspectCompletion("yea")
        assertNotNull(ctx2)
        assertFalse(ctx2!!.hasColon)
        assertEquals("yea", ctx2.rawKey)

        assertNull(SearchQueryParser.inspectCompletion("Mount"))
    }
}
