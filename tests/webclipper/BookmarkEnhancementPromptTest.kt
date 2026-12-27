package com.amresalehin.emregallery.pkm.webclipper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookmarkEnhancementPromptTest {

    @Test
    fun defaultPrompt_expandsAllBookmarkPlaceholdersWithoutExtraAppends() {
        assertEquals("", DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT)
        assertFalse(WebClipperSettings().aiEnrichmentIncludeExistingTags)

        val prompt = WebClipperEngine.buildAiEnrichmentPrompt(
            title = "A Research Article",
            excerpt = "Article body goes here.",
            existingTags = listOf("android", "research")
        )

        assertTrue(prompt.contains("Analyze the bellow content and return ONLY valid JSON in this exact schema:"))
        assertTrue(prompt.contains("\"description\": \"Return a detailed discussion on the content of the supplied material, do not summarize. Discuss it in detail\""))
        assertTrue(prompt.contains("\"tags\":[Return relevant tags suitable with the material separated by comma]"))
        assertTrue(prompt.contains("Title: A Research Article"))
        assertTrue(prompt.contains("Article body goes here."))
        assertFalse(prompt.contains("Prefer reusing relevant existing tags"))
        assertFalse(prompt.contains("Return no more than"))
        assertNoPlaceholdersRemain(prompt)
    }

    @Test
    fun previewAiEnrichmentRequest_omitsSystemPromptAndAppendedConstraintsByDefault() {
        val (system, user) = WebClipperEngine.previewAiEnrichmentRequest(WebClipperSettings())

        assertEquals("", system)
        assertTrue(user.contains("\"description\":"))
        assertFalse(user.contains("Prefer reusing relevant existing tags"))
        assertFalse(user.contains("Return no more than"))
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
    fun aiParser_readsDetailedDescriptionWithout260CharTruncation() {
        val longDiscussion = buildString {
            append("Paragraph one discusses the architectural foundations in full detail, covering indexing pipelines, storage layout, and retrieval trade-offs across mobile hardware constraints. ")
            append("Paragraph two goes deeper into cache locality, cold-start latency, and how incremental sidecar updates avoid expensive full re-scans when the user edits metadata.")
        }
        assertTrue(longDiscussion.length > 300)

        val enrichment = WebClipperEngine.parseAiEnrichmentJson(
            """{"description":"$longDiscussion","tags":["architecture","mobile-storage","indexing"]}"""
        )

        assertNotNull(enrichment)
        assertEquals(longDiscussion, enrichment?.summary)
        assertEquals(listOf("architecture", "mobile-storage", "indexing"), enrichment?.tags)
    }

    @Test
    fun aiParser_handlesUnquotedCommaSeparatedTagsAndRawNewlinesInDescription() {
        val raw = """
            ```json
            {
            "description": "First paragraph explains the core thesis thoroughly.

            Second paragraph examines practical implications and edge cases.",
            "tags":[machine learning, neural networks, AI research]
            }
            ```
        """.trimIndent()

        val enrichment = WebClipperEngine.parseAiEnrichmentJson(raw)

        assertNotNull(enrichment)
        assertTrue(enrichment!!.summary!!.contains("First paragraph explains the core thesis thoroughly."))
        assertTrue(enrichment.summary!!.contains("Second paragraph examines practical implications and edge cases."))
        assertEquals(listOf("machine-learning", "neural-networks", "ai-research"), enrichment.tags)
    }

    @Test
    fun aiParser_splitsSingleCommaSeparatedTagStringInsideArray() {
        val enrichment = WebClipperEngine.parseAiEnrichmentJson(
            """{"description":"Detailed walkthrough","tags":["kotlin, jetpack compose, android"]}"""
        )

        assertNotNull(enrichment)
        assertEquals("Detailed walkthrough", enrichment?.summary)
        assertEquals(listOf("kotlin", "jetpack-compose", "android"), enrichment?.tags)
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
        assertEquals(MAX_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS, normalized.aiEnrichmentMaxTokens)
        assertEquals(MIN_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS, normalized.aiEnrichmentMaxExcerptChars)
        assertEquals(1, normalized.aiEnrichmentMaxTags)
    }

    @Test
    fun bookmarkAiSettings_preserveAutomaticExcerptAndClampBothEnds() {
        val automatic = normalizeBookmarkAiSettings(
            WebClipperSettings(
                aiEnrichmentMaxTokens = 1,
                aiEnrichmentMaxExcerptChars = 0,
                aiEnrichmentMaxTags = 100
            )
        )
        assertEquals(MIN_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS, automatic.aiEnrichmentMaxTokens)
        assertEquals(0, automatic.aiEnrichmentMaxExcerptChars)
        assertEquals(MAX_BOOKMARK_AI_ENRICHMENT_MAX_TAGS, automatic.aiEnrichmentMaxTags)

        val upperBounded = normalizeBookmarkAiSettings(
            WebClipperSettings(
                aiEnrichmentMaxTokens = Int.MAX_VALUE,
                aiEnrichmentMaxExcerptChars = Int.MAX_VALUE
            )
        )
        assertEquals(MAX_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS, upperBounded.aiEnrichmentMaxTokens)
        assertEquals(MAX_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS, upperBounded.aiEnrichmentMaxExcerptChars)
    }

    private fun assertNoPlaceholdersRemain(prompt: String) {
        assertTrue(!prompt.contains("{{title}}"))
        assertTrue(!prompt.contains("{{content}}"))
        assertTrue(!prompt.contains("{{existing_tags}}"))
    }
}
