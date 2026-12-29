package com.amresalehin.emre.ai.connections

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

                    // Preserve the exact extracted relation and free-form open-ontology predicate
                    KnowledgeGraphSqlSupport.upsertRelationTx(
                        db = db,
                        sourceId = subjId,
                        targetId = objId,
                        type = t.relation,
                        weight = 0.9f,
                        description = t.description,
                        now = now,
                        predicateLabel = t.predicateLabel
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
                        INSERT OR IGNORE INTO ${KnowledgeGraphSchema.TABLE_RELATIONS} (source_id, target_id, relation_type, weight, description, updated_at, predicate_label)
                        SELECT ?, target_id, relation_type, weight, description, updated_at, predicate_label
                        FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}
                        WHERE source_id = ? AND target_id != ?
                        """.trimIndent(),
                        arrayOf(canonicalId, aliasId, canonicalId)
                    )
                    // Re-point incoming relations (ignore PK collisions)
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO ${KnowledgeGraphSchema.TABLE_RELATIONS} (source_id, target_id, relation_type, weight, description, updated_at, predicate_label)
                        SELECT source_id, ?, relation_type, weight, description, updated_at, predicate_label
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
                                now = rel.updatedAt,
                                predicateLabel = rel.predicateLabel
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
     * Persists vault-aware Second Brain synthesis:
     * 1. Distilled atomic evergreen memories (rich CONCEPT/EVENT nodes linked back to [sourceUri]).
     * 2. Open-ontology free-form connections linking new memories/sources to existing vault nodes.
     * 3. Living memory evolutions that update existing memory summaries and record how thinking shifted.
     */
    fun upsertSecondBrainSynthesis(
        sourceUri: String,
        synthesis: SecondBrainSynthesis
    ): Int {
        val cleanSource = sourceUri.trim()
        if (cleanSource.isBlank() || synthesis.isEmpty()) return 0
        val now = System.currentTimeMillis()
        var changes = 0

        runCatching {
            val db = writableDb()
            db.beginTransaction()
            try {
                val createdMemoryIds = LinkedHashMap<String, String>()

                // 1. Atomic evergreen memories distilled from this source
                for (mem in synthesis.memories) {
                    val title = mem.title.trim().take(90)
                    if (title.length < 2) continue
                    val memId = KnowledgeGraphSqlSupport.resolveOrCreateEntityTx(
                        db = db,
                        kind = mem.kind,
                        rawLabel = title,
                        timestampMillis = now,
                        now = now
                    )
                    val existing = KnowledgeGraphSqlSupport.getEntityByIdTx(db, memId)
                    if (existing != null && mem.summary.isNotBlank()) {
                        val mergedDesc = if (existing.description.isBlank() || existing.description.length < mem.summary.length) {
                            mem.summary.trim().take(500)
                        } else {
                            existing.description
                        }
                        KnowledgeGraphSqlSupport.upsertEntityTx(
                            db,
                            existing.copy(description = mergedDesc, updatedAt = now)
                        )
                    }
                    createdMemoryIds[KnowledgeGraphSchema.normalizeForMatching(title)] = memId
                    KnowledgeGraphSqlSupport.upsertRelationTx(
                        db = db,
                        sourceId = memId,
                        targetId = cleanSource,
                        type = GraphRelationType.RELATES_TO,
                        weight = 0.92f,
                        description = mem.summary.trim().take(200),
                        now = now,
                        predicateLabel = "distilled from"
                    )
                    changes++
                }

                // 2. Open-ontology free-form connections (resolve against existing vault entities first!)
                for (conn in synthesis.connections) {
                    val cleanPred = conn.predicate.trim().take(64)
                    if (cleanPred.isBlank()) continue
                    val srcNorm = KnowledgeGraphSchema.normalizeForMatching(conn.source)
                    val dstNorm = KnowledgeGraphSchema.normalizeForMatching(conn.target)
                    val srcId = createdMemoryIds[srcNorm]
                        ?: KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, conn.source)?.id
                        ?: KnowledgeGraphSqlSupport.resolveTypedTripleNodeTx(db, conn.source, conn.sourceKind, now)
                        ?: continue
                    val dstId = createdMemoryIds[dstNorm]
                        ?: KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, conn.target)?.id
                        ?: KnowledgeGraphSqlSupport.resolveTypedTripleNodeTx(db, conn.target, conn.targetKind, now)
                        ?: continue
                    if (srcId == dstId) continue

                    val wireType = KnowledgeGraphExtractor.inferStructuralRelationType(cleanPred)
                    KnowledgeGraphSqlSupport.upsertRelationTx(
                        db = db,
                        sourceId = srcId,
                        targetId = dstId,
                        type = wireType,
                        weight = 0.95f,
                        description = conn.reason.trim().take(240),
                        now = now,
                        predicateLabel = cleanPred
                    )
                    // Anchor newly discovered non-vault concepts back to source provenance
                    if (srcId != cleanSource && dstId != cleanSource && srcId !in createdMemoryIds.values) {
                        KnowledgeGraphSqlSupport.upsertRelationTx(db, srcId, cleanSource, GraphRelationType.APPEARS_IN, 0.75f, "", now)
                    }
                    changes++
                }

                // 3. Living memory evolutions (update existing vault memory + record evolution edge)
                for (evo in synthesis.evolutions) {
                    val existing = KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, evo.existingTitle) ?: continue
                    if (existing.id == cleanSource) continue
                    val pred = evo.predicate.trim().ifBlank { "evolves" }.take(64)
                    if (evo.updatedSummary.isNotBlank() && existing.kind in setOf(GraphNodeKind.CONCEPT, GraphNodeKind.EVENT)) {
                        val nextDesc = evo.updatedSummary.trim().take(500)
                        KnowledgeGraphSqlSupport.upsertEntityTx(
                            db,
                            existing.copy(description = nextDesc, updatedAt = now)
                        )
                    }
                    KnowledgeGraphSqlSupport.upsertRelationTx(
                        db = db,
                        sourceId = cleanSource,
                        targetId = existing.id,
                        type = GraphRelationType.SUPERSEDES,
                        weight = 0.98f,
                        description = evo.reason.trim().ifBlank { evo.updatedSummary.trim() }.take(240),
                        now = now,
                        predicateLabel = pred
                    )
                    changes++
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (changes > 0) KnowledgeGraphEvents.notifyChanged()
        return changes
    }

    /**
     * Persists a manually authored edge between two existing entities in the graph.
     */
    fun upsertManualRelation(
        sourceId: String,
        targetId: String,
        relationType: GraphRelationType = GraphRelationType.RELATES_TO,
        description: String = "Manual link",
        predicateLabel: String = ""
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
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanSrc, cleanDst, relationType, 1.0f, description, now, predicateLabel)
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
