package com.amresalehin.emre.ai.connections

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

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
        // Graph extraction is strictly LLM-only; heuristic/date regex extraction must emit nothing.
        assertTrue(triples.isEmpty())
    }

    @Test
    fun emergentWeightAndOverlapPullNodesCloser() {
        val entities = listOf(
            GraphEntity("hub", GraphNodeKind.CONCEPT, "Hub", "hub"),
            GraphEntity("strong", GraphNodeKind.CONCEPT, "Strong", "strong"),
            GraphEntity("shared1", GraphNodeKind.CONCEPT, "Shared1", "shared1"),
            GraphEntity("shared2", GraphNodeKind.CONCEPT, "Shared2", "shared2"),
            GraphEntity("weak", GraphNodeKind.CONCEPT, "Weak", "weak")
        )
        val relations = listOf(
            GraphRelation("hub", "strong", GraphRelationType.RELATES_TO, weight = 1.4f),
            GraphRelation("hub", "shared1", GraphRelationType.RELATES_TO, weight = 1.0f),
            GraphRelation("strong", "shared1", GraphRelationType.RELATES_TO, weight = 1.0f),
            GraphRelation("hub", "shared2", GraphRelationType.RELATES_TO, weight = 1.0f),
            GraphRelation("strong", "shared2", GraphRelationType.RELATES_TO, weight = 1.0f),
            GraphRelation("hub", "weak", GraphRelationType.RELATES_TO, weight = 0.2f)
        )

        val snap = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = entities,
            relations = relations,
            layout = VisualGraphLayout.CENTERED,
            enabledKinds = emptySet(),
            linkFilter = VisualLinkFilter.ALL
        )
        val byId = snap.nodes.associateBy { it.id }
        val hub = byId.getValue("hub")
        val strong = byId.getValue("strong")
        val weak = byId.getValue("weak")

        val dStrong = hypot((hub.x - strong.x).toDouble(), (hub.y - strong.y).toDouble())
        val dWeak = hypot((hub.x - weak.x).toDouble(), (hub.y - weak.y).toDouble())
        assertTrue("Expected strong+overlapping neighbor ($dStrong) to sit closer than weak leaf ($dWeak)", dStrong < dWeak * 0.65)
    }

    @Test
    fun metricStressMultiHopDistanceCorrelationExceedsPointNine() {
        val n = 16
        val entities = (0 until n).map { i ->
            GraphEntity("c$i", GraphNodeKind.CONCEPT, "Concept $i", "concept $i")
        }
        val relations = ArrayList<GraphRelation>()
        for (i in 0 until n - 1) {
            val w = if (i < 7) 1.3f else 0.3f
            relations.add(GraphRelation("c$i", "c${i + 1}", GraphRelationType.RELATES_TO, weight = w))
        }
        relations.add(GraphRelation("c0", "c2", GraphRelationType.RELATES_TO, weight = 1.1f))
        relations.add(GraphRelation("c2", "c4", GraphRelationType.RELATES_TO, weight = 1.1f))
        relations.add(GraphRelation("c10", "c12", GraphRelationType.RELATES_TO, weight = 0.4f))

        val snap = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = entities,
            relations = relations,
            layout = VisualGraphLayout.CENTERED,
            enabledKinds = emptySet(),
            linkFilter = VisualLinkFilter.ALL
        )
        val byId = snap.nodes.associateBy { it.id }

        // Compute inverse-weight all-pairs shortest path distance (Floyd-Warshall) as ground truth
        val inf = 1e9
        val graphDist = Array(n) { DoubleArray(n) { inf } }
        for (i in 0 until n) graphDist[i][i] = 0.0
        for (r in relations) {
            val u = r.sourceId.removePrefix("c").toInt()
            val v = r.targetId.removePrefix("c").toInt()
            val cost = 1.0 / r.weight.toDouble()
            if (cost < graphDist[u][v]) {
                graphDist[u][v] = cost
                graphDist[v][u] = cost
            }
        }
        for (k in 0 until n) {
            for (i in 0 until n) {
                for (j in 0 until n) {
                    val nd = graphDist[i][k] + graphDist[k][j]
                    if (nd < graphDist[i][j]) graphDist[i][j] = nd
                }
            }
        }

        val eucList = ArrayList<Double>()
        val tgtList = ArrayList<Double>()
        for (i in 0 until n) {
            val ni = byId.getValue("c$i")
            for (j in i + 1 until n) {
                val nj = byId.getValue("c$j")
                eucList.add(hypot((ni.x - nj.x).toDouble(), (ni.y - nj.y).toDouble()))
                tgtList.add(graphDist[i][j])
            }
        }
        val meanE = eucList.average()
        val meanT = tgtList.average()
        var num = 0.0
        var denE = 0.0
        var denT = 0.0
        for (idx in eucList.indices) {
            val de = eucList[idx] - meanE
            val dt = tgtList[idx] - meanT
            num += de * dt
            denE += de * de
            denT += dt * dt
        }
        val pearson = num / sqrt(denE * denT)
        assertTrue("Expected Pearson correlation > 0.90 between Euclidean and multi-hop weighted graph distance, got $pearson", pearson > 0.90)
    }

    @Test
    fun clusterLayoutSeparatesLeidenCommunities() {
        val entities = (0 until 10).map { i ->
            GraphEntity("n$i", GraphNodeKind.CONCEPT, "Node $i", "node $i")
        }
        val relations = ArrayList<GraphRelation>()
        for (i in 0..4) {
            for (j in i + 1..4) {
                relations.add(GraphRelation("n$i", "n$j", GraphRelationType.RELATES_TO, weight = 1.2f))
            }
        }
        for (i in 5..9) {
            for (j in i + 1..9) {
                relations.add(GraphRelation("n$i", "n$j", GraphRelationType.RELATES_TO, weight = 1.2f))
            }
        }
        relations.add(GraphRelation("n0", "n5", GraphRelationType.RELATES_TO, weight = 0.25f))

        val snap = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = entities,
            relations = relations,
            layout = VisualGraphLayout.CLUSTER,
            enabledKinds = emptySet(),
            linkFilter = VisualLinkFilter.ALL
        )
        val byId = snap.nodes.associateBy { it.id }
        val groupA = (0..4).map { byId.getValue("n$it") }
        val groupB = (5..9).map { byId.getValue("n$it") }

        val ax = groupA.map { it.x }.average()
        val ay = groupA.map { it.y }.average()
        val bx = groupB.map { it.x }.average()
        val by = groupB.map { it.y }.average()
        val interDist = hypot(ax - bx, ay - by)
        val intraA = groupA.map { hypot(it.x - ax, it.y - ay) }.average()
        val intraB = groupB.map { hypot(it.x - bx, it.y - by) }.average()

        assertTrue(
            "Expected inter-community distance ($interDist) > 2x intra-community radii ($intraA, $intraB)",
            interDist > intraA * 2.0 && interDist > intraB * 2.0
        )
    }

    @Test
    fun weightedShortestPathPrefersStrongBridgeOverWeakShortcut() {
        val edges = listOf(
            VisualGraphEdge("a", "c", GraphRelationType.RELATES_TO, weight = 0.20f, description = ""),
            VisualGraphEdge("a", "b", GraphRelationType.RELATES_TO, weight = 1.0f, description = ""),
            VisualGraphEdge("b", "c", GraphRelationType.RELATES_TO, weight = 1.0f, description = "")
        )
        val path = VisualKnowledgeGraphEngine.findShortestPath(edges, "a", "c")
        assertEquals(listOf("a", "b", "c"), path)
    }

    @Test
    fun largeGraphPivotStressAndIsolatesAreFiniteAndDeterministic() {
        val entities = (0 until 320).map { i ->
            GraphEntity("e$i", GraphNodeKind.CONCEPT, "Entity $i", "entity $i")
        }
        val relations = ArrayList<GraphRelation>()
        for (c in 0 until 4) {
            val base = c * 75
            for (i in 0 until 75) {
                relations.add(GraphRelation("e${base + i}", "e${base + ((i + 1) % 75)}", GraphRelationType.RELATES_TO, weight = 1.0f))
                if (i % 5 == 0) {
                    relations.add(GraphRelation("e${base + i}", "e${base + ((i + 7) % 75)}", GraphRelationType.RELATES_TO, weight = 1.3f))
                }
            }
        }
        relations.add(GraphRelation("e0", "e75", GraphRelationType.RELATES_TO, weight = 0.3f))

        val snap1 = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = entities,
            relations = relations,
            layout = VisualGraphLayout.CENTERED,
            enabledKinds = emptySet(),
            linkFilter = VisualLinkFilter.ALL
        )
        val snap2 = VisualKnowledgeGraphEngine.buildSnapshot(
            entities = entities,
            relations = relations,
            layout = VisualGraphLayout.CENTERED,
            enabledKinds = emptySet(),
            linkFilter = VisualLinkFilter.ALL
        )

        assertEquals(320, snap1.nodes.size)
        assertTrue(snap1.nodes.all { it.x.isFinite() && it.y.isFinite() })
        for (i in snap1.nodes.indices) {
            assertEquals(snap1.nodes[i].x, snap2.nodes[i].x, 0f)
            assertEquals(snap1.nodes[i].y, snap2.nodes[i].y, 0f)
        }
    }

    @Test
    fun timeDepthLayoutUsesWeightedFocusDistance() {
        val ts = LocalDate.of(2026, 6, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val entities = listOf(
            GraphEntity("focus", GraphNodeKind.CONCEPT, "Focus", "focus", timestampMillis = ts),
            GraphEntity("close", GraphNodeKind.CONCEPT, "Close", "close", timestampMillis = ts),
            GraphEntity("far", GraphNodeKind.CONCEPT, "Far", "far", timestampMillis = ts)
        )
        val relations = listOf(
            GraphRelation("focus", "close", GraphRelationType.RELATES_TO, weight = 1.4f),
            GraphRelation("focus", "far", GraphRelationType.RELATES_TO, weight = 0.2f)
        )
        val snap = TimeDepthGraphLayout.buildLayout(
            entities = entities,
            relations = relations,
            focusedNodeId = "focus",
            zoneId = ZoneOffset.UTC
        )
        val byId = snap.nodes.associateBy { it.id }
        assertEquals(0f, byId.getValue("focus").x, 1e-5f)
        assertTrue(
            "Expected high-weight neighbor closer to X=0 than weak neighbor",
            abs(byId.getValue("close").x) < abs(byId.getValue("far").x)
        )
    }
}
