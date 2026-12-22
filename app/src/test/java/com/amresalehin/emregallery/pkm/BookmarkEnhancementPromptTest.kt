package com.amresalehin.emregallery.pkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    private fun assertNoPlaceholdersRemain(prompt: String) {
        assertTrue(!prompt.contains("{{title}}"))
        assertTrue(!prompt.contains("{{content}}"))
        assertTrue(!prompt.contains("{{existing_tags}}"))
    }
}
