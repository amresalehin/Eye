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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

        val episodesBefore = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 10)
        val evidenceCountsBefore = episodesBefore.associate { it.id to it.evidenceCount }
        val rerunEpisodeCount = KnowledgeGraphEngine.consolidateEpisodes(
            store = store,
            media = listOf(m1, m2, m3),
            placeLookup = { uri -> if (uri == m3.uri) "Darjeeling" else "Kolkata" },
            peopleLookup = { listOf("Jui") }
        )
        assertEquals("Re-running consolidation should preserve the same episode count", episodeCount, rerunEpisodeCount)
        val episodesAfter = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 10)
        assertEquals("Episode IDs should remain stable across identical consolidations", evidenceCountsBefore.keys, episodesAfter.map { it.id }.toSet())
        episodesAfter.forEach { episode ->
            assertEquals("Episode evidence must not inflate on every sync", evidenceCountsBefore[episode.id], episode.evidenceCount)
        }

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


    @Test
    fun malformedOrEmptyMultimodalJsonIsRejectedForRetry() {
        assertTrue(
            "An empty JSON object must not be marked as successful multimodal extraction",
            runCatching { MultimodalKnowledgeExtractor.parseMultimodalExtractionJson("{}") }.isFailure
        )
        assertTrue(
            "Non-JSON model output must be rejected",
            runCatching { MultimodalKnowledgeExtractor.parseMultimodalExtractionJson("not json") }.isFailure
        )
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

        val sourceOcr = "Article 356 should be used sparingly as a measure of last resort. Sarkaria Commission (1988) on Article 356."
        val bundle = MultimodalKnowledgeExtractor.parseMultimodalExtractionJson(raw, sourceOcrText = sourceOcr)
        assertEquals("study_note", bundle.mediaCategory)
        assertEquals(2, bundle.entities.size)
        assertEquals("Sarkaria Commission", bundle.entities[0].label)
        assertTrue("Sarkaria Report" in bundle.entities[0].aliases)
        assertEquals(1, bundle.claims.size)
        assertEquals("recommends", bundle.claims[0].predicate)
        assertEquals(EvidenceValidationStatus.VERIFIED_OCR, bundle.claims[0].evidenceStatus)
        assertTrue(bundle.claims[0].claimText.contains("last resort"))
    }

    @Test
    fun layoutPreservedOcrAndBoundingBoxMatchingGroundsQuotes() {
        val boxes = listOf(
            OcrTextBox(
                text = "HbA1c",
                points = listOf(OcrPoint(0.01f, 0.10f), OcrPoint(0.11f, 0.10f), OcrPoint(0.11f, 0.13f), OcrPoint(0.01f, 0.13f))
            ),
            OcrTextBox(
                text = "5.6%",
                points = listOf(OcrPoint(0.26f, 0.102f), OcrPoint(0.34f, 0.102f), OcrPoint(0.34f, 0.13f), OcrPoint(0.26f, 0.13f))
            ),
            OcrTextBox(
                text = "Normal range",
                points = listOf(OcrPoint(0.01f, 0.20f), OcrPoint(0.18f, 0.20f), OcrPoint(0.18f, 0.23f), OcrPoint(0.01f, 0.23f))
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
        val coordinates = JSONObject(bboxJson!!)
        assertTrue(coordinates.getDouble("x1") in 0.0..1.0)
        assertTrue(coordinates.getDouble("y1") in 0.0..1.0)
        assertTrue(coordinates.getDouble("x2") in 0.0..1.0)
        assertTrue(coordinates.getDouble("y2") in 0.0..1.0)
        assertEquals(null, MultimodalKnowledgeExtractor.findMatchingOcrBboxJson("HbA1c is 5.6%", boxes))
    }

    @Test
    fun structuredOfflineExtractorExtractsKeyValueClaimsAcronymsAndArticles() {
        val bundle = MultimodalKnowledgeExtractor.extractStructuredOffline(
            ocrText = "Article 356: President's Rule in States\nSarkaria Commission: Submitted report in 1988\nECG shows NSR",
            aiTitle = "Constitutional Notes",
            aiDescription = "Study page on Centre-State relations",
            aiTags = listOf("Constitutional Law")
        )
        assertTrue("Should extract Article 356", bundle.entities.any { it.label.equals("Article 356", ignoreCase = true) })
        assertTrue("Should extract key-value claims", bundle.claims.any { it.subject.contains("Article 356", ignoreCase = true) || it.subject.contains("Sarkaria", ignoreCase = true) })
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
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = m1,
            ocrText = "Indian Polity - Rs 795",
            extractedBundle = bundle
        )

        val claims = store.getGroundedClaimsForMedia(m1.uri)
        assertEquals(1, claims.size)
        assertEquals("Indian Polity - Rs 795", claims[0].evidence?.quote)
        assertEquals(EvidenceValidationStatus.VERIFIED_OCR, claims[0].evidence?.validationStatus)
        assertEquals("cost", claims[0].claim.predicate)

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
    fun unverifiedGeneratedQuoteIsNotAcceptedAsSourceEvidence() {
        val item = sampleMedia(730L, "IMG_730.jpg", 1_770_000_000_000L)
        val bundle = ExtractedKnowledgeBundle(
            mediaCategory = "document",
            entities = listOf(ExtractedEntity(label = "Marie Curie")),
            claims = listOf(
                ExtractedClaim(
                    subject = "Marie Curie",
                    predicate = "discovered",
                    objectValue = "Polonium",
                    claimText = "Marie Curie discovered polonium.",
                    quote = "Invented supporting quotation",
                    confidence = 0.99f
                )
            ),
            modality = KnowledgeModality.MULTIMODAL_AI,
            extractorVersion = "test"
        )
        KnowledgeGraphEngine.ingestMediaItem(
            store = store,
            item = item,
            ocrText = "Only the actual source text is present here.",
            extractedBundle = bundle
        )

        val claim = store.getGroundedClaimsForMedia(item.uri).single()
        assertEquals(EvidenceValidationStatus.UNVERIFIED_VISUAL, claim.evidence?.validationStatus)
        assertTrue("Unverified claims must not be returned as grounded search results",
            store.searchGroundedClaims("Marie Curie discovered polonium", listOf("Marie", "Curie", "polonium")).isEmpty())
        assertTrue("Unverified claims must not be promoted into AI synthesis inputs",
            store.getTopGroundedClaims(limit = 20).isEmpty())
    }

    @Test
    fun differentPredicatesRemainSeparateAtomicClaims() {
        val item = sampleMedia(731L, "IMG_731.jpg", 1_770_000_100_000L)
        val sourceText = "Marie Curie studied polonium. Marie Curie discovered polonium."
        val bundle = ExtractedKnowledgeBundle(
            mediaCategory = "study_note",
            entities = listOf(
                ExtractedEntity(label = "Marie Curie", type = KnowledgeNodeType.PERSON),
                ExtractedEntity(label = "Polonium", type = KnowledgeNodeType.CONCEPT)
            ),
            claims = listOf(
                ExtractedClaim(
                    subject = "Marie Curie",
                    predicate = "studied",
                    objectValue = "Polonium",
                    claimText = "Marie Curie studied polonium.",
                    quote = "Marie Curie studied polonium."
                ),
                ExtractedClaim(
                    subject = "Marie Curie",
                    predicate = "discovered",
                    objectValue = "Polonium",
                    claimText = "Marie Curie discovered polonium.",
                    quote = "Marie Curie discovered polonium."
                )
            ),
            modality = KnowledgeModality.MULTIMODAL_AI,
            extractorVersion = "test"
        )
        KnowledgeGraphEngine.ingestMediaItem(store = store, item = item, ocrText = sourceText, extractedBundle = bundle)

        val claims = store.getGroundedClaimsForMedia(item.uri)
        assertEquals(2, claims.size)
        assertEquals(setOf("studied", "discovered"), claims.map { it.claim.predicate }.toSet())
        val subjectId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.PERSON, "Marie Curie")
        val objectId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, "Polonium")
        assertFalse(
            "The graph must not replace specific factual predicates with a generic REINFORCES edge",
            store.getNeighbors(subjectId).any {
                it.node.id == objectId && it.edge.relationType == KnowledgeRelationType.REINFORCES
            }
        )
    }

    @Test
    fun legacyEpisodeNoteLinksAreRemappedWithoutLosingStrength() {
        val base = 1_780_000_000_000L
        val first = sampleMedia(750L, "IMG_750.jpg", base)
        val second = sampleMedia(751L, "IMG_751.jpg", base + 10 * 60_000L)
        val legacyDateKey = SimpleDateFormat("yyyy-MM-dd-HH", Locale.US).format(Date(base))
        val legacyEpisodeKey = "ep_${legacyDateKey}_2"

        val legacyEpisode = store.upsertAndReinforceNode(
            type = KnowledgeNodeType.EPISODE,
            canonicalKey = legacyEpisodeKey,
            label = "Legacy Chapter"
        ).first
        val note = store.upsertAndReinforceNode(
            type = KnowledgeNodeType.NOTE,
            canonicalKey = "migration-note",
            label = "Migration note"
        ).first
        val originalLink = store.upsertAndReinforceEdge(
            sourceId = note.id,
            targetId = legacyEpisode.id,
            relationType = KnowledgeRelationType.LINKED_TO,
            signalConfidence = 0.91f,
            weightDelta = 0.8f,
            contextNote = "User-authored chapter link"
        )

        KnowledgeGraphEngine.consolidateEpisodes(
            store = store,
            media = listOf(first, second)
        )

        val newEpisode = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 10).single()
        assertFalse("Episode migration should replace the legacy key with a stable membership ID", newEpisode.id == legacyEpisode.id)
        val restoredLink = store.getNeighbors(note.id).single { it.node.id == newEpisode.id }.edge
        assertEquals(originalLink.weight, restoredLink.weight, 0.0001f)
        assertEquals(originalLink.evidenceCount, restoredLink.evidenceCount)
        assertEquals("User-authored chapter link", restoredLink.contextNote)
    }

    @Test
    fun episodesWithSameHourAndCountDoNotCollide() {
        val base = 1_780_000_000_000L
        val first = sampleMedia(740L, "IMG_740.jpg", base)
        val second = sampleMedia(741L, "IMG_741.jpg", base + 20 * 60_000L)
        val count = KnowledgeGraphEngine.consolidateEpisodes(
            store = store,
            media = listOf(first, second),
            placeLookup = { uri -> if (uri == first.uri) "Kolkata" else "Darjeeling" },
            peopleLookup = { uri -> if (uri == first.uri) listOf("Person A") else listOf("Person B") }
        )
        assertEquals(2, count)
        val episodes = store.getNodesByType(KnowledgeNodeType.EPISODE, limit = 10)
        assertEquals(2, episodes.size)
        assertEquals(2, episodes.map { it.id }.distinct().size)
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
