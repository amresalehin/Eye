package com.amresalehin.emre.ai.connections

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectionsAccuracyOverhaulTest {

    @Test
    fun threeGraphVerifier_quarantinesHallucinationsAndAcceptsSpanGroundedTriples() {
        val source = """
            Amre moved to Kolkata in 2025 to prepare for medical residency and study Constitutional Law.
            He uses Emre on Android to organize his notes and photos.
        """.trimIndent()

        val rawJson = """
            {
              "nodes": [
                {"label": "Kolkata", "type": "City", "summary": "City Amre moved to in 2025", "confidence": 0.95},
                {"label": "Atlantis", "type": "City", "summary": "Underwater mythical city", "confidence": 0.95},
                {"label": "unknown", "type": "Misc", "summary": "placeholder", "confidence": 0.99},
                {"label": "Emre", "type": "App", "summary": "Android app for notes and photos", "confidence": 0.92}
              ],
              "edges": [
                {
                  "from": "Amre",
                  "relation": "moved to",
                  "to": "Kolkata",
                  "reason": "Stated in note",
                  "evidence": "Amre moved to Kolkata in 2025",
                  "confidence": 0.93
                },
                {
                  "from": "Amre",
                  "relation": "visited",
                  "to": "Atlantis",
                  "reason": "Hallucinated",
                  "evidence": "Amre sailed to Atlantis last summer",
                  "confidence": 0.90
                },
                {
                  "from": "Emre",
                  "relation": "organizes",
                  "to": "Constitutional Law",
                  "reason": "Low confidence guess",
                  "confidence": 0.30
                }
              ],
              "invalidates": [
                {
                  "from": "Amre",
                  "relation": "lives in",
                  "to": "Delhi",
                  "reason": "New note states Amre moved to Kolkata in 2025"
                }
              ]
            }
        """.trimIndent()

        val parsed = KnowledgeGraphExtractor.parseEmergentGraphJson(rawJson)
        assertEquals(4, parsed.nodes.size)
        assertEquals(3, parsed.edges.size)
        assertEquals(1, parsed.invalidates.size)

        val gated = ConnectionGraphVerifier.verifyAndFilterEmergentOps(
            ops = parsed,
            sourceText = source,
            minConfidence = 0.55f,
            existingCanonicalLabels = setOf("Amre", "Delhi")
        )

        val nodeLabels = gated.verified.nodes.map { it.label }.toSet()
        assertTrue("Kolkata should pass grounding", "Kolkata" in nodeLabels)
        assertTrue("Emre should pass grounding", "Emre" in nodeLabels)
        assertFalse("Hallucinated Atlantis must be quarantined", "Atlantis" in nodeLabels)
        assertFalse("Generic placeholder 'unknown' must be quarantined", "unknown" in nodeLabels)
        assertEquals(2, gated.quarantinedNodes)

        assertEquals(1, gated.verified.edges.size)
        assertEquals("Kolkata", gated.verified.edges[0].to)
        assertEquals(2, gated.quarantinedEdges)
        assertEquals(1, gated.verified.invalidates.size)
    }

    @Test
    fun graphitiEntityResolutionLadder_blocksAcronymsAutoMergesNearExactAndGuardsVersions() {
        val labels = listOf(
            "Constitutional Law",            // 0
            "Constitutional Law ",           // 1 -> identical after norm / Jaccard 1.0
            "Constitutional Laws",           // 2 -> high 3-gram Jaccard
            "Python 3.11",                   // 3
            "Python 3.12",                   // 4 -> MUST NOT merge or even enter ambiguous band (version guard)
            "NVIDIA",                        // 5
            "NVDA",                          // 6 -> consonant skeleton acronym candidate
            "Indian Administrative Service", // 7
            "IAS"                            // 8 -> initialism acronym candidate
        )

        val result = ConnectionEntityDeduplicator.blockAndClassifyCandidates(labels)

        val allPairs = result.autoMergePairs + result.ambiguousPairs.map { it.canonicalIdx to it.aliasIdx }
        assertFalse(
            "Numeric version guard must prevent Python 3.11 vs 3.12 from ever being merged",
            allPairs.any { (a, b) -> (a == 3 && b == 4) || (a == 4 && b == 3) }
        )

        assertTrue(
            "Expected NVDA <-> NVIDIA to be blocked as an acronym candidate",
            result.ambiguousPairs.any { it.isAcronymCandidate && setOf(it.canonicalIdx, it.aliasIdx) == setOf(5, 6) }
        )
        assertTrue(
            "Expected IAS <-> Indian Administrative Service to be blocked as an acronym candidate",
            result.ambiguousPairs.any { it.isAcronymCandidate && setOf(it.canonicalIdx, it.aliasIdx) == setOf(7, 8) }
        )
        assertTrue(
            "Expected near-exact Constitutional Law variants to auto-merge at Jaccard >= 0.90",
            result.autoMergePairs.any { setOf(it.first, it.second) == setOf(0, 1) }
        )
    }

    @Test
    fun mutualKnnEdgePruning_eliminatesAsymmetricHubHairballs() {
        // Hub H points to A, B, C, D, but only A and B have H in their top-2; C and D point to each other
        val directed = mapOf(
            "hub" to listOf("A" to 0.90f, "B" to 0.88f, "C" to 0.85f, "D" to 0.84f),
            "A" to listOf("hub" to 0.90f, "B" to 0.82f),
            "B" to listOf("hub" to 0.88f, "A" to 0.82f),
            "C" to listOf("D" to 0.95f, "E" to 0.91f, "hub" to 0.85f),
            "D" to listOf("C" to 0.95f, "E" to 0.90f, "hub" to 0.84f),
            "E" to listOf("C" to 0.91f, "D" to 0.90f)
        )

        val mutual = ConnectionGraphVerifier.filterMutualKnnEdges(directed, k = 2)
        val pairs = mutual.map { setOf(it.first, it.second) }.toSet()

        assertTrue("Mutual edge (hub, A) should survive", setOf("hub", "A") in pairs)
        assertTrue("Mutual edge (hub, B) should survive", setOf("hub", "B") in pairs)
        assertTrue("Mutual edge (C, D) should survive", setOf("C", "D") in pairs)
        assertFalse("Asymmetric hub edge (hub, C) must be pruned", setOf("hub", "C") in pairs)
        assertFalse("Asymmetric hub edge (hub, D) must be pruned", setOf("hub", "D") in pairs)
    }

    @Test
    fun leidenCommunityDetection_splitsTwoCliquesCleanlyAndIsDeterministic() {
        // Two 5-node cliques (0..4) and (5..9) connected by a single weak bridge (4 <-> 5)
        val n = 10
        val adj = Array(n) { ArrayList<Int>() }
        val wts = Array(n) { ArrayList<Float>() }
        fun addUndirected(u: Int, v: Int, w: Float) {
            adj[u].add(v); wts[u].add(w)
            adj[v].add(u); wts[v].add(w)
        }
        for (i in 0..4) for (j in (i + 1)..4) addUndirected(i, j, 1.0f)
        for (i in 5..9) for (j in (i + 1)..9) addUndirected(i, j, 1.0f)
        addUndirected(4, 5, 0.2f)

        val run1 = ConnectionsCommunityEngine.detectCommunitiesLeiden(n, adj, wts)
        val run2 = ConnectionsCommunityEngine.detectCommunitiesLeiden(n, adj, wts)

        assertEquals("Leiden must be deterministic across runs", run1.toList(), run2.toList())
        val cliqueA = (0..4).map { run1[it] }.toSet()
        val cliqueB = (5..9).map { run1[it] }.toSet()
        assertEquals("Clique A should form a single community", 1, cliqueA.size)
        assertEquals("Clique B should form a single community", 1, cliqueB.size)
        assertFalse("Two weakly bridged cliques must not collapse into a monster cluster", cliqueA.first() == cliqueB.first())
    }

    @Test
    fun biTemporalInvalidationAndUsageFeedbackLoop_persistAndFilterCorrectly() {
        KnowledgeGraphStore.resetInstanceForRestore()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = KnowledgeGraphStore.getInstance(ctx)
        store.clearAll()
        try {
            // Seed initial fact: Amre -> lives in -> Delhi
            store.upsertEmergentGraph(
                sourceUri = "note://old",
                ops = EmergentGraphOps(
                    nodes = listOf(
                        EmergentNode("Amre", "Person", "Doctor and developer"),
                        EmergentNode("Delhi", "City", "Previous residence")
                    ),
                    edges = listOf(
                        EmergentEdge("Amre", "lives in", "Delhi", reason = "Old note", evidence = "Amre lives in Delhi", confidence = 0.9f)
                    )
                )
            )
            assertEquals(1, store.getAllRelations().size)

            // New fact invalidates old fact and adds Kolkata
            store.upsertEmergentGraph(
                sourceUri = "note://new",
                ops = EmergentGraphOps(
                    nodes = listOf(EmergentNode("Kolkata", "City", "Current residence")),
                    edges = listOf(
                        EmergentEdge("Amre", "lives in", "Kolkata", reason = "Moved in 2025", evidence = "Amre moved to Kolkata", confidence = 0.95f)
                    ),
                    invalidates = listOf(
                        EmergentInvalidation("Amre", "lives in", "Delhi", reason = "Superseded by move to Kolkata")
                    )
                )
            )

            val activeRelations = store.getAllRelations(includeInvalidated = false)
            val allRelations = store.getAllRelations(includeInvalidated = true)

            assertEquals("Only the new active edge should appear by default", 1, activeRelations.size)
            assertEquals("node://kolkata", activeRelations[0].targetId)
            assertEquals("Amre moved to Kolkata", activeRelations[0].evidenceQuote)
            assertEquals("Historical invalidated edge must be preserved when includeInvalidated=true", 2, allRelations.size)
            assertTrue("Old Delhi edge should have invalidAt > 0", allRelations.any { it.targetId == "node://delhi" && !it.isActive })

            // Cognee usage feedback reinforcement
            val beforeWeight = activeRelations[0].weight
            val boosted = store.recordEdgeAccess("node://amre", "node://kolkata", boostWeight = 0.10f)
            assertTrue("Expected edge access update", boosted >= 1)
            val afterRel = store.getAllRelations().first()
            assertEquals(1, afterRel.usageCount)
            assertTrue("Weight should increase after user access", afterRel.weight > beforeWeight)
        } finally {
            store.clearAll()
        }
    }

    @Test
    fun multiSeedDualLevelPpr_respectsActiveEdgesAndUsageReinforcement() {
        val entities = listOf(
            GraphEntity("ent://seed", GraphNodeKind.CONCEPT, "Renal Physiology", "renal physiology"),
            GraphEntity("ent://bridge_active", GraphNodeKind.CONCEPT, "Loop of Henle", "loop of henle"),
            GraphEntity("ent://target_active", GraphNodeKind.NOTE, "Diuretics Note", "diuretics note"),
            GraphEntity("ent://bridge_stale", GraphNodeKind.CONCEPT, "Old Protocol", "old protocol"),
            GraphEntity("ent://target_stale", GraphNodeKind.NOTE, "Superseded Note", "superseded note")
        )
        val relations = listOf(
            GraphRelation("ent://seed", "ent://bridge_active", GraphRelationType.RELATES_TO, weight = 0.9f, usageCount = 5),
            GraphRelation("ent://bridge_active", "ent://target_active", GraphRelationType.SUPPORTS, weight = 0.95f, usageCount = 4),
            GraphRelation("ent://seed", "ent://bridge_stale", GraphRelationType.RELATES_TO, weight = 0.9f, invalidAt = 1_700_000_000_000L),
            GraphRelation("ent://bridge_stale", "ent://target_stale", GraphRelationType.SUPPORTS, weight = 0.95f)
        )

        val hits = SpreadingActivationEngine.computeMultiSeedDualLevelPpr(
            entities = entities,
            relations = relations,
            entitySeeds = mapOf("ent://seed" to 1.0f),
            passageSeeds = mapOf("ent://target_active" to 0.5f),
            excludeSeeds = false,
            maxResults = 10
        )

        val hitIds = hits.map { it.nodeId }
        assertTrue("Active multi-hop target should be recalled", "ent://target_active" in hitIds)
        assertFalse("Node reachable only via invalidated edge must NOT be recalled", "ent://target_stale" in hitIds)
    }
}
