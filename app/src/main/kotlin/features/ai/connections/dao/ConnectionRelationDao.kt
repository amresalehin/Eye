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
                        INSERT OR IGNORE INTO ${KnowledgeGraphSchema.TABLE_RELATIONS} (source_id, target_id, relation_type, weight, description, updated_at, predicate_label, source_uri, valid_from, invalid_at, evidence_quote, usage_count, last_accessed_at)
                        SELECT ?, target_id, relation_type, weight, description, updated_at, predicate_label, source_uri, valid_from, invalid_at, evidence_quote, usage_count, last_accessed_at
                        FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}
                        WHERE source_id = ? AND target_id != ?
                        """.trimIndent(),
                        arrayOf(canonicalId, aliasId, canonicalId)
                    )
                    // Re-point incoming relations (ignore PK collisions)
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO ${KnowledgeGraphSchema.TABLE_RELATIONS} (source_id, target_id, relation_type, weight, description, updated_at, predicate_label, source_uri, valid_from, invalid_at, evidence_quote, usage_count, last_accessed_at)
                        SELECT source_id, ?, relation_type, weight, description, updated_at, predicate_label, source_uri, valid_from, invalid_at, evidence_quote, usage_count, last_accessed_at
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
     * Persists completely schema-free AI Second Brain graph operations:
     * - `nodes`: any node with whatever free-form `type` (`kindLabel`) and `summary` the AI invented
     * - `edges`: any relationship with whatever free-form `relation` (`predicateLabel`) and `reason` the AI invented
     * - `updates`: evolving existing nodes' summaries or types without hardcoded buckets
     */
    fun upsertEmergentGraph(
        sourceUri: String?,
        ops: EmergentGraphOps
    ): Int {
        if (ops.isEmpty()) return 0
        val cleanSource = sourceUri?.trim().orEmpty()
        val now = System.currentTimeMillis()
        var changes = 0

        runCatching {
            val db = writableDb()
            KnowledgeGraphSchema.ensureOpenOntologyColumns(db)
            db.beginTransaction()
            try {
                val idByNorm = LinkedHashMap<String, String>()
                val sourceEntityExists = cleanSource.isNotBlank() &&
                    KnowledgeGraphSqlSupport.getEntityByIdTx(db, cleanSource) != null

                // 1. Emergent nodes (any free-form type & summary chosen by AI)
                for (node in ops.nodes) {
                    val label = node.label.trim().take(100)
                    if (label.length < 2) continue
                    val norm = KnowledgeGraphSchema.normalizeForMatching(label)
                    val existing = KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, label)
                    val nodeId = existing?.id ?: "node://$norm"
                    val freeType = node.type.trim().take(48)
                    val summary = node.summary.trim().take(600)
                    if (existing != null) {
                        val nextDesc = KnowledgeGraphSqlSupport.mergeIncrementalDescription(existing.description, summary, maxLen = 600)
                        val nextType = if (freeType.isNotBlank()) freeType else existing.kindLabel
                        KnowledgeGraphSqlSupport.upsertEntityTx(
                            db,
                            existing.copy(description = nextDesc, kindLabel = nextType, updatedAt = now)
                        )
                    } else {
                        KnowledgeGraphSqlSupport.upsertEntityTx(
                            db,
                            GraphEntity(
                                id = nodeId,
                                kind = GraphNodeKind.CONCEPT,
                                label = label,
                                normalizedKey = norm,
                                description = summary,
                                sourceUri = cleanSource,
                                timestampMillis = now,
                                updatedAt = now,
                                kindLabel = freeType
                            )
                        )
                    }
                    idByNorm[norm] = nodeId
                    if (sourceEntityExists && nodeId != cleanSource) {
                        KnowledgeGraphSqlSupport.upsertRelationTx(
                            db = db,
                            sourceId = nodeId,
                            targetId = cleanSource,
                            type = GraphRelationType.RELATES_TO,
                            weight = 0.85f,
                            description = summary.take(200),
                            now = now,
                            predicateLabel = "from",
                            sourceUri = cleanSource
                        )
                    }
                    changes++
                }

                // 2. Emergent free-form edges (zero hardcoded relation buckets)
                for (edge in ops.edges) {
                    val pred = edge.relation.trim().take(64)
                    if (pred.isBlank()) continue
                    val fromLabel = edge.from.trim()
                    val toLabel = edge.to.trim()
                    if (fromLabel.length < 2 || toLabel.length < 2 || fromLabel.equals(toLabel, ignoreCase = true)) continue

                    val fromNorm = KnowledgeGraphSchema.normalizeForMatching(fromLabel)
                    val toNorm = KnowledgeGraphSchema.normalizeForMatching(toLabel)
                    val fromId = idByNorm[fromNorm]
                        ?: KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, fromLabel)?.id
                        ?: run {
                            val id = "node://$fromNorm"
                            KnowledgeGraphSqlSupport.upsertEntityTx(
                                db,
                                GraphEntity(id = id, kind = GraphNodeKind.CONCEPT, label = fromLabel.take(100), normalizedKey = fromNorm, timestampMillis = now, updatedAt = now)
                            )
                            idByNorm[fromNorm] = id
                            id
                        }
                    val toId = idByNorm[toNorm]
                        ?: KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, toLabel)?.id
                        ?: run {
                            val id = "node://$toNorm"
                            KnowledgeGraphSqlSupport.upsertEntityTx(
                                db,
                                GraphEntity(id = id, kind = GraphNodeKind.CONCEPT, label = toLabel.take(100), normalizedKey = toNorm, timestampMillis = now, updatedAt = now)
                            )
                            idByNorm[toNorm] = id
                            id
                        }
                    if (fromId == toId) continue

                    val structuralType = KnowledgeGraphExtractor.inferStructuralRelationType(pred)
                    val edgeWeight = (0.70f + edge.confidence.coerceIn(0f, 1f) * 0.30f).coerceIn(0.55f, 1.0f)
                    KnowledgeGraphSqlSupport.upsertRelationTx(
                        db = db,
                        sourceId = fromId,
                        targetId = toId,
                        type = structuralType,
                        weight = edgeWeight,
                        description = edge.reason.trim().take(240),
                        now = now,
                        predicateLabel = pred,
                        sourceUri = cleanSource,
                        validFrom = now,
                        invalidAt = 0L,
                        evidenceQuote = edge.evidence.trim().take(240)
                    )
                    changes++
                }

                // 3. Living node updates (evolve existing nodes' summary or emergent type)
                for (upd in ops.updates) {
                    val existing = KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, upd.label) ?: continue
                    val nextSummary = upd.summary.trim().take(600).ifBlank { existing.description }
                    val nextType = upd.type.trim().take(48).ifBlank { existing.kindLabel }
                    KnowledgeGraphSqlSupport.upsertEntityTx(
                        db,
                        existing.copy(description = nextSummary, kindLabel = nextType, updatedAt = now)
                    )
                    if (sourceEntityExists && existing.id != cleanSource) {
                        KnowledgeGraphSqlSupport.upsertRelationTx(
                            db = db,
                            sourceId = cleanSource,
                            targetId = existing.id,
                            type = GraphRelationType.RELATES_TO,
                            weight = 0.95f,
                            description = upd.summary.trim().take(240),
                            now = now,
                            predicateLabel = "updates",
                            sourceUri = cleanSource
                        )
                    }
                    changes++
                }

                // 4. Graphiti bi-temporal edge invalidation (never destructively deletes history)
                for (inv in ops.invalidates) {
                    val fromEntity = KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, inv.from) ?: continue
                    val toEntity = KnowledgeGraphSqlSupport.findExistingEntityByLabelTx(db, inv.to) ?: continue
                    if (fromEntity.id == toEntity.id) continue
                    val cv = android.content.ContentValues().apply {
                        put("invalid_at", now)
                        put("updated_at", now)
                    }
                    val count = db.update(
                        KnowledgeGraphSchema.TABLE_RELATIONS,
                        cv,
                        "((source_id = ? AND target_id = ?) OR (source_id = ? AND target_id = ?)) AND invalid_at = 0",
                        arrayOf(fromEntity.id, toEntity.id, toEntity.id, fromEntity.id)
                    )
                    if (count > 0) changes += count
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

    /**
     * True incremental compilation cleanup: removes only AI-generated relations previously produced
     * by [sourceUri] before re-compiling an edited file, preserving manual links (`source_uri = ''`).
     */
    fun pruneRelationsForSource(sourceUri: String): Int {
        val clean = sourceUri.trim()
        if (clean.isBlank()) return 0
        var deleted = 0
        runCatching {
            val db = writableDb()
            deleted = db.delete(
                KnowledgeGraphSchema.TABLE_RELATIONS,
                "source_uri = ?",
                arrayOf(clean)
            )
        }
        if (deleted > 0) KnowledgeGraphEvents.notifyChanged()
        return deleted
    }

    /**
     * Gap/integrity repair: deletes dangling relations whose source_id or target_id no longer exists.
     */
    fun repairBrokenLinks(): Int {
        var deleted = 0
        runCatching {
            val db = writableDb()
            val entTable = KnowledgeGraphSchema.TABLE_ENTITIES
            deleted = db.delete(
                KnowledgeGraphSchema.TABLE_RELATIONS,
                "NOT EXISTS (SELECT 1 FROM $entTable e WHERE e.id = source_id) OR NOT EXISTS (SELECT 1 FROM $entTable e WHERE e.id = target_id)",
                null
            )
        }
        if (deleted > 0) KnowledgeGraphEvents.notifyChanged()
        return deleted
    }

    /**
     * Graphiti bi-temporal invalidation: marks an active relation as superseded at [invalidatedAt]
     * without deleting historical provenance.
     */
    fun invalidateRelation(
        sourceId: String,
        targetId: String,
        relationType: GraphRelationType? = null,
        invalidatedAt: Long = System.currentTimeMillis()
    ): Int {
        val cleanSrc = sourceId.trim()
        val cleanDst = targetId.trim()
        if (cleanSrc.isBlank() || cleanDst.isBlank()) return 0
        var updated = 0
        runCatching {
            val db = writableDb()
            val cv = android.content.ContentValues().apply {
                put("invalid_at", invalidatedAt)
                put("updated_at", invalidatedAt)
            }
            updated = if (relationType != null) {
                db.update(
                    KnowledgeGraphSchema.TABLE_RELATIONS,
                    cv,
                    "source_id = ? AND target_id = ? AND relation_type = ? AND invalid_at = 0",
                    arrayOf(cleanSrc, cleanDst, relationType.wire)
                )
            } else {
                db.update(
                    KnowledgeGraphSchema.TABLE_RELATIONS,
                    cv,
                    "((source_id = ? AND target_id = ?) OR (source_id = ? AND target_id = ?)) AND invalid_at = 0",
                    arrayOf(cleanSrc, cleanDst, cleanDst, cleanSrc)
                )
            }
        }
        if (updated > 0) KnowledgeGraphEvents.notifyChanged()
        return updated
    }

    /**
     * Cognee-style usage feedback loop: boosts weight and increments `usage_count` when the user
     * navigates, pins, or confirms an edge.
     */
    fun recordEdgeAccess(
        sourceId: String,
        targetId: String,
        boostWeight: Float = 0.04f,
        now: Long = System.currentTimeMillis()
    ): Int {
        val cleanSrc = sourceId.trim()
        val cleanDst = targetId.trim()
        if (cleanSrc.isBlank() || cleanDst.isBlank() || cleanSrc == cleanDst) return 0
        var updated = 0
        runCatching {
            val db = writableDb()
            val stmt = db.compileStatement(
                """
                UPDATE ${KnowledgeGraphSchema.TABLE_RELATIONS}
                SET usage_count = usage_count + 1,
                    last_accessed_at = ?,
                    weight = MIN(1.5, weight + ?)
                WHERE ((source_id = ? AND target_id = ?) OR (source_id = ? AND target_id = ?))
                  AND invalid_at = 0
                """.trimIndent()
            )
            try {
                stmt.bindLong(1, now)
                stmt.bindDouble(2, boostWeight.coerceIn(0f, 0.25f).toDouble())
                stmt.bindString(3, cleanSrc)
                stmt.bindString(4, cleanDst)
                stmt.bindString(5, cleanDst)
                stmt.bindString(6, cleanSrc)
                updated = stmt.executeUpdateDelete()
            } finally {
                stmt.close()
            }
        }
        return updated
    }

    /**
     * Gently decays weights of unconfirmed, never-accessed auto-links older than [staleDays]
     * while preserving manually authored (`source_uri = ''`) and user-accessed edges.
     */
    fun decayUnusedAutoEdges(
        staleDays: Int = 45,
        decayFactor: Float = 0.92f,
        now: Long = System.currentTimeMillis()
    ): Int {
        val cutoff = now - staleDays.coerceAtLeast(1).toLong() * 86_400_000L
        var updated = 0
        runCatching {
            val db = writableDb()
            val stmt = db.compileStatement(
                """
                UPDATE ${KnowledgeGraphSchema.TABLE_RELATIONS}
                SET weight = MAX(0.20, weight * ?)
                WHERE invalid_at = 0
                  AND usage_count = 0
                  AND source_uri != ''
                  AND updated_at > 0 AND updated_at < ?
                  AND weight > 0.20
                """.trimIndent()
            )
            try {
                stmt.bindDouble(1, decayFactor.coerceIn(0.5f, 0.99f).toDouble())
                stmt.bindLong(2, cutoff)
                updated = stmt.executeUpdateDelete()
            } finally {
                stmt.close()
            }
        }
        return updated
    }
}
