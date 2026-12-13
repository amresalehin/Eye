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
        createV3FtsTable(db)
        createV4OverrideSchema(db)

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
            createV3FtsTable(db)
            rebuildFtsIndex(db)
        }
        if (oldVersion < 4) {
            createV4OverrideSchema(db)
        }
        if (oldVersion < 5) {
            db.execSQL("DROP TABLE IF EXISTS $TABLE_FTS")
            createV3FtsTable(db)
            rebuildFtsIndex(db)
        }
    }

    private fun createV4OverrideSchema(db: SQLiteDatabase) {
        if (!hasColumn(db, TABLE_NODES, "source")) {
            db.execSQL("ALTER TABLE $TABLE_NODES ADD COLUMN source TEXT NOT NULL DEFAULT 'auto_extracted'")
        }
        if (!hasColumn(db, TABLE_NODES, "is_pinned")) {
            db.execSQL("ALTER TABLE $TABLE_NODES ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0")
        }
        if (!hasColumn(db, TABLE_NODES, "is_muted")) {
            db.execSQL("ALTER TABLE $TABLE_NODES ADD COLUMN is_muted INTEGER NOT NULL DEFAULT 0")
        }
        if (!hasColumn(db, TABLE_CLAIMS, "source")) {
            db.execSQL("ALTER TABLE $TABLE_CLAIMS ADD COLUMN source TEXT NOT NULL DEFAULT 'auto_extracted'")
        }
        if (!hasColumn(db, TABLE_INSIGHTS, "source")) {
            db.execSQL("ALTER TABLE $TABLE_INSIGHTS ADD COLUMN source TEXT NOT NULL DEFAULT 'auto_extracted'")
        }
        if (!hasColumn(db, TABLE_INSIGHTS, "is_muted")) {
            db.execSQL("ALTER TABLE $TABLE_INSIGHTS ADD COLUMN is_muted INTEGER NOT NULL DEFAULT 0")
        }
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_FACT_OVERRIDES (
                id TEXT PRIMARY KEY,
                target_kind TEXT NOT NULL,
                target_id TEXT NOT NULL,
                action TEXT NOT NULL,
                source TEXT NOT NULL DEFAULT 'user_verified',
                override_label TEXT,
                override_body TEXT,
                reason TEXT NOT NULL DEFAULT '',
                created_at_millis INTEGER NOT NULL DEFAULT 0,
                updated_at_millis INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_kg_overrides_target ON $TABLE_FACT_OVERRIDES(target_kind, target_id, action)"
        )
    }

    private fun createV3FtsTable(db: SQLiteDatabase) {
        val unicodeCreated = runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                    entity_id,
                    kind,
                    title,
                    body,
                    notindexed=entity_id,
                    notindexed=kind,
                    tokenize=unicode61
                )
                """.trimIndent()
            )
            true
        }.getOrDefault(false)
        if (!unicodeCreated) {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                    entity_id,
                    kind,
                    title,
                    body,
                    notindexed=entity_id,
                    notindexed=kind
                )
                """.trimIndent()
            )
        }
    }

    private fun syncNodeFts(db: SQLiteDatabase, node: KnowledgeNode) {
        if (node.type == KnowledgeNodeType.MEDIA) return
        db.delete(TABLE_FTS, "entity_id = ? AND kind = ?", arrayOf(node.id, "node"))
        if (node.isMuted) return
        val cv = ContentValues().apply {
            put("entity_id", node.id)
            put("kind", "node")
            put("title", node.label)
            put("body", node.summary)
        }
        db.insert(TABLE_FTS, null, cv)
    }

    private fun syncAliasFts(db: SQLiteDatabase, aliasKey: String, nodeId: String, rawAlias: String) {
        db.delete(TABLE_FTS, "entity_id = ? AND kind = ?", arrayOf(aliasKey, "alias"))
        val cv = ContentValues().apply {
            put("entity_id", aliasKey)
            put("kind", "alias")
            put("title", rawAlias)
            put("body", nodeId)
        }
        db.insert(TABLE_FTS, null, cv)
    }

    private fun syncClaimFts(db: SQLiteDatabase, claim: KnowledgeClaim, quote: String) {
        db.delete(TABLE_FTS, "entity_id = ? AND kind = ?", arrayOf(claim.id, "claim"))
        val cv = ContentValues().apply {
            put("entity_id", claim.id)
            put("kind", "claim")
            put("title", claim.claimText)
            put("body", listOf(claim.objectText, quote).filter { it.isNotBlank() }.joinToString(" "))
        }
        db.insert(TABLE_FTS, null, cv)
    }

    private fun deleteFtsEntries(db: SQLiteDatabase, kind: String, entityIds: Collection<String>) {
        if (entityIds.isEmpty()) return
        entityIds.distinct().chunked(400).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            db.delete(TABLE_FTS, "kind = ? AND entity_id IN ($ph)", arrayOf(kind) + chunk.toTypedArray())
        }
    }

    private fun rebuildFtsIndex(db: SQLiteDatabase) {
        db.delete(TABLE_FTS, null, null)
        db.rawQuery(
            "SELECT id, label, summary FROM $TABLE_NODES WHERE type != ? AND is_muted = 0",
            arrayOf(KnowledgeNodeType.MEDIA.id)
        ).use { c ->
            while (c.moveToNext()) {
                val cv = ContentValues().apply {
                    put("entity_id", c.getString(0))
                    put("kind", "node")
                    put("title", c.getString(1) ?: "")
                    put("body", c.getString(2) ?: "")
                }
                db.insert(TABLE_FTS, null, cv)
            }
        }
        db.rawQuery(
            """
            SELECT a.alias_key, a.node_id, a.raw_alias
            FROM $TABLE_ALIASES a
            INNER JOIN $TABLE_NODES n ON n.id = a.node_id
            WHERE n.is_muted = 0
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val cv = ContentValues().apply {
                    put("entity_id", c.getString(0))
                    put("kind", "alias")
                    put("title", c.getString(2) ?: "")
                    put("body", c.getString(1) ?: "")
                }
                db.insert(TABLE_FTS, null, cv)
            }
        }
        db.rawQuery(
            """
            SELECT c.id, c.claim_text, c.object_text, COALESCE(e.quote, '')
            FROM $TABLE_CLAIMS c
            LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                val cv = ContentValues().apply {
                    put("entity_id", c.getString(0))
                    put("kind", "claim")
                    put("title", c.getString(1) ?: "")
                    put("body", listOf(c.getString(2) ?: "", c.getString(3) ?: "").filter { it.isNotBlank() }.joinToString(" "))
                }
                db.insert(TABLE_FTS, null, cv)
            }
        }
    }

    private fun buildFtsMatchQuery(tokens: List<String>, useAnd: Boolean = false): String? {
        val clean = tokens
            .flatMap { it.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")) }
            .filter { it.length >= 2 && it !in FTS_RESERVED_OPERATORS }
            .distinct()
            .take(6)
        if (clean.isEmpty()) return null
        val joiner = if (useAnd) " AND " else " OR "
        return clean.joinToString(joiner) { tok ->
            if (tok.length >= 4) "$tok*" else tok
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
            syncNodeFts(db, node)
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
            // Never overwrite USER_VERIFIED label/summary during automated re-indexing.
            val isUserVerified = existing.source == KnowledgeSource.USER_VERIFIED
            val finalLabel = if (isUserVerified) {
                existing.label
            } else if (label.isNotBlank()) {
                label.trim()
            } else {
                existing.label
            }
            val finalSummary = if (isUserVerified && existing.summary.isNotBlank()) {
                existing.summary
            } else {
                mergedSummary
            }
            val updated = existing.copy(
                label = finalLabel,
                summary = finalSummary,
                metadataJson = mergedMetadata,
                strength = nextStrength,
                confidence = if (isUserVerified) max(existing.confidence, 0.98f) else nextConfidence,
                evidenceCount = nextEvidence,
                firstSeenMillis = if (existing.firstSeenMillis > 0L) min(existing.firstSeenMillis, effectiveSeen) else effectiveSeen,
                lastSeenMillis = max(existing.lastSeenMillis, effectiveSeen),
                updatedAtMillis = now
            )
            db.insertWithOnConflict(TABLE_NODES, null, updated.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            syncNodeFts(db, updated)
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
        val oldClaimIds = ArrayList<String>()
        db.rawQuery(
            "SELECT id FROM $TABLE_CLAIMS WHERE media_uri = ? AND source != ?",
            arrayOf(mediaUri, KnowledgeSource.USER_VERIFIED.id)
        ).use { c ->
            while (c.moveToNext()) oldClaimIds.add(c.getString(0))
        }
        deleteFtsEntries(db, "claim", oldClaimIds)
        db.delete(
            TABLE_CLAIMS,
            "media_uri = ? AND source != ?",
            arrayOf(mediaUri, KnowledgeSource.USER_VERIFIED.id)
        )
        db.delete(
            TABLE_EVIDENCE,
            "media_uri = ? AND id NOT IN (SELECT evidence_id FROM $TABLE_CLAIMS WHERE media_uri = ? AND source = ?)",
            arrayOf(mediaUri, mediaUri, KnowledgeSource.USER_VERIFIED.id)
        )
        val evidenceQuoteById = HashMap<String, String>(evidenceList.size)
        for (ev in evidenceList) {
            db.insertWithOnConflict(TABLE_EVIDENCE, null, ev.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            evidenceQuoteById[ev.id] = ev.quote
        }
        for (claim in claims) {
            db.insertWithOnConflict(TABLE_CLAIMS, null, claim.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            syncClaimFts(db, claim, evidenceQuoteById[claim.evidenceId].orEmpty())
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
        db: SQLiteDatabase = writableDatabase,
        allowOverwrite: Boolean = false
    ) {
        val cleanKey = aliasKey.trim()
        if (cleanKey.isBlank() || nodeId.isBlank()) return
        if (!allowOverwrite) {
            val existingOwner = db.rawQuery(
                "SELECT node_id FROM $TABLE_ALIASES WHERE alias_key = ? LIMIT 1",
                arrayOf(cleanKey)
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            if (existingOwner != null && existingOwner != nodeId && getNodeInternal(db, existingOwner) != null) {
                return
            }
        }
        val cv = ContentValues().apply {
            put("alias_key", cleanKey)
            put("node_id", nodeId)
            put("raw_alias", rawAlias.trim())
            put("confidence", confidence.coerceIn(0.1f, 1.0f))
        }
        db.insertWithOnConflict(TABLE_ALIASES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        syncAliasFts(db, cleanKey, nodeId, rawAlias.trim())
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
            SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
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
            SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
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
            SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
                   sn.label AS subject_label, onode.label AS object_label
            FROM $TABLE_CLAIMS c
            LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
            LEFT JOIN $TABLE_NODES sn ON sn.id = c.subject_node_id
            LEFT JOIN $TABLE_NODES onode ON onode.id = c.object_node_id
            WHERE COALESCE(sn.is_muted, 0) = 0 AND COALESCE(onode.is_muted, 0) = 0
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

    /**
     * Returns top grounded claims diversified across media items so a single dense document
     * or receipt cannot crowd out the rest of the user's library during AI synthesis.
     */
    fun getDiverseGroundedClaims(limit: Int = 36, maxPerMedia: Int = 3): List<GroundedClaim> {
        val cap = maxPerMedia.coerceAtLeast(1)
        val pool = getTopGroundedClaims(limit = (limit * 4).coerceAtLeast(120))
        val perMediaCount = HashMap<String, Int>()
        val selected = ArrayList<GroundedClaim>(limit)
        for (gc in pool) {
            val count = perMediaCount[gc.claim.mediaUri] ?: 0
            if (count < cap) {
                selected.add(gc)
                perMediaCount[gc.claim.mediaUri] = count + 1
                if (selected.size >= limit) break
            }
        }
        return selected
    }

    /**
     * Searches `kg_fts` across non-media nodes and `kg_aliases` for instant, uncapped
     * recall seeding. Returns `nodeId -> matchedAliasOrNull` (empty string for direct node match).
     */
    fun searchNodeIdsByText(
        query: String,
        queryTokens: List<String>,
        limit: Int = 160
    ): LinkedHashMap<String, String> {
        val result = LinkedHashMap<String, String>()
        val effectiveTokens = queryTokens.ifEmpty { listOf(query) }

        fun runFts(matchExpr: String?) {
            if (matchExpr == null || result.size >= limit) return
            runCatching {
                readableDatabase.rawQuery(
                    """
                    SELECT entity_id, kind, title, body
                    FROM $TABLE_FTS
                    WHERE kind IN ('node', 'alias') AND $TABLE_FTS MATCH ?
                    LIMIT ?
                    """.trimIndent(),
                    arrayOf(matchExpr, (limit * 2).toString())
                ).use { c ->
                    while (c.moveToNext() && result.size < limit) {
                        val entityId = c.getString(0) ?: continue
                        val kind = c.getString(1) ?: continue
                        val title = c.getString(2) ?: ""
                        val body = c.getString(3) ?: ""
                        when (kind) {
                            "node" -> result.putIfAbsent(entityId, "")
                            "alias" -> if (body.isNotBlank()) result.putIfAbsent(body, title)
                        }
                    }
                }
            }
        }

        if (effectiveTokens.size > 1) {
            runFts(buildFtsMatchQuery(effectiveTokens, useAnd = true))
        }
        if (result.size < (limit / 4).coerceAtLeast(8)) {
            runFts(buildFtsMatchQuery(effectiveTokens, useAnd = false))
        }

        // LIKE fallback for non-ASCII/CJK/Indic scripts or substring matches missed by FTS
        val qLower = query.trim().lowercase(Locale.ROOT)
        val hasNonAscii = qLower.any { it.code > 127 }
        if (qLower.isNotEmpty() && (result.isEmpty() || hasNonAscii)) {
            val searchTerms = buildList {
                add(qLower)
                queryTokens.forEach { t ->
                    val clean = t.trim().lowercase(Locale.ROOT)
                    if (clean.length >= 2 && clean !in this) add(clean)
                }
            }.take(6)
            val nodeClauses = ArrayList<String>()
            val nodeArgs = ArrayList<String>().apply { add(KnowledgeNodeType.MEDIA.id) }
            val aliasClauses = ArrayList<String>()
            val aliasArgs = ArrayList<String>()
            for (term in searchTerms) {
                val escaped = term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                val pattern = "%$escaped%"
                nodeClauses.add("(LOWER(label) LIKE ? ESCAPE '\\' OR LOWER(summary) LIKE ? ESCAPE '\\')")
                nodeArgs.add(pattern)
                nodeArgs.add(pattern)
                aliasClauses.add("LOWER(a.raw_alias) LIKE ? ESCAPE '\\'")
                aliasArgs.add(pattern)
            }
            nodeArgs.add(limit.toString())
            runCatching {
                readableDatabase.rawQuery(
                    """
                    SELECT id FROM $TABLE_NODES
                    WHERE type != ? AND is_muted = 0 AND (${nodeClauses.joinToString(" OR ")})
                    ORDER BY is_pinned DESC, strength DESC
                    LIMIT ?
                    """.trimIndent(),
                    nodeArgs.toTypedArray()
                ).use { c ->
                    while (c.moveToNext() && result.size < limit) {
                        val id = c.getString(0) ?: continue
                        result.putIfAbsent(id, "")
                    }
                }
            }
            aliasArgs.add(limit.toString())
            runCatching {
                readableDatabase.rawQuery(
                    """
                    SELECT a.node_id, a.raw_alias
                    FROM $TABLE_ALIASES a
                    INNER JOIN $TABLE_NODES n ON n.id = a.node_id
                    WHERE n.is_muted = 0 AND (${aliasClauses.joinToString(" OR ")})
                    LIMIT ?
                    """.trimIndent(),
                    aliasArgs.toTypedArray()
                ).use { c ->
                    while (c.moveToNext() && result.size < limit) {
                        val nid = c.getString(0) ?: continue
                        val rawAlias = c.getString(1) ?: ""
                        result.putIfAbsent(nid, rawAlias)
                    }
                }
            }
        }
        return result
    }

    fun searchGroundedClaims(
        query: String,
        queryTokens: List<String>,
        limit: Int = 18
    ): List<Pair<GroundedClaim, Float>> {
        val qLower = query.trim().lowercase(Locale.ROOT)
        if (qLower.isEmpty()) return emptyList()
        val candidates = ArrayList<GroundedClaim>()

        // Fast path: FTS4 lookup on claim text & verbatim evidence quotes
        val ftsQuery = buildFtsMatchQuery(queryTokens.ifEmpty { listOf(qLower) })
        if (ftsQuery != null) {
            val ftsClaimIds = ArrayList<String>()
            runCatching {
                readableDatabase.rawQuery(
                    "SELECT entity_id FROM $TABLE_FTS WHERE kind = 'claim' AND $TABLE_FTS MATCH ? LIMIT 200",
                    arrayOf(ftsQuery)
                ).use { c ->
                    while (c.moveToNext()) ftsClaimIds.add(c.getString(0))
                }
            }
            if (ftsClaimIds.isNotEmpty()) {
                ftsClaimIds.distinct().chunked(200).forEach { chunk ->
                    val ph = chunk.joinToString(",") { "?" }
                    readableDatabase.rawQuery(
                        """
                        SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
                               sn.label AS subject_label, onode.label AS object_label
                        FROM $TABLE_CLAIMS c
                        LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
                        LEFT JOIN $TABLE_NODES sn ON sn.id = c.subject_node_id
                        LEFT JOIN $TABLE_NODES onode ON onode.id = c.object_node_id
                        WHERE c.id IN ($ph)
                          AND COALESCE(sn.is_muted, 0) = 0
                          AND COALESCE(onode.is_muted, 0) = 0
                        ORDER BY c.confidence DESC, c.observed_at_millis DESC
                        """.trimIndent(),
                        chunk.toTypedArray()
                    ).use { c ->
                        while (c.moveToNext()) candidates.add(c.toGroundedClaim())
                    }
                }
            }
        }

        // Fallback LIKE scan when FTS yields no matches or query contains non-ASCII scripts
        val seenClaimIds = candidates.mapTo(HashSet(candidates.size)) { it.claim.id }
        if (candidates.isEmpty() || qLower.any { it.code > 127 }) {
            val searchTerms = buildList {
                add(qLower)
                queryTokens.forEach { t ->
                    val clean = t.trim().lowercase(Locale.ROOT)
                    if (clean.length >= 2 && clean !in this) add(clean)
                }
            }.take(6)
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
            args.add("250")
            readableDatabase.rawQuery(
                """
                SELECT c.*, e.modality, e.quote, e.bbox_json, e.extractor_version, e.confidence AS ev_conf, e.observed_at_millis AS ev_ts,
                       sn.label AS subject_label, onode.label AS object_label
                FROM $TABLE_CLAIMS c
                LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
                LEFT JOIN $TABLE_NODES sn ON sn.id = c.subject_node_id
                LEFT JOIN $TABLE_NODES onode ON onode.id = c.object_node_id
                WHERE COALESCE(sn.is_muted, 0) = 0
                  AND COALESCE(onode.is_muted, 0) = 0
                  AND (${whereClauses.joinToString(" OR ")})
                ORDER BY c.confidence DESC, c.observed_at_millis DESC
                LIMIT ?
                """.trimIndent(),
                args.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    val gc = c.toGroundedClaim()
                    if (seenClaimIds.add(gc.claim.id)) candidates.add(gc)
                }
            }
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
                db.delete(TABLE_CLAIMS, "source != ?", arrayOf(KnowledgeSource.USER_VERIFIED.id))
                db.delete(
                    TABLE_EVIDENCE,
                    "id NOT IN (SELECT evidence_id FROM $TABLE_CLAIMS WHERE source = ?)",
                    arrayOf(KnowledgeSource.USER_VERIFIED.id)
                )
                db.delete(TABLE_ALIASES, null, null)
                db.delete(TABLE_FAILURES, null, null)
                db.delete(TABLE_INGESTED, null, null)
                db.delete(
                    TABLE_NODES,
                    "type != ? AND source != ? AND is_pinned = 0",
                    arrayOf(KnowledgeNodeType.NOTE.id, KnowledgeSource.USER_VERIFIED.id)
                )
                db.delete(
                    TABLE_EDGES,
                    "source_id NOT IN (SELECT id FROM $TABLE_NODES) OR target_id NOT IN (SELECT id FROM $TABLE_NODES)",
                    null
                )
                db.delete(
                    TABLE_INSIGHTS,
                    "is_user_authored = 0 AND is_pinned = 0 AND source != ?",
                    arrayOf(KnowledgeSource.USER_VERIFIED.id)
                )
            } else {
                scopedUris.distinct().chunked(400).forEach { chunk ->
                    val ph = chunk.joinToString(",") { "?" }
                    val arr = chunk.toTypedArray()
                    db.delete(
                        TABLE_CLAIMS,
                        "media_uri IN ($ph) AND source != ?",
                        arr + arrayOf(KnowledgeSource.USER_VERIFIED.id)
                    )
                    db.delete(
                        TABLE_EVIDENCE,
                        "media_uri IN ($ph) AND id NOT IN (SELECT evidence_id FROM $TABLE_CLAIMS WHERE source = ?)",
                        arr + arrayOf(KnowledgeSource.USER_VERIFIED.id)
                    )
                    db.delete(TABLE_FAILURES, "media_uri IN ($ph)", arr)
                    db.delete(TABLE_INGESTED, "media_uri IN ($ph)", arr)
                    val nodeIds = chunk.map { KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, it) }
                    val idPh = nodeIds.joinToString(",") { "?" }
                    val idArr = nodeIds.toTypedArray()
                    db.delete(TABLE_EDGES, "source_id IN ($idPh) OR target_id IN ($idPh)", idArr + idArr)
                    db.delete(
                        TABLE_NODES,
                        "id IN ($idPh) AND source != ? AND is_pinned = 0",
                        idArr + arrayOf(KnowledgeSource.USER_VERIFIED.id)
                    )
                }
                pruneOrphanedAutoEntities(db)
            }
            rebuildFtsIndex(db)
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

    fun getNodesByType(
        type: KnowledgeNodeType,
        limit: Int = 500,
        includeMuted: Boolean = false
    ): List<KnowledgeNode> {
        val list = ArrayList<KnowledgeNode>()
        val mutedClause = if (includeMuted) "" else "AND is_muted = 0"
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NODES WHERE type = ? $mutedClause ORDER BY is_pinned DESC, strength DESC, last_seen_millis DESC LIMIT ?",
            arrayOf(type.id, limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeNode())
        }
        return list
    }

    fun getAllNonMediaNodes(limit: Int = 1500): List<KnowledgeNode> {
        val list = ArrayList<KnowledgeNode>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_NODES WHERE type != ? AND is_muted = 0 ORDER BY is_pinned DESC, strength DESC, last_seen_millis DESC LIMIT ?",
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
                "SELECT * FROM $TABLE_NODES WHERE is_muted = 0 ORDER BY is_pinned DESC, strength DESC, last_seen_millis DESC LIMIT ?",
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
    fun deleteEdgesByRelation(
        relationType: KnowledgeRelationType,
        sourcePrefix: String? = null,
        db: SQLiteDatabase = writableDatabase
    ) {
        if (sourcePrefix.isNullOrEmpty()) {
            db.delete(TABLE_EDGES, "relation_type = ?", arrayOf(relationType.id))
        } else {
            db.delete(
                TABLE_EDGES,
                "relation_type = ? AND substr(source_id, 1, ?) = ?",
                arrayOf(relationType.id, sourcePrefix.length.toString(), sourcePrefix)
            )
        }
    }

    @Synchronized
    fun deleteNodesByType(type: KnowledgeNodeType, db: SQLiteDatabase = writableDatabase) {
        val ids = ArrayList<String>()
        db.rawQuery("SELECT id FROM $TABLE_NODES WHERE type = ?", arrayOf(type.id)).use { c ->
            while (c.moveToNext()) ids.add(c.getString(0))
        }
        deleteNodeIdsInternal(db, ids)
    }

    @Synchronized
    fun deleteNodeIdsInternal(db: SQLiteDatabase, ids: Collection<String>) {
        val distinct = ids.distinct()
        if (distinct.isEmpty()) return
        distinct.chunked(400).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val arr = chunk.toTypedArray()
            val aliasKeys = ArrayList<String>()
            db.rawQuery("SELECT alias_key FROM $TABLE_ALIASES WHERE node_id IN ($ph)", arr).use { c ->
                while (c.moveToNext()) aliasKeys.add(c.getString(0))
            }
            db.delete(TABLE_EDGES, "source_id IN ($ph) OR target_id IN ($ph)", arr + arr)
            db.delete(TABLE_ALIASES, "node_id IN ($ph)", arr)
            db.delete(TABLE_NODES, "id IN ($ph)", arr)
            deleteFtsEntries(db, "node", chunk)
            deleteFtsEntries(db, "alias", aliasKeys)
        }
    }

    @Synchronized
    fun decrementOrDeleteEdge(
        sourceId: String,
        targetId: String,
        relationType: KnowledgeRelationType,
        db: SQLiteDatabase = writableDatabase
    ) {
        val existing = getEdgeInternal(db, sourceId, targetId, relationType) ?: return
        if (existing.evidenceCount <= 1) {
            deleteEdge(sourceId, targetId, relationType, db = db)
        } else {
            val nextEvidence = existing.evidenceCount - 1
            val scale = nextEvidence.toFloat() / existing.evidenceCount.toFloat()
            val updated = existing.copy(
                evidenceCount = nextEvidence,
                weight = (existing.weight * scale).coerceAtLeast(0.5f)
            )
            db.insertWithOnConflict(TABLE_EDGES, null, updated.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    @Synchronized
    fun setEdgeExact(
        sourceId: String,
        targetId: String,
        relationType: KnowledgeRelationType,
        weight: Float,
        confidence: Float,
        observedAtMillis: Long = System.currentTimeMillis(),
        contextNote: String = "",
        db: SQLiteDatabase = writableDatabase
    ) {
        val existing = getEdgeInternal(db, sourceId, targetId, relationType)
        val firstSeen = existing?.firstSeenMillis?.takeIf { it > 0L } ?: observedAtMillis
        val edge = KnowledgeEdge(
            sourceId = sourceId,
            targetId = targetId,
            relationType = relationType,
            weight = weight.coerceIn(0.1f, 10.0f),
            confidence = confidence.coerceIn(0.05f, 0.99f),
            evidenceCount = 1,
            firstSeenMillis = firstSeen,
            lastSeenMillis = max(existing?.lastSeenMillis ?: 0L, observedAtMillis),
            contextNote = contextNote.trim()
        )
        db.insertWithOnConflict(TABLE_EDGES, null, edge.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getClaimEntityPairsForMedia(
        mediaUri: String,
        db: SQLiteDatabase = readableDatabase
    ): Set<Pair<String, String>> {
        val pairs = HashSet<Pair<String, String>>()
        db.rawQuery(
            "SELECT subject_node_id, object_node_id FROM $TABLE_CLAIMS WHERE media_uri = ? AND object_node_id IS NOT NULL",
            arrayOf(mediaUri)
        ).use { c ->
            while (c.moveToNext()) {
                val subj = c.getString(0) ?: continue
                val obj = c.getString(1) ?: continue
                if (subj != obj) pairs.add(subj to obj)
            }
        }
        return pairs
    }

    fun getClaimLinkedNodeIdsForMedia(
        mediaUri: String,
        db: SQLiteDatabase = readableDatabase
    ): Set<String> {
        val ids = HashSet<String>()
        db.rawQuery(
            "SELECT subject_node_id, object_node_id FROM $TABLE_CLAIMS WHERE media_uri = ?",
            arrayOf(mediaUri)
        ).use { c ->
            while (c.moveToNext()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { ids.add(it) }
                if (!c.isNull(1)) c.getString(1)?.takeIf { it.isNotBlank() }?.let { ids.add(it) }
            }
        }
        return ids
    }

    fun getEpisodesWithMedia(db: SQLiteDatabase = readableDatabase): List<Pair<KnowledgeNode, Set<String>>> {
        val episodes = ArrayList<KnowledgeNode>()
        db.rawQuery("SELECT * FROM $TABLE_NODES WHERE type = ?", arrayOf(KnowledgeNodeType.EPISODE.id)).use { c ->
            while (c.moveToNext()) episodes.add(c.toKnowledgeNode())
        }
        if (episodes.isEmpty()) return emptyList()
        val mediaByEpisode = HashMap<String, MutableSet<String>>()
        db.rawQuery(
            "SELECT source_id, target_id FROM $TABLE_EDGES WHERE relation_type = ?",
            arrayOf(KnowledgeRelationType.PART_OF_EPISODE.id)
        ).use { c ->
            while (c.moveToNext()) {
                val mediaId = c.getString(0) ?: continue
                val epId = c.getString(1) ?: continue
                mediaByEpisode.getOrPut(epId) { HashSet() }.add(mediaId)
            }
        }
        return episodes.map { ep -> ep to (mediaByEpisode[ep.id] ?: emptySet()) }
    }

    @Synchronized
    fun saveNodePreservingState(node: KnowledgeNode, db: SQLiteDatabase = writableDatabase) {
        db.insertWithOnConflict(TABLE_NODES, null, node.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
        syncNodeFts(db, node)
    }

    fun getEdgesByRelationWithPrefix(
        relationType: KnowledgeRelationType,
        sourcePrefix: String,
        db: SQLiteDatabase = readableDatabase
    ): List<KnowledgeEdge> {
        val list = ArrayList<KnowledgeEdge>()
        db.rawQuery(
            "SELECT * FROM $TABLE_EDGES WHERE relation_type = ? AND substr(source_id, 1, ?) = ?",
            arrayOf(relationType.id, sourcePrefix.length.toString(), sourcePrefix)
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeEdge())
        }
        return list
    }

    /**
     * Immediately removes deleted or vaulted media items and all associated claims,
     * verbatim evidence quotes, edges, and newly orphaned auto-extracted entities.
     */
    @Synchronized
    fun deleteMediaBatch(mediaUris: Collection<String>) {
        val distinct = mediaUris.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinct.isEmpty()) return
        runInTransaction { db ->
            deleteMediaRowsInternal(db, distinct)
            pruneOrphanedAutoEntities(db)
            rebuildFtsIndex(db)
        }
        KnowledgeGraphEvents.notifyUpdated()
    }

    private fun deleteMediaRowsInternal(db: SQLiteDatabase, uris: List<String>) {
        uris.chunked(400).forEach { chunk ->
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

    /**
     * Removes auto-extracted entities (concepts, people, places, albums, episodes) that have
     * zero remaining backing media edges or claims, cleans dangling aliases, and reconciles
     * `evidence_count` on surviving auto-extracted entities. User `NOTE` nodes are preserved.
     */
    private fun pruneOrphanedAutoEntities(db: SQLiteDatabase) {
        val orphanIds = ArrayList<String>()
        db.rawQuery(
            """
            SELECT n.id
            FROM $TABLE_NODES n
            WHERE n.type NOT IN (?, ?)
              AND n.source != '${KnowledgeSource.USER_VERIFIED.id}'
              AND n.is_pinned = 0
              AND NOT EXISTS (
                  SELECT 1 FROM $TABLE_EDGES e
                  WHERE (e.source_id = n.id AND e.target_id LIKE 'media:%')
                     OR (e.target_id = n.id AND e.source_id LIKE 'media:%')
                     OR (e.source_id = n.id AND e.target_id LIKE 'note:%')
                     OR (e.target_id = n.id AND e.source_id LIKE 'note:%')
              )
              AND NOT EXISTS (
                  SELECT 1 FROM $TABLE_CLAIMS c
                  WHERE c.subject_node_id = n.id OR c.object_node_id = n.id
              )
            """.trimIndent(),
            arrayOf(KnowledgeNodeType.MEDIA.id, KnowledgeNodeType.NOTE.id)
        ).use { c ->
            while (c.moveToNext()) orphanIds.add(c.getString(0))
        }
        orphanIds.chunked(400).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val arr = chunk.toTypedArray()
            db.delete(TABLE_EDGES, "source_id IN ($ph) OR target_id IN ($ph)", arr + arr)
            db.delete(TABLE_ALIASES, "node_id IN ($ph)", arr)
            db.delete(TABLE_NODES, "id IN ($ph)", arr)
        }
        // Remove any aliases pointing to non-existent nodes
        db.execSQL("DELETE FROM $TABLE_ALIASES WHERE node_id NOT IN (SELECT id FROM $TABLE_NODES)")
        // Reconcile evidence_count on surviving auto-extracted nodes using total backing observations
        // (sum of media edge evidence counts and backing claims) rather than distinct edge count alone.
        db.execSQL(
            """
            UPDATE $TABLE_NODES
            SET evidence_count = MAX(
                1,
                MAX(
                    COALESCE((SELECT SUM(e.evidence_count) FROM $TABLE_EDGES e
                              WHERE (e.source_id = $TABLE_NODES.id AND e.target_id LIKE 'media:%')
                                 OR (e.target_id = $TABLE_NODES.id AND e.source_id LIKE 'media:%')), 0),
                    (SELECT COUNT(*) FROM $TABLE_CLAIMS c
                     WHERE c.subject_node_id = $TABLE_NODES.id OR c.object_node_id = $TABLE_NODES.id)
                )
            )
            WHERE type NOT IN ('${KnowledgeNodeType.MEDIA.id}', '${KnowledgeNodeType.NOTE.id}')
              AND source != '${KnowledgeSource.USER_VERIFIED.id}'
              AND is_pinned = 0
              AND evidence_count > MAX(
                    COALESCE((SELECT SUM(e.evidence_count) FROM $TABLE_EDGES e
                              WHERE (e.source_id = $TABLE_NODES.id AND e.target_id LIKE 'media:%')
                                 OR (e.target_id = $TABLE_NODES.id AND e.source_id LIKE 'media:%')), 0),
                    (SELECT COUNT(*) FROM $TABLE_CLAIMS c
                     WHERE c.subject_node_id = $TABLE_NODES.id OR c.object_node_id = $TABLE_NODES.id)
              )
            """.trimIndent()
        )
    }

    /**
     * Batch-fetches up to [maxPerNode] linked media URIs for every requested node ID
     * in a single SQL query per chunk, eliminating N+1 neighbor lookups on UI refresh.
     */
    fun getPreviewMediaUrisForNodes(
        nodeIds: Collection<String>,
        maxPerNode: Int = 6
    ): Map<String, List<String>> {
        val distinct = nodeIds.distinct()
        if (distinct.isEmpty()) return emptyMap()
        val mutedUris = getMutedMediaUris()
        val initialCap = maxPerNode.coerceIn(1, 32)
        val result = LinkedHashMap<String, LinkedHashSet<String>>(distinct.size)
        distinct.forEach { result[it] = LinkedHashSet(initialCap) }

        fun addUri(nodeId: String, uri: String?) {
            if (uri.isNullOrBlank() || uri in mutedUris) return
            val bucket = result[nodeId] ?: return
            if (bucket.size < maxPerNode) {
                bucket.add(uri)
            }
        }

        // Pass 1: Direct 1-hop edges to MEDIA nodes
        distinct.chunked(400).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val args = (chunk + chunk).toTypedArray()
            readableDatabase.rawQuery(
                """
                SELECT e.source_id AS node_id, m.canonical_key AS media_uri, e.weight AS w
                FROM $TABLE_EDGES e
                INNER JOIN $TABLE_NODES m ON m.id = e.target_id AND m.type = '${KnowledgeNodeType.MEDIA.id}'
                WHERE e.source_id IN ($ph)
                UNION ALL
                SELECT e.target_id AS node_id, m.canonical_key AS media_uri, e.weight AS w
                FROM $TABLE_EDGES e
                INNER JOIN $TABLE_NODES m ON m.id = e.source_id AND m.type = '${KnowledgeNodeType.MEDIA.id}'
                WHERE e.target_id IN ($ph)
                ORDER BY w DESC
                """.trimIndent(),
                args
            ).use { c ->
                while (c.moveToNext()) {
                    addUri(c.getString(0) ?: continue, c.getString(1))
                }
            }
        }

        // Pass 2: Grounded claims referencing the node as subject or object (covers multimodal claims without direct MEDIA edge)
        val needingClaims = distinct.filter { (result[it]?.size ?: 0) < maxPerNode }
        needingClaims.chunked(400).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val args = (chunk + chunk).toTypedArray()
            readableDatabase.rawQuery(
                """
                SELECT subject_node_id AS node_id, media_uri, confidence AS score
                FROM $TABLE_CLAIMS
                WHERE subject_node_id IN ($ph)
                UNION ALL
                SELECT object_node_id AS node_id, media_uri, confidence AS score
                FROM $TABLE_CLAIMS
                WHERE object_node_id IN ($ph)
                ORDER BY score DESC
                """.trimIndent(),
                args
            ).use { c ->
                while (c.moveToNext()) {
                    addUri(c.getString(0) ?: continue, c.getString(1))
                }
            }
        }

        // Pass 3: 2-hop neighbor media fallback for nodes still missing any thumbnail (e.g. episodes/clusters/concepts linked via entities)
        val stillEmpty = distinct.filter { result[it].isNullOrEmpty() }
        stillEmpty.chunked(200).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            val args = (chunk + chunk).toTypedArray()
            val neighborsByOrigin = HashMap<String, MutableList<String>>(chunk.size)
            val allNeighborIds = LinkedHashSet<String>()
            readableDatabase.rawQuery(
                """
                SELECT source_id AS origin_id, target_id AS neighbor_id, weight AS w
                FROM $TABLE_EDGES
                WHERE source_id IN ($ph)
                UNION ALL
                SELECT target_id AS origin_id, source_id AS neighbor_id, weight AS w
                FROM $TABLE_EDGES
                WHERE target_id IN ($ph)
                ORDER BY w DESC
                """.trimIndent(),
                args
            ).use { c ->
                while (c.moveToNext()) {
                    val origin = c.getString(0) ?: continue
                    val neighbor = c.getString(1) ?: continue
                    if (neighbor == origin) continue
                    val list = neighborsByOrigin.getOrPut(origin) { ArrayList(6) }
                    if (list.size < 6 && neighbor !in list) {
                        list.add(neighbor)
                        allNeighborIds.add(neighbor)
                    }
                }
            }
            if (allNeighborIds.isNotEmpty()) {
                val neighborMedia = HashMap<String, LinkedHashSet<String>>()
                allNeighborIds.toList().chunked(400).forEach { nChunk ->
                    val nPh = nChunk.joinToString(",") { "?" }
                    val nArgs = (nChunk + nChunk).toTypedArray()
                    readableDatabase.rawQuery(
                        """
                        SELECT e.source_id AS node_id, m.canonical_key AS media_uri, e.weight AS w
                        FROM $TABLE_EDGES e
                        INNER JOIN $TABLE_NODES m ON m.id = e.target_id AND m.type = '${KnowledgeNodeType.MEDIA.id}'
                        WHERE e.source_id IN ($nPh)
                        UNION ALL
                        SELECT e.target_id AS node_id, m.canonical_key AS media_uri, e.weight AS w
                        FROM $TABLE_EDGES e
                        INNER JOIN $TABLE_NODES m ON m.id = e.source_id AND m.type = '${KnowledgeNodeType.MEDIA.id}'
                        WHERE e.target_id IN ($nPh)
                        ORDER BY w DESC
                        """.trimIndent(),
                        nArgs
                    ).use { c ->
                        while (c.moveToNext()) {
                            val nid = c.getString(0) ?: continue
                            val uri = c.getString(1) ?: continue
                            if (uri in mutedUris) continue
                            val list = neighborMedia.getOrPut(nid) { LinkedHashSet(initialCap) }
                            if (list.size < maxPerNode) list.add(uri)
                        }
                    }
                }
                for ((origin, neighbors) in neighborsByOrigin) {
                    for (neighbor in neighbors) {
                        for (uri in neighborMedia[neighbor].orEmpty()) {
                            addUri(origin, uri)
                        }
                        if ((result[origin]?.size ?: 0) >= maxPerNode) break
                    }
                }
            }
        }
        return result.mapValues { it.value.toList() }
    }

    /**
     * Renames a node (and optionally updates its summary). For non-NOTE nodes, registers the
     * previous label as an alias so future extraction/recall still resolves to this node.
     */
    @Synchronized
    fun renameNode(nodeId: String, newLabel: String, newSummary: String? = null): Boolean {
        val cleanLabel = newLabel.trim()
        if (cleanLabel.isEmpty()) return false
        var updated = false
        runInTransaction { db ->
            val existing = getNodeInternal(db, nodeId) ?: return@runInTransaction
            val now = System.currentTimeMillis()
            val finalSummary = newSummary?.trim() ?: existing.summary
            val nextNode = existing.copy(
                label = cleanLabel,
                summary = finalSummary,
                source = KnowledgeSource.USER_VERIFIED,
                confidence = max(existing.confidence, 0.98f),
                updatedAtMillis = now
            )
            db.insertWithOnConflict(TABLE_NODES, null, nextNode.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            syncNodeFts(db, nextNode)

            if (existing.type != KnowledgeNodeType.NOTE && existing.type != KnowledgeNodeType.MEDIA) {
                for (v in MultimodalKnowledgeExtractor.canonicalAliasVariants(existing.label, existing.type)) {
                    registerAlias("${existing.type.id}:$v", nodeId, existing.label, 0.92f, db, allowOverwrite = true)
                }
                for (v in MultimodalKnowledgeExtractor.canonicalAliasVariants(cleanLabel, existing.type)) {
                    registerAlias("${existing.type.id}:$v", nodeId, cleanLabel, 0.96f, db, allowOverwrite = true)
                }
            }
            if (existing.type == KnowledgeNodeType.NOTE) {
                val insightCv = ContentValues().apply {
                    put("title", cleanLabel)
                    put("body", finalSummary)
                    put("updated_at_millis", now)
                }
                db.update(TABLE_INSIGHTS, insightCv, "id = ?", arrayOf("user_$nodeId"))
            }
            updated = true
        }
        if (updated) KnowledgeGraphEvents.notifyUpdated(nodeId)
        return updated
    }

    /**
     * Deletes a node along with all incident edges, aliases, subject claims, and (for NOTE nodes)
     * its mirrored user insight row.
     */
    @Synchronized
    fun deleteNode(nodeId: String) {
        runInTransaction { db ->
            val existing = getNodeInternal(db, nodeId)
            db.delete(TABLE_EDGES, "source_id = ? OR target_id = ?", arrayOf(nodeId, nodeId))
            db.delete(TABLE_ALIASES, "node_id = ?", arrayOf(nodeId))
            db.delete(TABLE_CLAIMS, "subject_node_id = ?", arrayOf(nodeId))
            val objNullCv = ContentValues().apply { putNull("object_node_id") }
            db.update(TABLE_CLAIMS, objNullCv, "object_node_id = ?", arrayOf(nodeId))
            db.delete(TABLE_NODES, "id = ?", arrayOf(nodeId))
            if (existing?.type == KnowledgeNodeType.NOTE) {
                db.delete(TABLE_INSIGHTS, "id = ?", arrayOf("user_$nodeId"))
            }
            rebuildFtsIndex(db)
        }
        KnowledgeGraphEvents.notifyUpdated(nodeId)
    }

    /**
     * Merges [sourceNodeId] into [targetNodeId], transferring all edges, claims, aliases, and
     * accumulated strength/evidence while registering the merged label as an alias of the target.
     */
    @Synchronized
    fun mergeNodes(sourceNodeId: String, targetNodeId: String): Boolean {
        if (sourceNodeId == targetNodeId) return false
        var merged = false
        runInTransaction { db ->
            val source = getNodeInternal(db, sourceNodeId) ?: return@runInTransaction
            val target = getNodeInternal(db, targetNodeId) ?: return@runInTransaction
            if (source.type == KnowledgeNodeType.MEDIA || target.type == KnowledgeNodeType.MEDIA) return@runInTransaction
            val now = System.currentTimeMillis()

            // Rewire all edges from source to target
            val sourceEdges = ArrayList<KnowledgeEdge>()
            db.rawQuery(
                "SELECT * FROM $TABLE_EDGES WHERE source_id = ? OR target_id = ?",
                arrayOf(sourceNodeId, sourceNodeId)
            ).use { c ->
                while (c.moveToNext()) sourceEdges.add(c.toKnowledgeEdge())
            }
            for (edge in sourceEdges) {
                val newSrc = if (edge.sourceId == sourceNodeId) targetNodeId else edge.sourceId
                val newDst = if (edge.targetId == sourceNodeId) targetNodeId else edge.targetId
                if (newSrc != newDst) {
                    val existing = getEdgeInternal(db, newSrc, newDst, edge.relationType)
                    val mergedEdge = if (existing == null) {
                        edge.copy(sourceId = newSrc, targetId = newDst)
                    } else {
                        val nextEvidence = existing.evidenceCount + edge.evidenceCount
                        existing.copy(
                            weight = KnowledgeMemoryDynamics.reinforceEdgeWeight(
                                currentWeight = existing.weight,
                                delta = edge.weight * 0.35f,
                                newEvidenceCount = nextEvidence
                            ),
                            confidence = KnowledgeMemoryDynamics.fuseConfidence(existing.confidence, edge.confidence),
                            evidenceCount = nextEvidence,
                            firstSeenMillis = when {
                                existing.firstSeenMillis > 0L && edge.firstSeenMillis > 0L ->
                                    min(existing.firstSeenMillis, edge.firstSeenMillis)
                                existing.firstSeenMillis > 0L -> existing.firstSeenMillis
                                else -> edge.firstSeenMillis
                            },
                            lastSeenMillis = max(existing.lastSeenMillis, edge.lastSeenMillis),
                            contextNote = existing.contextNote.ifBlank { edge.contextNote }
                        )
                    }
                    db.insertWithOnConflict(TABLE_EDGES, null, mergedEdge.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.delete(TABLE_EDGES, "source_id = ? OR target_id = ?", arrayOf(sourceNodeId, sourceNodeId))

            // Rewire claims and aliases
            val subjCv = ContentValues().apply { put("subject_node_id", targetNodeId) }
            db.update(TABLE_CLAIMS, subjCv, "subject_node_id = ?", arrayOf(sourceNodeId))
            val objCv = ContentValues().apply { put("object_node_id", targetNodeId) }
            db.update(TABLE_CLAIMS, objCv, "object_node_id = ?", arrayOf(sourceNodeId))
            val movedAliases = ArrayList<Pair<String, String>>()
            db.rawQuery(
                "SELECT alias_key, raw_alias FROM $TABLE_ALIASES WHERE node_id = ?",
                arrayOf(sourceNodeId)
            ).use { c ->
                while (c.moveToNext()) {
                    movedAliases.add(c.getString(0) to c.getString(1))
                }
            }
            val aliasCv = ContentValues().apply { put("node_id", targetNodeId) }
            db.update(TABLE_ALIASES, aliasCv, "node_id = ?", arrayOf(sourceNodeId))
            for ((aliasKey, rawAlias) in movedAliases) {
                syncAliasFts(db, aliasKey, rawAlias, targetNodeId)
            }

            // Register source label variants as aliases of target (for both target and source types)
            for (v in MultimodalKnowledgeExtractor.canonicalAliasVariants(source.label, target.type)) {
                registerAlias("${target.type.id}:$v", targetNodeId, source.label, 0.92f, db, allowOverwrite = true)
                if (source.type != target.type) {
                    registerAlias("${source.type.id}:$v", targetNodeId, source.label, 0.92f, db, allowOverwrite = true)
                }
            }

            // Combine strength/evidence/timestamps on target
            val mergedSummary = when {
                target.summary.isNotBlank() -> target.summary
                else -> source.summary
            }
            val mergedSource = if (target.source == KnowledgeSource.USER_VERIFIED ||
                source.source == KnowledgeSource.USER_VERIFIED
            ) {
                KnowledgeSource.USER_VERIFIED
            } else {
                KnowledgeSource.AUTO_EXTRACTED
            }
            val updatedTarget = target.copy(
                summary = mergedSummary,
                strength = KnowledgeMemoryDynamics.reinforceStrength(
                    target.strength,
                    delta = source.strength * 0.4f,
                    newEvidenceCount = target.evidenceCount + source.evidenceCount
                ),
                confidence = KnowledgeMemoryDynamics.fuseConfidence(target.confidence, source.confidence),
                evidenceCount = target.evidenceCount + source.evidenceCount,
                accessCount = target.accessCount + source.accessCount,
                firstSeenMillis = when {
                    target.firstSeenMillis > 0L && source.firstSeenMillis > 0L -> min(target.firstSeenMillis, source.firstSeenMillis)
                    target.firstSeenMillis > 0L -> target.firstSeenMillis
                    else -> source.firstSeenMillis
                },
                lastSeenMillis = max(target.lastSeenMillis, source.lastSeenMillis),
                updatedAtMillis = now,
                source = mergedSource,
                isPinned = target.isPinned || source.isPinned
            )
            db.insertWithOnConflict(TABLE_NODES, null, updatedTarget.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)

            // Rewrite any kg_insights.related_node_ids_json references from sourceNodeId -> targetNodeId
            val insightRewrites = ArrayList<Pair<String, String>>()
            db.rawQuery(
                "SELECT id, related_node_ids_json FROM $TABLE_INSIGHTS WHERE related_node_ids_json LIKE ?",
                arrayOf("%$sourceNodeId%")
            ).use { c ->
                while (c.moveToNext()) {
                    val insId = c.getString(0) ?: continue
                    val rawJson = c.getString(1) ?: continue
                    val ids = parseJsonStringList(rawJson)
                    if (sourceNodeId in ids) {
                        val rewritten = ids.map { if (it == sourceNodeId) targetNodeId else it }.distinct()
                        insightRewrites.add(insId to JSONArray(rewritten).toString())
                    }
                }
            }
            for ((insId, newJson) in insightRewrites) {
                val insCv = ContentValues().apply { put("related_node_ids_json", newJson) }
                db.update(TABLE_INSIGHTS, insCv, "id = ?", arrayOf(insId))
            }

            db.delete(TABLE_NODES, "id = ?", arrayOf(sourceNodeId))
            rebuildFtsIndex(db)
            merged = true
        }
        if (merged) KnowledgeGraphEvents.notifyUpdated(targetNodeId)
        return merged
    }

    @Synchronized
    fun pruneRemovedMedia(validMediaUris: Set<String>) {
        val tracked = HashSet<String>(getIngestedHashes().keys).apply {
            getFailedItems().forEach { add(it.first) }
        }
        val stale = tracked.filter { it !in validMediaUris }
        if (stale.isEmpty()) return
        runInTransaction { db ->
            deleteMediaRowsInternal(db, stale)
            pruneOrphanedAutoEntities(db)
            rebuildFtsIndex(db)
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
            put("source", insight.source.id)
            put("is_muted", if (insight.isMuted) 1 else 0)
        }
        db.insertWithOnConflict(TABLE_INSIGHTS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getInsights(limit: Int = 50): List<KnowledgeInsight> {
        val list = ArrayList<KnowledgeInsight>()
        readableDatabase.rawQuery(
            """
            SELECT * FROM $TABLE_INSIGHTS
            WHERE is_muted = 0
            ORDER BY is_pinned DESC, is_user_authored DESC, updated_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) list.add(c.toKnowledgeInsight())
        }
        return list
    }

    /**
     * Searches all non-muted insights (not capped to the latest 40) matching either
     * active graph node IDs or query text/tokens.
     */
    fun searchInsights(
        query: String,
        queryTokens: List<String>,
        relatedNodeIds: Set<String> = emptySet(),
        limit: Int = 6
    ): List<KnowledgeInsight> {
        val qLower = query.trim().lowercase(Locale.ROOT)
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()

        val searchTerms = buildList {
            if (qLower.isNotEmpty()) add(qLower)
            queryTokens.forEach { t ->
                val clean = t.trim().lowercase(Locale.ROOT)
                if (clean.length >= 2 && clean !in this) add(clean)
            }
        }.take(6)

        for (term in searchTerms) {
            val escaped = term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val pattern = "%$escaped%"
            clauses.add("(LOWER(title) LIKE ? ESCAPE '\\' OR LOWER(body) LIKE ? ESCAPE '\\')")
            args.add(pattern)
            args.add(pattern)
        }
        for (nodeId in relatedNodeIds.take(12)) {
            val escaped = nodeId.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            clauses.add("related_node_ids_json LIKE ? ESCAPE '\\'")
            args.add("%\"$escaped\"%")
        }
        if (clauses.isEmpty()) return emptyList()

        args.add((limit * 4).coerceAtLeast(24).toString())
        val candidates = ArrayList<KnowledgeInsight>()
        readableDatabase.rawQuery(
            """
            SELECT * FROM $TABLE_INSIGHTS
            WHERE is_muted = 0 AND (${clauses.joinToString(" OR ")})
            ORDER BY is_pinned DESC, is_user_authored DESC, updated_at_millis DESC
            LIMIT ?
            """.trimIndent(),
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) candidates.add(c.toKnowledgeInsight())
        }
        return candidates.take(limit)
    }

    // -------------------------------------------------------------------------
    // Human-in-the-Loop FactOverride / PinnedMemory & Background Pruning APIs
    // -------------------------------------------------------------------------

    @Synchronized
    fun applyFactOverride(override: FactOverride): Boolean {
        val now = System.currentTimeMillis()
        var applied = false
        runInTransaction { db ->
            val cv = ContentValues().apply {
                put("id", override.id)
                put("target_kind", override.targetKind)
                put("target_id", override.targetId)
                put("action", override.action.id)
                put("source", KnowledgeSource.USER_VERIFIED.id)
                put("override_label", override.overrideLabel)
                put("override_body", override.overrideBody)
                put("reason", override.reason)
                put("created_at_millis", if (override.createdAtMillis > 0L) override.createdAtMillis else now)
                put("updated_at_millis", now)
            }
            db.insertWithOnConflict(TABLE_FACT_OVERRIDES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)

            when (override.targetKind.lowercase(Locale.ROOT)) {
                "media" -> {
                    val mediaNodeId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, override.targetId)
                    when (override.action) {
                        FactOverrideAction.MUTE -> {
                            deleteMediaRowsInternal(db, listOf(override.targetId))
                            pruneOrphanedAutoEntities(db)
                            rebuildFtsIndex(db)
                            applied = true
                        }
                        FactOverrideAction.PIN -> {
                            val existing = getNodeInternal(db, mediaNodeId)
                            if (existing != null) {
                                val updated = existing.copy(
                                    source = KnowledgeSource.USER_VERIFIED,
                                    isPinned = true,
                                    updatedAtMillis = now
                                )
                                db.insertWithOnConflict(TABLE_NODES, null, updated.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
                            }
                            applied = true
                        }
                        FactOverrideAction.EDIT -> {
                            val label = override.overrideLabel?.trim().orEmpty()
                            val body = override.overrideBody?.trim().orEmpty()
                            val existing = getNodeInternal(db, mediaNodeId)
                            val mediaNode = if (existing != null) {
                                existing.copy(
                                    label = label.ifBlank { existing.label },
                                    summary = body.ifBlank { existing.summary },
                                    source = KnowledgeSource.USER_VERIFIED,
                                    confidence = max(existing.confidence, 0.99f),
                                    updatedAtMillis = now
                                )
                            } else {
                                KnowledgeNode(
                                    id = mediaNodeId,
                                    type = KnowledgeNodeType.MEDIA,
                                    canonicalKey = override.targetId,
                                    label = label.ifBlank { override.targetId.substringAfterLast('/') },
                                    summary = body,
                                    strength = 2.0f,
                                    confidence = 0.99f,
                                    evidenceCount = 1,
                                    firstSeenMillis = now,
                                    lastSeenMillis = now,
                                    updatedAtMillis = now,
                                    source = KnowledgeSource.USER_VERIFIED
                                )
                            }
                            db.insertWithOnConflict(TABLE_NODES, null, mediaNode.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
                            applied = true
                        }
                    }
                }
                "node" -> {
                    val existing = getNodeInternal(db, override.targetId)
                    if (existing != null) {
                        val updated = when (override.action) {
                            FactOverrideAction.EDIT -> existing.copy(
                                label = override.overrideLabel?.trim()?.takeIf { it.isNotBlank() } ?: existing.label,
                                summary = override.overrideBody?.trim() ?: existing.summary,
                                source = KnowledgeSource.USER_VERIFIED,
                                confidence = max(existing.confidence, 0.99f),
                                updatedAtMillis = now
                            )
                            FactOverrideAction.PIN -> existing.copy(
                                source = KnowledgeSource.USER_VERIFIED,
                                isPinned = true,
                                updatedAtMillis = now
                            )
                            FactOverrideAction.MUTE -> existing.copy(
                                source = KnowledgeSource.USER_VERIFIED,
                                isMuted = true,
                                isPinned = false,
                                updatedAtMillis = now
                            )
                        }
                        db.insertWithOnConflict(TABLE_NODES, null, updated.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
                        syncNodeFts(db, updated)
                        if (override.action == FactOverrideAction.MUTE) {
                            val aliasKeys = ArrayList<String>()
                            db.rawQuery(
                                "SELECT alias_key FROM $TABLE_ALIASES WHERE node_id = ?",
                                arrayOf(override.targetId)
                            ).use { c ->
                                while (c.moveToNext()) aliasKeys.add(c.getString(0))
                            }
                            deleteFtsEntries(db, "alias", aliasKeys)
                        }
                        applied = true
                    }
                }
                "insight" -> {
                    val upd = ContentValues().apply {
                        put("source", KnowledgeSource.USER_VERIFIED.id)
                        put("updated_at_millis", now)
                        when (override.action) {
                            FactOverrideAction.EDIT -> {
                                override.overrideLabel?.trim()?.takeIf { it.isNotBlank() }?.let { put("title", it) }
                                override.overrideBody?.trim()?.let { put("body", it) }
                            }
                            FactOverrideAction.PIN -> put("is_pinned", 1)
                            FactOverrideAction.MUTE -> {
                                put("is_muted", 1)
                                put("is_pinned", 0)
                            }
                        }
                    }
                    applied = db.update(TABLE_INSIGHTS, upd, "id = ?", arrayOf(override.targetId)) > 0
                }
                "claim" -> {
                    val upd = ContentValues().apply {
                        put("source", KnowledgeSource.USER_VERIFIED.id)
                        override.overrideBody?.trim()?.takeIf { it.isNotBlank() }?.let { put("claim_text", it) }
                    }
                    applied = if (override.action == FactOverrideAction.MUTE) {
                        val deleted = db.delete(TABLE_CLAIMS, "id = ?", arrayOf(override.targetId)) > 0
                        if (deleted) {
                            deleteFtsEntries(db, "claim", listOf(override.targetId))
                        }
                        deleted
                    } else {
                        val updated = db.update(TABLE_CLAIMS, upd, "id = ?", arrayOf(override.targetId)) > 0
                        if (updated) {
                            db.rawQuery(
                                """
                                SELECT c.*, COALESCE(e.quote, '') AS ev_quote
                                FROM $TABLE_CLAIMS c
                                LEFT JOIN $TABLE_EVIDENCE e ON e.id = c.evidence_id
                                WHERE c.id = ? LIMIT 1
                                """.trimIndent(),
                                arrayOf(override.targetId)
                            ).use { c ->
                                if (c.moveToFirst()) {
                                    val updatedClaim = KnowledgeClaim(
                                        id = c.getString(c.getColumnIndexOrThrow("id")),
                                        mediaUri = c.getString(c.getColumnIndexOrThrow("media_uri")),
                                        subjectNodeId = c.getString(c.getColumnIndexOrThrow("subject_node_id")),
                                        predicate = c.getString(c.getColumnIndexOrThrow("predicate")),
                                        objectNodeId = c.getColumnIndex("object_node_id").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) },
                                        objectText = c.getString(c.getColumnIndexOrThrow("object_text")),
                                        claimText = c.getString(c.getColumnIndexOrThrow("claim_text")),
                                        evidenceId = c.getString(c.getColumnIndexOrThrow("evidence_id")),
                                        confidence = c.getFloat(c.getColumnIndexOrThrow("confidence")),
                                        observedAtMillis = c.getLong(c.getColumnIndexOrThrow("observed_at_millis")),
                                        source = KnowledgeSource.fromId(c.getString(c.getColumnIndexOrThrow("source")))
                                    )
                                    val quote = c.getString(c.getColumnIndexOrThrow("ev_quote")) ?: ""
                                    syncClaimFts(db, updatedClaim, quote)
                                }
                            }
                        }
                        updated
                    }
                }
            }

            if (applied) {
                recordEvolutionEvent(
                    eventType = KnowledgeEvolutionType.USER_CORRECTION,
                    summary = override.reason.ifBlank {
                        "User verified ${override.action.id} on ${override.targetKind}"
                    },
                    nodeId = override.targetId.takeIf { override.targetKind == "node" },
                    timestampMillis = now,
                    db = db
                )
            }
        }
        if (applied) KnowledgeGraphEvents.notifyUpdated(override.targetId)
        return applied
    }

    /**
     * Records a user-verified fact directly on a media item (e.g., "This whiteboard is from Neurology ward"),
     * ensuring it is protected from automated re-indexing overwrites and optionally pinned.
     */
    @Synchronized
    fun upsertUserVerifiedFactForMedia(
        mediaUri: String,
        factText: String,
        conceptLabel: String? = null,
        pin: Boolean = false
    ): KnowledgeClaim {
        val cleanFact = factText.trim()
        val now = System.currentTimeMillis()
        val hash = KnowledgeMemoryDynamics.sha256Hex("$mediaUri|$cleanFact").take(12)
        val evidenceId = "ev_user_$hash"
        val claimId = "cl_user_$hash"
        val mediaNodeId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.MEDIA, mediaUri)

        var createdClaim: KnowledgeClaim? = null
        runInTransaction { db ->
            val existingMedia = getNodeInternal(db, mediaNodeId)
            val mediaNode = if (existingMedia != null) {
                existingMedia.copy(
                    summary = cleanFact,
                    source = KnowledgeSource.USER_VERIFIED,
                    isPinned = existingMedia.isPinned || pin,
                    confidence = 0.99f,
                    updatedAtMillis = now
                )
            } else {
                KnowledgeNode(
                    id = mediaNodeId,
                    type = KnowledgeNodeType.MEDIA,
                    canonicalKey = mediaUri,
                    label = conceptLabel?.trim()?.takeIf { it.isNotBlank() } ?: mediaUri.substringAfterLast('/'),
                    summary = cleanFact,
                    strength = 2.0f,
                    confidence = 0.99f,
                    evidenceCount = 1,
                    firstSeenMillis = now,
                    lastSeenMillis = now,
                    updatedAtMillis = now,
                    source = KnowledgeSource.USER_VERIFIED,
                    isPinned = pin
                )
            }
            db.insertWithOnConflict(TABLE_NODES, null, mediaNode.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)

            var subjectNodeId = mediaNodeId
            val cleanConcept = conceptLabel?.trim()?.takeIf { it.isNotBlank() }
            if (cleanConcept != null) {
                val conceptId = KnowledgeMemoryDynamics.canonicalNodeId(KnowledgeNodeType.CONCEPT, cleanConcept)
                val existingConcept = getNodeInternal(db, conceptId)
                val conceptNode = (existingConcept ?: KnowledgeNode(
                    id = conceptId,
                    type = KnowledgeNodeType.CONCEPT,
                    canonicalKey = KnowledgeMemoryDynamics.normalizeCanonicalKey(cleanConcept),
                    label = cleanConcept,
                    summary = cleanFact,
                    strength = 2.5f,
                    confidence = 0.99f,
                    evidenceCount = 1,
                    firstSeenMillis = now,
                    lastSeenMillis = now,
                    updatedAtMillis = now
                )).copy(
                    label = cleanConcept,
                    summary = cleanFact,
                    source = KnowledgeSource.USER_VERIFIED,
                    isPinned = (existingConcept?.isPinned == true) || pin,
                    confidence = 0.99f,
                    updatedAtMillis = now
                )
                db.insertWithOnConflict(TABLE_NODES, null, conceptNode.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
                syncNodeFts(db, conceptNode)
                upsertAndReinforceEdge(
                    sourceId = mediaNodeId,
                    targetId = conceptNode.id,
                    relationType = KnowledgeRelationType.ABOUT,
                    signalConfidence = 0.99f,
                    weightDelta = 1.2f,
                    observedAtMillis = now,
                    contextNote = cleanFact.take(120),
                    db = db
                )
                subjectNodeId = conceptNode.id
            }

            val evidence = KnowledgeEvidence(
                id = evidenceId,
                mediaUri = mediaUri,
                modality = KnowledgeModality.USER_NOTE,
                quote = cleanFact.take(240),
                extractorVersion = "user_verified",
                confidence = 0.99f,
                observedAtMillis = now
            )
            val claim = KnowledgeClaim(
                id = claimId,
                mediaUri = mediaUri,
                subjectNodeId = subjectNodeId,
                predicate = "user_verified_context",
                objectNodeId = null,
                objectText = cleanConcept.orEmpty(),
                claimText = cleanFact.take(320),
                evidenceId = evidenceId,
                confidence = 0.99f,
                observedAtMillis = now,
                source = KnowledgeSource.USER_VERIFIED
            )
            db.insertWithOnConflict(TABLE_EVIDENCE, null, evidence.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            db.insertWithOnConflict(TABLE_CLAIMS, null, claim.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
            syncClaimFts(db, claim, evidence.quote)

            val ovCv = ContentValues().apply {
                put("id", "ov_edit_media_$hash")
                put("target_kind", "media")
                put("target_id", mediaUri)
                put("action", FactOverrideAction.EDIT.id)
                put("source", KnowledgeSource.USER_VERIFIED.id)
                put("override_label", cleanConcept)
                put("override_body", cleanFact)
                put("reason", cleanFact)
                put("created_at_millis", now)
                put("updated_at_millis", now)
            }
            db.insertWithOnConflict(TABLE_FACT_OVERRIDES, null, ovCv, SQLiteDatabase.CONFLICT_REPLACE)
            createdClaim = claim
        }
        KnowledgeGraphEvents.notifyUpdated(mediaUri)
        return createdClaim!!
    }

    fun getFactOverrides(targetKind: String? = null, targetId: String? = null): List<FactOverride> {
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        if (!targetKind.isNullOrBlank()) {
            clauses.add("target_kind = ?")
            args.add(targetKind)
        }
        if (!targetId.isNullOrBlank()) {
            clauses.add("target_id = ?")
            args.add(targetId)
        }
        val where = if (clauses.isEmpty()) "" else "WHERE ${clauses.joinToString(" AND ")}"
        val list = ArrayList<FactOverride>()
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_FACT_OVERRIDES $where ORDER BY updated_at_millis DESC",
            if (args.isEmpty()) null else args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    FactOverride(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        targetKind = c.getString(c.getColumnIndexOrThrow("target_kind")),
                        targetId = c.getString(c.getColumnIndexOrThrow("target_id")),
                        action = FactOverrideAction.fromId(c.getString(c.getColumnIndexOrThrow("action"))),
                        source = KnowledgeSource.fromId(c.getString(c.getColumnIndexOrThrow("source"))),
                        overrideLabel = c.getColumnIndex("override_label").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) },
                        overrideBody = c.getColumnIndex("override_body").takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) },
                        reason = c.getString(c.getColumnIndexOrThrow("reason")),
                        createdAtMillis = c.getLong(c.getColumnIndexOrThrow("created_at_millis")),
                        updatedAtMillis = c.getLong(c.getColumnIndexOrThrow("updated_at_millis"))
                    )
                )
            }
        }
        return list
    }

    fun getMutedMediaUris(): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT target_id FROM $TABLE_FACT_OVERRIDES WHERE target_kind = 'media' AND action = ?",
            arrayOf(FactOverrideAction.MUTE.id)
        ).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set
    }

    fun isMediaMuted(mediaUri: String): Boolean {
        readableDatabase.rawQuery(
            "SELECT 1 FROM $TABLE_FACT_OVERRIDES WHERE target_kind = 'media' AND target_id = ? AND action = ? LIMIT 1",
            arrayOf(mediaUri, FactOverrideAction.MUTE.id)
        ).use { c -> return c.moveToFirst() }
    }

    @Synchronized
    fun unmuteMedia(mediaUri: String) {
        runInTransaction { db ->
            db.delete(
                TABLE_FACT_OVERRIDES,
                "target_kind = 'media' AND target_id = ? AND action = ?",
                arrayOf(mediaUri, FactOverrideAction.MUTE.id)
            )
        }
        KnowledgeGraphEvents.notifyUpdated(mediaUri)
    }

    @Synchronized
    fun updateInsight(insightId: String, newTitle: String, newBody: String): Boolean =
        applyFactOverride(
            FactOverride(
                id = "ov_edit_insight_$insightId",
                targetKind = "insight",
                targetId = insightId,
                action = FactOverrideAction.EDIT,
                overrideLabel = newTitle.trim(),
                overrideBody = newBody.trim(),
                reason = "Edited insight"
            )
        )

    @Synchronized
    fun muteInsight(insightId: String): Boolean =
        applyFactOverride(
            FactOverride(
                id = "ov_mute_insight_$insightId",
                targetKind = "insight",
                targetId = insightId,
                action = FactOverrideAction.MUTE,
                reason = "Muted insight from knowledge graph"
            )
        )

    @Synchronized
    fun toggleNodePinned(nodeId: String): Boolean {
        var nextPinned = false
        runInTransaction { db ->
            val existing = getNodeInternal(db, nodeId) ?: return@runInTransaction
            nextPinned = !existing.isPinned
            val nextSource = if (nextPinned) {
                KnowledgeSource.USER_VERIFIED
            } else {
                db.delete(
                    TABLE_FACT_OVERRIDES,
                    "target_kind = 'node' AND target_id = ? AND action = ?",
                    arrayOf(nodeId, FactOverrideAction.PIN.id)
                )
                val hasEditOverride = db.rawQuery(
                    "SELECT 1 FROM $TABLE_FACT_OVERRIDES WHERE target_kind = 'node' AND target_id = ? AND action = ? LIMIT 1",
                    arrayOf(nodeId, FactOverrideAction.EDIT.id)
                ).use { c -> c.moveToFirst() }
                if (hasEditOverride) KnowledgeSource.USER_VERIFIED else KnowledgeSource.AUTO_EXTRACTED
            }
            val updated = existing.copy(
                isPinned = nextPinned,
                source = nextSource,
                updatedAtMillis = System.currentTimeMillis()
            )
            db.insertWithOnConflict(TABLE_NODES, null, updated.toContentValues(), SQLiteDatabase.CONFLICT_REPLACE)
        }
        KnowledgeGraphEvents.notifyUpdated(nodeId)
        return nextPinned
    }

    /**
     * Background synaptic pruning: removes unreinforced one-off noise nodes that have decayed
     * below [minActivation] after [minAgeDays]. Never deletes USER_VERIFIED, pinned, MEDIA, or NOTE nodes.
     */
    @Synchronized
    fun pruneDecayedNoiseNodes(
        minActivation: Float = 0.38f,
        minAgeDays: Long = 30L,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val candidates = ArrayList<String>()
        runInTransaction { db ->
            db.rawQuery(
                "SELECT * FROM $TABLE_NODES WHERE type NOT IN (?, ?) AND source != ? AND is_pinned = 0 AND evidence_count <= 1 AND access_count < 3",
                arrayOf(KnowledgeNodeType.MEDIA.id, KnowledgeNodeType.NOTE.id, KnowledgeSource.USER_VERIFIED.id)
            ).use { c ->
                while (c.moveToNext()) {
                    val node = c.toKnowledgeNode()
                    if (KnowledgeMemoryDynamics.isPrunableNoise(node, minActivation, minAgeDays, nowMillis)) {
                        candidates.add(node.id)
                    }
                }
            }
            if (candidates.isNotEmpty()) {
                candidates.chunked(400).forEach { chunk ->
                    val ph = chunk.joinToString(",") { "?" }
                    val arr = chunk.toTypedArray()
                    db.delete(TABLE_EDGES, "source_id IN ($ph) OR target_id IN ($ph)", arr + arr)
                    db.delete(TABLE_ALIASES, "node_id IN ($ph)", arr)
                    db.delete(TABLE_NODES, "id IN ($ph)", arr)
                }
                rebuildFtsIndex(db)
            }
        }
        return candidates.size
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
        runInTransaction { db ->
            db.delete(TABLE_INSIGHTS, "id = ?", arrayOf(insightId))
            val notePrefix = "user_${KnowledgeNodeType.NOTE.id}:"
            if (insightId.startsWith(notePrefix)) {
                val noteNodeId = insightId.removePrefix("user_")
                db.delete(TABLE_EDGES, "source_id = ? OR target_id = ?", arrayOf(noteNodeId, noteNodeId))
                db.delete(TABLE_NODES, "id = ? AND type = ?", arrayOf(noteNodeId, KnowledgeNodeType.NOTE.id))
                db.delete(TABLE_FTS, "entity_id = ? AND kind = ?", arrayOf(noteNodeId, "node"))
            }
        }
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
        db.rawQuery("SELECT type, COUNT(*), MAX(updated_at_millis) FROM $TABLE_NODES WHERE is_muted = 0 GROUP BY type", null).use { c ->
            while (c.moveToNext()) {
                countsByType[c.getString(0)] = c.getInt(1)
                lastUpdated = max(lastUpdated, c.getLong(2))
            }
        }
        val totalEdges = db.rawQuery("SELECT COUNT(*) FROM $TABLE_EDGES", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val insightCount = db.rawQuery("SELECT COUNT(*) FROM $TABLE_INSIGHTS WHERE is_muted = 0", null).use { c ->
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
            db.delete(TABLE_FTS, null, null)
            db.delete(TABLE_FACT_OVERRIDES, null, null)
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
        put("source", source.id)
        put("is_pinned", if (isPinned) 1 else 0)
        put("is_muted", if (isMuted) 1 else 0)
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
        put("confidence", confidence)
        put("observed_at_millis", observedAtMillis)
        put("source", source.id)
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
        updatedAtMillis = getLong(getColumnIndexOrThrow("updated_at_millis")),
        source = getColumnIndex("source").takeIf { it >= 0 && !isNull(it) }?.let { KnowledgeSource.fromId(getString(it)) } ?: KnowledgeSource.AUTO_EXTRACTED,
        isPinned = getColumnIndex("is_pinned").takeIf { it >= 0 }?.let { getInt(it) == 1 } ?: false,
        isMuted = getColumnIndex("is_muted").takeIf { it >= 0 }?.let { getInt(it) == 1 } ?: false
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
            confidence = getFloat(getColumnIndexOrThrow("confidence")),
            observedAtMillis = getLong(getColumnIndexOrThrow("observed_at_millis")),
            source = getColumnIndex("source").takeIf { it >= 0 && !isNull(it) }?.let { KnowledgeSource.fromId(getString(it)) } ?: KnowledgeSource.AUTO_EXTRACTED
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
        isUserAuthored = getInt(getColumnIndexOrThrow("is_user_authored")) == 1,
        source = getColumnIndex("source").takeIf { it >= 0 && !isNull(it) }?.let { KnowledgeSource.fromId(getString(it)) } ?: KnowledgeSource.AUTO_EXTRACTED,
        isMuted = getColumnIndex("is_muted").takeIf { it >= 0 }?.let { getInt(it) == 1 } ?: false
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
        private const val DB_VERSION = 5
        private const val TABLE_NODES = "kg_nodes"
        private const val TABLE_EDGES = "kg_edges"
        private const val TABLE_EVIDENCE = "kg_evidence"
        private const val TABLE_CLAIMS = "kg_claims"
        private const val TABLE_ALIASES = "kg_aliases"
        private const val TABLE_FAILURES = "kg_extraction_failures"
        private const val TABLE_INSIGHTS = "kg_insights"
        private const val TABLE_EVOLUTION = "kg_evolution_log"
        private const val TABLE_INGESTED = "kg_ingested_media"
        private const val TABLE_FTS = "kg_fts"
        private const val TABLE_FACT_OVERRIDES = "kg_fact_overrides"
        private val FTS_RESERVED_OPERATORS = setOf("and", "or", "not", "near")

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
