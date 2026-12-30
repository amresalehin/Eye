package com.amresalehin.emre.ai.connections

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import com.amresalehin.emre.notes.ParsedLink

/**
 * Local-first SQLite WAL entity-and-relation knowledge graph for Emre,
 * ported and optimized from `paulvisciano/knowledge-graph`'s LightRAG + EXIF/VLM
 * pipeline (`api/services/processor.py`) for zero-server mobile execution.
 *
 * Key optimizations over the reference LightRAG implementation:
 * 1. **Zero fuzzy-match corruption**: `PHOTO`, `NOTE`, `FILE`, `WEB_CLIP`, and `DATE`
 *    nodes strictly use exact canonical IDs (preventing ISSUE-4 photo collisions and
 *    adjacent-day `2026-06-27` vs `2026-06-28` mislinks).
 * 2. **Indexed canonical lookup**: `LOCATION`, `PERSON`, `CONCEPT`, and `TAG` entities
 *    normalize abbreviations ("st." -> "saint", "fl" -> "florida") and deduplicate via
 *    indexed `normalized_key` + bounded fuzzy check instead of O(photos * concepts) `<SEP>` scans.
 * 3. **Bounded BFS without truncation bugs**: Exact 1-hop / 2-hop SQLite traversals with
 *    explicit date-range queries (`getMediaAndNotesInDateRange`) for `VaultGroundedQaEngine`.
 */
class KnowledgeGraphStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, KnowledgeGraphSchema.DB_VERSION) {

    private val appContext: Context = context.applicationContext

    private val ingestionDao = KnowledgeGraphIngestionDao(
        writableDb = { writableDatabase }
    )
    private val queryDao = KnowledgeGraphQueryDao(
        readableDb = { readableDatabase }
    )
    private val relationDao = KnowledgeGraphRelationDao(
        writableDb = { writableDatabase }
    )
    private val linksAndLayoutDao = KnowledgeGraphLinksAndLayoutDao(
        appContext = appContext,
        readableDb = { readableDatabase },
        writableDb = { writableDatabase }
    )

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() } }
        runCatching { db.execSQL("PRAGMA foreign_keys = ON") }
    }

    override fun onCreate(db: SQLiteDatabase) {
        KnowledgeGraphSchema.createAllTables(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        KnowledgeGraphSchema.ensurePinnedPositionsTable(db)
        KnowledgeGraphSchema.ensureIntelligentLinkTables(db)
        KnowledgeGraphSchema.ensureOpenOntologyColumns(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        KnowledgeGraphSchema.ensurePinnedPositionsTable(db)
        KnowledgeGraphSchema.ensureIntelligentLinkTables(db)
        KnowledgeGraphSchema.ensureOpenOntologyColumns(db)
    }

    // Ingestion & pruning

    fun upsertPhotoExifGraph(
        mediaUri: String,
        displayName: String,
        dateTakenMillis: Long,
        exifDateString: String? = null,
        placeName: String? = null,
        cameraModel: String? = null,
        peopleNames: Collection<String> = emptyList()
    ) = ingestionDao.upsertPhotoExifGraph(mediaUri = mediaUri, displayName = displayName, dateTakenMillis = dateTakenMillis, exifDateString = exifDateString, placeName = placeName, cameraModel = cameraModel, peopleNames = peopleNames)

    fun linkVisualEntitiesToPhoto(
        mediaUri: String,
        concepts: Collection<String>,
        summaryDescription: String? = null
    ) = ingestionDao.linkVisualEntitiesToPhoto(mediaUri = mediaUri, concepts = concepts, summaryDescription = summaryDescription)

    fun upsertDocumentGraph(
        documentUri: String,
        title: String,
        bodyText: String,
        parsedLinks: List<ParsedLink>,
        lastModifiedMillis: Long = System.currentTimeMillis()
    ) = ingestionDao.upsertDocumentGraph(documentUri = documentUri, title = title, bodyText = bodyText, parsedLinks = parsedLinks, lastModifiedMillis = lastModifiedMillis)

    fun deleteSourcesAndPruneOrphans(sourceUris: Collection<String>) = ingestionDao.deleteSourcesAndPruneOrphans(sourceUris = sourceUris)


    // Traversal, search & stats

    fun getNeighborhood(
        seedIds: Collection<String>,
        maxDepth: Int = Int.MAX_VALUE,
        maxNodes: Int = Int.MAX_VALUE
    ): List<GraphNeighborHit> = queryDao.getNeighborhood(seedIds = seedIds, maxDepth = maxDepth, maxNodes = maxNodes)

    fun getContentEntitiesInDateRange(
        range: TemporalDateRange,
        limit: Int = Int.MAX_VALUE
    ): List<GraphEntity> = queryDao.getContentEntitiesInDateRange(range = range, limit = limit)

    fun findEntitiesByQuery(query: String, limit: Int = 200): List<GraphEntity> = queryDao.findEntitiesByQuery(query = query, limit = limit)

    fun getGraphStats(): KnowledgeGraphStats = queryDao.getGraphStats()

    fun getAllEntities(limit: Int = 0): List<GraphEntity> = queryDao.getAllEntities(limit = limit)

    fun getAllRelations(limit: Int = 0, includeInvalidated: Boolean = false): List<GraphRelation> =
        queryDao.getAllRelations(limit = limit, includeInvalidated = includeInvalidated)

    fun getAllEntityDedupStubs(): List<EntityDedupStub> = queryDao.getAllEntityDedupStubs()

    fun queryRelevantEntitiesForBrainMap(
        excludeId: String,
        tokens: List<String>,
        limit: Int = 40
    ): List<GraphEntity> = queryDao.queryRelevantEntitiesForBrainMap(excludeId = excludeId, tokens = tokens, limit = limit)

    fun getEntityDegrees(): HashMap<String, Int> = queryDao.getEntityDegrees()

    fun getExistingPairKeysForNodes(nodeIds: Collection<String>): HashSet<String> =
        queryDao.getExistingPairKeysForNodes(nodeIds = nodeIds)

    fun computeGraphHealth(
        staleThresholdDays: Int = 30,
        sampleLimit: Int = 12
    ): GraphHealthReport = queryDao.computeGraphHealth(staleThresholdDays = staleThresholdDays, sampleLimit = sampleLimit)

    fun getConsolidationCatalog(
        limit: Int = 0,
        staleThresholdDays: Int = 30
    ): List<GraphEntity> = queryDao.getConsolidationCatalog(limit = limit, staleThresholdDays = staleThresholdDays)


    // Triples, entity merging, similarity & manual/event relations

    fun upsertExtractedTriples(
        sourceUri: String,
        triples: Collection<ExtractedTriple>
    ): Int = relationDao.upsertExtractedTriples(sourceUri = sourceUri, triples = triples)

    fun upsertEmergentGraph(
        sourceUri: String?,
        ops: EmergentGraphOps
    ): Int = relationDao.upsertEmergentGraph(sourceUri = sourceUri, ops = ops)

    fun pruneRelationsForSource(sourceUri: String): Int = relationDao.pruneRelationsForSource(sourceUri)

    fun repairBrokenLinks(): Int = relationDao.repairBrokenLinks()

    fun invalidateRelation(
        sourceId: String,
        targetId: String,
        relationType: GraphRelationType? = null,
        invalidatedAt: Long = System.currentTimeMillis()
    ): Int = relationDao.invalidateRelation(sourceId = sourceId, targetId = targetId, relationType = relationType, invalidatedAt = invalidatedAt)

    fun recordEdgeAccess(
        sourceId: String,
        targetId: String,
        boostWeight: Float = 0.04f,
        now: Long = System.currentTimeMillis()
    ): Int = relationDao.recordEdgeAccess(sourceId = sourceId, targetId = targetId, boostWeight = boostWeight, now = now)

    fun decayUnusedAutoEdges(
        staleDays: Int = 45,
        decayFactor: Float = 0.92f,
        now: Long = System.currentTimeMillis()
    ): Int = relationDao.decayUnusedAutoEdges(staleDays = staleDays, decayFactor = decayFactor, now = now)

    fun upsertSecondBrainSynthesis(
        sourceUri: String,
        synthesis: SecondBrainSynthesis
    ): Int = relationDao.upsertSecondBrainSynthesis(sourceUri = sourceUri, synthesis = synthesis)

    fun mergeEntities(aliasToCanonicalId: Map<String, String>): Int = relationDao.mergeEntities(aliasToCanonicalId = aliasToCanonicalId)

    fun mergeEntities(duplicateId: String, canonicalId: String): Boolean = relationDao.mergeEntities(duplicateId = duplicateId, canonicalId = canonicalId)

    fun replaceDocumentSimilarityLinks(
        sourceUri: String,
        targets: List<Pair<String, Float>>
    ): Int = relationDao.replaceDocumentSimilarityLinks(sourceUri = sourceUri, targets = targets)

    fun replaceAllDocumentSimilarityLinks(
        edges: List<Triple<String, String, Float>>
    ): Int = relationDao.replaceAllDocumentSimilarityLinks(edges = edges)

    fun upsertManualRelation(
        sourceId: String,
        targetId: String,
        relationType: GraphRelationType = GraphRelationType.RELATES_TO,
        description: String = "Manual link"
    ): Boolean = relationDao.upsertManualRelation(sourceId = sourceId, targetId = targetId, relationType = relationType, description = description)

    fun upsertEventEntityWithMembers(
        eventId: String,
        label: String,
        description: String,
        timestampMillis: Long,
        memberIds: List<String>,
        locationId: String? = null,
        personIds: List<String> = emptyList()
    ): Boolean = relationDao.upsertEventEntityWithMembers(eventId = eventId, label = label, description = description, timestampMillis = timestampMillis, memberIds = memberIds, locationId = locationId, personIds = personIds)


    // Intelligent suggested links, pinned positions & reset

    fun upsertSuggestedLinks(links: List<SuggestedGraphLink>): Int = linksAndLayoutDao.upsertSuggestedLinks(links = links)

    fun getPendingSuggestedLinks(limit: Int = Int.MAX_VALUE): List<SuggestedGraphLink> = linksAndLayoutDao.getPendingSuggestedLinks(limit = limit)

    fun getDismissedPairKeys(): Set<String> = linksAndLayoutDao.getDismissedPairKeys()

    fun acceptSuggestedLink(
        sourceId: String,
        targetId: String,
        overrideType: GraphRelationType? = null,
        overrideReason: String? = null
    ): Boolean = linksAndLayoutDao.acceptSuggestedLink(sourceId = sourceId, targetId = targetId, overrideType = overrideType, overrideReason = overrideReason)

    fun dismissSuggestedLink(sourceId: String, targetId: String): Boolean = linksAndLayoutDao.dismissSuggestedLink(sourceId = sourceId, targetId = targetId)

    fun savePinnedPosition(entityId: String, layoutKey: String, x: Float, y: Float) = linksAndLayoutDao.savePinnedPosition(entityId = entityId, layoutKey = layoutKey, x = x, y = y)

    fun loadPinnedPositions(layoutKey: String): Map<String, Pair<Float, Float>> = linksAndLayoutDao.loadPinnedPositions(layoutKey = layoutKey)

    fun unpinPosition(entityId: String, layoutKey: String) = linksAndLayoutDao.unpinPosition(entityId = entityId, layoutKey = layoutKey)

    fun clearPinnedPositions(layoutKey: String) = linksAndLayoutDao.clearPinnedPositions(layoutKey = layoutKey)

    fun clearAll() = linksAndLayoutDao.clearAll()

    companion object {
        const val DB_NAME = KnowledgeGraphSchema.DB_NAME

        fun canonicalPairKey(a: String, b: String): String =
            KnowledgeGraphSchema.canonicalPairKey(a, b)

        fun dateNodeId(date: LocalDate): String =
            KnowledgeGraphSchema.dateNodeId(date)

        fun normalizeForMatching(raw: String): String =
            KnowledgeGraphSchema.normalizeForMatching(raw)

        @Volatile
        private var instance: KnowledgeGraphStore? = null

        fun getInstance(context: Context): KnowledgeGraphStore {
            return instance ?: synchronized(this) {
                instance ?: KnowledgeGraphStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }
    }
}
