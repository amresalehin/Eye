package com.amresalehin.emregallery.knowledge

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.backup.BackupDatabaseRewriter
import com.amresalehin.emregallery.data.MediaItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnowledgeGraphSystemTest {

    private lateinit var context: Context
    private lateinit var store: KnowledgeGraphStore
    private lateinit var recall: AssociativeRecallEngine

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        KnowledgeGraphStore.resetInstanceForRestore()
        context.deleteDatabase(KnowledgeGraphStore.DB_NAME)
        store = KnowledgeGraphStore.getInstance(context)
        recall = AssociativeRecallEngine(store)
    }

    @After
    fun tearDown() {
        KnowledgeGraphStore.resetInstanceForRestore()
        context.deleteDatabase(KnowledgeGraphStore.DB_NAME)
    }

    @Test
    fun hebbianReinforcementAndDecayModelBehaveHumanLike() {
        val s1 = KnowledgeMemoryDynamics.reinforceStrength(1.0f, delta = 0.65f, newEvidenceCount = 2)
        val s2 = KnowledgeMemoryDynamics.reinforceStrength(s1, delta = 0.65f, newEvidenceCount = 3)
        assertTrue("Strength should increase with reinforcement", s2 > s1 && s1 > 1.0f)

        val cFused = KnowledgeMemoryDynamics.fuseConfidence(0.60f, 0.80f)
        assertTrue("Multi-modal fusion should raise confidence", cFused > 0.75f && cFused < 1.0f)

        val now = 1_760_000_000_000L
        val recentAct = KnowledgeMemoryDynamics.computeEffectiveActivation(
            strength = 2.0f,
            evidenceCount = 1,
            accessCount = 0,
            lastSeenMillis = now - 1_000L,
            lastAccessedMillis = 0L,
            nowMillis = now
        )
        val oldUnreinforcedAct = KnowledgeMemoryDynamics.computeEffectiveActivation(
            strength = 2.0f,
            evidenceCount = 1,
            accessCount = 0,
            lastSeenMillis = now - (180L * 86_400_000L),
            lastAccessedMillis = 0L,
            nowMillis = now
        )
        val oldSpacedRecallAct = KnowledgeMemoryDynamics.computeEffectiveActivation(
            strength = 2.0f,
            evidenceCount = 12,
            accessCount = 8,
            lastSeenMillis = now - (180L * 86_400_000L),
            lastAccessedMillis = now - (30L * 86_400_000L),
            nowMillis = now
        )
        assertTrue("Recent memory should be more active than old unreinforced memory", recentAct > oldUnreinforcedAct)
        assertTrue("Frequently reinforced & recalled memory should resist forgetting", oldSpacedRecallAct > oldUnreinforcedAct)
    }

    @Test
    fun incrementalIngestionBuildsInterconnectedGraphAndConsolidatesEpisodes() {
        val baseTime = 1_760_000_000_000L
        val m1 = sampleMedia(1L, "IMG_001.jpg", baseTime)
        val m2 = sampleMedia(2L, "IMG_002.jpg", baseTime + 30 * 60_000L) // +30m -> same episode
        val m3 = sampleMedia(3L, "IMG_003.jpg", baseTime + 24 * 60 * 60_000L) // +24h -> new episode

        val changed1 = KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "Kolkata",
            peopleNames = listOf("Jui"),
            customTags = listOf("Constitutional Law"),
            ocrText = "Sarkaria Commission recommendations on Centre State relations and Indian Constitution.",
            aiAnalysis = AiMediaAnalysis(
                mediaUri = m1.uri,
                title = "Study Notes on Sarkaria Commission",
                description = "Handwritten notes on Indian Constitution",
                tags = listOf("Study", "Law"),
                suggestedCollection = "IAS Prep"
            )
        )
        assertTrue(changed1)

        // Idempotent re-ingest with identical metadata should be skipped
        val hashes = store.getIngestedHashes()
        val changedAgain = KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "Kolkata",
            peopleNames = listOf("Jui"),
            customTags = listOf("Constitutional Law"),
            ocrText = "Sarkaria Commission recommendations on Centre State relations and Indian Constitution.",
            aiAnalysis = AiMediaAnalysis(
                mediaUri = m1.uri,
                title = "Study Notes on Sarkaria Commission",
                description = "Handwritten notes on Indian Constitution",
                tags = listOf("Study", "Law"),
                suggestedCollection = "IAS Prep"
            ),
            existingHashes = hashes
        )
        assertFalse("Unchanged media should skip re-ingestion", changedAgain)

        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m2,
            placeName = "Kolkata",
            peopleNames = listOf("Jui"),
            customTags = listOf("Dinner"),
            aiAnalysis = AiMediaAnalysis(
                mediaUri = m2.uri,
                title = "Family Dinner in Kolkata",
                description = "Evening dinner with Jui in Kolkata",
                tags = listOf("Dinner", "Family"),
                suggestedCollection = "Family"
            )
        )
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m3,
            placeName = "Darjeeling",
            peopleNames = listOf("Jui"),
            customTags = listOf("Mountains"),
            aiAnalysis = AiMediaAnalysis(
                mediaUri = m3.uri,
                title = "Sunrise over Kanchenjunga",
                description = "Tea gardens and mountains in Darjeeling",
                tags = listOf("Travel", "Mountains"),
                suggestedCollection = "Trips"
            )
        )

        val episodeCount = KnowledgeGraphEngine.consolidateEpisodes(
            store = store,
            media = listOf(m1, m2, m3),
            placeLookup = { uri -> if (uri == m3.uri) "Darjeeling" else "Kolkata" },
            peopleLookup = { listOf("Jui") }
        )
        assertEquals("Should consolidate 2 distinct episodes (Kolkata & Darjeeling)", 2, episodeCount)

        val insightsCount = KnowledgeGraphEngine.synthesizeDeterministicInsights(store, nowMillis = baseTime + 48 * 60 * 60_000L)
        assertTrue("Should synthesize longitudinal insights", insightsCount >= 2)

        // Spreading activation recall from "Kolkata" should surface Jui, episodes, and connected media
        val recalled = recall.recallForQuery("Kolkata", nowMillis = baseTime + 48 * 60 * 60_000L)
        assertTrue(recalled.activatedConcepts.any { it.node.label.equals("Jui", ignoreCase = true) })
        assertTrue(recalled.activatedMedia.any { it.node.canonicalKey == m1.uri })
        assertTrue(recalled.activatedMedia.any { it.node.canonicalKey == m2.uri })

        // Viewer connected knowledge for m1 should find its Episode and m2 as related memory
        val m1Connected = recall.recallConnectedToMedia(m1.uri, nowMillis = baseTime + 48 * 60 * 60_000L)
        assertNotNull(m1Connected.episode)
        assertTrue(m1Connected.relatedMedia.any { it.node.canonicalKey == m2.uri })

        // Grounded graph context should include chapters and recurring connections
        val graphBrief = recall.buildGroundedGraphContext("Kolkata Jui", listOf(m1.uri, m2.uri), nowMillis = baseTime + 48 * 60 * 60_000L)
        assertTrue(graphBrief.contains("Kolkata"))
        assertTrue(graphBrief.contains("Jui"))
    }

    @Test
    fun userAuthoredNotesAutoLinkToExistingEntitiesAndLogEvolution() {
        val m1 = sampleMedia(10L, "IMG_010.jpg", 1_760_000_000_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "Kolkata",
            peopleNames = listOf("Mom"),
            customTags = listOf("Cardiology")
        )

        val note = KnowledgeGraphEngine.addUserNote(
            store = store,
            title = "Cardiology revision plan",
            body = "Review arrhythmias in Kolkata with Mom before finals."
        )
        val neighbors = store.getNeighbors(note.id)
        val neighborLabels = neighbors.map { it.node.label.lowercase() }.toSet()
        assertTrue("Note should auto-link to Kolkata", "kolkata" in neighborLabels)
        assertTrue("Note should auto-link to Mom", "mom" in neighborLabels)
        assertTrue("Note should auto-link to Cardiology", "cardiology" in neighborLabels)

        val events = store.getRecentEvolutionEvents(limit = 10)
        assertTrue(events.any { it.eventType == KnowledgeEvolutionType.NOTE_RECORDED })
    }

    @Test
    fun parsesAiSynthesizedInsightsJson() {
        val client = CustomAiClient()
        val raw = """
            {
              "insights": [
                {"title": "Study & Family Balance", "body": "Your Kolkata chapters combine intensive constitutional law study with family dinners."},
                {"title": "Mountain Escapes", "body": "Darjeeling memories cluster around sunrise photography and travel with Jui."}
              ]
            }
        """.trimIndent()
        val parsed = client.parseSynthesizedInsightsJson(raw)
        assertEquals(2, parsed.size)
        assertEquals("Study & Family Balance", parsed[0].first)
    }

    @Test
    fun mixedCaseMediaUrisArePreservedExactly() {
        val mixedUri = "file:///storage/emulated/0/DCIM/Camera/IMG_CaseTest.JPG"
        val item = MediaItem(
            id = 99L,
            uri = mixedUri,
            name = "IMG_CaseTest.JPG",
            dateAddedSeconds = 1_760_000_000L,
            dateTakenMillis = 1_760_000_000_000L,
            mimeType = "image/jpeg",
            sizeBytes = 1_000_000L,
            width = 3000,
            height = 2000,
            isVideo = false,
            relativePath = "DCIM/Camera/"
        )
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = item,
            placeName = "Kolkata",
            customTags = listOf("Architecture")
        )
        val recalled = recall.recallForQuery("Kolkata")
        assertTrue(
            "Exact mixed-case URI must be preserved in canonicalKey",
            recalled.activatedMedia.any { it.node.canonicalKey == mixedUri }
        )
    }

    @Test
    fun reIngestionDiffsRemovedTagsWithoutDoubleCountingUnchangedEntities() {
        val m1 = sampleMedia(20L, "IMG_020.jpg", 1_760_000_000_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "Kolkata",
            peopleNames = listOf("Jui"),
            customTags = listOf("TagOld", "TagKeep")
        )
        val juiId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, "Jui")
        val initialEvidence = store.getNode(juiId)!!.evidenceCount
        assertEquals(1, initialEvidence)

        // Update metadata: remove TagOld, add TagNew, keep Jui & TagKeep
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "Kolkata",
            peopleNames = listOf("Jui"),
            customTags = listOf("TagKeep", "TagNew"),
            existingHashes = store.getIngestedHashes()
        )
        assertEquals("Unchanged person evidenceCount must not double-count on re-ingest", 1, store.getNode(juiId)!!.evidenceCount)

        val connected = recall.recallConnectedToMedia(m1.uri)
        val conceptLabels = connected.concepts.map { it.label }.toSet()
        assertTrue("TagKeep" in conceptLabels)
        assertTrue("TagNew" in conceptLabels)
        assertFalse("Removed tag should be pruned on re-ingest", "TagOld" in conceptLabels)
    }

    @Test
    fun backupDatabaseRewriterRemapsKnowledgeGraphUris() {
        val oldUri = "content://media/external/images/media/501"
        val newUri = "content://media/external/images/media/9001"
        val m = sampleMedia(501L, "IMG_501.jpg", 1_760_000_000_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m,
            placeName = "Kolkata",
            customTags = listOf("Notes")
        )
        val oldMediaId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, oldUri)
        store.upsertInsight(
            KnowledgeInsight(
                id = "insight_backup_test",
                title = "Backup Insight",
                body = "Linked to remapped photo",
                category = KnowledgeInsightCategory.CONNECTION,
                relatedNodeIds = listOf(oldMediaId),
                sourceUris = listOf(oldUri),
                createdAtMillis = 1_760_000_000_000L,
                updatedAtMillis = 1_760_000_000_000L
            )
        )
        KnowledgeGraphStore.resetInstanceForRestore()

        val dbFile = context.getDatabasePath(KnowledgeGraphStore.DB_NAME)
        BackupDatabaseRewriter.rewriteStagedDatabase(
            dbFile = dbFile,
            dbName = KnowledgeGraphStore.DB_NAME,
            uriMap = mapOf(oldUri to newUri)
        )

        val reopened = KnowledgeGraphStore.getInstance(context)
        val remappedMediaId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, newUri)
        val node = reopened.getNode(remappedMediaId)
        assertNotNull("Remapped MEDIA node should exist", node)
        assertEquals(newUri, node!!.canonicalKey)
        assertTrue(newUri in reopened.getIngestedHashes())
        val insights = reopened.getInsights()
        assertTrue(insights.any { newUri in it.sourceUris && remappedMediaId in it.relatedNodeIds })
    }

    private fun sampleMedia(id: Long, name: String, dateTakenMillis: Long): MediaItem = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = name,
        dateAddedSeconds = dateTakenMillis / 1000L,
        dateTakenMillis = dateTakenMillis,
        mimeType = "image/jpeg",
        sizeBytes = 1_500_000L,
        width = 4000,
        height = 3000,
        isVideo = false,
        relativePath = "DCIM/Camera/"
    )
}
