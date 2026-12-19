package com.amresalehin.emregallery.ai

import com.amresalehin.emregallery.data.NaturalLanguageKnownEntities
import com.amresalehin.emregallery.data.SearchOperatorKey
import com.amresalehin.emregallery.data.SearchQueryParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiNaturalQueryTranslationTest {

    private val client = CustomAiClient()

    @Test
    fun parsesFencedNaturalQueryTranslationJsonIntoValidStructuredAndVisualParts() {
        val raw = """
            ```json
            {
              "structured_query": "type:photo time:night person:\"Mom\"",
              "visual_query": "dinner celebration cake restaurant table",
              "keywords": ["dinner", "celebration", "cake", "a"],
              "summary": "Night dinner celebration with Mom"
            }
            ```
        """.trimIndent()

        val parsed = client.parseNaturalQueryTranslationJson(raw)
        assertTrue(parsed.hasUsefulOutput)
        assertEquals("""type:photo time:night person:"Mom"""", parsed.structuredQuery)
        assertEquals("dinner celebration cake restaurant table", parsed.visualQuery)
        assertEquals(listOf("dinner", "celebration", "cake"), parsed.keywords)
        assertEquals("Night dinner celebration with Mom", parsed.summary)

        val operators = SearchQueryParser.parse(parsed.structuredQuery)
        assertTrue(operators.clauses.any { it.key == SearchOperatorKey.TYPE && it.rawValue == "photo" })
        assertTrue(operators.clauses.any { it.key == SearchOperatorKey.TIME && it.rawValue == "night" })
        assertTrue(operators.clauses.any { it.key == SearchOperatorKey.PERSON && it.rawValue == "Mom" })
    }

    @Test
    fun buildPromptIncludesDateAndKnownEntities() {
        val prompt = client.buildNaturalQueryTranslationPrompt(
            query = "that dinner after my exam",
            todayIsoDate = "2026-12-08",
            entities = NaturalLanguageKnownEntities(
                peopleNames = setOf("Mom", "Jui"),
                placeNames = setOf("Kolkata")
            )
        )
        assertTrue(prompt.contains("2026-12-08"))
        assertTrue(prompt.contains("Mom"))
        assertTrue(prompt.contains("Kolkata"))
        assertTrue(prompt.contains("that dinner after my exam"))
    }
}
