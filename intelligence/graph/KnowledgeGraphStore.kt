package com.amresalehin.emregallery.intelligence.graph

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.pkm.vault.KnowledgeKind
import com.amresalehin.emregallery.pkm.vault.KnowledgeLinkType
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.ParsedLink

enum class GraphNodeKind(val wire: String) {
    PHOTO("photo"),
    NOTE("note"),
    PERSON("person"),
    LOCATION("location"),
    DATE("date"),
    CAMERA("camera"),
    EVENT("event"),
    CONCEPT("concept"),
    TAG("tag"),
    WEB_CLIP("web_clip"),
    FILE("file");

    companion object {
        fun fromWire(value: String?): GraphNodeKind =
            entries.firstOrNull { it.wire == value } ?: CONCEPT
    }
}

enum class GraphRelationType(val wire: String) {
    TAKEN_ON("taken_on"),
    TAKEN_AT("taken_at"),
    CAPTURED_WITH("captured_with"),
    FEATURES_PERSON("features_person"),
    APPEARS_IN("appears_in"),
    WIKILINK("wikilink"),
    MEDIA_EMBED("media_embed"),
    MENTIONS_DATE("mentions_date"),
    TAGGED_WITH("tagged_with"),
    CO_OCCURS("co_occurs"),
    PART_OF("part_of"),
    CAUSES("causes"),
    RELATES_TO("relates_to"),
    AUTHORED_BY("authored_by"),
    CONTRADICTS("contradicts"),
    DEPENDS_ON("depends_on"),
    SUPPORTS("supports"),
    SUPERSEDES("supersedes"),
    SIMILAR_TO("similar_to");

    companion object {
        fun fromWire(value: String?): GraphRelationType =
            entries.firstOrNull { it.wire == value } ?: APPEARS_IN
    }
}

data class GraphEntity(
    val id: String,
    val kind: GraphNodeKind,
    val label: String,
    val normalizedKey: String,
    val description: String = "",
    val sourceUri: String = "",
    val timestampMillis: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
)

data class GraphRelation(
    val sourceId: String,
    val targetId: String,
    val relationType: GraphRelationType,
    val weight: Float = 1f,
    val description: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class GraphNeighborHit(
    val entity: GraphEntity,
    val relation: GraphRelation,
    val hopDepth: Int
)

data class KnowledgeGraphStats(
    val totalEntities: Int,
    val totalRelations: Int,
    val countsByKind: Map<GraphNodeKind, Int>
)

object KnowledgeGraphEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.update { it + 1L }
    }
}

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
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val appContext: Context = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() } }
        runCatching { db.execSQL("PRAGMA foreign_keys = ON") }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_ENTITIES (
                id TEXT PRIMARY KEY,
                kind TEXT NOT NULL,
                label TEXT NOT NULL,
                normalized_key TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                source_uri TEXT NOT NULL DEFAULT '',
                timestamp_millis INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_RELATIONS (
                source_id TEXT NOT NULL,
                target_id TEXT NOT NULL,
                relation_type TEXT NOT NULL,
                weight REAL NOT NULL DEFAULT 1.0,
                description TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (source_id, target_id, relation_type)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_ent_kind_norm ON $TABLE_ENTITIES(kind, normalized_key)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_ent_source ON $TABLE_ENTITIES(source_uri)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_ent_ts ON $TABLE_ENTITIES(timestamp_millis)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_rel_source ON $TABLE_RELATIONS(source_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_rel_target ON $TABLE_RELATIONS(target_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_rel_type ON $TABLE_RELATIONS(relation_type)")
        ensurePinnedPositionsTable(db)
        ensureIntelligentLinkTables(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) {
            runCatching { ensurePinnedPositionsTable(db) }
            runCatching { ensureIntelligentLinkTables(db) }
        }
    }

    private fun ensurePinnedPositionsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_PINNED_POSITIONS (
                entity_id TEXT NOT NULL,
                layout_key TEXT NOT NULL,
                x REAL NOT NULL,
                y REAL NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (entity_id, layout_key)
            )
            """.trimIndent()
        )
    }

    private fun ensureIntelligentLinkTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_SUGGESTED_LINKS (
                source_id TEXT NOT NULL,
                target_id TEXT NOT NULL,
                relation_type TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 0.8,
                reason TEXT NOT NULL DEFAULT '',
                method TEXT NOT NULL DEFAULT 'embedding_bridge',
                created_at INTEGER NOT NULL,
                PRIMARY KEY (source_id, target_id)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_DISMISSED_LINKS (
                pair_key TEXT PRIMARY KEY,
                dismissed_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_sugg_conf ON $TABLE_SUGGESTED_LINKS(confidence DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    /**
     * Phase 1 (Fast Path): Ingest a photo's EXIF + face metadata into structured
     * `Photo`, `Date`, `Location`, `Camera`, and `Person` nodes with typed edges
     * and dimension cross-edges (Date <-> Location, Date <-> Camera).
     */
    fun upsertPhotoExifGraph(
        mediaUri: String,
        displayName: String,
        dateTakenMillis: Long,
        exifDateString: String? = null,
        placeName: String? = null,
        cameraModel: String? = null,
        peopleNames: Collection<String> = emptyList()
    ) {
        val cleanUri = KnowledgeUri.forMedia(mediaUri)
        if (cleanUri.isBlank()) return

        val now = System.currentTimeMillis()
        val parsedDate = TemporalQueryParser.parseExifOrEpochDate(exifDateString, dateTakenMillis)
        val effectiveTs = if (dateTakenMillis > 0L) {
            dateTakenMillis
        } else {
            parsedDate?.atStartOfDay(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0L
        }

        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                // Exact-ID Photo hub (never fuzzy-matched)
                upsertEntityTx(
                    db = db,
                    entity = GraphEntity(
                        id = cleanUri,
                        kind = GraphNodeKind.PHOTO,
                        label = displayName.ifBlank { KnowledgeUri.displayLabel(cleanUri) },
                        normalizedKey = cleanUri,
                        sourceUri = cleanUri,
                        timestampMillis = effectiveTs,
                        updatedAt = now
                    )
                )

                // Replace prior EXIF/face dimension edges so edited dates, geotags, or untagged people don't leave stale links
                db.delete(
                    TABLE_RELATIONS,
                    "source_id = ? AND relation_type IN (?, ?, ?, ?)",
                    arrayOf(
                        cleanUri,
                        GraphRelationType.TAKEN_ON.wire,
                        GraphRelationType.TAKEN_AT.wire,
                        GraphRelationType.CAPTURED_WITH.wire,
                        GraphRelationType.FEATURES_PERSON.wire
                    )
                )

                val dimensionIds = ArrayList<Pair<String, GraphRelationType>>()

                // Exact-ID Date hub (YYYY-MM-DD, never fuzzy-matched)
                if (parsedDate != null) {
                    val dateId = dateNodeId(parsedDate)
                    upsertEntityTx(
                        db,
                        GraphEntity(
                            id = dateId,
                            kind = GraphNodeKind.DATE,
                            label = parsedDate.toString(),
                            normalizedKey = parsedDate.toString(),
                            timestampMillis = parsedDate.atStartOfDay(java.time.ZoneId.systemDefault())
                                .toInstant().toEpochMilli(),
                            updatedAt = now
                        )
                    )
                    upsertRelationTx(db, cleanUri, dateId, GraphRelationType.TAKEN_ON, 1f, "Taken on $parsedDate", now)
                    dimensionIds.add(dateId to GraphRelationType.TAKEN_ON)
                }

                // Canonicalized Location hub
                if (!placeName.isNullOrBlank()) {
                    val locId = resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.LOCATION,
                        rawLabel = placeName,
                        timestampMillis = effectiveTs,
                        now = now
                    )
                    upsertRelationTx(db, cleanUri, locId, GraphRelationType.TAKEN_AT, 1f, "Taken at $placeName", now)
                    dimensionIds.add(locId to GraphRelationType.TAKEN_AT)
                }

                // Canonicalized Camera hub
                if (!cameraModel.isNullOrBlank()) {
                    val camId = resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.CAMERA,
                        rawLabel = cameraModel,
                        timestampMillis = effectiveTs,
                        now = now
                    )
                    upsertRelationTx(db, cleanUri, camId, GraphRelationType.CAPTURED_WITH, 1f, "Captured with $cameraModel", now)
                    dimensionIds.add(camId to GraphRelationType.CAPTURED_WITH)
                }

                // Recognized Person hubs (from FaceIdentityStore)
                for (person in peopleNames) {
                    val trimmed = person.trim()
                    if (trimmed.isEmpty()) continue
                    val personId = resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.PERSON,
                        rawLabel = trimmed,
                        timestampMillis = effectiveTs,
                        now = now
                    )
                    upsertRelationTx(db, cleanUri, personId, GraphRelationType.FEATURES_PERSON, 1f, "Features $trimmed", now)
                    dimensionIds.add(personId to GraphRelationType.FEATURES_PERSON)
                }

                // Only link high-signal Person <-> Location pairs (skip Date/Camera CO_OCCURS hairballs)
                val personDims = dimensionIds.filter { it.second == GraphRelationType.FEATURES_PERSON }
                val locationDims = dimensionIds.filter { it.second == GraphRelationType.TAKEN_AT }
                for (p in personDims) {
                    for (loc in locationDims) {
                        if (p.first != loc.first) {
                            upsertRelationTx(db, p.first, loc.first, GraphRelationType.TAKEN_AT, 0.75f, "Photographed together", now)
                        }
                    }
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }

    /**
     * Phase 2 (VLM / AI Vision Path): Link extracted visual concepts, tags, or scene labels
     * to an existing Photo hub via `APPEARS_IN` edges without scanning unrelated photos.
     */
    fun linkVisualEntitiesToPhoto(
        mediaUri: String,
        concepts: Collection<String>,
        summaryDescription: String? = null
    ) {
        val cleanUri = KnowledgeUri.forMedia(mediaUri)
        if (cleanUri.isBlank() || concepts.isEmpty()) return
        val now = System.currentTimeMillis()

        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                if (!summaryDescription.isNullOrBlank()) {
                    val cv = ContentValues().apply {
                        put("description", summaryDescription.take(600))
                        put("updated_at", now)
                    }
                    db.update(TABLE_ENTITIES, cv, "id = ?", arrayOf(cleanUri))
                }
                for (rawConcept in concepts) {
                    val clean = rawConcept.trim()
                    if (clean.length < 2) continue
                    val conceptId = resolveOrCreateEntityTx(
                        db = db,
                        kind = GraphNodeKind.CONCEPT,
                        rawLabel = clean,
                        timestampMillis = 0L,
                        now = now
                    )
                    upsertRelationTx(
                        db = db,
                        sourceId = conceptId,
                        targetId = cleanUri,
                        type = GraphRelationType.APPEARS_IN,
                        weight = 0.85f,
                        description = "",
                        now = now
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }

    /**
     * Ingests a Markdown note, daily note, or web clip as a `NOTE` / `WEB_CLIP` / `FILE` hub,
     * links explicit `ParsedLink` references, and automatically links any mentioned date
     * (ported from `paulvisciano/knowledge-graph`'s `link_note_to_date`).
     */
    fun upsertDocumentGraph(
        documentUri: String,
        title: String,
        bodyText: String,
        parsedLinks: List<ParsedLink>,
        lastModifiedMillis: Long = System.currentTimeMillis()
    ) {
        val cleanUri = documentUri.trim()
        if (cleanUri.isBlank()) return
        val now = System.currentTimeMillis()
        val nodeKind = when (KnowledgeUri.kindOf(cleanUri)) {
            KnowledgeKind.NOTE -> GraphNodeKind.NOTE
            KnowledgeKind.WEB -> GraphNodeKind.WEB_CLIP
            KnowledgeKind.FILE -> GraphNodeKind.FILE
            KnowledgeKind.MEDIA -> GraphNodeKind.PHOTO
        }

        val mentionedDate = TemporalQueryParser.scanSingleDate(title)
            ?: TemporalQueryParser.scanSingleDate(bodyText)
            ?: TemporalQueryParser.parseExifOrEpochDate(epochMillis = lastModifiedMillis)

        val effectiveTs = if (mentionedDate != null) {
            mentionedDate.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        } else {
            lastModifiedMillis
        }

        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                upsertEntityTx(
                    db,
                    GraphEntity(
                        id = cleanUri,
                        kind = nodeKind,
                        label = title.ifBlank { KnowledgeUri.displayLabel(cleanUri) },
                        normalizedKey = normalizeForMatching(title.ifBlank { KnowledgeUri.displayLabel(cleanUri) }),
                        description = bodyText.take(400),
                        sourceUri = cleanUri,
                        timestampMillis = effectiveTs,
                        updatedAt = now
                    )
                )

                // Replace outgoing document-derived edges cleanly
                db.delete(
                    TABLE_RELATIONS,
                    "source_id = ? AND relation_type IN (?, ?, ?, ?)",
                    arrayOf(
                        cleanUri,
                        GraphRelationType.WIKILINK.wire,
                        GraphRelationType.MEDIA_EMBED.wire,
                        GraphRelationType.TAGGED_WITH.wire,
                        GraphRelationType.MENTIONS_DATE.wire
                    )
                )

                if (mentionedDate != null) {
                    val dateId = dateNodeId(mentionedDate)
                    upsertEntityTx(
                        db,
                        GraphEntity(
                            id = dateId,
                            kind = GraphNodeKind.DATE,
                            label = mentionedDate.toString(),
                            normalizedKey = mentionedDate.toString(),
                            timestampMillis = effectiveTs,
                            updatedAt = now
                        )
                    )
                    upsertRelationTx(db, cleanUri, dateId, GraphRelationType.MENTIONS_DATE, 1f, "Mentions $mentionedDate", now)
                }

                for (link in parsedLinks) {
                    when (link.linkType) {
                        KnowledgeLinkType.TAG -> {
                            val tagId = resolveOrCreateEntityTx(db, GraphNodeKind.TAG, link.targetLabel.removePrefix("#"), 0L, now)
                            upsertRelationTx(db, cleanUri, tagId, GraphRelationType.TAGGED_WITH, 0.8f, "", now)
                        }
                        KnowledgeLinkType.MEDIA_EMBED -> {
                            upsertRelationTx(db, cleanUri, link.targetUri, GraphRelationType.MEDIA_EMBED, 1f, link.targetLabel, now)
                        }
                        KnowledgeLinkType.WIKILINK -> {
                            // Resolve wikilink to an existing NOTE entity by normalized title if present
                            val resolvedTarget = findNoteByNormalizedTitleTx(db, link.targetLabel) ?: link.targetUri
                            if (resolvedTarget == link.targetUri) {
                                upsertEntityTx(
                                    db,
                                    GraphEntity(
                                        id = link.targetUri,
                                        kind = GraphNodeKind.CONCEPT,
                                        label = link.targetLabel,
                                        normalizedKey = normalizeForMatching(link.targetLabel),
                                        updatedAt = now
                                    )
                                )
                            }
                            upsertRelationTx(db, cleanUri, resolvedTarget, GraphRelationType.WIKILINK, 1f, link.targetLabel, now)
                        }
                        KnowledgeLinkType.FILE_LINK, KnowledgeLinkType.WEB_CLIP -> {
                            upsertRelationTx(db, cleanUri, link.targetUri, GraphRelationType.WIKILINK, 0.9f, link.targetLabel, now)
                        }
                    }
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }

    /**
     * Removes a deleted photo/note/file entity and all incident edges, plus cleans up
     * any non-hub dimension/concept entities left with zero edges (orphan prevention).
     */
    fun deleteSourcesAndPruneOrphans(sourceUris: Collection<String>) {
        if (sourceUris.isEmpty()) return
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (uri in sourceUris) {
                    if (uri.isBlank()) continue
                    db.delete(TABLE_RELATIONS, "source_id = ? OR target_id = ?", arrayOf(uri, uri))
                    db.delete(TABLE_ENTITIES, "id = ? OR source_uri = ?", arrayOf(uri, uri))
                }
                // Prune orphaned non-content entities with zero remaining relations
                db.execSQL(
                    """
                    DELETE FROM $TABLE_ENTITIES
                    WHERE kind IN ('date', 'location', 'camera', 'concept', 'tag')
                      AND id NOT IN (SELECT source_id FROM $TABLE_RELATIONS)
                      AND id NOT IN (SELECT target_id FROM $TABLE_RELATIONS)
                    """.trimIndent()
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
    }

    /**
     * Bounded BFS traversal (1-hop or 2-hop) starting from [seedIds], used by:
     * - `VaultGroundedQaEngine` to expand vector/lexical hits with linked photos, notes, people, and places.
     * - `ConstellationScreen` to expand a focused node's neighborhood in 3D space.
     */
    fun getNeighborhood(
        seedIds: Collection<String>,
        maxDepth: Int = Int.MAX_VALUE,
        maxNodes: Int = Int.MAX_VALUE
    ): List<GraphNeighborHit> {
        if (seedIds.isEmpty() || maxDepth <= 0 || maxNodes <= 0) return emptyList()
        val visited = HashSet<String>(seedIds)
        var frontier = seedIds.filter { it.isNotBlank() }.distinct()
        val results = ArrayList<GraphNeighborHit>()

        return runCatching {
            val db = readableDatabase
            for (depth in 1..maxDepth.coerceAtLeast(1)) {
                if (frontier.isEmpty() || results.size >= maxNodes) break
                val nextFrontier = ArrayList<String>()

                for (nodeId in frontier) {
                    if (results.size >= maxNodes) break
                    val edges = queryIncidentRelations(db, nodeId)
                    for (edge in edges) {
                        val neighborId = if (edge.sourceId == nodeId) edge.targetId else edge.sourceId
                        if (!visited.add(neighborId)) continue
                        val entity = getEntityByIdTx(db, neighborId) ?: continue
                        results.add(GraphNeighborHit(entity = entity, relation = edge, hopDepth = depth))
                        nextFrontier.add(neighborId)
                        if (results.size >= maxNodes) break
                    }
                }
                frontier = nextFrontier
            }
            results
        }.getOrDefault(emptyList())
    }

    /**
     * Structured temporal graph lookup: returns all `PHOTO` and `NOTE` entities linked
     * to `DATE` hubs inside [range] (or whose own timestamp falls inside [range]).
     */
    fun getContentEntitiesInDateRange(
        range: TemporalDateRange,
        limit: Int = Int.MAX_VALUE
    ): List<GraphEntity> {
        val startMs = range.startEpochMillis()
        val endMs = range.endEpochMillisExclusive()
        return runCatching {
            val db = readableDatabase
            val sql = """
                SELECT DISTINCT e.id, e.kind, e.label, e.normalized_key, e.description, e.source_uri, e.timestamp_millis, e.updated_at
                FROM $TABLE_ENTITIES e
                WHERE e.kind IN ('photo', 'note', 'web_clip', 'file')
                  AND (
                    (e.timestamp_millis >= ? AND e.timestamp_millis < ?)
                    OR e.id IN (
                        SELECT r.source_id FROM $TABLE_RELATIONS r
                        JOIN $TABLE_ENTITIES d ON d.id = r.target_id
                        WHERE d.kind = 'date' AND d.label >= ? AND d.label <= ?
                    )
                  )
                ORDER BY e.timestamp_millis DESC
                LIMIT ?
            """.trimIndent()
            val out = ArrayList<GraphEntity>()
            db.rawQuery(
                sql,
                arrayOf(
                    startMs.toString(),
                    endMs.toString(),
                    range.startDate.toString(),
                    range.endDate.toString(),
                    limit.coerceAtLeast(1).toString()
                )
            ).use { c ->
                while (c.moveToNext()) out.add(readEntity(c))
            }
            out
        }.getOrDefault(emptyList())
    }

    /**
     * Resolves a human-readable entity name, URI, or alias (e.g. "Kolkata", "Jui",
     * "2026-06-27", or a raw `content://` / `note://` URI) to matching [GraphEntity] rows.
     */
    fun findEntitiesByQuery(query: String, limit: Int = 200): List<GraphEntity> {
        val raw = query.trim()
        if (raw.isEmpty()) return emptyList()
        val norm = normalizeForMatching(raw)
        val out = LinkedHashMap<String, GraphEntity>()
        return runCatching {
            val db = readableDatabase
            // 1. Exact ID match
            db.rawQuery(
                "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at FROM $TABLE_ENTITIES WHERE id = ? LIMIT 1",
                arrayOf(raw)
            ).use { c ->
                while (c.moveToNext()) {
                    val e = readEntity(c)
                    out.putIfAbsent(e.id, e)
                }
            }
            // 2. Exact normalized_key or case-insensitive label match
            if (norm.isNotEmpty() && out.size < limit) {
                db.rawQuery(
                    "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at FROM $TABLE_ENTITIES WHERE normalized_key = ? OR LOWER(label) = ? LIMIT ?",
                    arrayOf(norm, raw.lowercase(Locale.ROOT), limit.toString())
                ).use { c ->
                    while (c.moveToNext() && out.size < limit) {
                        val e = readEntity(c)
                        out.putIfAbsent(e.id, e)
                    }
                }
            }
            // 3. Substring / prefix match on normalized_key or label
            if (norm.length >= 2 && out.size < limit) {
                val pattern = "%$norm%"
                db.rawQuery(
                    "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at FROM $TABLE_ENTITIES WHERE normalized_key LIKE ? OR LOWER(label) LIKE ? ORDER BY timestamp_millis DESC LIMIT ?",
                    arrayOf(pattern, "%${raw.lowercase(Locale.ROOT)}%", limit.toString())
                ).use { c ->
                    while (c.moveToNext() && out.size < limit) {
                        val e = readEntity(c)
                        out.putIfAbsent(e.id, e)
                    }
                }
            }
            out.values.toList()
        }.getOrDefault(emptyList())
    }

    /**
     * Persists structured LLM-extracted triples while preserving exact subject/object
     * [GraphNodeKind] types, typed [GraphRelationType] edges, descriptions, and provenance
     * links back to [sourceUri].
     */
    fun upsertExtractedTriples(
        sourceUri: String,
        triples: Collection<ExtractedTriple>
    ): Int {
        val cleanSource = sourceUri.trim()
        if (cleanSource.isBlank() || triples.isEmpty()) return 0
        val now = System.currentTimeMillis()
        var inserted = 0

        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (t in triples) {
                    val subjId = resolveTypedTripleNodeTx(db, t.subject, t.subjectKind, now) ?: continue
                    val objId = resolveTypedTripleNodeTx(db, t.obj, t.objectKind, now) ?: continue
                    if (subjId == objId) continue

                    // Preserve the exact extracted typed relation between subject and object
                    upsertRelationTx(
                        db = db,
                        sourceId = subjId,
                        targetId = objId,
                        type = t.relation,
                        weight = 0.9f,
                        description = t.description,
                        now = now
                    )
                    // Link both entities back to the source photo/note hub for provenance
                    upsertRelationTx(db, subjId, cleanSource, GraphRelationType.APPEARS_IN, 0.8f, "", now)
                    upsertRelationTx(db, objId, cleanSource, GraphRelationType.APPEARS_IN, 0.8f, "", now)
                    inserted++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (inserted > 0) KnowledgeGraphEvents.notifyChanged()
        return inserted
    }


    /**
     * Atomically merges duplicate entity IDs (`aliasId -> canonicalId`), re-pointing all
     * incident relations to the canonical node, dropping self-loops, and removing the alias.
     */
    fun mergeEntities(aliasToCanonicalId: Map<String, String>): Int {
        if (aliasToCanonicalId.isEmpty()) return 0
        var merged = 0
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for ((aliasId, canonicalId) in aliasToCanonicalId) {
                    if (aliasId.isBlank() || canonicalId.isBlank() || aliasId == canonicalId) continue
                    // Re-point outgoing relations (ignore PK collisions)
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO $TABLE_RELATIONS (source_id, target_id, relation_type, weight, description, updated_at)
                        SELECT ?, target_id, relation_type, weight, description, updated_at
                        FROM $TABLE_RELATIONS
                        WHERE source_id = ? AND target_id != ?
                        """.trimIndent(),
                        arrayOf(canonicalId, aliasId, canonicalId)
                    )
                    // Re-point incoming relations (ignore PK collisions)
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO $TABLE_RELATIONS (source_id, target_id, relation_type, weight, description, updated_at)
                        SELECT source_id, ?, relation_type, weight, description, updated_at
                        FROM $TABLE_RELATIONS
                        WHERE target_id = ? AND source_id != ?
                        """.trimIndent(),
                        arrayOf(canonicalId, aliasId, canonicalId)
                    )
                    db.delete(TABLE_RELATIONS, "source_id = ? OR target_id = ?", arrayOf(aliasId, aliasId))
                    val deleted = db.delete(TABLE_ENTITIES, "id = ?", arrayOf(aliasId))
                    if (deleted > 0) merged++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (merged > 0) KnowledgeGraphEvents.notifyChanged()
        return merged
    }

    /**
     * Replaces outgoing/undirected `SIMILAR_TO` edges for a single [sourceUri] with its
     * top-k embedding-similar documents. Only links to documents that already exist in `kg_entities`.
     */
    fun replaceDocumentSimilarityLinks(
        sourceUri: String,
        targets: List<Pair<String, Float>>
    ): Int {
        val cleanSource = sourceUri.trim()
        if (cleanSource.isBlank()) return 0
        val now = System.currentTimeMillis()
        var inserted = 0
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                if (getEntityByIdTx(db, cleanSource) == null) {
                    db.setTransactionSuccessful()
                    return@runCatching
                }
                db.delete(
                    TABLE_RELATIONS,
                    "(source_id = ? OR target_id = ?) AND relation_type = ?",
                    arrayOf(cleanSource, cleanSource, GraphRelationType.SIMILAR_TO.wire)
                )
                for ((rawTarget, sim) in targets) {
                    val cleanTarget = rawTarget.trim()
                    if (cleanTarget.isBlank() || cleanTarget == cleanSource) continue
                    if (getEntityByIdTx(db, cleanTarget) == null) continue
                    val (a, b) = if (cleanSource < cleanTarget) cleanSource to cleanTarget else cleanTarget to cleanSource
                    val pct = (sim * 100f).toInt().coerceIn(1, 100)
                    upsertRelationTx(
                        db = db,
                        sourceId = a,
                        targetId = b,
                        type = GraphRelationType.SIMILAR_TO,
                        weight = sim.coerceIn(0.1f, 1.0f),
                        description = "$pct% semantic match",
                        now = now
                    )
                    inserted++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (inserted > 0) KnowledgeGraphEvents.notifyChanged()
        return inserted
    }

    /**
     * Batch-replaces all `SIMILAR_TO` document edges across the graph from precomputed
     * embedding cosine pairs `(uriA, uriB, similarity)`. Skips any URI not present in `kg_entities`.
     */
    fun replaceAllDocumentSimilarityLinks(
        edges: List<Triple<String, String, Float>>
    ): Int {
        val now = System.currentTimeMillis()
        var inserted = 0
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.delete(
                    TABLE_RELATIONS,
                    "relation_type = ?",
                    arrayOf(GraphRelationType.SIMILAR_TO.wire)
                )
                val existingIds = HashSet<String>()
                db.rawQuery("SELECT id FROM $TABLE_ENTITIES", null).use { c ->
                    while (c.moveToNext()) {
                        existingIds.add(c.getString(0))
                    }
                }
                val stmt = db.compileStatement(
                    """
                    INSERT INTO $TABLE_RELATIONS (source_id, target_id, relation_type, weight, description, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(source_id, target_id, relation_type) DO UPDATE SET
                        weight = MAX(weight, excluded.weight),
                        description = CASE WHEN excluded.description != '' THEN excluded.description ELSE description END,
                        updated_at = excluded.updated_at
                    """.trimIndent()
                )
                try {
                    val relWire = GraphRelationType.SIMILAR_TO.wire
                    for ((rawA, rawB, sim) in edges) {
                        val aTrim = rawA.trim()
                        val bTrim = rawB.trim()
                        if (aTrim.isBlank() || bTrim.isBlank() || aTrim == bTrim) continue
                        if (aTrim !in existingIds || bTrim !in existingIds) continue
                        val (a, b) = if (aTrim < bTrim) aTrim to bTrim else bTrim to aTrim
                        val pct = (sim * 100f).toInt().coerceIn(1, 100)
                        stmt.clearBindings()
                        stmt.bindString(1, a)
                        stmt.bindString(2, b)
                        stmt.bindString(3, relWire)
                        stmt.bindDouble(4, sim.coerceIn(0.1f, 1.0f).toDouble())
                        stmt.bindString(5, "$pct% semantic match")
                        stmt.bindLong(6, now)
                        stmt.executeInsert()
                        inserted++
                    }
                } finally {
                    stmt.close()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeGraphEvents.notifyChanged()
        return inserted
    }

    /**
     * Persists a manually authored edge between two existing entities in the graph.
     */
    fun upsertManualRelation(
        sourceId: String,
        targetId: String,
        relationType: GraphRelationType = GraphRelationType.RELATES_TO,
        description: String = "Manual link"
    ): Boolean {
        val cleanSrc = sourceId.trim()
        val cleanDst = targetId.trim()
        if (cleanSrc.isBlank() || cleanDst.isBlank() || cleanSrc == cleanDst) return false
        val now = System.currentTimeMillis()
        var ok = false
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                if (getEntityByIdTx(db, cleanSrc) != null && getEntityByIdTx(db, cleanDst) != null) {
                    upsertRelationTx(db, cleanSrc, cleanDst, relationType, 1.0f, description, now)
                    ok = true
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (ok) KnowledgeGraphEvents.notifyChanged()
        return ok
    }

    /** Synthesizes or updates an episodic `EVENT` node and links its constituent items via `PART_OF`. */
    fun upsertEventEntityWithMembers(
        eventId: String,
        label: String,
        description: String,
        timestampMillis: Long,
        memberIds: List<String>,
        locationId: String? = null,
        personIds: List<String> = emptyList()
    ): Boolean {
        if (eventId.isBlank() || label.isBlank() || memberIds.isEmpty()) return false
        val now = System.currentTimeMillis()
        var ok = false
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                upsertEntityTx(
                    db = db,
                    entity = GraphEntity(
                        id = eventId,
                        kind = GraphNodeKind.EVENT,
                        label = label.trim(),
                        normalizedKey = normalizeForMatching(label),
                        description = description.trim(),
                        sourceUri = eventId,
                        timestampMillis = timestampMillis,
                        updatedAt = now
                    )
                )
                for (memberId in memberIds) {
                    if (memberId.isNotBlank() && memberId != eventId) {
                        upsertRelationTx(db, memberId, eventId, GraphRelationType.PART_OF, 0.95f, description, now)
                    }
                }
                if (!locationId.isNullOrBlank() && locationId != eventId) {
                    upsertRelationTx(db, eventId, locationId, GraphRelationType.TAKEN_AT, 0.9f, label, now)
                }
                for (pid in personIds) {
                    if (pid.isNotBlank() && pid != eventId) {
                        upsertRelationTx(db, eventId, pid, GraphRelationType.FEATURES_PERSON, 0.9f, label, now)
                    }
                }
                db.setTransactionSuccessful()
                ok = true
            } finally {
                db.endTransaction()
            }
        }
        if (ok) KnowledgeGraphEvents.notifyChanged()
        return ok
    }

    /** Inserts or updates AI/semantic suggested links, skipping dismissed pairs. */
    fun upsertSuggestedLinks(links: List<SuggestedGraphLink>): Int {
        if (links.isEmpty()) return 0
        var saved = 0
        runCatching {
            val db = writableDatabase
            ensureIntelligentLinkTables(db)
            val dismissed = getDismissedPairKeysTx(db)
            db.beginTransaction()
            try {
                for (link in links) {
                    val s = link.sourceId.trim()
                    val t = link.targetId.trim()
                    if (s.isBlank() || t.isBlank() || s == t) continue
                    if (canonicalPairKey(s, t) in dismissed) continue
                    val cv = ContentValues().apply {
                        put("source_id", s)
                        put("target_id", t)
                        put("relation_type", link.relationType.wire)
                        put("confidence", link.confidence.toDouble())
                        put("reason", link.reason.trim().take(200))
                        put("method", link.method)
                        put("created_at", link.createdAt)
                    }
                    db.insertWithOnConflict(TABLE_SUGGESTED_LINKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    saved++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        return saved
    }

    /** Returns pending suggested links ordered by highest confidence. */
    fun getPendingSuggestedLinks(limit: Int = Int.MAX_VALUE): List<SuggestedGraphLink> = runCatching {
        val db = readableDatabase
        val out = ArrayList<SuggestedGraphLink>()
        db.rawQuery(
            """
            SELECT s.source_id, s.target_id, s.relation_type, s.confidence, s.reason, s.method, s.created_at
            FROM $TABLE_SUGGESTED_LINKS s
            INNER JOIN $TABLE_ENTITIES e1 ON e1.id = s.source_id
            INNER JOIN $TABLE_ENTITIES e2 ON e2.id = s.target_id
            ORDER BY s.confidence DESC, s.created_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    SuggestedGraphLink(
                        sourceId = c.getString(0),
                        targetId = c.getString(1),
                        relationType = GraphRelationType.fromWire(c.getString(2)),
                        confidence = c.getFloat(3),
                        reason = c.getString(4) ?: "",
                        method = c.getString(5) ?: "embedding_bridge",
                        createdAt = c.getLong(6)
                    )
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    /** Returns all canonical unordered pair keys the user previously dismissed. */
    fun getDismissedPairKeys(): Set<String> = runCatching {
        getDismissedPairKeysTx(readableDatabase)
    }.getOrDefault(emptySet())

    private fun getDismissedPairKeysTx(db: SQLiteDatabase): Set<String> {
        val out = HashSet<String>()
        runCatching {
            db.rawQuery("SELECT pair_key FROM $TABLE_DISMISSED_LINKS", null).use { c ->
                while (c.moveToNext()) out.add(c.getString(0))
            }
        }
        return out
    }

    /** Promotes a suggested link into a permanent, verified relation in `kg_relations`. */
    fun acceptSuggestedLink(
        sourceId: String,
        targetId: String,
        overrideType: GraphRelationType? = null,
        overrideReason: String? = null
    ): Boolean {
        val cleanSrc = sourceId.trim()
        val cleanDst = targetId.trim()
        if (cleanSrc.isBlank() || cleanDst.isBlank() || cleanSrc == cleanDst) return false
        val now = System.currentTimeMillis()
        var ok = false
        runCatching {
            val db = writableDatabase
            ensureIntelligentLinkTables(db)
            db.beginTransaction()
            try {
                var relType = overrideType ?: GraphRelationType.RELATES_TO
                var reason = overrideReason?.trim().orEmpty()
                db.rawQuery(
                    "SELECT relation_type, reason FROM $TABLE_SUGGESTED_LINKS WHERE source_id = ? AND target_id = ? LIMIT 1",
                    arrayOf(cleanSrc, cleanDst)
                ).use { c ->
                    if (c.moveToFirst()) {
                        if (overrideType == null) relType = GraphRelationType.fromWire(c.getString(0))
                        if (reason.isBlank()) reason = c.getString(1) ?: ""
                    }
                }
                if (getEntityByIdTx(db, cleanSrc) != null && getEntityByIdTx(db, cleanDst) != null) {
                    upsertRelationTx(db, cleanSrc, cleanDst, relType, 1.0f, reason, now)
                    db.delete(
                        TABLE_SUGGESTED_LINKS,
                        "(source_id = ? AND target_id = ?) OR (source_id = ? AND target_id = ?)",
                        arrayOf(cleanSrc, cleanDst, cleanDst, cleanSrc)
                    )
                    ok = true
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (ok) KnowledgeGraphEvents.notifyChanged()
        return ok
    }

    /** Dismisses a suggested link and permanently suppresses that entity pair from future suggestions. */
    fun dismissSuggestedLink(sourceId: String, targetId: String): Boolean {
        val cleanSrc = sourceId.trim()
        val cleanDst = targetId.trim()
        if (cleanSrc.isBlank() || cleanDst.isBlank()) return false
        var ok = false
        runCatching {
            val db = writableDatabase
            ensureIntelligentLinkTables(db)
            db.beginTransaction()
            try {
                val cv = ContentValues().apply {
                    put("pair_key", canonicalPairKey(cleanSrc, cleanDst))
                    put("dismissed_at", System.currentTimeMillis())
                }
                db.insertWithOnConflict(TABLE_DISMISSED_LINKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                db.delete(
                    TABLE_SUGGESTED_LINKS,
                    "(source_id = ? AND target_id = ?) OR (source_id = ? AND target_id = ?)",
                    arrayOf(cleanSrc, cleanDst, cleanDst, cleanSrc)
                )
                db.setTransactionSuccessful()
                ok = true
            } finally {
                db.endTransaction()
            }
        }
        return ok
    }

    /** Persists a user-dragged node position for a specific graph layout board. */
    fun savePinnedPosition(entityId: String, layoutKey: String, x: Float, y: Float) {
        if (entityId.isBlank() || layoutKey.isBlank()) return
        runCatching {
            val db = writableDatabase
            ensurePinnedPositionsTable(db)
            val cv = ContentValues().apply {
                put("entity_id", entityId)
                put("layout_key", layoutKey)
                put("x", x.toDouble())
                put("y", y.toDouble())
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict(TABLE_PINNED_POSITIONS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** Loads all user-pinned node coordinates for [layoutKey]. */
    fun loadPinnedPositions(layoutKey: String): Map<String, Pair<Float, Float>> {
        if (layoutKey.isBlank()) return emptyMap()
        val out = HashMap<String, Pair<Float, Float>>()
        runCatching {
            val db = readableDatabase
            db.rawQuery(
                "SELECT entity_id, x, y FROM $TABLE_PINNED_POSITIONS WHERE layout_key = ?",
                arrayOf(layoutKey)
            ).use { c ->
                while (c.moveToNext()) {
                    out[c.getString(0)] = c.getDouble(1).toFloat() to c.getDouble(2).toFloat()
                }
            }
        }
        return out
    }

    fun unpinPosition(entityId: String, layoutKey: String) {
        if (entityId.isBlank() || layoutKey.isBlank()) return
        runCatching {
            writableDatabase.delete(
                TABLE_PINNED_POSITIONS,
                "entity_id = ? AND layout_key = ?",
                arrayOf(entityId, layoutKey)
            )
        }
    }

    fun clearPinnedPositions(layoutKey: String) {
        if (layoutKey.isBlank()) return
        runCatching {
            writableDatabase.delete(
                TABLE_PINNED_POSITIONS,
                "layout_key = ?",
                arrayOf(layoutKey)
            )
        }
    }

    fun clearAll() {
        runCatching {
            val db = writableDatabase
            ensurePinnedPositionsTable(db)
            ensureIntelligentLinkTables(db)
            db.beginTransaction()
            try {
                db.delete(TABLE_RELATIONS, null, null)
                db.delete(TABLE_ENTITIES, null, null)
                db.delete(TABLE_PINNED_POSITIONS, null, null)
                db.delete(TABLE_SUGGESTED_LINKS, null, null)
                db.delete(TABLE_DISMISSED_LINKS, null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            KnowledgeGraphExtractor.clearEnrichedHistory(appContext)
            KnowledgeGraphEvents.notifyChanged()
        }
    }

    private fun resolveTypedTripleNodeTx(
        db: SQLiteDatabase,
        rawLabel: String,
        kind: GraphNodeKind,
        now: Long
    ): String? {
        val trimmed = rawLabel.trim()
        if (trimmed.length < 2) return null
        if (kind == GraphNodeKind.DATE) {
            val parsed = TemporalQueryParser.scanSingleDate(trimmed)
            if (parsed != null) {
                val dateId = dateNodeId(parsed)
                upsertEntityTx(
                    db,
                    GraphEntity(
                        id = dateId,
                        kind = GraphNodeKind.DATE,
                        label = parsed.toString(),
                        normalizedKey = parsed.toString(),
                        timestampMillis = parsed.atStartOfDay(java.time.ZoneId.systemDefault())
                            .toInstant().toEpochMilli(),
                        updatedAt = now
                    )
                )
                return dateId
            }
        }
        return resolveOrCreateEntityTx(
            db = db,
            kind = kind,
            rawLabel = trimmed,
            timestampMillis = 0L,
            now = now
        )
    }

    /**
     * Atomically merges [duplicateId] into [canonicalId], rewiring all incident
     * relations without creating self-loops and deleting the duplicate entity.
     */
    fun mergeEntities(duplicateId: String, canonicalId: String): Boolean {
        val dup = duplicateId.trim()
        val canon = canonicalId.trim()
        if (dup.isBlank() || canon.isBlank() || dup == canon) return false
        var merged = false
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                val dupEntity = getEntityByIdTx(db, dup)
                val canonEntity = getEntityByIdTx(db, canon)
                if (dupEntity != null && canonEntity != null) {
                    val incident = queryIncidentRelations(db, dup)
                    for (rel in incident) {
                        val newSource = if (rel.sourceId == dup) canon else rel.sourceId
                        val newTarget = if (rel.targetId == dup) canon else rel.targetId
                        if (newSource != newTarget) {
                            upsertRelationTx(
                                db = db,
                                sourceId = newSource,
                                targetId = newTarget,
                                type = rel.relationType,
                                weight = rel.weight,
                                description = rel.description,
                                now = rel.updatedAt
                            )
                        }
                    }
                    db.delete(TABLE_RELATIONS, "source_id = ? OR target_id = ?", arrayOf(dup, dup))
                    db.delete(TABLE_ENTITIES, "id = ?", arrayOf(dup))
                    merged = true
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (merged) KnowledgeGraphEvents.notifyChanged()
        return merged
    }

    fun getGraphStats(): KnowledgeGraphStats = runCatching {
        val db = readableDatabase
        val counts = LinkedHashMap<GraphNodeKind, Int>()
        var totalEntities = 0
        db.rawQuery("SELECT kind, COUNT(*) FROM $TABLE_ENTITIES GROUP BY kind", null).use { c ->
            while (c.moveToNext()) {
                val kind = GraphNodeKind.fromWire(c.getString(0))
                val cnt = c.getInt(1)
                counts[kind] = cnt
                totalEntities += cnt
            }
        }
        var totalRelations = 0
        db.rawQuery("SELECT COUNT(*) FROM $TABLE_RELATIONS", null).use { c ->
            if (c.moveToFirst()) totalRelations = c.getInt(0)
        }
        KnowledgeGraphStats(
            totalEntities = totalEntities,
            totalRelations = totalRelations,
            countsByKind = counts
        )
    }.getOrDefault(KnowledgeGraphStats(0, 0, emptyMap()))

    fun getAllEntities(limit: Int = 0): List<GraphEntity> = runCatching {
        val out = ArrayList<GraphEntity>()
        val sql = if (limit > 0) {
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at FROM $TABLE_ENTITIES ORDER BY timestamp_millis DESC LIMIT ?"
        } else {
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at FROM $TABLE_ENTITIES ORDER BY timestamp_millis DESC"
        }
        val args = if (limit > 0) arrayOf(limit.toString()) else emptyArray()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(readEntity(c))
        }
        out
    }.getOrDefault(emptyList())

    fun getAllRelations(limit: Int = 0): List<GraphRelation> = runCatching {
        val out = ArrayList<GraphRelation>()
        val sql = if (limit > 0) {
            "SELECT source_id, target_id, relation_type, weight, description, updated_at FROM $TABLE_RELATIONS LIMIT ?"
        } else {
            "SELECT source_id, target_id, relation_type, weight, description, updated_at FROM $TABLE_RELATIONS"
        }
        val args = if (limit > 0) arrayOf(limit.toString()) else emptyArray()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(readRelation(c))
        }
        out
    }.getOrDefault(emptyList())

    private fun resolveOrCreateEntityTx(
        db: SQLiteDatabase,
        kind: GraphNodeKind,
        rawLabel: String,
        timestampMillis: Long,
        now: Long
    ): String {
        val cleanLabel = rawLabel.trim()
        val norm = normalizeForMatching(cleanLabel)

        // 1. Exact indexed match on (kind, normalized_key)
        db.rawQuery(
            "SELECT id FROM $TABLE_ENTITIES WHERE kind = ? AND normalized_key = ? LIMIT 1",
            arrayOf(kind.wire, norm)
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }

        // 2. Bounded fuzzy dedup ONLY for LOCATION/CONCEPT (never PHOTO/DATE/NOTE)
        if (kind == GraphNodeKind.LOCATION || kind == GraphNodeKind.CONCEPT) {
            val prefix = norm.take(4)
            if (prefix.length >= 3) {
                var bestId: String? = null
                var bestScore = 0.0
                db.rawQuery(
                    "SELECT id, normalized_key FROM $TABLE_ENTITIES WHERE kind = ? AND normalized_key LIKE ? LIMIT 50",
                    arrayOf(kind.wire, "$prefix%")
                ).use { c ->
                    while (c.moveToNext()) {
                        val candId = c.getString(0)
                        val candNorm = c.getString(1)
                        val sim = diceCoefficient(norm, candNorm)
                        if (sim >= 0.88 && sim > bestScore) {
                            bestScore = sim
                            bestId = candId
                        }
                    }
                }
                if (bestId != null) return bestId!!
            }
        }

        val newId = "${kind.wire}://$norm"
        upsertEntityTx(
            db,
            GraphEntity(
                id = newId,
                kind = kind,
                label = cleanLabel,
                normalizedKey = norm,
                timestampMillis = timestampMillis,
                updatedAt = now
            )
        )
        return newId
    }

    private fun findNoteByNormalizedTitleTx(db: SQLiteDatabase, rawTitle: String): String? {
        val norm = normalizeForMatching(rawTitle.removeSuffix(".md"))
        if (norm.isBlank()) return null
        db.rawQuery(
            "SELECT id FROM $TABLE_ENTITIES WHERE kind = ? AND normalized_key = ? LIMIT 1",
            arrayOf(GraphNodeKind.NOTE.wire, norm)
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    private fun upsertEntityTx(db: SQLiteDatabase, entity: GraphEntity) {
        val cv = ContentValues().apply {
            put("id", entity.id)
            put("kind", entity.kind.wire)
            put("label", entity.label)
            put("normalized_key", entity.normalizedKey)
            put("description", entity.description)
            put("source_uri", entity.sourceUri)
            put("timestamp_millis", entity.timestampMillis)
            put("updated_at", entity.updatedAt)
        }
        db.insertWithOnConflict(TABLE_ENTITIES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun upsertRelationTx(
        db: SQLiteDatabase,
        sourceId: String,
        targetId: String,
        type: GraphRelationType,
        weight: Float,
        description: String,
        now: Long
    ) {
        if (sourceId.isBlank() || targetId.isBlank() || sourceId == targetId) return
        val cv = ContentValues().apply {
            put("source_id", sourceId)
            put("target_id", targetId)
            put("relation_type", type.wire)
            put("weight", weight)
            put("description", description)
            put("updated_at", now)
        }
        db.insertWithOnConflict(TABLE_RELATIONS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun queryIncidentRelations(db: SQLiteDatabase, nodeId: String): List<GraphRelation> {
        val out = ArrayList<GraphRelation>()
        db.rawQuery(
            "SELECT source_id, target_id, relation_type, weight, description, updated_at FROM $TABLE_RELATIONS WHERE source_id = ? OR target_id = ? ORDER BY weight DESC, updated_at DESC LIMIT 64",
            arrayOf(nodeId, nodeId)
        ).use { c ->
            while (c.moveToNext()) out.add(readRelation(c))
        }
        return out
    }

    private fun getEntityByIdTx(db: SQLiteDatabase, id: String): GraphEntity? {
        db.rawQuery(
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at FROM $TABLE_ENTITIES WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { c ->
            return if (c.moveToFirst()) readEntity(c) else null
        }
    }

    private fun readEntity(c: android.database.Cursor) = GraphEntity(
        id = c.getString(0),
        kind = GraphNodeKind.fromWire(c.getString(1)),
        label = c.getString(2),
        normalizedKey = c.getString(3),
        description = c.getString(4),
        sourceUri = c.getString(5),
        timestampMillis = c.getLong(6),
        updatedAt = c.getLong(7)
    )

    private fun readRelation(c: android.database.Cursor) = GraphRelation(
        sourceId = c.getString(0),
        targetId = c.getString(1),
        relationType = GraphRelationType.fromWire(c.getString(2)),
        weight = c.getFloat(3),
        description = c.getString(4),
        updatedAt = c.getLong(5)
    )

    companion object {
        const val DB_NAME = "emre_knowledge_graph.db"
        private const val DB_VERSION = 1
        private const val TABLE_ENTITIES = "kg_entities"
        private const val TABLE_RELATIONS = "kg_relations"
        private const val TABLE_PINNED_POSITIONS = "kg_pinned_positions"

        private val ABBREVS = mapOf(
            "st" to "saint",
            "mt" to "mount",
            "ft" to "fort",
            "rd" to "road",
            "ave" to "avenue",
            "blvd" to "boulevard",
            "dr" to "drive",
            "ny" to "new york",
            "nyc" to "new york city",
            "sf" to "san francisco",
            "la" to "los angeles",
            "uk" to "united kingdom",
            "usa" to "united states"
        )

        private const val TABLE_SUGGESTED_LINKS = "kg_suggested_links"
        private const val TABLE_DISMISSED_LINKS = "kg_dismissed_links"

        fun canonicalPairKey(a: String, b: String): String {
            val ca = a.trim()
            val cb = b.trim()
            return if (ca <= cb) "$ca|$cb" else "$cb|$ca"
        }

        fun dateNodeId(date: LocalDate): String = "date://$date"

        fun normalizeForMatching(raw: String): String {
            val cleaned = raw.lowercase(Locale.ROOT)
                .replace(Regex("[.\\-,/]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.isEmpty()) return ""
            return cleaned.split(' ').joinToString(" ") { token -> ABBREVS[token] ?: token }
        }

        private fun diceCoefficient(a: String, b: String): Double {
            if (a == b) return 1.0
            if (a.length < 2 || b.length < 2) return 0.0
            val aBigrams = HashMap<String, Int>()
            for (i in 0 until a.length - 1) {
                val bg = a.substring(i, i + 2)
                aBigrams[bg] = (aBigrams[bg] ?: 0) + 1
            }
            var intersection = 0
            for (i in 0 until b.length - 1) {
                val bg = b.substring(i, i + 2)
                val count = aBigrams[bg] ?: 0
                if (count > 0) {
                    intersection++
                    aBigrams[bg] = count - 1
                }
            }
            val total = max(1, (a.length - 1) + (b.length - 1))
            return (2.0 * intersection) / total.toDouble()
        }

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
