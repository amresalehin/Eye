package com.amresalehin.emre.ai.connections

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EpisodicAndSuggestionsTest {

    private fun node(
        id: String,
        kind: GraphNodeKind,
        label: String,
        description: String = "",
        timestampMillis: Long = 1_735_300_000_000L
    ): VisualGraphNode = VisualGraphNode(
        id = id,
        kind = kind,
        label = label,
        description = description,
        sourceUri = id,
        timestampMillis = timestampMillis,
        x = 0f,
        y = 0f,
        folderScope = null,
        radius = 12f,
        degree = 1,
        level = 0,
        isHub = false,
        communityId = 0
    )

    @Test
    fun parseEpisodeSynthesisJson_extractsValidTitlesAndNarratives() {
        val raw = """
            Here is the synthesized JSON:
            [
              {"i": 0, "title": "Cardiology Clinic Notes & Walk", "summary": "Reviewed ECG case sheets and photographed notes near Ballygunge."},
              {"i": 1, "title": "", "summary": "Should be skipped because title is blank"},
              {"i": 99, "title": "Out of bounds", "summary": "Should be skipped"}
            ]
        """.trimIndent()

        val parsed = IntelligentLinkEngine.parseEpisodeSynthesisJson(raw, maxCount = 2)
        assertEquals(1, parsed.size)
        val ep0 = parsed[0]!!
        assertEquals("Cardiology Clinic Notes & Walk", ep0.title)
        assertEquals("Reviewed ECG case sheets and photographed notes near Ballygunge.", ep0.summary)
        assertTrue(ep0.aiGenerated)
    }

    @Test
    fun extractEpisodeTopicsAndSmartFallback_avoidsMechanicalTitles() {
        val members = listOf(
            GraphEntity(id = "note:1", kind = GraphNodeKind.NOTE, label = "Cardiology ECG", normalizedKey = "cardiology_ecg"),
            GraphEntity(id = "photo:1", kind = GraphNodeKind.PHOTO, label = "IMG_01.jpg", normalizedKey = "img_01")
        )
        val excerpts = listOf(
            "note:Cardiology ECG — Ventricular tachycardia management and amiodarone dosing",
            "photo:IMG_01 — Cardiology ward rounds and ECG strip trace"
        )

        val topics = IntelligentLinkEngine.extractEpisodeTopics(excerpts, maxTopics = 3)
        assertTrue(topics.any { it.equals("Cardiology", ignoreCase = true) })

        val fallback = IntelligentLinkEngine.buildSmartFallbackEpisode(
            dayPretty = "Dec 28, 2026",
            anchorLabel = "Kolkata",
            topPersonLabel = null,
            members = members,
            excerpts = excerpts
        )
        assertFalse(fallback.aiGenerated)
        assertTrue(fallback.title.contains("Cardiology", ignoreCase = true))
        assertTrue(fallback.title.contains("Kolkata"))
        assertTrue(fallback.summary.contains("Themes:"))
    }

    @Test
    fun buildEpisodicCards_assemblesMembersLocationPeopleAndAiFlag() {
        val ev1 = node(
            id = "event:2026-12-28:kolkata",
            kind = GraphNodeKind.EVENT,
            label = "Clinic Rounds & Evening Coffee",
            description = "AI · Synthesized notes from clinic rounds and two café photos.",
            timestampMillis = 1_798_416_000_000L
        )
        val ev2 = node(
            id = "event:2026-12-27:study",
            kind = GraphNodeKind.EVENT,
            label = "Constitutional Law Study",
            description = "Themes: Sarkaria, Federalism · 2 notes",
            timestampMillis = 1_798_329_600_000L
        )
        val photo = node("photo:1", GraphNodeKind.PHOTO, "IMG_1001.jpg")
        val note = node("note:1", GraphNodeKind.NOTE, "Rounds.md")
        val loc = node("loc:kolkata", GraphNodeKind.LOCATION, "Kolkata")
        val person = node("person:jui", GraphNodeKind.PERSON, "Jui")

        val edges = listOf(
            VisualGraphEdge(photo.id, ev1.id, GraphRelationType.PART_OF, 1f, ""),
            VisualGraphEdge(note.id, ev1.id, GraphRelationType.PART_OF, 1f, ""),
            VisualGraphEdge(ev1.id, loc.id, GraphRelationType.TAKEN_AT, 1f, ""),
            VisualGraphEdge(ev1.id, person.id, GraphRelationType.FEATURES_PERSON, 1f, "")
        )

        val cards = EpisodicIntelligenceHelper.buildEpisodicCards(
            nodes = listOf(ev2, ev1, photo, note, loc, person),
            edges = edges
        )
        assertEquals(2, cards.size)
        // Newest first
        assertEquals(ev1.id, cards[0].eventId)
        assertTrue(cards[0].isAiSynthesized)
        assertEquals("Synthesized notes from clinic rounds and two café photos.", cards[0].summary)
        assertEquals("Kolkata", cards[0].locationLabel)
        assertEquals(listOf("Jui"), cards[0].peopleLabels)
        assertEquals(1, cards[0].photoCount)
        assertEquals(1, cards[0].noteCount)

        assertEquals(ev2.id, cards[1].eventId)
        assertFalse(cards[1].isAiSynthesized)
    }

    @Test
    fun filterSuggestionsAndBatchThreshold_workCorrectly() {
        val nPhoto = node("photo:1", GraphNodeKind.PHOTO, "Photo 1")
        val nNote = node("note:1", GraphNodeKind.NOTE, "Note 1")
        val nNote2 = node("note:2", GraphNodeKind.NOTE, "Note 2")
        val nodeById = mapOf(nPhoto.id to nPhoto, nNote.id to nNote, nNote2.id to nNote2)

        val aiLink = SuggestedGraphLink(
            sourceId = nPhoto.id,
            targetId = nNote.id,
            relationType = GraphRelationType.RELATES_TO,
            confidence = 0.91f,
            reason = "Photo captures whiteboard from Note 1",
            method = "llm_verified"
        )
        val hippoLink = SuggestedGraphLink(
            sourceId = nNote.id,
            targetId = nNote2.id,
            relationType = GraphRelationType.SUPPORTS,
            confidence = 0.78f,
            reason = "2-hop recall via Sarkaria Commission",
            method = "hipporag_bridge"
        )
        val localAiLink = SuggestedGraphLink(
            sourceId = nPhoto.id,
            targetId = nNote2.id,
            relationType = GraphRelationType.RELATES_TO,
            confidence = 0.87f,
            reason = "Same study session",
            method = "local_llm_verified"
        )
        val all = listOf(aiLink, hippoLink, localAiLink)

        assertEquals(3, EpisodicIntelligenceHelper.filterSuggestions(all, nodeById, SuggestionFilter.ALL).size)
        assertEquals(2, EpisodicIntelligenceHelper.filterSuggestions(all, nodeById, SuggestionFilter.AI_VERIFIED).size)
        assertEquals(1, EpisodicIntelligenceHelper.filterSuggestions(all, nodeById, SuggestionFilter.TWO_HOP).size)
        assertEquals(2, EpisodicIntelligenceHelper.filterSuggestions(all, nodeById, SuggestionFilter.CROSS_MODAL).size)

        val highConf = EpisodicIntelligenceHelper.highConfidenceSuggestions(all, minConfidence = 0.85f)
        assertEquals(2, highConf.size)
        assertEquals("AI Verified", EpisodicIntelligenceHelper.methodDisplayLabel("llm_verified"))
        assertEquals("On-Device AI", EpisodicIntelligenceHelper.methodDisplayLabel("local_llm_verified"))
        assertEquals("2-Hop Recall", EpisodicIntelligenceHelper.methodDisplayLabel("hipporag_bridge"))
    }
}
