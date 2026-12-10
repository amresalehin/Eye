package com.amresalehin.emregallery.knowledge

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Local-first WAL-mode SQLite persistence layer for Emre Gallery's evidence-grounded
 * multimodal knowledge graph.
 *
 * Stores:
 * - `kg_nodes`: Media, People, Places, Concepts, Episodes, Albums, and Personal Notes
 *   with Hebbian strength, multi-modal confidence, evidence count, and recall history.
 * - `kg_edges`: Typed, weighted associative edges between nodes.
 * - `kg_evidence`: Verifiable provenance spans (media URI, modality, verbatim quote, optional OCR bbox).
 * - `kg_claims`: Atomic factual propositions (`subject - predicate - object`) backed by `kg_evidence`.
 * - `kg_aliases`: Canonical entity resolution table mapping surface variants to canonical nodes.
 * - `kg_insights`: Consolidated longitudinal insights and user-authored reflections.
 * - `kg_evolution_log`: Chronological milestones recording how understanding evolved.
 * - `kg_ingested_media`: Incremental content hashes & extraction mode (`offline` / `multimodal`).
 * - `kg_extraction_failures`: Failed multimodal extraction items for retry and diagnostics.
 */
class KnowledgeGraphStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
            db.execSQL("PRAGMA temp_store = MEMORY")
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_NODES (
                id TEXT PRIMARY KEY,
                type TEXT NOT NULL,
                canonical_key TEXT NOT NULL,
                label TEXT NOT NULL,
                summary TEXT NOT NULL DEFAULT '',
                metadata_json TEXT NOT NULL DEFAULT '{}',
                strength REAL NOT NULL DEFAULT 1.0,
                confidence REAL NOT NULL DEFAULT 0.6,
                evidence_count INTEGER NOT NULL DEFAULT 1,
                access_count INTEGER NOT NULL DEFAULT 0,
                first_seen_millis INTEGER NOT NULL DEFAULT 0,
                last_seen_millis INTEGER NOT NULL DEFAULT 0,
                last_accessed_millis INTEGER NOT NULL DEFAULT 0,
                updated_at_millis INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_EDGES (
                source_id TEXT NOT NULL,
                target_id TEXT NOT NULL,
                relation_type TEXT NOT NULL,
                weight REAL NOT NULL DEFAULT 1.0,
                confidence REAL NOT NULL DEFAULT 0.6,
                evidence_count INTEGER NOT NULL DEFAULT 1,
                first_seen_millis INTEGER NOT NULL DEFAULT 0,
                last_seen_millis INTEGER NOT NULL DEFAULT 0,
                context_note TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (source_id, target_id, relation_type)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_INSIGHTS (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                category TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 0.75,
                related_node_ids_json TEXT NOT NULL DEFAULT '[]',
                source_uris_json TEXT NOT NULL DEFAULT '[]',
                created_at_millis INTEGER NOT NULL DEFAULT 0,
                updated_at_millis INTEGER NOT NULL DEFAULT 0,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                is_user_authored INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_EVOLUTION (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                event_type TEXT NOT NULL,
                summary TEXT NOT NULL,
                node_id TEXT,
                timestamp_millis INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_INGESTED (
                media_uri TEXT PRIMARY KEY,
                content_hash TEXT NOT NULL,
                ingested_at_millis INTEGER NOT NULL DEFAULT 0,
                extraction_mode TEXT NOT NULL DEFAULT 'offline'
            )
            """.trimIndent()
        )
        createV2Tables(db)

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_nodes_type ON $TABLE_NODES(type)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_nodes_key ON $TABLE_NODES(canonical_key)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_edges_source ON $TABLE_EDGES(source_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_edges_target ON $TABLE_EDGES(target_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_edges_rel ON $TABLE_EDGES(relation_type)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_evolution_ts ON $TABLE_EVOLUTION(timestamp_millis DESC)")
    }

    private fun createV2Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_EVIDENCE (
                id TEXT PRIMARY KEY,
                media_uri TEXT NOT NULL,
                modality TEXT NOT NULL,
                quote TEXT NOT NULL,
                bbox_json TEXT,
                extractor_version TEXT NOT NULL DEFAULT 'v2',
                extractor_id TEXT NOT NULL DEFAULT '',
                validation_status TEXT NOT NULL DEFAULT 'unverified',
                confidence REAL NOT NULL DEFAULT 0.75,
                observed_at_millis INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CLAIMS (
                id TEXT PRIMARY KEY,
                media_uri TEXT NOT NULL,
                subject_node_id TEXT NOT NULL,
                predicate TEXT NOT NULL,
                object_node_id TEXT,
                object_text TEXT NOT NULL DEFAULT '',
                claim_text TEXT NOT NULL,
                evidence_id TEXT NOT NULL,
                assertion_status TEXT NOT NULL DEFAULT 'asserted',
                valid_from_millis INTEGER,
                valid_to_millis INTEGER,
                confidence REAL NOT NULL DEFAULT 0.75,
                observed_at_millis INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_ALIASES (
                alias_key TEXT PRIMARY KEY,
                node_id TEXT NOT NULL,
                raw_alias TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 0.85
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_FAILURES (
                media_uri TEXT PRIMARY KEY,
                error_message TEXT NOT NULL,
                failed_at_millis INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_evidence_media ON $TABLE_EVIDENCE(media_uri)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_claims_media ON $TABLE_CLAIMS(media_uri)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_claims_subject ON $TABLE_CLAIMS(subject_node_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_claims_object ON $TABLE_CLAIMS(object_node_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_aliases_node ON $TABLE_ALIASES(node_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createV2Tables(db)
            if (!hasColumn(db, TABLE_INGESTED, "extraction_mode")) {
                db.execSQL("ALTER TABLE $TABLE_INGESTED ADD COLUMN extraction_mode TEXT NOT NULL DEFAULT 'offline'")
            }
            // Preserve user-authored NOTE nodes and user-authored/pinned insights, while
            // cleanly resetting legacy auto-extracted nodes/edges/hashes for v2 re-extraction.
            db.delete(TABLE_NODES, "type != ?", arrayOf(KnowledgeNodeType.NOTE.id))
            db.delete(
                TABLE_EDGES,
                "source_id NOT IN (SELECT id FROM $TABLE_NODES WHERE type = ?) AND target_id NOT IN (SELECT id FROM $TABLE_NODES WHERE type = ?)",
                arrayOf(KnowledgeNodeType.NOTE.id, KnowledgeNodeType.NOTE.id)
            )
            db.delete(TABLE_INSIGHTS, "is_user_authored = 0 AND is_pinned = 0", null)
            db.delete(TABLE_INGESTED, null, null)
            db.delete(TABLE_FAILURES, null, null)
        }
        if (oldVersion < 3) {
            if (!hasColumn(db, TABLE_EVIDENCE, "extractor_id")) db.execSQL("ALTER TABLE $TABLE_EVIDENCE ADD COLUMN extractor_id TEXT NOT NULL DEFAULT ''")
            if (!hasColumn(db, TABLE_EVIDENCE, "validation_status")) db.execSQL("ALTER TABLE $TABLE_EVIDENCE ADD COLUMN validation_status TEXT NOT NULL DEFAULT 'unverified'")
            if (!hasColumn(db, TABLE_CLAIMS, "assertion_status")) db.execSQL("ALTER TABLE $TABLE_CLAIMS ADD COLUMN assertion_status TEXT NOT NULL DEFAULT 'asserted'")
            if (!hasColumn(db, TABLE_CLAIMS, "valid_from_millis")) db.execSQL("ALTER TABLE $TABLE_CLAIMS ADD COLUMN valid_from_millis INTEGER")
            if (!hasColumn(db, TABLE_CLAIMS, "valid_to_millis")) db.execSQL("ALTER TABLE $TABLE_CLAIMS ADD COLUMN valid_to_millis INTEGER")

            // Legacy generic edges collapsed distinct predicates and had no per-claim ownership.
            db.delete(TABLE_EDGES, "relation_type = ?", arrayOf(KnowledgeRelationType.REINFORCES.id))
            // Retain content hashes so re-ingestion can diff/prune old direct media links, but mark
            // old extraction modes as legacy. The v3 extractor fingerprint forces a safe refresh.
            db.execSQL("UPDATE $TABLE_INGESTED SET extraction_mode = 'legacy_v2'")
        }
    }

    private fun hasColumn(db: SQLiteDatabase, tableName: String, columnName: String): Boolean =
        db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIdx >= 0 && cursor.getString(nameIdx).equals(columnName, ignoreCase = true)) {
                    return@use true
                }
            }
            false
        }

    @Synchronized
    fun runInTransaction(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Inserts a new node or reinforces an existing node using Hebbian strength growth
     * and noisy-OR confidence fusion. Returns `true` if the node was newly created.
     */
    @Synchronized
    fun upsertAndReinforceNode(
        type: KnowledgeNodeType,
        canonicalKey: String,
        label: String,
        summary: String = "",
        metadataJson: String = "{}",
        signalConfidence: Float = 0.65f,
        strengthDelta: Float = 0.65f,
        observedAtMillis: Long = System.currentTimeMillis(),
        db: SQLiteDatabase = writableDatabase
    ): Pair<KnowledgeNode, Boolean> {
        val normKey = KnowledgeMemoryDynamics.normalizeKeyForType(type, canonicalKey)
        val id = KnowledgeMemoryDynamics.canonicalNodeId(type, normKey)
        val now = System.currentTimeMillis()
        val effectiveSeen = if (observedAtMillis > 0L) observedAtMillis else now

        val existing = getNodeInternal(db, id)
        if (existing == null) {
            val node = KnowledgeNode(
                id = id,
                type = type,
                canonicalKey = normKey,
                label = label.trim().ifBlank { canonicalKey },
                summary = summary.trim(),
                metadataJson = metadataJson,
                strength = 1.0f,
                confidence = signalConfidence.coerceIn(0.05f, 0.99f),
                evidenceCount = 1,
                accessCount = 0,
                firstSeenMillis = effectiveSeen,
                lastSeenMillis = effectiveSeen,
                lastAccessedMillis = 0L,
                updatedAtMillis = now
            )
            db.insertWithOnConflict(TABLE_NODES, null, node.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            return node to true
        } else {
            val nextEvidence = existing.evidenceCount + 1
            val nextStrength = KnowledgeMemoryDynamics.reinforceStrength(
                currentStrength = existing.strength,
                delta = strengthDelta,
                newEvidenceCount = nextEvidence
            )
            val nextConfidence = KnowledgeMemoryDynamics.fuseConfidence(
                existingConfidence = existing.confidence,
                newSignalConfidence = signalConfidence
            )
            val mergedSummary = when {
                summary.isBlank() -> existing.summary
                existing.summary.isBlank() -> summary.trim()
                summary.length > existing.summary.length -> summary.trim()
                else -> existing.summary
            }
            val mergedMetadata = if (metadataJson != "{}" && metadataJson.isNotBlank()) metadataJson else existing.metadataJson
            val updated = existing.copy(
                label = if (label.isNotBlank()) label.trim() else existing.label,
                summary = mergedSummary,
                metadataJson = mergedMetadata,
                strength = nextStrength,
                confidence = nextConfidence,
                evidenceCount = nextEvidence,
                firstSeenMillis = if (existing.firstSeenMillis > 0L) min(existing.firstSeenMillis, effectiveSeen) else effectiveSeen,
                lastSeenMillis = max(existing.lastSeenMillis, effectiveSeen),
                updatedAtMillis = now
            )
            db.insertWithOnConflict(TABLE_NODES, null, updated.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            return updated to false
        }
    }

    /**
     * Inserts a new associative edge or reinforces an existing edge via Hebbian weight growth.
     */
    @Synchronized
    fun upsertAndReinforceEdge(
        sourceId: String,
        targetId: String,
        relationType: KnowledgeRelationType,
        signalConfidence: Float = 0.65f,
        weightDelta: Float = 0.55f,
        observedAtMillis: Long = System.currentTimeMillis(),
        contextNote: String = "",
        db: SQLiteDatabase = writableDatabase
    ): KnowledgeEdge {
        val now = System.currentTimeMillis()
        val effectiveSeen = if (observedAtMillis > 0L) observedAtMillis else now

        val existing = getEdgeInternal(db, sourceId, targetId, relationType)
        val result = if (existing == null) {
            KnowledgeEdge(
                sourceId = sourceId,
                targetId = targetId,
                relationType = relationType,
                weight = 1.0f,
                confidence = signalConfidence.coerceIn(0.05f, 0.99f),
                evidenceCount = 1,
                firstSeenMillis = effectiveSeen,
                lastSeenMillis = effectiveSeen,
                contextNote = contextNote.trim()
            )
        } else {
            val nextEvidence = existing.evidenceCount + 1
            existing.copy(
                weight = KnowledgeMemoryDynamics.reinforceEdgeWeight(
                    currentWeight = existing.weight,
                    delta = weightDelta,
                    newEvidenceCount = nextEvidence
                ),
                confidence = KnowledgeMemoryDynamics.fuseConfidence(
                    existingConfidence = existing.confidence,
                    newSignalConfidence = signalConfidence
                ),
                evidenceCount = nextEvidence,
                firstSeenMillis = if (existing.firstSeenMillis > 0L) min(existing.firstSeenMillis, effectiveSeen) else effectiveSeen,
                lastSeenMillis = max(existing.lastSeenMillis, effectiveSeen),
                contextNote = contextNote.trim().ifBlank { existing.contextNote }
            )
        }
        db.insertWithOnConflict(TABLE_EDGES, null, result.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
        return result
    }

    /**
     * Atomically replaces all grounded evidence and claims for a single media item.
     */
    @Synchronized
    fun replaceMediaEvidenceAndClaims(
        mediaUri: String,
        evidenceList: List<KnowledgeEvidence>,
        claims: List<KnowledgeClaim>,
        db: SQLiteDatabase = writableDatabase
    ) {
        db.delete(TABLE_CLAIMS, "media_uri = ?", arrayOf(mediaUri))
        db.delete(TABLE_EVIDENCE, "media_uri = ?", arrayOf(mediaUri))
        for (ev in evidenceList) {
            db.insertWithOnConflict(TABLE_EVIDENCE, null, ev.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
        }
        for (claim in claims) {
            db.insertWithOnConflict(TABLE_CLAIMS, null, claim.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /**
     * Registers a normalized alias mapping onto a canonical node ID.
     */
    @Synchronized
    fun registerAlias(
        aliasKey: String,
        nodeId: String,
        rawAlias: String,
        confidence: Float = 0.85f,
        db: SQLiteDatabase = writableDatabase
    ) {
        val cleanKey = aliasKey.trim()
        if (cleanKey.isBlank() || nodeId.isBlank()) return
        val cv = ContentValues().apply {
            put("alias_key", cleanKey)
            put("node_id", nodeId)
            put("raw_alias", rawAlias.trim())
            put("confidence", confidence.coerceIn(0.1f, 1.0f))
        }
        db.insertWithOnConflict(TABLE_ALIASES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Resolves a normalized alias key (e.g., `concept:sarkaria report` or `person:dr sen`)
     * to its canonical node if present in `kg_aliases`.
     */
    fun resolveAliasNode(
        type: KnowledgeNodeType,
        normalizedAlias: String,
        db: SQLiteDatabase = readableDatabase
    ): KnowledgeNode? {
        if (normalizedAlias.isBlank()) return null
        val typedKey = "${type.id}:$normalizedAlias"
        val nodeId = db.rawQuery(
            "SELECT node_id FROM $TABLE_ALIASES WHERE alias_key = ? LIMIT 1",
            arrayOf(typedKey)
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: return null
        return getNodeInternal(db, nodeId)
    }

    fun getGroundedClaimsForMedia(mediaUri: String, limit: Int = 24): List<GroundedClaim> {
        val list = ArrayList<GroundedClaim>()
        readableDatabase.rawQuery(
            """
            SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.extractor_id, e.validation_status, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
                   sn.label AS subject_label, onode.label AS object_label
            FROM $TABLE_CLAIMS c
            LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
            LEFT JOIN $TABLE_NODES sn ON sn.id = c.subject_node_id
            LEFT JOIN $TABLE_NODES onode ON onode.id = c.object_node_id
            WHERE c.media_uri = ?
            ORDER BY c.confidence DESC, c.observed_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(mediaUri, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toGroundedClaim())
        }
        return list
    }

    fun getGroundedClaimsForNode(nodeId: String, limit: Int = 20): List<GroundedClaim> {
        val list = ArrayList<GroundedClaim>()
        readableDatabase.rawQuery(
            """
            SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.extractor_id, e.validation_status, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
                   sn.label AS subject_label, onode.label AS object_label
            FROM $TABLE_CLAIMS c
            LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
            LEFT JOIN $TABLE_NODES sn ON sn.id = c.subject_node_id
            LEFT JOIN $TABLE_NODES onode ON onode.id = c.object_node_id
            WHERE c.subject_node_id = ? OR c.object_node_id = ?
            ORDER BY c.confidence DESC, c.observed_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(nodeId, nodeId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toGroundedClaim())
        }
        return list
    }

    fun getTopGroundedClaims(limit: Int = 40): List<GroundedClaim> {
        val list = ArrayList<GroundedClaim>()
        readableDatabase.rawQuery(
            """
            SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.extractor_id, e.validation_status, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
                   sn.label AS subject_label, onode.label AS object_label
            FROM $TABLE_CLAIMS c
            LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
            LEFT JOIN $TABLE_NODES sn ON sn.id = c.subject_node_id
            LEFT JOIN $TABLE_NODES onode ON onode.id = c.object_node_id
            WHERE e.validation_status IN ('verified_ocr', 'user_provided')
            ORDER BY c.confidence DESC, c.observed_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toGroundedClaim())
        }
        return list
    }

    fun getEvidenceForMedia(mediaUri: String, limit: Int = 30): List<KnowledgeEvidence> {
        val list = ArrayList<KnowledgeEvidence>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_EVIDENCE WHERE media_uri = ? ORDER BY confidence DESC LIMIT ?",
            arrayOf(mediaUri, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeEvidence())
        }
        return list
    }

    fun searchGroundedClaims(
        query: String,
        queryTokens: List<String>,
        limit: Int = 18
    ): List<Pair<GroundedClaim, Float>> {
        val qLower = query.trim().lowercase(Locale.ROOT)
        if (qLower.isEmpty()) return emptyList()
        val searchTerms = buildList {
            add(qLower)
            queryTokens.forEach { t ->
                val clean = t.trim().lowercase(Locale.ROOT)
                if (clean.length >= 2 && clean !in this) add(clean)
            }
        }.take(6)
        val candidates = ArrayList<GroundedClaim>()
        val whereClauses = ArrayList<String>()
        val args = ArrayList<String>()
        for (term in searchTerms) {
            val escaped = term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val pattern = "%$escaped%"
            whereClauses.add(
                "(LOWER(c.claim_text) LIKE ? ESCAPE '\\' OR LOWER(c.object_text) LIKE ? ESCAPE '\\' " +
                    "OR LOWER(COALESCE(e.quote, '')) LIKE ? ESCAPE '\\' " +
                    "OR LOWER(COALESCE(sn.label, '')) LIKE ? ESCAPE '\\' " +
                    "OR LOWER(COALESCE(onode.label, '')) LIKE ? ESCAPE '\\')"
            )
            repeat(5) { args.add(pattern) }
        }
        args.add("400")
        readableDatabase.rawQuery(
            """
            SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.extractor_id, e.validation_status, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
                   sn.label AS subject_label, onode.label AS object_label
            FROM $TABLE_CLAIMS c
            LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
            LEFT JOIN $TABLE_NODES sn ON sn.id = c.subject_node_id
            LEFT JOIN $TABLE_NODES onode ON onode.id = c.object_node_id
            WHERE e.validation_status IN ('verified_ocr', 'user_provided')
              AND (${whereClauses.joinToString(" OR ")})
            ORDER BY c.confidence DESC, c.observed_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) candidates.add(c.toGroundedClaim())
        }
        val scored = ArrayList<Pair<GroundedClaim, Float>>()
        for (gc in candidates) {
            val haystack = buildString {
                append(gc.claim.claimText).append(' ')
                append(gc.subjectLabel).append(' ')
                append(gc.objectLabel).append(' ')
                append(gc.claim.objectText).append(' ')
                append(gc.evidence?.quote.orEmpty())
            }.lowercase(Locale.ROOT)
            var score = 0f
            if (haystack.contains(qLower)) {
                score = 1.0f
            } else if (queryTokens.isNotEmpty()) {
                val hits = queryTokens.count { haystack.contains(it) }
                if (hits > 0) {
                    score = 0.45f + 0.45f * (hits.toFloat() / queryTokens.size.toFloat())
                }
            }
            if (score > 0f) {
                scored.add(gc to (score * (0.65f + 0.35f * gc.claim.confidence)))
            }
        }
        return scored.sortedByDescending { it.second }.take(limit)
    }

    @Synchronized
    fun recordExtractionFailure(
        mediaUri: String,
        errorMessage: String,
        failedAtMillis: Long = System.currentTimeMillis()
    ) {
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("error_message", errorMessage.take(300))
            put("failed_at_millis", failedAtMillis)
        }
        writableDatabase.insertWithOnConflict(TABLE_FAILURES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun clearExtractionFailure(mediaUri: String, db: SQLiteDatabase = writableDatabase) {
        db.delete(TABLE_FAILURES, "media_uri = ?", arrayOf(mediaUri))
    }

    fun getFailedItems(scopedUris: Collection<String>? = null): List<Pair<String, String>> {
        val scopedSet = scopedUris?.toHashSet()
        val list = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery(
            "SELECT media_uri, error_message FROM $TABLE_FAILURES ORDER BY failed_at_millis DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                if (scopedSet == null || uri in scopedSet) {
                    list.add(uri to c.getString(1))
                }
            }
        }
        return list
    }

    fun getExtractionModes(): Map<String, String> {
        val map = HashMap<String, String>()
        readableDatabase.rawQuery("SELECT media_uri, extraction_mode FROM $TABLE_INGESTED", null).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = c.getString(1) ?: MODE_OFFLINE
            }
        }
        return map
    }

    fun getIngestedCount(scopedUris: Collection<String>): Int {
        if (scopedUris.isEmpty()) return 0
        val ingested = getIngestedHashes().keys
        return scopedUris.count { it in ingested }
    }

    fun getMultimodalExtractedCount(scopedUris: Collection<String>): Int {
        if (scopedUris.isEmpty()) return 0
        val modes = getExtractionModes()
        return scopedUris.count { modes[it] == MODE_MULTIMODAL }
    }

    /**
     * Resets auto-extracted knowledge while preserving user-authored NOTE nodes
     * and user-authored or pinned insights.
     */
    @Synchronized
    fun resetAutoExtractedData(scopedUris: Collection<String>? = null) {
        runInTransaction { db ->
            if (scopedUris == null) {
                db.delete(TABLE_CLAIMS, null, null)
                db.delete(TABLE_EVIDENCE, null, null)
                db.delete(TABLE_ALIASES, null, null)
                db.delete(TABLE_FAILURES, null, null)
                db.delete(TABLE_INGESTED, null, null)
                db.delete(TABLE_NODES, "type != ?", arrayOf(KnowledgeNodeType.NOTE.id))
                db.delete(
                    TABLE_EDGES,
                    "source_id NOT IN (SELECT id FROM $TABLE_NODES WHERE type = ?) AND target_id NOT IN (SELECT id FROM $TABLE_NODES WHERE type = ?)",
                    arrayOf(KnowledgeNodeType.NOTE.id, KnowledgeNodeType.NOTE.id)
                )
                db.delete(TABLE_INSIGHTS, "is_user_authored = 0 AND is_pinned = 0", null)
            } else {
                scopedUris.distinct().chunked(400).forEach { chunk ->
                    val ph = chunk.joinToString(",") { "?" }
                    val arr = chunk.toTypedArray()
                    db.delete(TABLE_CLAIMS, "media_uri IN ($ph)", arr)
                    db.delete(TABLE_EVIDENCE, "media_uri IN ($ph)", arr)
                    db.delete(TABLE_FAILURES, "media_uri IN ($ph)", arr)
                    db.delete(TABLE_INGESTED, "media_uri IN ($ph)", arr)
                    val nodeIds = chunk.map { KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it) }
                    val idPh = nodeIds.joinToString(",") { "?" }
                    val idArr = nodeIds.toTypedArray()
                    db.delete(TABLE_EDGES, "source_id IN ($idPh) OR target_id IN ($idPh)", idArr + idArr)
                    db.delete(TABLE_NODES, "id IN ($idPh)", idArr)
                }
            }
        }
        KnowledgeGraphEvents.notifyUpdated()
    }

    /**
     * Records a user recall/view of a node, strengthening its long-term memory stability.
     */
    @Synchronized
    fun recordNodeAccess(nodeId: String, nowMillis: Long = System.currentTimeMillis()) {
        val db = writableDatabase
        val existing = getNodeInternal(db, nodeId) ?: return
        val nextStrength = KnowledgeMemoryDynamics.reinforceStrength(
            currentStrength = existing.strength,
            delta = 0.25f,
            newEvidenceCount = existing.evidenceCount + existing.accessCount + 1
        )
        val cv = ContentValues().apply {
            put("access_count", existing.accessCount + 1)
            put("last_accessed_millis", nowMillis)
            put("strength", nextStrength)
            put("updated_at_millis", nowMillis)
        }
        db.update(TABLE_NODES, cv, "id = ?", arrayOf(nodeId))
    }

    fun getNode(nodeId: String): KnowledgeNode? = getNodeInternal(readableDatabase, nodeId)

    fun getNode(nodeId: String, db: SQLiteDatabase): KnowledgeNode? = getNodeInternal(db, nodeId)

    fun getDirectMediaEdges(
        mediaNodeId: String,
        db: SQLiteDatabase = readableDatabase
    ): List<KnowledgeEdge> {
        val list = ArrayList<KnowledgeEdge>()
        db.rawQuery(
            """
            SELECT * FROM $TABLE_EDGES
            WHERE (source_id = ? AND relation_type IN (?, ?, ?))
               OR (target_id = ? AND relation_type = ?)
            """.trimIndent(),
            arrayOf(
                mediaNodeId,
                KnowledgeRelationType.TAKEN_AT.id,
                KnowledgeRelationType.ABOUT.id,
                KnowledgeRelationType.IN_ALBUM.id,
                mediaNodeId,
                KnowledgeRelationType.APPEARS_IN.id
            )
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeEdge())
        }
        return list
    }

    fun deleteEdge(
        sourceId: String,
        targetId: String,
        relationType: KnowledgeRelationType,
        db: SQLiteDatabase = writableDatabase
    ) {
        db.delete(
            TABLE_EDGES,
            "source_id = ? AND target_id = ? AND relation_type = ?",
            arrayOf(sourceId, targetId, relationType.id)
        )
    }

    fun getNoteLinksToNodeType(
        targetType: KnowledgeNodeType,
        db: SQLiteDatabase = readableDatabase
    ): List<Pair<String, KnowledgeEdge>> {
        val list = ArrayList<Pair<String, KnowledgeEdge>>()
        db.rawQuery(
            """
            SELECT n.canonical_key, e.*
            FROM $TABLE_EDGES e
            INNER JOIN $TABLE_NODES n ON (n.id = e.target_id OR n.id = e.source_id)
            WHERE n.type = ? AND e.relation_type = ?
            """.trimIndent(),
            arrayOf(targetType.id, KnowledgeRelationType.LINKED_TO.id)
        ).use { c ->
            while (c.moveToNext()) {
                val targetCanonicalKey = c.getString(0)
                val edge = KnowledgeEdge(
                    sourceId = c.getString(c.getColumnIndexOrThrow("source_id")),
                    targetId = c.getString(c.getColumnIndexOrThrow("target_id")),
                    relationType = KnowledgeRelationType.fromId(c.getString(c.getColumnIndexOrThrow("relation_type"))),
                    weight = c.getFloat(c.getColumnIndexOrThrow("weight")),
                    confidence = c.getFloat(c.getColumnIndexOrThrow("confidence")),
                    evidenceCount = c.getInt(c.getColumnIndexOrThrow("evidence_count")),
                    firstSeenMillis = c.getLong(c.getColumnIndexOrThrow("first_seen_millis")),
                    lastSeenMillis = c.getLong(c.getColumnIndexOrThrow("last_seen_millis")),
                    contextNote = c.getString(c.getColumnIndexOrThrow("context_note"))
                )
                list.add(targetCanonicalKey to edge)
            }
        }
        return list
    }

    fun getNodesByIds(ids: Collection<String>): Map<String, KnowledgeNode> {
        val distinct = ids.distinct()
        if (distinct.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, KnowledgeNode>(distinct.size)
        distinct.chunked(500).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery(
                "SELECT * FROM $TABLE_NODES WHERE id IN ($placeholders)",
                chunk.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    val node = c.toKnowledgeNode()
                    result[node.id] = node
                }
            }
        }
        return result
    }

    fun getNodesByType(type: KnowledgeNodeType, limit: Int = 500): List<KnowledgeNode> {
        val list = ArrayList<KnowledgeNode>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NODES WHERE type = ? ORDER BY strength DESC, last_seen_millis DESC LIMIT ?",
            arrayOf(type.id, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeNode())
        }
        return list
    }

    fun getAllNonMediaNodes(limit: Int = 1500): List<KnowledgeNode> {
        val list = ArrayList<KnowledgeNode>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NODES WHERE type != ? ORDER BY strength DESC, last_seen_millis DESC LIMIT ?",
            arrayOf(KnowledgeNodeType.MEDIA.id, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeNode())
        }
        return list
    }

    fun getTopActiveNodes(
        limit: Int = 28,
        includeMedia: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): List<KnowledgeNode> {
        val candidates = if (includeMedia) {
            val all = ArrayList<KnowledgeNode>()
            readableDatabase.rawQuery(
                "SELECT * FROM $TABLE_NODES ORDER BY strength DESC, last_seen_millis DESC LIMIT ?",
                arrayOf((limit * 4).toString())
            ).use { c -> while (c.moveToNext()) all.add(c.toKnowledgeNode()) }
            all
        } else {
            getAllNonMediaNodes(limit = limit * 5)
        }
        return candidates
            .sortedByDescending { it.effectiveActivation(nowMillis) }
            .take(limit)
    }

    fun getEdgesForNode(nodeId: String, limit: Int = 200): List<KnowledgeEdge> {
        val list = ArrayList<KnowledgeEdge>()
        readableDatabase.rawQuery(
            """
            SELECT * FROM $TABLE_EDGES
            WHERE source_id = ? OR target_id = ?
            ORDER BY weight DESC, evidence_count DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(nodeId, nodeId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeEdge())
        }
        return list
    }

    fun getNeighbors(nodeId: String, limit: Int = 120): List<ConnectedKnowledgeNode> {
        val edges = getEdgesForNode(nodeId, limit)
        if (edges.isEmpty()) return emptyList()
        val neighborIds = edges.map { if (it.sourceId == nodeId) it.targetId else it.sourceId }.distinct()
        val nodes = getNodesByIds(neighborIds)
        return edges.mapNotNull { edge ->
            val isOutgoing = edge.sourceId == nodeId
            val otherId = if (isOutgoing) edge.targetId else edge.sourceId
            val otherNode = nodes[otherId] ?: return@mapNotNull null
            ConnectedKnowledgeNode(node = otherNode, edge = edge, isOutgoing = isOutgoing)
        }
    }

    fun getEdgesAmong(nodeIds: Set<String>): List<KnowledgeEdge> {
        if (nodeIds.size < 2) return emptyList()
        val idList = nodeIds.toList()
        val placeholders = idList.joinToString(",") { "?" }
        val args = (idList + idList).toTypedArray()
        val list = ArrayList<KnowledgeEdge>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_EDGES WHERE source_id IN ($placeholders) AND target_id IN ($placeholders)",
            args
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeEdge())
        }
        return list
    }

    fun getTopEdgesByRelation(relationType: KnowledgeRelationType, limit: Int = 30): List<KnowledgeEdge> {
        val list = ArrayList<KnowledgeEdge>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_EDGES WHERE relation_type = ? ORDER BY weight DESC, evidence_count DESC LIMIT ?",
            arrayOf(relationType.id, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeEdge())
        }
        return list
    }

    fun getNodeDegree(nodeId: String): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_EDGES WHERE source_id = ? OR target_id = ?",
            arrayOf(nodeId, nodeId)
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getIngestedHashes(): Map<String, String> {
        val map = HashMap<String, String>()
        readableDatabase.rawQuery("SELECT media_uri, content_hash FROM $TABLE_INGESTED", null).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = c.getString(1)
            }
        }
        return map
    }

    @Synchronized
    fun markMediaIngested(
        mediaUri: String,
        contentHash: String,
        ingestedAtMillis: Long = System.currentTimeMillis(),
        extractionMode: String = MODE_OFFLINE,
        db: SQLiteDatabase = writableDatabase
    ) {
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("content_hash", contentHash)
            put("ingested_at_millis", ingestedAtMillis)
            put("extraction_mode", extractionMode)
        }
        db.insertWithOnConflict(TABLE_INGESTED, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.delete(TABLE_FAILURES, "media_uri = ?", arrayOf(mediaUri))
    }

    @Synchronized
    fun deleteEdgesByRelation(relationType: KnowledgeRelationType, db: SQLiteDatabase = writableDatabase) {
        db.delete(TABLE_EDGES, "relation_type = ?", arrayOf(relationType.id))
    }

    @Synchronized
    fun upsertNodeSnapshot(node: KnowledgeNode, db: SQLiteDatabase = writableDatabase) {
        db.insertWithOnConflict(TABLE_NODES, null, node.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun upsertEdgeSnapshot(edge: KnowledgeEdge, db: SQLiteDatabase = writableDatabase) {
        db.insertWithOnConflict(TABLE_EDGES, null, edge.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun deleteEdgesForNodes(nodeIds: Collection<String>, db: SQLiteDatabase = writableDatabase) {
        nodeIds.distinct().chunked(400).forEach { chunk ->
            if (chunk.isEmpty()) return@forEach
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.toTypedArray()
            db.delete(TABLE_EDGES, "source_id IN ($placeholders) OR target_id IN ($placeholders)", args + args)
        }
    }

    @Synchronized
    fun deleteNodesOfTypeExcept(
        type: KnowledgeNodeType,
        keepNodeIds: Set<String>,
        db: SQLiteDatabase = writableDatabase
    ) {
        val staleIds = ArrayList<String>()
        db.rawQuery("SELECT id FROM $TABLE_NODES WHERE type = ?", arrayOf(type.id)).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                if (id !in keepNodeIds) staleIds.add(id)
            }
        }
        deleteEdgesForNodes(staleIds, db)
        staleIds.chunked(400).forEach { chunk ->
            if (chunk.isEmpty()) return@forEach
            val placeholders = chunk.joinToString(",") { "?" }
            db.delete(TABLE_NODES, "id IN ($placeholders)", chunk.toTypedArray())
        }
    }

    @Synchronized
    fun deleteNodesByType(type: KnowledgeNodeType, db: SQLiteDatabase = writableDatabase) {
        val ids = ArrayList<String>()
        db.rawQuery("SELECT id FROM $TABLE_NODES WHERE type = ?", arrayOf(type.id)).use { c ->
            while (c.moveToNext()) ids.add(c.getString(0))
        }
        ids.chunked(400).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val arr = chunk.toTypedArray()
            db.delete(TABLE_EDGES, "source_id IN ($ph) OR target_id IN ($ph)", arr + arr)
            db.delete(TABLE_NODES, "id IN ($ph)", arr)
        }
    }

    @Synchronized
    fun pruneRemovedMedia(validMediaUris: Set<String>) {
        val tracked = HashSet<String>(getIngestedHashes().keys).apply {
            getFailedItems().forEach { add(it.first) }
        }
        val stale = tracked.filter { it !in validMediaUris }
        if (stale.isEmpty()) return
        runInTransaction { db ->
            stale.chunked(400).forEach { chunk ->
                val uriPh = chunk.joinToString(",") { "?" }
                val uriArr = chunk.toTypedArray()
                db.delete(TABLE_INGESTED, "media_uri IN ($uriPh)", uriArr)
                db.delete(TABLE_CLAIMS, "media_uri IN ($uriPh)", uriArr)
                db.delete(TABLE_EVIDENCE, "media_uri IN ($uriPh)", uriArr)
                db.delete(TABLE_FAILURES, "media_uri IN ($uriPh)", uriArr)

                val nodeIds = chunk.map { KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it) }
                val idPh = nodeIds.joinToString(",") { "?" }
                val idArr = nodeIds.toTypedArray()
                db.delete(TABLE_EDGES, "source_id IN ($idPh) OR target_id IN ($idPh)", idArr + idArr)
                db.delete(TABLE_NODES, "id IN ($idPh)", idArr)
            }
        }
        KnowledgeGraphEvents.notifyUpdated()
    }

    @Synchronized
    fun upsertInsight(insight: KnowledgeInsight, db: SQLiteDatabase = writableDatabase) {
        val cv = ContentValues().apply {
            put("id", insight.id)
            put("title", insight.title)
            put("body", insight.body)
            put("category", insight.category.id)
            put("confidence", insight.confidence)
            put("related_node_ids_json", JSONArray(insight.relatedNodeIds).toString())
            put("source_uris_json", JSONArray(insight.sourceUris).toString())
            put("created_at_millis", insight.createdAtMillis)
            put("updated_at_millis", insight.updatedAtMillis)
            put("is_pinned", if (insight.isPinned) 1 else 0)
            put("is_user_authored", if (insight.isUserAuthored) 1 else 0)
        }
        db.insertWithOnConflict(TABLE_INSIGHTS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getInsights(limit: Int = 50): List<KnowledgeInsight> {
        val list = ArrayList<KnowledgeInsight>()
        readableDatabase.rawQuery(
            """
            SELECT * FROM $TABLE_INSIGHTS
            ORDER BY is_pinned DESC, is_user_authored DESC, updated_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeInsight())
        }
        return list
    }

    @Synchronized
    fun toggleInsightPinned(insightId: String) {
        val db = writableDatabase
        db.rawQuery("SELECT is_pinned FROM $TABLE_INSIGHTS WHERE id = ?", arrayOf(insightId)).use { c ->
            if (c.moveToFirst()) {
                val next = if (c.getInt(0) == 1) 0 else 1
                val cv = ContentValues().apply { put("is_pinned", next) }
                db.update(TABLE_INSIGHTS, cv, "id = ?", arrayOf(insightId))
            }
        }
        KnowledgeGraphEvents.notifyUpdated(insightId)
    }

    @Synchronized
    fun deleteInsight(insightId: String) {
        writableDatabase.delete(TABLE_INSIGHTS, "id = ?", arrayOf(insightId))
        KnowledgeGraphEvents.notifyUpdated(insightId)
    }

    @Synchronized
    fun clearAutoInsights(categories: Set<KnowledgeInsightCategory>, db: SQLiteDatabase = writableDatabase) {
        if (categories.isEmpty()) return
        val ids = categories.map { it.id }
        val ph = ids.joinToString(",") { "?" }
        db.delete(TABLE_INSIGHTS, "is_user_authored = 0 AND is_pinned = 0 AND category IN ($ph)", ids.toTypedArray())
    }

    @Synchronized
    fun recordEvolutionEvent(
        eventType: KnowledgeEvolutionType,
        summary: String,
        nodeId: String? = null,
        timestampMillis: Long = System.currentTimeMillis(),
        db: SQLiteDatabase = writableDatabase
    ) {
        val cv = ContentValues().apply {
            put("event_type", eventType.id)
            put("summary", summary.trim())
            put("node_id", nodeId)
            put("timestamp_millis", timestampMillis)
        }
        db.insert(TABLE_EVOLUTION, null, cv)
        db.execSQL(
            """
            DELETE FROM $TABLE_EVOLUTION
            WHERE id NOT IN (
                SELECT id FROM $TABLE_EVOLUTION ORDER BY timestamp_millis DESC, id DESC LIMIT 150
            )
            """.trimIndent()
        )
    }

    fun getRecentEvolutionEvents(limit: Int = 30): List<KnowledgeEvolutionEvent> {
        val list = ArrayList<KnowledgeEvolutionEvent>()
        readableDatabase.rawQuery(
            "SELECT id, event_type, summary, node_id, timestamp_millis FROM $TABLE_EVOLUTION ORDER BY timestamp_millis DESC, id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    KnowledgeEvolutionEvent(
                        id = c.getLong(0),
                        eventType = KnowledgeEvolutionType.fromId(c.getString(1)),
                        summary = c.getString(2),
                        nodeId = c.getString(3),
                        timestampMillis = c.getLong(4)
                    )
                )
            }
        }
        return list
    }

    fun getSummary(): KnowledgeGraphSummary {
        val db = readableDatabase
        val countsByType = HashMap<String, Int>()
        var lastUpdated = 0L
        db.rawQuery("SELECT type, COUNT(*), MAX(updated_at_millis) FROM $TABLE_NODES GROUP BY type", null).use { c ->
            while (c.moveToNext()) {
                countsByType[c.getString(0)] = c.getInt(1)
                lastUpdated = max(lastUpdated, c.getLong(2))
            }
        }
        val totalEdges = db.rawQuery("SELECT COUNT(*) FROM $TABLE_EDGES", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val insightCount = db.rawQuery("SELECT COUNT(*) FROM $TABLE_INSIGHTS", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val claimCount = db.rawQuery("SELECT COUNT(*) FROM $TABLE_CLAIMS", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val evidenceCount = db.rawQuery("SELECT COUNT(*) FROM $TABLE_EVIDENCE", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val totalNodes = countsByType.values.sum()
        return KnowledgeGraphSummary(
            totalNodes = totalNodes,
            totalEdges = totalEdges,
            mediaCount = countsByType[KnowledgeNodeType.MEDIA.id] ?: 0,
            conceptCount = countsByType[KnowledgeNodeType.CONCEPT.id] ?: 0,
            episodeCount = countsByType[KnowledgeNodeType.EPISODE.id] ?: 0,
            personCount = countsByType[KnowledgeNodeType.PERSON.id] ?: 0,
            placeCount = countsByType[KnowledgeNodeType.PLACE.id] ?: 0,
            noteCount = countsByType[KnowledgeNodeType.NOTE.id] ?: 0,
            insightCount = insightCount,
            claimCount = claimCount,
            evidenceCount = evidenceCount,
            lastUpdatedMillis = lastUpdated
        )
    }

    @Synchronized
    fun clearAll() {
        runInTransaction { db ->
            db.delete(TABLE_CLAIMS, null, null)
            db.delete(TABLE_EVIDENCE, null, null)
            db.delete(TABLE_ALIASES, null, null)
            db.delete(TABLE_FAILURES, null, null)
            db.delete(TABLE_EDGES, null, null)
            db.delete(TABLE_NODES, null, null)
            db.delete(TABLE_INSIGHTS, null, null)
            db.delete(TABLE_EVOLUTION, null, null)
            db.delete(TABLE_INGESTED, null, null)
        }
        KnowledgeGraphEvents.notifyUpdated()
    }

    private fun getNodeInternal(db: SQLiteDatabase, id: String): KnowledgeNode? {
        db.rawQuery("SELECT * FROM $TABLE_NODES WHERE id = ? LIMIT 1", arrayOf(id)).use { c ->
            return if (c.moveToFirst()) c.toKnowledgeNode() else null
        }
    }

    private fun getEdgeInternal(
        db: SQLiteDatabase,
        sourceId: String,
        targetId: String,
        relationType: KnowledgeRelationType
    ): KnowledgeEdge? {
        db.rawQuery(
            "SELECT * FROM $TABLE_EDGES WHERE source_id = ? AND target_id = ? AND relation_type = ? LIMIT 1",
            arrayOf(sourceId, targetId, relationType.id)
        ).use { c ->
            return if (c.moveToFirst()) c.toKnowledgeEdge() else null
        }
    }

    private fun KnowledgeNode.toContentValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("type", type.id)
        put("canonical_key", canonicalKey)
        put("label", label)
        put("summary", summary)
        put("metadata_json", metadataJson)
        put("strength", strength)
        put("confidence", confidence)
        put("evidence_count", evidenceCount)
        put("access_count", accessCount)
        put("first_seen_millis", firstSeenMillis)
        put("last_seen_millis", lastSeenMillis)
        put("last_accessed_millis", lastAccessedMillis)
        put("updated_at_millis", updatedAtMillis)
    }

    private fun KnowledgeEdge.toContentValues(): ContentValues = ContentValues().apply {
        put("source_id", sourceId)
        put("target_id", targetId)
        put("relation_type", relationType.id)
        put("weight", weight)
        put("confidence", confidence)
        put("evidence_count", evidenceCount)
        put("first_seen_millis", firstSeenMillis)
        put("last_seen_millis", lastSeenMillis)
        put("context_note", contextNote)
    }

    private fun KnowledgeEvidence.toContentValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("media_uri", mediaUri)
        put("modality", modality.id)
        put("quote", quote)
        put("bbox_json", bboxJson)
        put("extractor_version", extractorVersion)
        put("extractor_id", extractorId)
        put("validation_status", validationStatus)
        put("confidence", confidence)
        put("observed_at_millis", observedAtMillis)
    }

    private fun KnowledgeClaim.toContentValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("media_uri", mediaUri)
        put("subject_node_id", subjectNodeId)
        put("predicate", predicate)
        put("object_node_id", objectNodeId)
        put("object_text", objectText)
        put("claim_text", claimText)
        put("evidence_id", evidenceId)
        put("assertion_status", assertionStatus)
        put("valid_from_millis", validFromMillis)
        put("valid_to_millis", validToMillis)
        put("confidence", confidence)
        put("observed_at_millis", observedAtMillis)
    }

    private fun Cursor.toKnowledgeNode(): KnowledgeNode = KnowledgeNode(
        id = getString(getColumnIndexOrThrow("id")),
        type = KnowledgeNodeType.fromId(getString(getColumnIndexOrThrow("type"))),
        canonicalKey = getString(getColumnIndexOrThrow("canonical_key")),
        label = getString(getColumnIndexOrThrow("label")),
        summary = getString(getColumnIndexOrThrow("summary")),
        metadataJson = getString(getColumnIndexOrThrow("metadata_json")),
        strength = getFloat(getColumnIndexOrThrow("strength")),
        confidence = getFloat(getColumnIndexOrThrow("confidence")),
        evidenceCount = getInt(getColumnIndexOrThrow("evidence_count")),
        accessCount = getInt(getColumnIndexOrThrow("access_count")),
        firstSeenMillis = getLong(getColumnIndexOrThrow("first_seen_millis")),
        lastSeenMillis = getLong(getColumnIndexOrThrow("last_seen_millis")),
        lastAccessedMillis = getLong(getColumnIndexOrThrow("last_accessed_millis")),
        updatedAtMillis = getLong(getColumnIndexOrThrow("updated_at_millis"))
    )

    private fun Cursor.toKnowledgeEdge(): KnowledgeEdge = KnowledgeEdge(
        sourceId = getString(getColumnIndexOrThrow("source_id")),
        targetId = getString(getColumnIndexOrThrow("target_id")),
        relationType = KnowledgeRelationType.fromId(getString(getColumnIndexOrThrow("relation_type"))),
        weight = getFloat(getColumnIndexOrThrow("weight")),
        confidence = getFloat(getColumnIndexOrThrow("confidence")),
        evidenceCount = getInt(getColumnIndexOrThrow("evidence_count")),
        firstSeenMillis = getLong(getColumnIndexOrThrow("first_seen_millis")),
        lastSeenMillis = getLong(getColumnIndexOrThrow("last_seen_millis")),
        contextNote = getString(getColumnIndexOrThrow("context_note"))
    )

    private fun Cursor.toKnowledgeEvidence(): KnowledgeEvidence = KnowledgeEvidence(
        id = getString(getColumnIndexOrThrow("id")),
        mediaUri = getString(getColumnIndexOrThrow("media_uri")),
        modality = KnowledgeModality.fromId(getString(getColumnIndexOrThrow("modality"))),
        quote = getString(getColumnIndexOrThrow("quote")),
        bboxJson = getColumnIndex("bbox_json").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) },
        extractorVersion = getString(getColumnIndexOrThrow("extractor_version")),
        extractorId = getColumnIndex("extractor_id").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }.orEmpty(),
        validationStatus = getColumnIndex("validation_status").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }
            ?: EvidenceValidationStatus.UNVERIFIED,
        confidence = getFloat(getColumnIndexOrThrow("confidence")),
        observedAtMillis = getLong(getColumnIndexOrThrow("observed_at_millis"))
    )

    private fun Cursor.toGroundedClaim(): GroundedClaim {
        val claim = KnowledgeClaim(
            id = getString(getColumnIndexOrThrow("id")),
            mediaUri = getString(getColumnIndexOrThrow("media_uri")),
            subjectNodeId = getString(getColumnIndexOrThrow("subject_node_id")),
            predicate = getString(getColumnIndexOrThrow("predicate")),
            objectNodeId = getColumnIndex("object_node_id").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) },
            objectText = getString(getColumnIndexOrThrow("object_text")),
            claimText = getString(getColumnIndexOrThrow("claim_text")),
            evidenceId = getString(getColumnIndexOrThrow("evidence_id")),
            assertionStatus = getColumnIndex("assertion_status").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) } ?: "asserted",
            validFromMillis = getColumnIndex("valid_from_millis").takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) },
            validToMillis = getColumnIndex("valid_to_millis").takeIf { it >= 0 && !isNull(it) }?.let { getLong(it) },
            confidence = getFloat(getColumnIndexOrThrow("confidence")),
            observedAtMillis = getLong(getColumnIndexOrThrow("observed_at_millis"))
        )
        val modIdx = getColumnIndex("modality")
        val evidence = if (modIdx >= 0 && !isNull(modIdx)) {
            KnowledgeEvidence(
                id = claim.evidenceId,
                mediaUri = claim.mediaUri,
                modality = KnowledgeModality.fromId(getString(modIdx)),
                quote = getString(getColumnIndexOrThrow("quote")),
                bboxJson = getColumnIndex("bbox_json").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) },
                extractorVersion = getString(getColumnIndexOrThrow("extractor_version")),
                extractorId = getColumnIndex("extractor_id").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }.orEmpty(),
                validationStatus = getColumnIndex("validation_status").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }
                    ?: EvidenceValidationStatus.UNVERIFIED,
                confidence = getFloat(getColumnIndexOrThrow("ev_conf")),
                observedAtMillis = getLong(getColumnIndexOrThrow("ev_ts"))
            )
        } else null
        val subLabel = getColumnIndex("subject_label").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }.orEmpty()
        val objLabel = getColumnIndex("object_label").takeIf { it >= 0 && !isNull(it) }?.let { getString(it) }.orEmpty()
        return GroundedClaim(
            claim = claim,
            evidence = evidence,
            subjectLabel = subLabel,
            objectLabel = objLabel
        )
    }

    private fun Cursor.toKnowledgeInsight(): KnowledgeInsight = KnowledgeInsight(
        id = getString(getColumnIndexOrThrow("id")),
        title = getString(getColumnIndexOrThrow("title")),
        body = getString(getColumnIndexOrThrow("body")),
        category = KnowledgeInsightCategory.fromId(getString(getColumnIndexOrThrow("category"))),
        confidence = getFloat(getColumnIndexOrThrow("confidence")),
        relatedNodeIds = parseJsonStringList(getString(getColumnIndexOrThrow("related_node_ids_json"))),
        sourceUris = parseJsonStringList(getString(getColumnIndexOrThrow("source_uris_json"))),
        createdAtMillis = getLong(getColumnIndexOrThrow("created_at_millis")),
        updatedAtMillis = getLong(getColumnIndexOrThrow("updated_at_millis")),
        isPinned = getInt(getColumnIndexOrThrow("is_pinned")) == 1,
        isUserAuthored = getInt(getColumnIndexOrThrow("is_user_authored")) == 1
    )

    private fun parseJsonStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "").trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        const val DB_NAME = "emre_knowledge_graph.db"
        private const val DB_VERSION = 3
        private const val TABLE_NODES = "kg_nodes"
        private const val TABLE_EDGES = "kg_edges"
        private const val TABLE_EVIDENCE = "kg_evidence"
        private const val TABLE_CLAIMS = "kg_claims"
        private const val TABLE_ALIASES = "kg_aliases"
        private const val TABLE_FAILURES = "kg_extraction_failures"
        private const val TABLE_INSIGHTS = "kg_insights"
        private const val TABLE_EVOLUTION = "kg_evolution_log"
        private const val TABLE_INGESTED = "kg_ingested_media"

        const val MODE_OFFLINE = "offline"
        const val MODE_MULTIMODAL = "multimodal"

        @Volatile
        private var sharedInstance: KnowledgeGraphStore? = null

        @Volatile
        private var sharedAppContext: Context? = null

        fun resetInstanceForRestore() {
            synchronized(this) {
                sharedInstance?.let { runCatching { it.close() } }
                sharedInstance = null
                sharedAppContext = null
            }
        }

        fun getInstance(context: Context): KnowledgeGraphStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    KnowledgeGraphStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}
