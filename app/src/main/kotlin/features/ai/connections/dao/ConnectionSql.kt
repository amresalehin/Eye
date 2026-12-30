package com.amresalehin.emre.ai.connections

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.util.Locale

/** Shared SQLite transaction & cursor helpers for [KnowledgeGraphStore] DAOs. */
internal object KnowledgeGraphSqlSupport {

    const val RELATION_SELECT_COLUMNS =
        "source_id, target_id, relation_type, weight, description, updated_at, predicate_label, source_uri, valid_from, invalid_at, evidence_quote, usage_count, last_accessed_at"

    /**
     * LightRAG-style incremental description merging: preserves existing summary while
     * appending genuinely novel information without duplicating sentences or exceeding [maxLen].
     */
    fun mergeIncrementalDescription(existing: String, incoming: String, maxLen: Int = 600): String {
        val oldClean = existing.trim()
        val newClean = incoming.trim()
        if (newClean.isBlank()) return oldClean.take(maxLen)
        if (oldClean.isBlank()) return newClean.take(maxLen)
        val oldLower = oldClean.lowercase(Locale.ROOT)
        val newLower = newClean.lowercase(Locale.ROOT)
        if (oldLower.contains(newLower)) return oldClean.take(maxLen)
        if (newLower.contains(oldLower)) return newClean.take(maxLen)
        val combined = "$oldClean · $newClean"
        return if (combined.length <= maxLen) combined else newClean.take(maxLen)
    }

    fun resolveOrCreateEntityTx(
        db: SQLiteDatabase,
        kind: GraphNodeKind,
        rawLabel: String,
        timestampMillis: Long,
        now: Long
    ): String {
        val cleanLabel = rawLabel.trim()
        val norm = KnowledgeGraphSchema.normalizeForMatching(cleanLabel)

        // 1. Exact indexed match on (kind, normalized_key)
        db.rawQuery(
            "SELECT id FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE kind = ? AND normalized_key = ? LIMIT 1",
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
                    "SELECT id, normalized_key FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE kind = ? AND normalized_key LIKE ? LIMIT 50",
                    arrayOf(kind.wire, "$prefix%")
                ).use { c ->
                    while (c.moveToNext()) {
                        val candId = c.getString(0)
                        val candNorm = c.getString(1)
                        val sim = KnowledgeGraphSchema.diceCoefficient(norm, candNorm)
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

    fun resolveTypedTripleNodeTx(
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
                val dateId = KnowledgeGraphSchema.dateNodeId(parsed)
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

    fun findNoteByNormalizedTitleTx(db: SQLiteDatabase, rawTitle: String): String? {
        val norm = KnowledgeGraphSchema.normalizeForMatching(rawTitle.removeSuffix(".md"))
        if (norm.isBlank()) return null
        db.rawQuery(
            "SELECT id FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE kind = ? AND normalized_key = ? LIMIT 1",
            arrayOf(GraphNodeKind.NOTE.wire, norm)
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    fun upsertEntityTx(db: SQLiteDatabase, entity: GraphEntity) {
        val cv = ContentValues().apply {
            put("id", entity.id)
            put("kind", entity.kind.wire)
            put("label", entity.label)
            put("normalized_key", entity.normalizedKey)
            put("description", entity.description)
            put("source_uri", entity.sourceUri)
            put("timestamp_millis", entity.timestampMillis)
            put("updated_at", entity.updatedAt)
            put("kind_label", entity.kindLabel.trim().take(48))
        }
        db.insertWithOnConflict(KnowledgeGraphSchema.TABLE_ENTITIES, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun upsertRelationTx(
        db: SQLiteDatabase,
        sourceId: String,
        targetId: String,
        type: GraphRelationType,
        weight: Float,
        description: String,
        now: Long,
        predicateLabel: String = "",
        sourceUri: String = "",
        validFrom: Long = now,
        invalidAt: Long = 0L,
        evidenceQuote: String = "",
        usageCount: Int = 0,
        lastAccessedAt: Long = 0L
    ) {
        if (sourceId.isBlank() || targetId.isBlank() || sourceId == targetId) return
        val cv = ContentValues().apply {
            put("source_id", sourceId)
            put("target_id", targetId)
            put("relation_type", type.wire)
            put("weight", weight)
            put("description", description)
            put("updated_at", now)
            put("predicate_label", predicateLabel.trim().take(64))
            put("source_uri", sourceUri.trim())
            put("valid_from", if (validFrom > 0L) validFrom else now)
            put("invalid_at", invalidAt.coerceAtLeast(0L))
            put("evidence_quote", evidenceQuote.trim().take(240))
            put("usage_count", usageCount.coerceAtLeast(0))
            put("last_accessed_at", lastAccessedAt.coerceAtLeast(0L))
        }
        db.insertWithOnConflict(KnowledgeGraphSchema.TABLE_RELATIONS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun findExistingEntityByLabelTx(db: SQLiteDatabase, rawLabel: String): GraphEntity? {
        val clean = rawLabel.trim()
        if (clean.length < 2) return null
        val norm = KnowledgeGraphSchema.normalizeForMatching(clean.removeSuffix(".md"))
        if (norm.isBlank()) return null
        db.rawQuery(
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE normalized_key = ? OR LOWER(label) = ? LIMIT 1",
            arrayOf(norm, clean.lowercase(Locale.ROOT))
        ).use { c ->
            if (c.moveToFirst()) return readEntity(c)
        }
        return null
    }

    fun queryIncidentRelations(
        db: SQLiteDatabase,
        nodeId: String,
        includeInvalidated: Boolean = false
    ): List<GraphRelation> {
        val out = ArrayList<GraphRelation>()
        val activeClause = if (includeInvalidated) "" else " AND invalid_at = 0"
        db.rawQuery(
            "SELECT $RELATION_SELECT_COLUMNS FROM ${KnowledgeGraphSchema.TABLE_RELATIONS} WHERE (source_id = ? OR target_id = ?)$activeClause ORDER BY weight DESC, updated_at DESC LIMIT 64",
            arrayOf(nodeId, nodeId)
        ).use { c ->
            while (c.moveToNext()) out.add(readRelation(c))
        }
        return out
    }

    fun getEntityByIdTx(db: SQLiteDatabase, id: String): GraphEntity? {
        db.rawQuery(
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { c ->
            return if (c.moveToFirst()) readEntity(c) else null
        }
    }

    fun readEntity(c: android.database.Cursor) = GraphEntity(
        id = c.getString(0),
        kind = GraphNodeKind.fromWire(c.getString(1)),
        label = c.getString(2),
        normalizedKey = c.getString(3),
        description = c.getString(4),
        sourceUri = c.getString(5),
        timestampMillis = c.getLong(6),
        updatedAt = c.getLong(7),
        kindLabel = if (c.columnCount > 8) (c.getString(8) ?: "") else ""
    )

    fun readRelation(c: android.database.Cursor) = GraphRelation(
        sourceId = c.getString(0),
        targetId = c.getString(1),
        relationType = GraphRelationType.fromWire(c.getString(2)),
        weight = c.getFloat(3),
        description = c.getString(4),
        updatedAt = c.getLong(5),
        predicateLabel = if (c.columnCount > 6) (c.getString(6) ?: "") else "",
        sourceUri = if (c.columnCount > 7) (c.getString(7) ?: "") else "",
        validFrom = if (c.columnCount > 8) c.getLong(8) else 0L,
        invalidAt = if (c.columnCount > 9) c.getLong(9) else 0L,
        evidenceQuote = if (c.columnCount > 10) (c.getString(10) ?: "") else "",
        usageCount = if (c.columnCount > 11) c.getInt(11) else 0,
        lastAccessedAt = if (c.columnCount > 12) c.getLong(12) else 0L
    )
}
