package com.amresalehin.emregallery.intelligence.graph

import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeDocument
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KnowledgeGraphSystemTest {

    @Test
    fun temporalQueryParser_parsesRelativeMonthYearAndExifDates() {
        val anchor = LocalDate.of(2026, 8, 15)

        val lastMonth = TemporalQueryParser.scanDateRange("what happened last month?", today = anchor)
        assertNotNull(lastMonth)
        assertEquals(LocalDate.of(2026, 7, 1), lastMonth!!.startDate)
        assertEquals(LocalDate.of(2026, 7, 31), lastMonth.endDate)

        val monthYear = TemporalQueryParser.scanDateRange("show me August 2025", today = anchor)
        assertNotNull(monthYear)
        assertEquals(LocalDate.of(2025, 8, 1), monthYear!!.startDate)
        assertEquals(LocalDate.of(2025, 8, 31), monthYear.endDate)

        val natural = TemporalQueryParser.scanSingleDate("On July 22nd, 2026 we visited Kolkata", today = anchor)
        assertEquals(LocalDate.of(2026, 7, 22), natural)

        val exifColon = TemporalQueryParser.parseExifOrEpochDate(exifDateString = "2026:06:27 14:30:05")
        assertEquals(LocalDate.of(2026, 6, 27), exifColon)

        val exifFriendly = TemporalQueryParser.parseExifOrEpochDate(exifDateString = "2026-06-28 at 09:15")
        assertEquals(LocalDate.of(2026, 6, 28), exifFriendly)

        assertNull(TemporalQueryParser.scanDateRange("show me sunset photos", today = anchor))
    }

    @Test
    fun knowledgeGraphExtractor_preservesEntityTypesAndRelationTypes() {
        val llmOutput = """
            ```json
            [
              {"s": "Jui", "sk": "person", "r": "taken_at", "o": "Kolkata", "ok": "location", "d": "Evening walk"},
              {"s": "Kolkata", "sk": "location", "r": "co_occurs", "o": "Kolkata", "ok": "location", "d": "self loop ignored"},
              {"s": "Trip Note", "sk": "concept", "r": "mentions_date", "o": "2026-08-10", "ok": "date", "d": ""}
            ]
            ```
        """.trimIndent()

        val triples = KnowledgeGraphExtractor.parseLlmJson(llmOutput)
        assertEquals(2, triples.size)
        assertEquals(GraphNodeKind.PERSON, triples[0].subjectKind)
        assertEquals(GraphRelationType.TAKEN_AT, triples[0].relation)
        assertEquals(GraphNodeKind.LOCATION, triples[0].objectKind)
        assertEquals("Evening walk", triples[0].description)
        assertEquals(GraphNodeKind.DATE, triples[1].objectKind)
        assertEquals(GraphRelationType.MENTIONS_DATE, triples[1].relation)
    }

    @Test
    fun knowledgeGraphStore_normalizesLocationAbbreviationsWithoutCorruptingDates() {
        assertEquals("saint petersburg", KnowledgeGraphStore.normalizeForMatching("St. Petersburg"))
        assertEquals("new york city", KnowledgeGraphStore.normalizeForMatching("NYC"))
        assertEquals("date://2026-06-27", KnowledgeGraphStore.dateNodeId(LocalDate.of(2026, 6, 27)))
        assertEquals("date://2026-06-28", KnowledgeGraphStore.dateNodeId(LocalDate.of(2026, 6, 28)))
    }

    @Test
    fun timeDepthGraphLayout_isDeterministicLocaleSafeAndOrdersNewestFirst() {
        val prevLocale = Locale.getDefault()
        try {
            // Verify non-Latin Android locales never corrupt ISO month bucket keys
            Locale.setDefault(Locale.forLanguageTag("bn-IN"))

            val tsAug = LocalDate.of(2026, 8, 12).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val tsJan = LocalDate.of(2026, 1, 5).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

            val entities = listOf(
                GraphEntity("content://media/1", GraphNodeKind.PHOTO, "aug.jpg", "content://media/1", timestampMillis = tsAug),
                GraphEntity("content://media/2", GraphNodeKind.PHOTO, "jan.jpg", "content://media/2", timestampMillis = tsJan),
                GraphEntity("location://kolkata", GraphNodeKind.LOCATION, "Kolkata", "kolkata", timestampMillis = tsAug)
            )
            val relations = listOf(
                GraphRelation("content://media/1", "location://kolkata", GraphRelationType.TAKEN_AT)
            )

            val snap1 = TimeDepthGraphLayout.buildLayout(entities, relations, granularity = TimeBucketGranularity.MONTH, zoneId = ZoneOffset.UTC)
            val snap2 = TimeDepthGraphLayout.buildLayout(entities, relations, granularity = TimeBucketGranularity.MONTH, zoneId = ZoneOffset.UTC)
            assertEquals(snap1.nodes, snap2.nodes)
            assertTrue(snap1.bucketTargets.containsKey("2026-08"))
            assertTrue(snap1.bucketTargets.containsKey("2026-01"))

            val augNode = snap1.nodes.first { it.id == "content://media/1" }
            val janNode = snap1.nodes.first { it.id == "content://media/2" }
            assertTrue("Newest bucket should sit closer to camera (+Z)", augNode.z > janNode.z)

            val target = TimeDepthGraphLayout.resolveCameraTarget(
                snap1,
                TemporalDateRange(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 31), "August 2026")
            )
            assertNotNull(target)
            assertEquals("2026-08", target!!.bucketKey)
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun enrichSource_readsActiveProfileKnowledgeModelAndSkipsMarkingMissingText() = runBlocking {
        KnowledgeGraphStore.resetInstanceForRestore()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val kgStore = KnowledgeGraphStore.getInstance(ctx)
        kgStore.clearAll()
        val prevProfile = SemanticIndexingSettings.getSelectedProfile(ctx)
        try {
            SemanticIndexingSettings.setSelectedProfile(ctx, SemanticModelProfile.FAST)
            val modelId = SemanticModelProfile.FAST.knowledgeModelId
            val uri = "knowledge://file/profile-test.md"
            val chunkText = "# Constitutional History\n\nSarkaria Commission reviewed Centre State Relations on 1988-01-15. Sarkaria Commission published its final report."
            val store = MediaKnowledgeStore.getInstance(ctx)
            store.saveDocumentWithEmbeddings(
                doc = MediaKnowledgeDocument(
                    mediaUri = uri,
                    fullText = chunkText,
                    chunks = listOf(chunkText),
                    contentHash = "hash-profile-test",
                    title = "Constitutional History"
                ),
                chunkEmbeddings = listOf(FloatArray(4) { 0.5f }),
                modelId = modelId,
                fileFingerprint = "fp-1"
            )

            val okResult = KnowledgeGraphExtractor.enrichSource(ctx, uri, "Constitutional History")
            assertTrue("Expected shouldMarkEnriched=true when text exists", okResult.shouldMarkEnriched)
            assertFalse("Expected llmFailed=false when cloud LLM is not configured", okResult.llmFailed)
            assertTrue("Expected local heuristic triples to be added", okResult.triplesAdded > 0)

            val missingResult = KnowledgeGraphExtractor.enrichSource(ctx, "knowledge://file/does-not-exist.md", "Missing")
            assertFalse("Missing text must NOT be marked enriched", missingResult.shouldMarkEnriched)
            assertEquals("No indexed text found", missingResult.message)
        } finally {
            SemanticIndexingSettings.setSelectedProfile(ctx, prevProfile)
            kgStore.clearAll()
        }
    }

    @Test
    fun knowledgeGraphStore_clearAllClearsEntitiesRelationsSuggestedAndDismissedLinks() {
        KnowledgeGraphStore.resetInstanceForRestore()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = KnowledgeGraphStore.getInstance(ctx)
        store.clearAll()

        store.upsertExtractedTriples(
            sourceUri = "knowledge://note/clear-test",
            triples = listOf(
                ExtractedTriple("Alpha Concept", GraphNodeKind.CONCEPT, GraphRelationType.RELATES_TO, "Beta Concept", GraphNodeKind.CONCEPT)
            )
        )
        val entities = store.getAllEntities()
        assertTrue(entities.size >= 2)
        val srcId = entities[0].id
        val dstId = entities[1].id
        store.upsertSuggestedLinks(
            listOf(
                SuggestedGraphLink(
                    sourceId = srcId,
                    targetId = dstId,
                    relationType = GraphRelationType.RELATES_TO,
                    confidence = 0.9f,
                    reason = "test",
                    method = "unit_test"
                )
            )
        )
        assertTrue(store.getPendingSuggestedLinks().isNotEmpty())
        assertTrue(store.dismissSuggestedLink(srcId, dstId))
        assertTrue(store.getDismissedPairKeys().isNotEmpty())
        KnowledgeGraphExtractor.markSourceEnriched(ctx, "knowledge://note/clear-test", "fp-clear")
        assertTrue(KnowledgeGraphExtractor.isSourceEnriched(ctx, "knowledge://note/clear-test", "fp-clear"))

        store.clearAll()

        val stats = store.getGraphStats()
        assertEquals(0, stats.totalEntities)
        assertEquals(0, stats.totalRelations)
        assertTrue(store.getPendingSuggestedLinks().isEmpty())
        assertTrue(store.getDismissedPairKeys().isEmpty())
        assertFalse(KnowledgeGraphExtractor.isSourceEnriched(ctx, "knowledge://note/clear-test", "fp-clear"))
    }

    @Test
    fun deduplicateEntitiesWithEmbeddings_mergesLexicalDuplicatesAndReportsCompleteProgress() = runBlocking {
        KnowledgeGraphStore.resetInstanceForRestore()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = KnowledgeGraphStore.getInstance(ctx)
        store.clearAll()
        try {
            store.upsertExtractedTriples(
                sourceUri = "knowledge://note/dedupe-test",
                triples = listOf(
                    ExtractedTriple("Atom", GraphNodeKind.CONCEPT, GraphRelationType.RELATES_TO, "Quantum Physics", GraphNodeKind.CONCEPT),
                    ExtractedTriple("Atoms", GraphNodeKind.CONCEPT, GraphRelationType.RELATES_TO, "Quantum Physics", GraphNodeKind.CONCEPT)
                )
            )
            var lastProcessed = -1
            var lastTotal = -1
            val merged = KnowledgeGraphExtractor.deduplicateEntitiesWithEmbeddings(
                context = ctx,
                onProgress = { p, t ->
                    lastProcessed = p
                    lastTotal = t
                }
            )
            assertTrue("Expected plural lexical duplicate to merge", merged >= 1)
            assertTrue("Expected progress total > 0", lastTotal > 0)
            assertEquals("Expected final progress to reach 100%", lastTotal, lastProcessed)
        } finally {
            store.clearAll()
        }
    }
}
