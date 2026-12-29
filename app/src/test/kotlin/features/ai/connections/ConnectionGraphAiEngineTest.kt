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
        val expected = listOf("Triples", "Links", "Episodes", "Clusters", "Paths", "Insights")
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
        cachePrefs.edit().putString("fp1", "{"title":"Test"}").putString("fp2", "{"title":"Test 2"}").apply()
        assertEquals(2, ConnectionGraphAiEngine.clearClusterLabelCache(ctx))
        assertEquals(0, ConnectionGraphAiEngine.clearClusterLabelCache(ctx))
    }
}
