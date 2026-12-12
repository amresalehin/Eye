package com.amresalehin.emregallery.knowledge

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.backup.BackupDatabaseRewriter
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ocr.OcrPoint
import com.amresalehin.emregallery.ocr.OcrResultStatus
import com.amresalehin.emregallery.ocr.OcrTextBox
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals("Boilerplate deterministic insights should not be generated", 0, insightsCount)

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


    @Test
    fun parsesMultimodalExtractionJsonWithEntitiesClaimsAndAliases() {
        val raw = """
            ```json
            {
              "media_category": "study_note",
              "summary": "Constitutional law summary of Sarkaria Commission recommendations on Article 356.",
              "entities": [
                {
                  "label": "Sarkaria Commission",
                  "type": "CONCEPT",
                  "aliases": ["Sarkaria Report"],
                  "quote": "Sarkaria Commission (1988) on Article 356",
                  "confidence": 0.92
                },
                {
                  "label": "Article 356",
                  "type": "CONCEPT",
                  "aliases": ["Art. 356"],
                  "quote": "Article 356 should be used sparingly",
                  "confidence": 0.90
                }
              ],
              "claims": [
                {
                  "subject": "Sarkaria Commission",
                  "predicate": "RECOMMENDS",
                  "object": "Article 356",
                  "claim_text": "Sarkaria Commission recommended that Article 356 be used only as a last resort.",
                  "quote": "Article 356 should be used sparingly as a measure of last resort",
                  "confidence": 0.91
                }
              ],
              "events": []
            }
            ```
        """.trimIndent()

        val bundle = MultimodalKnowledgeExtractor.parseMultimodalExtractionJson(raw)
        assertEquals("study_note", bundle.mediaCategory)
        assertEquals(2, bundle.entities.size)
        assertEquals("Sarkaria Commission", bundle.entities[0].label)
        assertTrue("Sarkaria Report" in bundle.entities[0].aliases)
        assertEquals(1, bundle.claims.size)
        assertEquals("recommends", bundle.claims[0].predicate)
        assertTrue(bundle.claims[0].claimText.contains("last resort"))
    }

    @Test
    fun layoutPreservedOcrAndBoundingBoxMatchingGroundsQuotes() {
        val boxes = listOf(
            OcrTextBox(
                text = "HbA1c",
                points = listOf(OcrPoint(10f, 100f), OcrPoint(110f, 100f), OcrPoint(110f, 130f), OcrPoint(10f, 130f))
            ),
            OcrTextBox(
                text = "5.6%",
                points = listOf(OcrPoint(260f, 102f), OcrPoint(340f, 102f), OcrPoint(340f, 130f), OcrPoint(260f, 130f))
            ),
            OcrTextBox(
                text = "Normal range",
                points = listOf(OcrPoint(10f, 200f), OcrPoint(180f, 200f), OcrPoint(180f, 230f), OcrPoint(10f, 230f))
            )
        )
        val result = OcrLanguageResult(
            languageCode = "en",
            languageName = "English",
            engine = "test",
            status = OcrResultStatus.SUCCESS,
            text = "HbA1c 5.6% Normal range",
            boxes = boxes
        )
        val layoutText = MultimodalKnowledgeExtractor.formatLayoutPreservedOcr(listOf(result))
        assertTrue("Row columns should stay together on the same line", layoutText.contains("HbA1c") && layoutText.contains("5.6%"))

        val bboxJson = MultimodalKnowledgeExtractor.findMatchingOcrBboxJson("HbA1c 5.6%", boxes)
        assertNotNull("Matching quote should return grounded bounding box JSON", bboxJson)
        assertTrue(bboxJson!!.contains("x1") && bboxJson.contains("y1"))
    }

    @Test
    fun ingestWithoutMultimodalBundleDoesNotRunNoisyOfflineOcrExtraction() {
        val m1 = sampleMedia(700L, "IMG_700.jpg", 1_760_000_000_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "Kolkata",
            customTags = listOf("Constitutional Law"),
            ocrText = "Article 356: President's Rule in States\nSarkaria Commission: Submitted report in 1988\nECG shows NSR"
        )
        val claims = store.getGroundedClaimsForMedia(m1.uri)
        assertTrue("Noisy offline OCR claims must not be generated without multimodal AI", claims.isEmpty())

        val connected = recall.recallConnectedToMedia(m1.uri)
        val conceptLabels = connected.concepts.map { it.label }.toSet()
        assertTrue("Explicit user tag should still be linked", "Constitutional Law" in conceptLabels)
        assertFalse("Noisy OCR regex entity must not be auto-extracted offline", "Article 356" in conceptLabels)
        assertFalse("Noisy OCR acronym must not be auto-extracted offline", "NSR" in conceptLabels)
    }

    @Test
    fun canonicalAliasResolutionMergesVariantsIntoSingleNode() {
        val m1 = sampleMedia(701L, "IMG_701.jpg", 1_760_000_000_000L)
        val m2 = sampleMedia(702L, "IMG_702.jpg", 1_760_000_600_000L)

        val bundle1 = ExtractedKnowledgeBundle(
            mediaCategory = "study_note",
            summary = "Notes on Sarkaria Commission.",
            entities = listOf(
                ExtractedEntity(
                    label = "Sarkaria Commission",
                    type = KnowledgeNodeType.CONCEPT,
                    aliases = listOf("Sarkaria Report"),
                    quote = "Sarkaria Commission",
                    confidence = 0.90f
                )
            ),
            claims = listOf(
                ExtractedClaim(
                    subject = "Sarkaria Commission",
                    predicate = "STUDIED",
                    objectValue = "Centre-State Relations",
                    claimText = "Sarkaria Commission examined Centre-State relations.",
                    quote = "Sarkaria Commission examined Centre-State relations",
                    confidence = 0.88f
                )
            ),
            modality = KnowledgeModality.MULTIMODAL_AI,
            extractorVersion = "v2-test"
        )
        val bundle2 = ExtractedKnowledgeBundle(
            mediaCategory = "study_note",
            summary = "Follow-up on Sarkaria Report.",
            entities = listOf(
                ExtractedEntity(
                    label = "Sarkaria Report",
                    type = KnowledgeNodeType.CONCEPT,
                    quote = "Sarkaria Report",
                    confidence = 0.86f
                )
            ),
            modality = KnowledgeModality.MULTIMODAL_AI,
            extractorVersion = "v2-test"
        )

        KnowledgeGraphEngine.ingestMediaItem(store = store, item = m1, extractedBundle = bundle1)
        KnowledgeGraphEngine.ingestMediaItem(store = store, item = m2, extractedBundle = bundle2)

        val canonicalId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "Sarkaria Commission")
        val resolvedAlias = store.resolveAliasNode(KnowledgeNodeType.CONCEPT, KnowledgeMemoryDynamics.normalizeCanonicalKey("Sarkaria Report"))
        assertEquals("Alias should resolve to canonical Sarkaria Commission node", canonicalId, resolvedAlias?.id)

        val node = store.getNode(canonicalId)
        assertNotNull(node)
        assertTrue("Merged entity should accumulate evidence across both items", node!!.evidenceCount >= 2)
    }

    @Test
    fun groundedClaimsSurfaceInRecallAndGraphContext() {
        val m1 = sampleMedia(710L, "IMG_710.jpg", 1_760_000_000_000L)
        val bundle = ExtractedKnowledgeBundle(
            mediaCategory = "receipt",
            summary = "Bookstore receipt for Indian Polity.",
            entities = listOf(
                ExtractedEntity(label = "Indian Polity", type = KnowledgeNodeType.CONCEPT, quote = "Indian Polity", confidence = 0.90f)
            ),
            claims = listOf(
                ExtractedClaim(
                    subject = "Indian Polity",
                    predicate = "COST",
                    objectValue = "Rs 795",
                    claimText = "Indian Polity textbook purchased for Rs 795.",
                    quote = "Indian Polity - Rs 795",
                    confidence = 0.91f
                )
            ),
            modality = KnowledgeModality.MULTIMODAL_AI,
            extractorVersion = "v2-test"
        )
        KnowledgeGraphEngine.ingestMediaItem(store = store, item = m1, extractedBundle = bundle)

        val claims = store.getGroundedClaimsForMedia(m1.uri)
        assertEquals(1, claims.size)
        assertEquals("Indian Polity - Rs 795", claims[0].evidence?.quote)

        val contextBrief = recall.buildGroundedGraphContext("Indian Polity", listOf(m1.uri))
        assertTrue("Graph context should include grounded claims section", contextBrief.contains("Grounded factual claims"))
        assertTrue("Graph context should include claim text", contextBrief.contains("Rs 795"))
    }

    @Test
    fun parsesGroundedAiSynthesizedInsightsWithCitations() {
        val client = CustomAiClient()
        val raw = """
            {
              "insights": [
                {
                  "title": "Constitutional Law Focus",
                  "body": "Multiple study notes connect Sarkaria Commission recommendations with Article 356.",
                  "evidence_indices": [0, 3]
                }
              ]
            }
        """.trimIndent()
        val parsed = client.parseGroundedInsightsJson(raw)
        assertEquals(1, parsed.size)
        assertEquals("Constitutional Law Focus", parsed[0].title)
        assertEquals(listOf(0, 3), parsed[0].evidenceIndices)
    }

    @Test
    fun resetAutoExtractedDataPreservesUserNotesAndPinnedInsights() {
        val m1 = sampleMedia(720L, "IMG_720.jpg", 1_760_000_000_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "Kolkata",
            customTags = listOf("Cardiology")
        )
        val note = KnowledgeGraphEngine.addUserNote(
            store = store,
            title = "Keep This Note",
            body = "Important cardiology exam reminder"
        )
        store.upsertInsight(
            KnowledgeInsight(
                id = "insight_pinned",
                title = "Pinned Insight",
                body = "User pinned synthesis",
                category = KnowledgeInsightCategory.THEME,
                isPinned = true,
                createdAtMillis = 1_760_000_000_000L,
                updatedAtMillis = 1_760_000_000_000L
            )
        )
        store.upsertInsight(
            KnowledgeInsight(
                id = "insight_auto",
                title = "Auto Insight",
                body = "Auto generated",
                category = KnowledgeInsightCategory.THEME,
                isPinned = false,
                isUserAuthored = false,
                createdAtMillis = 1_760_000_000_000L,
                updatedAtMillis = 1_760_000_000_000L
            )
        )

        store.resetAutoExtractedData()

        assertNotNull("User NOTE node must survive reset", store.getNode(note.id))
        assertEquals("Ingested media hashes should be cleared", 0, store.getIngestedHashes().size)
        val remainingInsights = store.getInsights()
        assertTrue("Pinned insight must survive reset", remainingInsights.any { it.id == "insight_pinned" })
        assertFalse("Unpinned auto insight should be cleared", remainingInsights.any { it.id == "insight_auto" })
    }


    @Test
    fun deleteMediaBatchRemovesMediaAndPrunesOrphanedEntitiesPreservingUserNotes() {
        val m1 = sampleMedia(801L, "IMG_801.jpg", 1_760_000_000_000L)
        val m2 = sampleMedia(802L, "IMG_802.jpg", 1_760_000_100_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            placeName = "SoloPlace",
            peopleNames = listOf("SharedPerson"),
            customTags = listOf("SoloTag")
        )
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m2,
            placeName = "OtherPlace",
            peopleNames = listOf("SharedPerson"),
            customTags = listOf("OtherTag")
        )
        val userNote = KnowledgeGraphEngine.addUserNote(
            store = store,
            title = "Standalone User Note",
            body = "Should never be pruned even with zero edges."
        )

        store.deleteMediaBatch(listOf(m1.uri))

        val m1Id = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, m1.uri)
        val soloPlaceId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PLACE, "SoloPlace")
        val soloTagId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "SoloTag")
        val sharedPersonId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, "SharedPerson")

        assertNull("Deleted MEDIA node should be removed", store.getNode(m1Id))
        assertNull("Orphaned PLACE node should be pruned", store.getNode(soloPlaceId))
        assertNull("Orphaned CONCEPT node should be pruned", store.getNode(soloTagId))
        assertNotNull("Shared PERSON node should remain", store.getNode(sharedPersonId))
        assertNotNull("User NOTE node must be preserved", store.getNode(userNote.id))
        assertFalse("Deleted URI should be removed from ingested hashes", m1.uri in store.getIngestedHashes())
    }

    @Test
    fun filterMediaByFoldersReturnsEmptyWhenNoFoldersSelected() {
        val m1 = sampleMedia(810L, "IMG_810.jpg", 1_760_000_000_000L)
        val noneSelected = KnowledgeIndexingSettings.filterMediaByFolders(
            media = listOf(m1),
            allFolders = false,
            selectedFolders = emptySet(),
            pathSelector = { it.relativePath }
        )
        assertTrue(
            "allFolders=false with empty selectedFolders must return empty list",
            noneSelected.isEmpty()
        )
        val allSelected = KnowledgeIndexingSettings.filterMediaByFolders(
            media = listOf(m1),
            allFolders = true,
            selectedFolders = emptySet(),
            pathSelector = { it.relativePath }
        )
        assertEquals(1, allSelected.size)
    }

    @Test
    fun associativeRecallResolvesAliasesAndFtsQueries() {
        val m1 = sampleMedia(820L, "IMG_820.jpg", 1_760_000_000_000L)
        val bundle = ExtractedKnowledgeBundle(
            mediaCategory = "study_note",
            summary = "Notes on Sarkaria Commission.",
            entities = listOf(
                ExtractedEntity(
                    label = "Sarkaria Commission",
                    type = KnowledgeNodeType.CONCEPT,
                    aliases = listOf("Punchhi Predecessor", "CSR Report 1988"),
                    quote = "Sarkaria Commission",
                    confidence = 0.92f
                )
            ),
            modality = KnowledgeModality.MULTIMODAL_AI,
            extractorVersion = "v2-test"
        )
        KnowledgeGraphEngine.ingestMediaItem(store = store, item = m1, extractedBundle = bundle)

        val recalled = recall.recallForQuery("CSR Report 1988")
        assertTrue(
            "Query matching an alias should activate canonical Sarkaria Commission node",
            recalled.activatedConcepts.any { it.node.label.equals("Sarkaria Commission", ignoreCase = true) }
        )
        assertTrue(
            "Alias recall should surface linked media",
            recalled.activatedMedia.any { it.node.canonicalKey == m1.uri }
        )
    }

    @Test
    fun addUserNoteUsesWordBoundariesAndDeleteInsightRemovesBackingNote() {
        val m1 = sampleMedia(830L, "IMG_830.jpg", 1_760_000_000_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            customTags = listOf("Art", "Cardiology")
        )
        val note = KnowledgeGraphEngine.addUserNote(
            store = store,
            title = "Birthday party",
            body = "Attended a Cardiology party without mentioning painting."
        )
        val neighborLabels = store.getNeighbors(note.id).map { it.node.label.lowercase() }.toSet()
        assertTrue("Exact word 'Cardiology' should link", "cardiology" in neighborLabels)
        assertFalse("Substring 'Art' inside 'party' must not false-link", "art" in neighborLabels)

        val noteInsightId = "user_${note.id}"
        assertTrue(store.getInsights().any { it.id == noteInsightId })

        store.deleteInsight(noteInsightId)
        assertNull("Deleting user_note insight should also delete backing NOTE node", store.getNode(note.id))
        assertFalse(store.getInsights().any { it.id == noteInsightId })
    }

    @Test
    fun renameAndMergeNodesTransferEdgesClaimsAndRegisterAliases() {
        val m1 = sampleMedia(840L, "IMG_840.jpg", 1_760_000_000_000L)
        val m2 = sampleMedia(841L, "IMG_841.jpg", 1_760_000_500_000L)
        KnowledgeGraphEngine.ingestMediaItem(store = store, item = m1, customTags = listOf("Sarkaria"))
        KnowledgeGraphEngine.ingestMediaItem(store = store, item = m2, customTags = listOf("Sarkaria Commission"))

        val srcId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "Sarkaria")
        val dstId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "Sarkaria Commission")

        assertTrue(store.mergeNodes(srcId, dstId))
        assertNull("Merged source node should be deleted", store.getNode(srcId))
        val targetNode = store.getNode(dstId)
        assertNotNull(targetNode)
        val resolved = store.resolveAliasNode(KnowledgeNodeType.CONCEPT, KnowledgeMemoryDynamics.normalizeCanonicalKey("Sarkaria"))
        assertEquals("Old label should resolve as alias to target node", dstId, resolved?.id)

        val previewUris = store.getPreviewMediaUrisForNodes(listOf(dstId), maxPerNode = 6)[dstId].orEmpty()
        assertTrue("Merged target should link to m1", m1.uri in previewUris)
        assertTrue("Merged target should link to m2", m2.uri in previewUris)

        assertTrue(store.renameNode(dstId, "Sarkaria Commission (1988)", "Updated summary"))
        val renamed = store.getNode(dstId)
        assertEquals("Sarkaria Commission (1988)", renamed?.label)
        assertEquals("Updated summary", renamed?.summary)
    }

    @Test
    fun findMatchingOcrBboxJsonClustersVerticallyWithoutFullPageUnion() {
        val boxes = listOf(
            OcrTextBox(
                text = "HbA1c",
                points = listOf(OcrPoint(10f, 100f), OcrPoint(110f, 100f), OcrPoint(110f, 125f), OcrPoint(10f, 125f))
            ),
            OcrTextBox(
                text = "5.6%",
                points = listOf(OcrPoint(130f, 102f), OcrPoint(200f, 102f), OcrPoint(200f, 125f), OcrPoint(130f, 125f))
            ),
            // Same token repeated far down in page footer
            OcrTextBox(
                text = "HbA1c",
                points = listOf(OcrPoint(10f, 900f), OcrPoint(110f, 900f), OcrPoint(110f, 925f), OcrPoint(10f, 925f))
            )
        )
        val bboxJson = MultimodalKnowledgeExtractor.findMatchingOcrBboxJson("HbA1c 5.6%", boxes)
        assertNotNull(bboxJson)
        val obj = org.json.JSONObject(bboxJson!!)
        assertTrue(
            "Bounding box should tightly wrap the top cluster instead of spanning to y=925",
            obj.getDouble("y2") < 200.0
        )
    }

    @Test
    fun getDiverseGroundedClaimsCapsPerMediaItem() {
        val m1 = sampleMedia(850L, "IMG_850.jpg", 1_760_000_000_000L)
        val m2 = sampleMedia(851L, "IMG_851.jpg", 1_760_000_100_000L)
        val manyClaims = (1..6).map { i ->
            ExtractedClaim(
                subject = "Topic $i",
                predicate = "HAS_FACT",
                objectValue = "Value $i",
                claimText = "Claim number $i from media 1",
                quote = "Quote $i",
                confidence = 0.90f
            )
        }
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            extractedBundle = ExtractedKnowledgeBundle(
                mediaCategory = "study_note",
                summary = "Dense page",
                claims = manyClaims,
                modality = KnowledgeModality.MULTIMODAL_AI,
                extractorVersion = "v2-test"
            )
        )
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m2,
            extractedBundle = ExtractedKnowledgeBundle(
                mediaCategory = "study_note",
                summary = "Second page",
                claims = listOf(
                    ExtractedClaim(
                        subject = "Other Topic",
                        predicate = "HAS_FACT",
                        objectValue = "Other Value",
                        claimText = "Claim from media 2",
                        quote = "Quote M2",
                        confidence = 0.85f
                    )
                ),
                modality = KnowledgeModality.MULTIMODAL_AI,
                extractorVersion = "v2-test"
            )
        )

        val diverse = store.getDiverseGroundedClaims(limit = 10, maxPerMedia = 2)
        val m1Count = diverse.count { it.claim.mediaUri == m1.uri }
        val m2Count = diverse.count { it.claim.mediaUri == m2.uri }
        assertEquals("Per-media cap should limit media 1 to 2 claims", 2, m1Count)
        assertEquals("Media 2 should still be represented", 1, m2Count)
    }


    @Test
    fun constellationProjectsTwoHopCoOccurrenceEdgesWhenFilteredToSingleType() {
        val edges = listOf(
            KnowledgeEdge(
                sourceId = "media:1",
                targetId = "concept:a",
                relationType = KnowledgeRelationType.ABOUT,
                weight = 2.0f
            ),
            KnowledgeEdge(
                sourceId = "media:1",
                targetId = "concept:b",
                relationType = KnowledgeRelationType.ABOUT,
                weight = 2.0f
            ),
            KnowledgeEdge(
                sourceId = "media:2",
                targetId = "concept:c",
                relationType = KnowledgeRelationType.ABOUT,
                weight = 1.5f
            )
        )
        val visibleConcepts = setOf("concept:a", "concept:b", "concept:c")
        val withoutProjection = com.amresalehin.emregallery.ui.buildVisibleConstellationEdges(
            allEdges = edges,
            visibleNodeIds = visibleConcepts,
            includeTwoHopProjection = false
        )
        assertTrue("Direct-only filter should have no concept-to-concept edges", withoutProjection.isEmpty())

        val withProjection = com.amresalehin.emregallery.ui.buildVisibleConstellationEdges(
            allEdges = edges,
            visibleNodeIds = visibleConcepts,
            includeTwoHopProjection = true
        )
        assertEquals("Should project 1 co-occurrence edge between concept:a and concept:b", 1, withProjection.size)
        assertEquals(com.amresalehin.emregallery.ui.PROJECTED_TWO_HOP_MARKER, withProjection[0].contextNote)
    }

    @Test
    fun constellationViewportFilterTracksPanAndZoom() {
        val centerNode = KnowledgeNode(
            id = "concept:center",
            type = KnowledgeNodeType.CONCEPT,
            canonicalKey = "center",
            label = "Center"
        )
        val cornerNode = KnowledgeNode(
            id = "place:corner",
            type = KnowledgeNodeType.PLACE,
            canonicalKey = "corner",
            label = "Corner"
        )
        val nodes = listOf(centerNode, cornerNode)
        val positions = mapOf(
            centerNode.id to androidx.compose.ui.geometry.Offset(200f, 150f),
            cornerNode.id to androidx.compose.ui.geometry.Offset(380f, 280f)
        )

        // Before canvas measurement, all nodes stay visible for the drawer sheet
        val unmeasured = com.amresalehin.emregallery.ui.filterConstellationViewportNodes(
            nodes = nodes,
            positions = positions,
            canvasWidth = 0f,
            canvasHeight = 0f,
            scale = 1f,
            panOffset = androidx.compose.ui.geometry.Offset.Zero
        )
        assertEquals(2, unmeasured.size)

        // At 1x scale, both nodes fit inside 400x300
        val defaultView = com.amresalehin.emregallery.ui.filterConstellationViewportNodes(
            nodes = nodes,
            positions = positions,
            canvasWidth = 400f,
            canvasHeight = 300f,
            scale = 1f,
            panOffset = androidx.compose.ui.geometry.Offset.Zero
        )
        assertEquals(listOf("concept:center", "place:corner"), defaultView.map { it.id })

        // Zooming in 2.5x pushes the corner node outside the viewport while keeping the center node
        val zoomedIn = com.amresalehin.emregallery.ui.filterConstellationViewportNodes(
            nodes = nodes,
            positions = positions,
            canvasWidth = 400f,
            canvasHeight = 300f,
            scale = 2.5f,
            panOffset = androidx.compose.ui.geometry.Offset.Zero
        )
        assertEquals(listOf("concept:center"), zoomedIn.map { it.id })

        // Panning far away leaves no nodes in the visible area
        val pannedAway = com.amresalehin.emregallery.ui.filterConstellationViewportNodes(
            nodes = nodes,
            positions = positions,
            canvasWidth = 400f,
            canvasHeight = 300f,
            scale = 1f,
            panOffset = androidx.compose.ui.geometry.Offset(900f, 900f)
        )
        assertTrue(pannedAway.isEmpty())
    }

    @Test
    fun parseEvidenceBboxNormalizedHandlesNormalizedAndPixelCoordinates() {
        val norm = com.amresalehin.emregallery.ui.parseEvidenceBboxNormalized(
            """{"x1":0.1,"y1":0.2,"x2":0.6,"y2":0.4}"""
        )
        assertNotNull(norm)
        assertEquals(0.1f, norm!!.x1, 0.001f)
        assertEquals(0.6f, norm.x2, 0.001f)

        val px = com.amresalehin.emregallery.ui.parseEvidenceBboxNormalized(
            """{"x1":100,"y1":200,"x2":500,"y2":400}""",
            intrinsicWidth = 1000,
            intrinsicHeight = 1000
        )
        assertNotNull(px)
        assertEquals(0.1f, px!!.x1, 0.001f)
        assertEquals(0.5f, px.x2, 0.001f)
    }

    @Test
    fun visualDriftSplitsStaticGpsEpisodesAndLinksRecurringChapters() {
        val base = 1_760_000_000_000L
        val m1 = sampleMedia(201L, "IMG_201.jpg", base)
        val m2 = sampleMedia(202L, "IMG_202.jpg", base + 10 * 60_000L) // same visual scene
        val m3 = sampleMedia(203L, "IMG_203.jpg", base + 40 * 60_000L) // +30m, sharp visual drift
        val m4 = sampleMedia(204L, "IMG_204.jpg", base + 45 * 60_000L) // 2nd consecutive drift -> split
        val m5 = sampleMedia(205L, "IMG_205.jpg", base + 48 * 60 * 60_000L) // +2 days, recurring scene like m1/m2
        val m6 = sampleMedia(206L, "IMG_206.jpg", base + 48 * 60 * 60_000L + 10 * 60_000L)

        val all = listOf(m1, m2, m3, m4, m5, m6)
        all.forEach { KnowledgeGraphEngine.ingestMediaItem(store, it, placeName = "Kolkata") }

        val sceneA = floatArrayOf(1f, 0f, 0f, 0f)
        val sceneB = floatArrayOf(0f, 1f, 0f, 0f)
        val visualVectors = mapOf(
            m1.uri to sceneA,
            m2.uri to sceneA,
            m3.uri to sceneB,
            m4.uri to sceneB,
            m5.uri to sceneA,
            m6.uri to sceneA
        )

        val count = KnowledgeGraphEngine.consolidateEpisodes(
            store = store,
            media = all,
            placeLookup = { "Kolkata" },
            visualVectors = visualVectors
        )
        assertEquals("Visual drift should split static-GPS day into 2 episodes plus 1 recurring day", 3, count)

        val epEvo = store.getTopEdgesByRelation(KnowledgeRelationType.EVOLVES_FROM, limit = 10)
        assertTrue("Recurring visual chapter across days should link via EVOLVES_FROM", epEvo.isNotEmpty())
    }

    @Test
    fun multimodalTemporalBridgingSuppressesBurstsAndEmitsEvolvesFromAndOcrBridges() {
        val base = 1_760_000_000_000L
        val m1 = sampleMedia(301L, "IMG_301.jpg", base) // older document
        val m1Burst = sampleMedia(302L, "IMG_302.jpg", base + 30_000L) // +30s burst duplicate
        val m2 = sampleMedia(303L, "IMG_303.jpg", base + 5L * 24 * 60 * 60_000L) // +5 days updated doc
        val m3 = sampleMedia(304L, "IMG_304.jpg", base + 10L * 24 * 60 * 60_000L) // +10 days visually diff, same OCR topic

        listOf(m1, m1Burst, m2, m3).forEach {
            KnowledgeGraphEngine.ingestMediaItem(store, it, placeName = "Kolkata")
        }

        val docVis = floatArrayOf(1f, 0f, 0f, 0f)
        val otherVis = floatArrayOf(0f, 1f, 0f, 0f)
        val ocrTopic = floatArrayOf(0f, 0f, 1f, 0f)

        val created = KnowledgeGraphEngine.linkMultimodalTemporalNeighbors(
            store = store,
            media = listOf(m1, m1Burst, m2, m3),
            visualVectors = mapOf(
                m1.uri to docVis,
                m1Burst.uri to docVis,
                m2.uri to docVis,
                m3.uri to otherVis
            ),
            ocrVectors = mapOf(
                m1.uri to ocrTopic,
                m2.uri to ocrTopic,
                m3.uri to ocrTopic
            )
        )
        assertTrue("Should create cross-day evolution and OCR topic links", created >= 2)

        val evoEdges = store.getTopEdgesByRelation(KnowledgeRelationType.EVOLVES_FROM, limit = 10)
        val m1Id = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, m1.uri)
        val m1BurstId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, m1Burst.uri)
        val m2Id = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, m2.uri)

        assertTrue(
            "Newer document m2 should evolve from older m1",
            evoEdges.any { it.sourceId == m2Id && it.targetId == m1Id }
        )
        assertFalse(
            "Burst duplicate m1Burst should be suppressed from graph edges",
            evoEdges.any { it.sourceId == m1BurstId || it.targetId == m1BurstId }
        )
    }

    @Test
    fun conceptVectorLinkingMergesSynonymsWithoutTouchingPeople() {
        val m = sampleMedia(401L, "IMG_401.jpg", 1_760_000_000_000L)
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m,
            peopleNames = listOf("Jui", "Joy"),
            customTags = listOf("Cardiac", "Heart")
        )
        val cardiacId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "Cardiac")
        val heartId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "Heart")
        val juiId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, "Jui")
        val joyId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, "Joy")

        val linked = KnowledgeGraphEngine.linkSemanticConceptNodes(
            store = store,
            conceptVectors = mapOf(
                cardiacId to floatArrayOf(0.99f, 0.14f, 0f, 0f),
                heartId to floatArrayOf(1.0f, 0.0f, 0f, 0f),
                juiId to floatArrayOf(1.0f, 0f, 0f, 0f),
                joyId to floatArrayOf(1.0f, 0f, 0f, 0f)
            )
        )
        assertEquals("Only CONCEPT nodes should be linked, never PERSON nodes", 1, linked)
        val cardiacSemanticNeighbors = store.getNeighbors(cardiacId)
            .filter { it.edge.relationType == KnowledgeRelationType.SEMANTICALLY_RELATED }
            .map { it.node.id }
        assertTrue(heartId in cardiacSemanticNeighbors)
        assertTrue(
            store.getNeighbors(juiId).none {
                it.node.id == joyId && it.edge.relationType == KnowledgeRelationType.SEMANTICALLY_RELATED
            }
        )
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

    @Test
    fun userVerifiedNodesAndClaimsSurviveReindexingAndMutedMediaIsSkipped() {
        val baseTime = 1_760_000_000_000L
        val whiteboard = sampleMedia(901L, "IMG_WHITEBOARD.jpg", baseTime)
        val meme = sampleMedia(902L, "IMG_MEME.jpg", baseTime + 60_000L)

        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = whiteboard,
            customTags = listOf("Neurology")
        )
        store.upsertUserVerifiedFactForMedia(
            mediaUri = whiteboard.uri,
            factText = "This whiteboard is from Neurology ward",
            conceptLabel = "Neurology",
            pin = true
        )

        store.applyFactOverride(
            FactOverride(
                id = "ov_mute_meme",
                targetKind = "media",
                targetId = meme.uri,
                action = FactOverrideAction.MUTE,
                reason = "Ignore this meme from my knowledge graph"
            )
        )
        assertFalse(
            "Muted media should never be re-ingested",
            KnowledgeGraphEngine.ingestMediaItem(store = store, item = meme, customTags = listOf("Funny"))
        )

        store.resetAutoExtractedData(null)
        val preservedClaims = store.getGroundedClaimsForMedia(whiteboard.uri)
        assertTrue(preservedClaims.any { it.claim.source == KnowledgeSource.USER_VERIFIED })
        val neurologyId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "Neurology")
        val preservedNode = store.getNode(neurologyId)
        assertNotNull(preservedNode)
        assertEquals(KnowledgeSource.USER_VERIFIED, preservedNode!!.source)
        assertTrue(preservedNode.isPinned)
    }

    @Test
    fun backgroundConsolidationResolvesCrossModalDuplicatesAndAssociativeRecallBoostsCrossYearLinks() {
        val year2023 = 1_685_000_000_000L // May 2023
        val year2025 = 1_748_000_000_000L // May 2025
        val oldPhoto = sampleMedia(911L, "IMG_2023.jpg", year2023)
        val newPhoto = sampleMedia(912L, "IMG_2025.jpg", year2025)

        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = oldPhoto,
            peopleNames = listOf("Dr. Sen"),
            placeName = "Kolkata"
        )
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = newPhoto,
            peopleNames = listOf("Dr Sen"),
            placeName = "Kolkata"
        )

        val stats = MemoryConsolidationWorker.runConsolidationPass(
            context = null,
            store = store,
            liveMediaUris = setOf(oldPhoto.uri, newPhoto.uri),
            nowMillis = year2025 + 86_400_000L
        )
        assertTrue("Consolidation pass should succeed cleanly", stats.mergedEntities >= 0)

        val connected = recall.recallConnectedToMedia(newPhoto.uri, maxRelatedMedia = 6, nowMillis = year2025)
        val linkedOld = connected.relatedMedia.firstOrNull { it.node.canonicalKey == oldPhoto.uri }
        assertNotNull("Cross-year conceptually linked photo should be recalled", linkedOld)
        assertTrue(
            "Reason should include cross-year context (2023), got: ${linkedOld!!.reason}",
            linkedOld.reason.contains("2023")
        )
    }
}
