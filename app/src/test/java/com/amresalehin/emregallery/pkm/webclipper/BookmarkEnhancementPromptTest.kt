package com.amresalehin.emregallery.pkm.webclipper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookmarkEnhancementPromptTest {

    @Test
    fun defaultPrompt_expandsAllBookmarkPlaceholders() {
        val prompt = WebClipperEngine.buildAiEnrichmentPrompt(
            title = "A Research Article",
            excerpt = "Article body goes here."
        )

        assertTrue(prompt.contains("A Research Article"))
        assertTrue(prompt.contains("Article body goes here."))
        assertTrue(prompt.contains("\"summary\":\"1-2 concise sentences\""))
        assertTrue(prompt.contains("\"tags\":["))
        assertNoPlaceholdersRemain(prompt)
    }

    @Test
    fun customPrompt_usesOnlyItsConfiguredInstructions() {
        val prompt = WebClipperEngine.buildAiEnrichmentPrompt(
            title = "Example",
            excerpt = "Body",
            template = "Return {format}: {{title}} | {{content}} | {{existing_tags}}"
        )

        assertEquals(
            "Return {format}: Example | Body | ",
            prompt
        )
    }

    @Test
    fun legacyCategoryPrompt_isMigratedToTagsOnly() {
        val legacy = """
            Analyze the webpage and return ONLY valid JSON:
            {"summary":"1-2 concise sentences","category":"one of [{{categories}}]","tags":["tag-one"]}
            Title: {{title}}
            Article content:
            {{content}}
        """.trimIndent()

        val normalized = normalizeBookmarkAiEnrichmentPrompt(legacy)

        assertTrue(!normalized.contains("\"category\""))
        assertTrue(!normalized.contains("{{categories}}"))
        assertTrue(normalized.contains("\"tags\":["))
    }

    @Test
    fun blankCustomPrompt_fallsBackToDefault() {
        val prompt = WebClipperEngine.buildAiEnrichmentPrompt(
            title = "Title",
            excerpt = "Excerpt",
            template = "  "
        )

        assertTrue(prompt.contains("Title: Title"))
        assertTrue(prompt.contains("Excerpt"))
        assertNoPlaceholdersRemain(prompt)
    }

    @Test
    fun aiTagParser_normalizesHashPrefixesAndDeduplicatesCaseInsensitively() {
        val enrichment = WebClipperEngine.parseAiEnrichmentJson(
            """{"summary":"Useful summary","tags":["##Machine Learning","#machine learning"," #AI "]}"""
        )

        assertEquals("Useful summary", enrichment?.summary)
        assertEquals(listOf("machine-learning", "ai"), enrichment?.tags)
    }

    @Test
    fun aiTagParser_acceptsJsonEncodedArrayInTagsString() {
        val enrichment = WebClipperEngine.parseAiEnrichmentJson(
            """{"tags":"[\"#Android\",\"##android\",\"Research\"]"}"""
        )

        assertEquals(listOf("android", "research"), enrichment?.tags)
    }

    @Test
    fun aiTagMerge_preservesHumanTagsAndTracksOnlyNewAiTags() {
        val merged = mergeBookmarkAiTags(
            existingTags = listOf("Human Tag", "already-ai", "##Legacy"),
            existingAiTags = listOf("#already-ai"),
            suggestedAiTags = listOf("#HUMAN TAG", "New Tag", "##legacy", "new-tag")
        )

        assertEquals(listOf("Human-Tag", "already-ai", "Legacy", "new-tag"), merged.first)
        assertEquals(listOf("already-ai", "new-tag"), merged.second)
    }

    @Test
    fun bookmarkAiSettings_areClampedToSupportedRanges() {
        val normalized = normalizeBookmarkAiSettings(
            WebClipperSettings(
                aiEnrichmentTimeoutMs = 1L,
                aiEnrichmentTemperature = Float.NaN,
                aiEnrichmentMaxTokens = 99_999,
                aiEnrichmentMaxExcerptChars = 100,
                aiEnrichmentMaxTags = 0
            )
        )

        assertEquals(15_000L, normalized.aiEnrichmentTimeoutMs)
        assertEquals(DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE, normalized.aiEnrichmentTemperature, 0.0001f)
        assertEquals(32_768, normalized.aiEnrichmentMaxTokens)
        assertEquals(1000, normalized.aiEnrichmentMaxExcerptChars)
        assertEquals(1, normalized.aiEnrichmentMaxTags)
    }

    private fun assertNoPlaceholdersRemain(prompt: String) {
        assertTrue(!prompt.contains("{{title}}"))
        assertTrue(!prompt.contains("{{content}}"))
        assertTrue(!prompt.contains("{{existing_tags}}"))
    }
}
