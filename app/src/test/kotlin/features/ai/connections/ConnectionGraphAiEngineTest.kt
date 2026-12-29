package com.amresalehin.emre.ai.connections

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectionGraphAiEngineTest {

    private fun node(
        id: String,
        kind: GraphNodeKind = GraphNodeKind.NOTE,
        label: String = id,
        desc: String = "",
        communityId: Int = 0,
        degree: Int = 2
    ) = VisualGraphNode(
        id = id,
        kind = kind,
        label = label,
        description = desc,
        sourceUri = "file:///storage/$id",
        folderScope = "Notes",
        timestampMillis = 1_700_000_000_000L,
        x = 0f,
        y = 0f,
        radius = 12f,
        degree = degree,
        level = 0,
        isHub = degree >= 3,
        communityId = communityId
    )

    @Test
    fun `clusterFingerprint is order-independent and ignores duplicate IDs`() {
        val fpA = ConnectionGraphAiEngine.clusterFingerprint(listOf("b", "a", "c", "a"))
        val fpB = ConnectionGraphAiEngine.clusterFingerprint(listOf("c", "b", "a"))
        assertEquals(fpA, fpB)
        assertEquals(24, fpA.length)
    }

    @Test
    fun `parseClusterLabelsJson handles markdown fences and skips malformed entries`() {
        val raw = """
            ```json
            [
              {"id": 1, "title": "Darjeeling Street Walk", "summary": "Morning frames and field audio."},
              {"id": 2, "title": "  ", "summary": "Empty title should be skipped"},
              {"id": 3, "title": "Constitutional Law", "summary": "Sarkaria Commission and Parts V-VI."}
            ]
            ```
        """.trimIndent()

        val parsed = ConnectionGraphAiEngine.parseClusterLabelsJson(raw)
        assertEquals(2, parsed.size)
        assertEquals(1, parsed[0].clusterId)
        assertEquals("Darjeeling Street Walk", parsed[0].title)
        assertEquals("Morning frames and field audio.", parsed[0].summary)
        assertEquals(3, parsed[1].clusterId)
        assertEquals("Constitutional Law", parsed[1].title)
    }

    @Test
    fun `applyClusterLabels replaces mechanical folder labels with AI titles`() {
        val rawClusters = listOf(
            VisualGraphCluster(
                id = 10,
                label = "DCIM",
                nodeCount = 7,
                centerX = 12f,
                centerY = -8f,
                hullPoints = listOf(0f to 0f, 10f to 0f, 5f to 10f)
            ),
            VisualGraphCluster(
                id = 20,
                label = "Downloads",
                nodeCount = 4,
                centerX = 40f,
                centerY = 20f,
                hullPoints = listOf(30f to 10f, 50f to 10f, 40f to 30f)
            )
        )
        val overrides = mapOf(
            10 to AiClusterLabel(10, "Himalayan Architecture", "Photos and notes from Darjeeling.")
        )

        val updated = ConnectionGraphAiEngine.applyClusterLabels(rawClusters, overrides)
        assertEquals("Himalayan Architecture", updated[0].label)
        assertEquals("Photos and notes from Darjeeling.", updated[0].summary)
        assertTrue(updated[0].isAiLabeled)
        assertEquals("Downloads", updated[1].label)
        assertFalse(updated[1].isAiLabeled)
    }

    @Test
    fun `mergeHybridSearchResults preserves lexical priority and tracks semantic-only hits`() {
        val merged = ConnectionGraphAiEngine.mergeHybridSearchResults(
            lexicalIds = listOf("n1", "n2"),
            semanticIds = listOf("n2", "n3", "n4", "n1")
        )
        assertEquals(listOf("n1", "n2", "n3", "n4"), merged.allMatchIds)
        assertEquals(setOf("n3", "n4"), merged.semanticOnlyIds)
    }

    @Test
    fun `buildPathExplanationPrompt and buildNodeInsightPrompt include grounded entities and relations`() {
        val a = node("n1", GraphNodeKind.NOTE, "Sarkaria Report", "Federalism notes", communityId = 1)
        val b = node("n2", GraphNodeKind.CONCEPT, "Article 256", "Union executive directions", communityId = 1)
        val edge = VisualGraphEdge("n1", "n2", GraphRelationType.SUPPORTS, 1.0f, "Cites Article 256")

        val pathPrompt = ConnectionGraphAiEngine.buildPathExplanationPrompt(listOf(a, b), listOf(edge))
        assertTrue(pathPrompt.contains("Sarkaria Report"))
        assertTrue(pathPrompt.contains("Article 256"))
        assertTrue(pathPrompt.contains("supports"))

        val nodePrompt = ConnectionGraphAiEngine.buildNodeInsightPrompt(
            focus = a,
            neighbors = listOf(VisualGraphNeighbor(b, GraphRelationType.SUPPORTS, true, "Cites Article 256", 1f)),
            recalls = listOf(AssociativeRecallHit(nodeId = "n3", label = "Inter-State Council", kind = GraphNodeKind.CONCEPT, score = 0.87f, hops = 2, viaNodeId = "n2", viaLabel = "Article 256"))
        )
        assertTrue(nodePrompt.contains("Sarkaria Report"))
        assertTrue(nodePrompt.contains("Article 256"))
        assertTrue(nodePrompt.contains("Inter-State Council"))
    }

    @Test
    fun `all six GraphPromptSlot entries exist and persist custom overrides cleanly`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val expected = listOf("Second Brain", "Links", "Episodes", "Clusters", "Paths", "Insights")
        assertEquals(expected, GraphPromptSlot.entries.map { it.label })
        for (slot in GraphPromptSlot.entries) {
            assertTrue(slot.defaultSystemPrompt.isNotBlank())
            assertTrue(slot.defaultUserInstructions.isNotBlank())
        }
        GraphPromptSettings.savePrompt(ctx, GraphPromptSlot.CLUSTER_NAMING, "Custom Sys", "Custom Instr")
        assertTrue(GraphPromptSettings.isCustomized(ctx, GraphPromptSlot.CLUSTER_NAMING))
        assertEquals("Custom Sys", GraphPromptSettings.getSystemPrompt(ctx, GraphPromptSlot.CLUSTER_NAMING))
        assertEquals("Custom Instr", GraphPromptSettings.getUserInstructions(ctx, GraphPromptSlot.CLUSTER_NAMING))
        GraphPromptSettings.resetSlot(ctx, GraphPromptSlot.CLUSTER_NAMING)
        assertFalse(GraphPromptSettings.isCustomized(ctx, GraphPromptSlot.CLUSTER_NAMING))
        assertEquals(GraphPromptSlot.CLUSTER_NAMING.defaultSystemPrompt, GraphPromptSettings.getSystemPrompt(ctx, GraphPromptSlot.CLUSTER_NAMING))
    }

    @Test
    fun `GraphAiBehaviorSettings persists toggles and clearClusterLabelCache clears stored entries`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val defaults = GraphAiBehaviorSettings.load(ctx)
        assertTrue(defaults.aiClusterNaming)
        assertTrue(defaults.aiPathExplanation)
        assertTrue(defaults.semanticVectorSearch)
        assertTrue(defaults.allowLocalGgufFallback)

        val updated = GraphAiBehaviorSettings.update(ctx) {
            it.copy(aiClusterNaming = false, allowLocalGgufFallback = false)
        }
        assertFalse(updated.aiClusterNaming)
        assertFalse(updated.allowLocalGgufFallback)
        assertTrue(updated.aiPathExplanation)
        assertTrue(updated.semanticVectorSearch)
        assertEquals(updated, GraphAiBehaviorSettings.load(ctx))

        val cachePrefs = ctx.getSharedPreferences("kg_ai_cluster_labels_v1", Context.MODE_PRIVATE)
        cachePrefs.edit().putString("fp1", """{"title":"Test"}""").putString("fp2", """{"title":"Test 2"}""").apply()
        assertEquals(2, ConnectionGraphAiEngine.clearClusterLabelCache(ctx))
        assertEquals(0, ConnectionGraphAiEngine.clearClusterLabelCache(ctx))
    }

    @Test
    fun `parseSecondBrainJson extracts atomic memories, open-ontology predicates, and evolutions`() {
        val raw = """
            ```json
            {
              "memories": [
                {"title": "Spaced Retrieval Beats Rereading", "summary": "Active recall strengthens long-term retention far better than passive highlighting.", "kind": "concept"}
              ],
              "connections": [
                {"from": "Spaced Retrieval Beats Rereading", "from_kind": "concept", "relation": "inspired by", "to": "Medical Pharmacology Notes", "to_kind": "note", "reason": "Applied directly while revising beta-blockers."}
              ],
              "evolutions": [
                {"existing_title": "Study Routine", "relation": "reframes", "updated_summary": "Replaced passive rereading blocks with 20-minute spaced retrieval drills.", "reason": "Shifted after seeing better mock exam scores."}
              ]
            }
            ```
        """.trimIndent()

        val parsed = KnowledgeGraphExtractor.parseSecondBrainJson(raw)
        assertEquals(1, parsed.memories.size)
        assertEquals("Spaced Retrieval Beats Rereading", parsed.memories[0].title)
        assertEquals(1, parsed.connections.size)
        assertEquals("inspired by", parsed.connections[0].predicate)
        assertEquals(1, parsed.evolutions.size)
        assertEquals("reframes", parsed.evolutions[0].predicate)
        assertEquals("Study Routine", parsed.evolutions[0].existingTitle)
    }

    @Test
    fun `upsertSecondBrainSynthesis persists free-form predicates and evolves existing memories`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = KnowledgeGraphStore.getInstance(ctx)
        store.clearAll()

        store.upsertEmergentGraph(
            sourceUri = "note://study_routine.md",
            ops = EmergentGraphOps(
                nodes = listOf(
                    EmergentNode(
                        label = "Study Routine",
                        type = "note",
                        summary = "Reread chapters twice before exams."
                    )
                )
            )
        )
        store.upsertEmergentGraph(
            sourceUri = "note://new_study_log.md",
            ops = EmergentGraphOps(
                nodes = listOf(
                    EmergentNode(
                        label = "New Study Log",
                        type = "note",
                        summary = "Switched to spaced retrieval drills."
                    )
                )
            )
        )

        val synthesis = SecondBrainSynthesis(
            memories = listOf(
                AtomicMemory(
                    title = "Active Recall Drills",
                    summary = "Short daily recall drills outperform passive rereading.",
                    kind = GraphNodeKind.CONCEPT
                )
            ),
            connections = listOf(
                OpenConnection(
                    source = "Active Recall Drills",
                    sourceKind = GraphNodeKind.CONCEPT,
                    predicate = "inspired by",
                    target = "Study Routine",
                    targetKind = GraphNodeKind.NOTE,
                    reason = "Emerged while fixing weak retention in Study Routine."
                )
            ),
            evolutions = listOf(
                MemoryEvolution(
                    existingTitle = "Study Routine",
                    predicate = "reframes",
                    updatedSummary = "Use spaced retrieval instead of passive rereading.",
                    reason = "Higher recall on practice tests."
                )
            )
        )

        val count = store.upsertSecondBrainSynthesis("note://new_study_log.md", synthesis)
        assertEquals(3, count)

        val relations = store.getAllRelations()
        assertTrue(relations.any { it.predicateLabel == "distilled from" })
        assertTrue(relations.any { it.predicateLabel == "inspired by" })
        assertTrue(relations.any { it.predicateLabel == "reframes" && it.relationType == GraphRelationType.SUPERSEDES })

        val edge = VisualGraphEdge("a", "b", GraphRelationType.RELATES_TO, 1f, "", predicateLabel = "inspired by")
        assertEquals("inspired by", VisualKnowledgeGraphEngine.formatEdgeLabel(edge))

        // Also verify open-ontology predicate survives SuggestedGraphLink -> acceptSuggestedLink
        val entitiesAfter = store.getAllEntities()
        val newStudyId = entitiesAfter.first { it.label == "New Study Log" }.id
        val studyRoutineId = entitiesAfter.first { it.label == "Study Routine" }.id
        store.upsertSuggestedLinks(
            listOf(
                SuggestedGraphLink(
                    sourceId = newStudyId,
                    targetId = studyRoutineId,
                    relationType = GraphRelationType.RELATES_TO,
                    confidence = 0.91f,
                    reason = "Direct follow-up experiment",
                    method = "cloud_llm",
                    predicateLabel = "builds directly on"
                )
            )
        )
        val pending = store.getPendingSuggestedLinks()
        assertEquals(1, pending.size)
        assertEquals("builds directly on", pending[0].predicateLabel)
        assertTrue(store.acceptSuggestedLink(newStudyId, studyRoutineId))
        assertTrue(store.getAllRelations().any { it.predicateLabel == "builds directly on" })
    }

    @Test
    fun `parseEmergentGraphJson and upsertEmergentGraph support completely free-form node types and predicates`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = KnowledgeGraphStore.getInstance(ctx)
        store.clearAll()

        store.upsertEmergentGraph(
            sourceUri = "note://morning.md",
            ops = EmergentGraphOps(
                nodes = listOf(
                    EmergentNode(
                        label = "Morning Walk",
                        type = "note",
                        summary = "Realized walking without podcasts clears mental fog."
                    )
                )
            )
        )

        val raw = """
            {
              "nodes": [
                {"label": "Silent Morning Walks", "type": "habit", "summary": "Walking without audio restores clarity."},
                {"label": "Mental Fog", "type": "state", "summary": "Cognitive overload from constant audio input."}
              ],
              "edges": [
                {"from": "Silent Morning Walks", "relation": "dissolves", "to": "Mental Fog", "reason": "Observed after three quiet walks."}
              ],
              "updates": [
                {"label": "Morning Walk", "summary": "Quiet walks beat podcast walks for deep thinking.", "type": "reflection"}
              ]
            }
        """.trimIndent()

        val ops = KnowledgeGraphExtractor.parseEmergentGraphJson(raw)
        assertEquals(2, ops.nodes.size)
        assertEquals("habit", ops.nodes[0].type)
        assertEquals(1, ops.edges.size)
        assertEquals("dissolves", ops.edges[0].relation)
        assertEquals(1, ops.updates.size)

        val changed = store.upsertEmergentGraph("note://morning.md", ops)
        assertTrue(changed >= 4)

        val entities = store.getAllEntities()
        val habitNode = entities.first { it.label == "Silent Morning Walks" }
        assertEquals("habit", habitNode.kindLabel)
        val updatedNote = entities.first { it.label == "Morning Walk" }
        assertEquals("reflection", updatedNote.kindLabel)

        val relations = store.getAllRelations()
        assertTrue(relations.any { it.predicateLabel == "dissolves" && it.relationType == GraphRelationType.RELATES_TO })
    }

    @Test
    fun computeGraphHealthAndConsolidationCatalog_detectOrphansStubsAndStaleInSqlite() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = KnowledgeGraphStore.getInstance(context)
        store.clearAll()

        // Create 1 connected rich node, 1 connected stub node (empty summary), and 1 isolated orphan node
        store.upsertEmergentGraph(
            sourceUri = "note://study.md",
            ops = EmergentGraphOps(
                nodes = listOf(
                    EmergentNode("Active Recall", "method", "Testing yourself beats rereading for long-term retention.")
                ),
                edges = listOf(
                    // "Spaced Repetition" is auto-created as a stub with empty summary!
                    EmergentEdge("Active Recall", "pairs with", "Spaced Repetition", "Stronger together")
                )
            )
        )
        // Isolated orphan node (no edges)
        store.upsertEmergentGraph(
            sourceUri = null,
            ops = EmergentGraphOps(
                nodes = listOf(
                    EmergentNode("Isolated Idea", "spark", "An unlinked thought waiting to be connected.")
                )
            )
        )

        val health = store.computeGraphHealth(staleThresholdDays = 30)
        assertTrue(health.totalNodes >= 3)
        assertTrue(health.orphanCount >= 1)
        assertTrue(health.sampleOrphans.any { it.label == "Isolated Idea" })
        assertTrue(health.stubCount >= 1)
        assertTrue(health.sampleStubs.any { it.label == "Spaced Repetition" })
        assertEquals(0, health.brokenLinkCount)
        assertEquals(100, health.freshnessScore)

        val catalog = store.getConsolidationCatalog(limit = 10)
        assertTrue(catalog.any { it.label == "Isolated Idea" })
        assertTrue(catalog.any { it.label == "Spaced Repetition" })
    }

    @Test
    fun pruneRelationsForSource_replacesOnlyEditedSourceEdgesAndPreservesManualLinks() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = KnowledgeGraphStore.getInstance(context)
        store.clearAll()

        store.upsertEmergentGraph(
            sourceUri = "note://draft.md",
            ops = EmergentGraphOps(
                nodes = listOf(
                    EmergentNode("Idea A", "thought", "First idea summary here."),
                    EmergentNode("Idea B", "thought", "Second idea summary here.")
                ),
                edges = listOf(
                    EmergentEdge("Idea A", "inspires", "Idea B", "From draft v1")
                )
            )
        )
        val entities = store.getAllEntities()
        val idA = entities.first { it.label == "Idea A" }.id
        val idB = entities.first { it.label == "Idea B" }.id
        // Add a manual link (source_uri = "")
        store.upsertManualRelation(idA, idB, GraphRelationType.SUPPORTS, "Manual link")

        val pruned = store.pruneRelationsForSource("note://draft.md")
        assertTrue(pruned >= 1)

        val remaining = store.getAllRelations()
        // AI edge from draft.md was removed, manual edge remains intact
        assertTrue(remaining.none { it.sourceUri == "note://draft.md" })
        assertTrue(remaining.any { it.sourceId == idA && it.targetId == idB && it.relationType == GraphRelationType.SUPPORTS })
    }

    @Test
    fun queryRelevantEntitiesForBrainMap_respectsLimitAndExcludesSelf() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = KnowledgeGraphStore.getInstance(context)
        store.clearAll()

        store.upsertEmergentGraph(
            sourceUri = null,
            ops = EmergentGraphOps(
                nodes = listOf(
                    EmergentNode("Constitutional Federalism", "concept", "Division of powers in India."),
                    EmergentNode("Coffee Brewing", "hobby", "Pour-over grind size notes."),
                    EmergentNode("Sarkaria Report", "document", "Centre-state relations commission.")
                )
            )
        )

        val hits = store.queryRelevantEntitiesForBrainMap(
            excludeId = "node://coffee brewing",
            tokens = listOf("federalism", "sarkaria"),
            limit = 2
        )
        assertEquals(2, hits.size)
        assertTrue(hits.none { it.label == "Coffee Brewing" })
        assertTrue(hits.any { it.label == "Constitutional Federalism" })
    }
}
