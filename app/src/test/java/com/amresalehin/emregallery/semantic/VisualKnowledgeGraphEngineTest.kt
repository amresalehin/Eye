package com.amresalehin.emregallery.semantic

import com.amresalehin.emregallery.pkm.GraphEntity
import com.amresalehin.emregallery.pkm.GraphNodeKind
import com.amresalehin.emregallery.pkm.GraphRelation
import com.amresalehin.emregallery.pkm.GraphRelationType
import com.amresalehin.emregallery.pkm.KnowledgeGraphExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualKnowledgeGraphEngineTest {

    private fun sampleEntities(): List<GraphEntity> = listOf(
        GraphEntity("note:///storage/emulated/0/Polity/Federalism.md", GraphNodeKind.NOTE, "Constitutional Law", "constitutional law", sourceUri = "note:///storage/emulated/0/Polity/Federalism.md"),
        GraphEntity("note:///storage/emulated/0/Polity/Sarkaria.md", GraphNodeKind.NOTE, "Sarkaria Notes", "sarkaria notes", sourceUri = "note:///storage/emulated/0/Polity/Sarkaria.md"),
        GraphEntity("concept://1", GraphNodeKind.CONCEPT, "Federalism", "federalism"),
        GraphEntity("person://1", GraphNodeKind.PERSON, "Sarkaria", "sarkaria"),
        GraphEntity("photo://1", GraphNodeKind.PHOTO, "IMG_001.jpg", "img_001"),
        GraphEntity("tag://1", GraphNodeKind.TAG, "Polity", "polity")
    )

    private fun sampleRelations(): List<GraphRelation> = listOf(
        GraphRelation("note:///storage/emulated/0/Polity/Federalism.md", "concept://1", GraphRelationType.WIKILINK),
        GraphRelation("concept://1", "person://1", GraphRelationType.CO_OCCURS),
        GraphRelation("note:///storage/emulated/0/Polity/Federalism.md", "tag://1", GraphRelationType.TAGGED_WITH),
        GraphRelation("note:///storage/emulated/0/Polity/Sarkaria.md", "person://1", GraphRelationType.APPEARS_IN),
        GraphRelation("photo://1", "person://1", GraphRelationType.FEATURES_PERSON)
    )

    @Test
    fun allFiveLayoutsProduceFiniteCoordinates() {
        val entities = sampleEntities()
        val relations = sampleRelations()
        for (layout in VisualGraphLayout.entries) {
            val snap = VisualKnowledgeGraphEngine.buildSnapshot(
                entities = entities,
                relations = relations,
                layout = layout,
                enabledKinds = emptySet(),
                linkFilter = VisualLinkFilter.ALL
            )
            assertEquals(entities.size, snap.nodes.size)
            assertEquals(relations.size, snap.edges.size)
            assertTrue(snap.nodes.all { it.x.isFinite() && it.y.isFinite() })
            assertTrue(snap.bounds.width > 0f && snap.bounds.height > 0f)
        }
    }

    @Test
    fun folderScopeInheritsOneHopEntities() {
        val snap = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = sampleEntities(),
            relations = sampleRelations(),
            layout = VisualGraphLayout.CENTERED,
            enabledKinds = emptySet(),
            folderScope = "Polity"
        )
        val ids = snap.nodes.map { it.id }.toSet()
        // Both Polity notes + their 1-hop linked concept, person, and tag are inherited; unrelated photo is excluded
        assertTrue("note:///storage/emulated/0/Polity/Federalism.md" in ids)
        assertTrue("concept://1" in ids)
        assertTrue("person://1" in ids)
        assertTrue("tag://1" in ids)
        assertTrue("photo://1" !in ids)
    }

    @Test
    fun kindFilterAndEgoScopeWorkTogether() {
        val noteId = "note:///storage/emulated/0/Polity/Federalism.md"
        val snap = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = sampleEntities(),
            relations = sampleRelations(),
            layout = VisualGraphLayout.CENTERED,
            enabledKinds = setOf(GraphNodeKind.NOTE, GraphNodeKind.CONCEPT, GraphNodeKind.TAG),
            focusNodeId = noteId,
            scope = VisualGraphScope.ONE_HOP
        )
        val ids = snap.nodes.map { it.id }.toSet()
        assertEquals(setOf(noteId, "concept://1", "tag://1"), ids)
        assertEquals(2, snap.edges.size)
    }

    @Test
    fun searchShortestPathAndHeuristicExtractorWork() {
        val snap = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = sampleEntities(),
            relations = sampleRelations(),
            layout = VisualGraphLayout.CONCENTRIC,
            enabledKinds = emptySet(),
            linkFilter = VisualLinkFilter.ALL
        )
        val hits = VisualKnowledgeGraphEngine.searchNodes(snap.nodes, "fed")
        assertTrue("concept://1" in hits)

        val noteId = "note:///storage/emulated/0/Polity/Federalism.md"
        val path = VisualKnowledgeGraphEngine.findShortestPath(snap.edges, noteId, "photo://1")
        assertEquals(listOf(noteId, "concept://1", "person://1", "photo://1"), path)

        val triples = KnowledgeGraphExtractor.extractHeuristicTriples(
            docTitle = "CentreState.md",
            sourceText = """
                # Sarkaria Commission
                The Sarkaria Commission reviewed Centre State Relations in 1988-01-15.
                ## Inter State Council
                The Sarkaria Commission recommended an Inter State Council for cooperative federalism.
            """.trimIndent()
        )
        assertTrue(triples.any { it.obj.equals("Sarkaria Commission", ignoreCase = true) })
        assertTrue(triples.any { it.relation == GraphRelationType.MENTIONS_DATE && it.obj == "1988-01-15" })
    }
}
