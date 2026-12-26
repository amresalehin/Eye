package com.amresalehin.emregallery.search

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

    @Test
    fun parsesExifAspectRatioTimeAgeSortAndLimit() {
        val parsed = SearchQueryParser.parse(
            "camera:pixel, ratio:16:9, aperture:<=2.0, shutter:<1/500, focal:>=50mm, sort:largest, limit:10"
        )
        assertTrue(parsed.requiresExif)
        assertEquals("largest", parsed.sortOverride)
        assertEquals(10, parsed.limitOverride)
        assertEquals(5, parsed.filterClauses.size)

        assertEquals(1.8, SearchQueryParser.parseAperture("f/1.8")!!, 0.001)
        assertEquals(50.0, SearchQueryParser.parseFocalLengthMm("50mm")!!, 0.001)
        assertEquals(0.002, SearchQueryParser.parseShutterSeconds("1/500")!!, 0.0001)
        assertEquals(16.0 / 9.0, SearchQueryParser.parseAspectRatio("16:9")!!, 0.001)
        assertEquals(7L * 86_400_000L, SearchQueryParser.parseAgeMillis("7d"))
        assertEquals(1, SearchQueryParser.parseQuarter("q1"))
        assertTrue(SearchQueryParser.matchesTimeOfDay(18, "golden"))
        assertTrue(SearchQueryParser.matchesTimeOfDay(23, "night"))
        assertTrue(SearchQueryParser.matchesSeason(7, "monsoon"))

        // Completion should preserve `ratio:` even when value contains `:` (`ratio:16:9`)
        val ratioCtx = SearchQueryParser.inspectCompletion("year:2026, ratio:16:9")
        assertNotNull(ratioCtx)
        assertEquals(SearchOperatorKey.RATIO, ratioCtx!!.canonicalKey)
        assertEquals("16:9", ratioCtx.partialValue)
    }

    @Test
    fun rejectsInvalidCalendarDatesInsteadOfRollingOver() {
        val tz = TimeZone.getTimeZone("UTC")
        assertNull(SearchQueryParser.parseDateRangeMillis("2026-02-31", timeZone = tz))
        assertNull(SearchQueryParser.parseDateRangeMillis("2026-04-31", timeZone = tz))
        assertNotNull(SearchQueryParser.parseDateRangeMillis("2024-02-29", timeZone = tz))
        assertNull(SearchQueryParser.parseDateRangeMillis("2026-02-29", timeZone = tz))
    }

    @Test
    fun inspectCompletionIgnoresColonsInsideQuotedValues() {
        val ctx = SearchQueryParser.inspectCompletion("album:\"Trip: 2026\"")
        assertNotNull(ctx)
        assertEquals(SearchOperatorKey.ALBUM, ctx!!.canonicalKey)
        assertEquals("Trip: 2026", ctx.partialValue)
    }

    @Test
    fun normalizeSemanticSimilarityScalesAcrossProfiles() {
        val clipMin = SearchEngine.normalizeSemanticSimilarity(
            sim = com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile.FAST.visionMinSimilarity,
            minSim = com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile.FAST.visionMinSimilarity,
            maxExpectedSim = com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile.FAST.visionMaxExpectedSimilarity
        )
        val siglipHigh = SearchEngine.normalizeSemanticSimilarity(
            sim = 0.22f,
            minSim = com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile.ACCURATE_MULTILINGUAL.visionMinSimilarity,
            maxExpectedSim = com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile.ACCURATE_MULTILINGUAL.visionMaxExpectedSimilarity
        )
        val e5Mid = SearchEngine.normalizeSemanticSimilarity(
            sim = 0.87f,
            minSim = com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile.ACCURATE_MULTILINGUAL.knowledgeMinSimilarity,
            maxExpectedSim = com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile.ACCURATE_MULTILINGUAL.knowledgeMaxExpectedSimilarity
        )
        assertEquals(0f, clipMin, 1e-5f)
        assertTrue(siglipHigh in 0.8f..1.0f)
        assertTrue(e5Mid in 0.45f..0.55f)
        assertEquals(0f, SearchEngine.normalizeSemanticSimilarity(Float.NaN, 0.1f, 0.24f), 0f)
    }
}
