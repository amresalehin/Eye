package com.amresalehin.emregallery.intelligence.graph

import android.database.sqlite.SQLiteDatabase

/** Extracted triples, entity merges, similarity links, manual relations, and events for [KnowledgeGraphStore]. */
internal class KnowledgeGraphRelationDao(
    private val writableDb: () -> SQLiteDatabase
) {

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
            val db = writableDb()
            db.beginTransaction()
            try {
                for (t in triples) {
                    val subjId = KnowledgeGraphSqlSupport.resolveTypedTripleNodeTx(db, t.subject, t.subjectKind, now) ?: continue
                    val objId = KnowledgeGraphSqlSupport.resolveTypedTripleNodeTx(db, t.obj, t.objectKind, now) ?: continue
                    if (subjId == objId) continue

                    // Preserve the exact extracted typed relation between subject and object
                    KnowledgeGraphSqlSupport.upsertRelationTx(
                        db = db,
                        sourceId = subjId,
                        targetId = objId,
                        type = t.relation,
                        weight = 0.9f,
                        description = t.description,
                        now = now
                    )
                    // Link both entities back to the source photo/note hub for provenance
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, subjId, cleanSource, GraphRelationType.APPEARS_IN, 0.8f, "", now)
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, objId, cleanSource, GraphRelationType.APPEARS_IN, 0.8f, "", now)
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
            val db = writableDb()
            db.beginTransaction()
            try {
                for ((aliasId, canonicalId) in aliasToCanonicalId) {
                    if (aliasId.isBlank() || canonicalId.isBlank() || aliasId == canonicalId) continue
                    // Re-point outgoing relations (ignore PK collisions)
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO ${KnowledgeGraphSchema.TABLE_RELATIONS} (source_id, target_id, relation_type, weight, description, updated_at)
                        SELECT ?, target_id, relation_type, weight, description, updated_at
                        FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}
                        WHERE source_id = ? AND target_id != ?
                        """.trimIndent(),
                        arrayOf(canonicalId, aliasId, canonicalId)
                    )
                    // Re-point incoming relations (ignore PK collisions)
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO ${KnowledgeGraphSchema.TABLE_RELATIONS} (source_id, target_id, relation_type, weight, description, updated_at)
                        SELECT source_id, ?, relation_type, weight, description, updated_at
                        FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}
                        WHERE target_id = ? AND source_id != ?
                        """.trimIndent(),
                        arrayOf(canonicalId, aliasId, canonicalId)
                    )
                    db.delete(KnowledgeGraphSchema.TABLE_RELATIONS, "source_id = ? OR target_id = ?", arrayOf(aliasId, aliasId))
                    val deleted = db.delete(KnowledgeGraphSchema.TABLE_ENTITIES, "id = ?", arrayOf(aliasId))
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
     * Atomically merges [duplicateId] into [canonicalId], rewiring all incident
     * relations without creating self-loops and deleting the duplicate entity.
     */
    fun mergeEntities(duplicateId: String, canonicalId: String): Boolean {
        val dup = duplicateId.trim()
        val canon = canonicalId.trim()
        if (dup.isBlank() || canon.isBlank() || dup == canon) return false
        var merged = false
        runCatching {
            val db = writableDb()
            db.beginTransaction()
            try {
                val dupEntity = KnowledgeGraphSqlSupport.getEntityByIdTx(db, dup)
                val canonEntity = KnowledgeGraphSqlSupport.getEntityByIdTx(db, canon)
                if (dupEntity != null && canonEntity != null) {
                    val incident = KnowledgeGraphSqlSupport.queryIncidentRelations(db, dup)
                    for (rel in incident) {
                        val newSource = if (rel.sourceId == dup) canon else rel.sourceId
                        val newTarget = if (rel.targetId == dup) canon else rel.targetId
                        if (newSource != newTarget) {
                            KnowledgeGraphSqlSupport.upsertRelationTx(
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
                    db.delete(KnowledgeGraphSchema.TABLE_RELATIONS, "source_id = ? OR target_id = ?", arrayOf(dup, dup))
                    db.delete(KnowledgeGraphSchema.TABLE_ENTITIES, "id = ?", arrayOf(dup))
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
            val db = writableDb()
            db.beginTransaction()
            try {
                if (KnowledgeGraphSqlSupport.getEntityByIdTx(db, cleanSource) == null) {
                    db.setTransactionSuccessful()
                    return@runCatching
                }
                db.delete(
                    KnowledgeGraphSchema.TABLE_RELATIONS,
                    "(source_id = ? OR target_id = ?) AND relation_type = ?",
                    arrayOf(cleanSource, cleanSource, GraphRelationType.SIMILAR_TO.wire)
                )
                for ((rawTarget, sim) in targets) {
                    val cleanTarget = rawTarget.trim()
                    if (cleanTarget.isBlank() || cleanTarget == cleanSource) continue
                    if (KnowledgeGraphSqlSupport.getEntityByIdTx(db, cleanTarget) == null) continue
                    val (a, b) = if (cleanSource < cleanTarget) cleanSource to cleanTarget else cleanTarget to cleanSource
                    val pct = (sim * 100f).toInt().coerceIn(1, 100)
                    KnowledgeGraphSqlSupport.upsertRelationTx(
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
            val db = writableDb()
            db.beginTransaction()
            try {
                db.delete(
                    KnowledgeGraphSchema.TABLE_RELATIONS,
                    "relation_type = ?",
                    arrayOf(GraphRelationType.SIMILAR_TO.wire)
                )
                val existingIds = HashSet<String>()
                db.rawQuery("SELECT id FROM ${KnowledgeGraphSchema.TABLE_ENTITIES}", null).use { c ->
                    while (c.moveToNext()) {
                        existingIds.add(c.getString(0))
                    }
                }
                val stmt = db.compileStatement(
                    """
                    INSERT INTO ${KnowledgeGraphSchema.TABLE_RELATIONS} (source_id, target_id, relation_type, weight, description, updated_at)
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
            val db = writableDb()
            db.beginTransaction()
            try {
                if (KnowledgeGraphSqlSupport.getEntityByIdTx(db, cleanSrc) != null && KnowledgeGraphSqlSupport.getEntityByIdTx(db, cleanDst) != null) {
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanSrc, cleanDst, relationType, 1.0f, description, now)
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
            val db = writableDb()
            db.beginTransaction()
            try {
                KnowledgeGraphSqlSupport.upsertEntityTx(
                    db = db,
                    entity = GraphEntity(
                        id = eventId,
                        kind = GraphNodeKind.EVENT,
                        label = label.trim(),
                        normalizedKey = KnowledgeGraphSchema.normalizeForMatching(label),
                        description = description.trim(),
                        sourceUri = eventId,
                        timestampMillis = timestampMillis,
                        updatedAt = now
                    )
                )
                for (memberId in memberIds) {
                    if (memberId.isNotBlank() && memberId != eventId) {
                        KnowledgeGraphSqlSupport.upsertRelationTx(db, memberId, eventId, GraphRelationType.PART_OF, 0.95f, description, now)
                    }
                }
                if (!locationId.isNullOrBlank() && locationId != eventId) {
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, eventId, locationId, GraphRelationType.TAKEN_AT, 0.9f, label, now)
                }
                for (pid in personIds) {
                    if (pid.isNotBlank() && pid != eventId) {
                        KnowledgeGraphSqlSupport.upsertRelationTx(db, eventId, pid, GraphRelationType.FEATURES_PERSON, 0.9f, label, now)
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
}
