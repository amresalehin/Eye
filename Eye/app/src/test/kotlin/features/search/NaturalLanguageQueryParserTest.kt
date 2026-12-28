package com.amresalehin.emregallery.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NaturalLanguageQueryParserTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    // Fixed anchor: 2026-12-08T12:00:00Z
    private val fixedNowMillis: Long = Calendar.getInstance(utc).apply {
        set(2026, Calendar.DECEMBER, 8, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun parsesComplexConversationalQueryWithEntitiesAndConstraints() {
        val entities = NaturalLanguageKnownEntities(
            peopleNames = setOf("Mom", "Amre Salehin"),
            placeNames = setOf("Kolkata", "Darjeeling"),
            albumNames = setOf("Goa Trip")
        )
        val result = NaturalLanguageQueryParser.parse(
            freeText = "show me videos of Mom in Kolkata from March 2026 over 2 minutes",
            nowMillis = fixedNowMillis,
            timeZone = utc,
            knownEntities = entities
        )

        assertTrue(result.hasExtractions)
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.TYPE && it.rawValue == "video" && !it.negated })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.PERSON && it.rawValue == "Mom" && !it.negated })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.PLACE && it.rawValue == "Kolkata" && !it.negated })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.MONTH && it.rawValue == "mar" })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.YEAR && it.rawValue == "2026" })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.DURATION && it.rawValue == ">2m" })
        assertEquals("", result.semanticQuery)
    }

    @Test
    fun parsesRelativeDatesSeasonsAndTimeOfDay() {
        val r1 = NaturalLanguageQueryParser.parse("photos of sunset last summer", fixedNowMillis, utc)
        assertTrue(r1.extractedClauses.any { it.key == SearchOperatorKey.SEASON && it.rawValue == "summer" })
        assertTrue(r1.extractedClauses.any { it.key == SearchOperatorKey.YEAR && it.rawValue == "2026" })
        assertTrue(r1.extractedClauses.any { it.key == SearchOperatorKey.TYPE && it.rawValue == "photo" })
        assertEquals("sunset", r1.semanticQuery)

        val r2 = NaturalLanguageQueryParser.parse("screenshots from last 7 days", fixedNowMillis, utc)
        assertTrue(r2.extractedClauses.any { it.key == SearchOperatorKey.TYPE && it.rawValue == "screenshot" })
        assertTrue(r2.extractedClauses.any { it.key == SearchOperatorKey.AGE && it.rawValue == "<=7d" })

        val r3 = NaturalLanguageQueryParser.parse("golden hour portraits on weekends", fixedNowMillis, utc)
        assertTrue(r3.extractedClauses.any { it.key == SearchOperatorKey.TIME && it.rawValue == "goldenhour" })
        assertTrue(r3.extractedClauses.any { it.key == SearchOperatorKey.DAY && it.rawValue == "weekends" })
    }

    @Test
    fun parsesNegationsPresenceAndSorting() {
        val entities = NaturalLanguageKnownEntities(peopleNames = setOf("Jui"))
        val result = NaturalLanguageQueryParser.parse(
            freeText = "top 10 largest favorite photos without faces without Jui no screenshots",
            nowMillis = fixedNowMillis,
            timeZone = utc,
            knownEntities = entities
        )

        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.LIMIT && it.rawValue == "10" })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.SORT && it.rawValue == "largest" })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.IS && it.rawValue == "favorite" })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.HAS && it.rawValue == "face" && it.negated })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.PERSON && it.rawValue == "Jui" && it.negated })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.TYPE && it.rawValue == "screenshot" && it.negated })
    }

    @Test
    fun preservesVisualSemanticQueryAndStripsConversationalStopwords() {
        val result = NaturalLanguageQueryParser.parse(
            freeText = "photos of a red car driving in the rain at night",
            nowMillis = fixedNowMillis,
            timeZone = utc
        )

        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.TYPE && it.rawValue == "photo" })
        assertTrue(result.extractedClauses.any { it.key == SearchOperatorKey.TIME && it.rawValue == "night" })
        assertEquals("red car driving rain", result.semanticQuery)
    }

    @Test
    fun keepsSingleKeywordUnchanged() {
        val result = NaturalLanguageQueryParser.parse("mountain", fixedNowMillis, utc)
        assertFalse(result.hasExtractions)
        assertEquals("mountain", result.semanticQuery)
    }

    @Test
    fun doesNotHijackBareSunAsWeekdayAndUsesInclusiveBoundsForAtLeastAtMost() {
        val sunQuery = NaturalLanguageQueryParser.parse("bright sun over hills", fixedNowMillis, utc)
        assertFalse(sunQuery.extractedClauses.any { it.key == SearchOperatorKey.DAY })
        assertTrue(sunQuery.semanticQuery.contains("sun"))

        val onSun = NaturalLanguageQueryParser.parse("photos on sun", fixedNowMillis, utc)
        assertTrue(onSun.extractedClauses.any { it.key == SearchOperatorKey.DAY && it.rawValue == "sun" })

        val bounds = NaturalLanguageQueryParser.parse("videos at least 30s and at most 5mb", fixedNowMillis, utc)
        assertTrue(bounds.extractedClauses.any { it.key == SearchOperatorKey.DURATION && it.rawValue == ">=30s" })
        assertTrue(bounds.extractedClauses.any { it.key == SearchOperatorKey.SIZE && it.rawValue == "<=5mb" })
    }
}
