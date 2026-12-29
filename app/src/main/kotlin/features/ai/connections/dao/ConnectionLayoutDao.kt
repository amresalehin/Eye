package com.amresalehin.emre.ai.connections

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase

/** Suggested/dismissed link curation, pinned visual layout positions, and full reset for [KnowledgeGraphStore]. */
internal class KnowledgeGraphLinksAndLayoutDao(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase
) {

    /** Inserts or updates AI/semantic suggested links, skipping dismissed pairs. */
    fun upsertSuggestedLinks(links: List<SuggestedGraphLink>): Int {
        if (links.isEmpty()) return 0
        var saved = 0
        runCatching {
            val db = writableDb()
            KnowledgeGraphSchema.ensureIntelligentLinkTables(db)
            val dismissed = getDismissedPairKeysTx(db)
            db.beginTransaction()
            try {
                for (link in links) {
                    val s = link.sourceId.trim()
                    val t = link.targetId.trim()
                    if (s.isBlank() || t.isBlank() || s == t) continue
                    if (KnowledgeGraphSchema.canonicalPairKey(s, t) in dismissed) continue
                    val cv = ContentValues().apply {
                        put("source_id", s)
                        put("target_id", t)
                        put("relation_type", link.relationType.wire)
                        put("confidence", link.confidence.toDouble())
                        put("reason", link.reason.trim().take(200))
                        put("method", link.method)
                        put("created_at", link.createdAt)
                        put("predicate_label", link.predicateLabel.trim().take(64))
                    }
                    db.insertWithOnConflict(KnowledgeGraphSchema.TABLE_SUGGESTED_LINKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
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
        val db = readableDb()
        val out = ArrayList<SuggestedGraphLink>()
        db.rawQuery(
            """
            SELECT s.source_id, s.target_id, s.relation_type, s.confidence, s.reason, s.method, s.created_at, s.predicate_label
            FROM ${KnowledgeGraphSchema.TABLE_SUGGESTED_LINKS} s
            INNER JOIN ${KnowledgeGraphSchema.TABLE_ENTITIES} e1 ON e1.id = s.source_id
            INNER JOIN ${KnowledgeGraphSchema.TABLE_ENTITIES} e2 ON e2.id = s.target_id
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
                        method = c.getString(5) ?: "ai_bridge",
                        createdAt = c.getLong(6),
                        predicateLabel = if (c.columnCount > 7) (c.getString(7) ?: "") else ""
                    )
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    /** Returns all canonical unordered pair keys the user previously dismissed. */
    fun getDismissedPairKeys(): Set<String> = runCatching {
        getDismissedPairKeysTx(readableDb())
    }.getOrDefault(emptySet())

    private fun getDismissedPairKeysTx(db: SQLiteDatabase): Set<String> {
        val out = HashSet<String>()
        runCatching {
            db.rawQuery("SELECT pair_key FROM ${KnowledgeGraphSchema.TABLE_DISMISSED_LINKS}", null).use { c ->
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
            val db = writableDb()
            KnowledgeGraphSchema.ensureIntelligentLinkTables(db)
            db.beginTransaction()
            try {
                var relType = overrideType ?: GraphRelationType.RELATES_TO
                var reason = overrideReason?.trim().orEmpty()
                var predicateLabel = ""
                db.rawQuery(
                    "SELECT relation_type, reason, predicate_label FROM ${KnowledgeGraphSchema.TABLE_SUGGESTED_LINKS} WHERE source_id = ? AND target_id = ? LIMIT 1",
                    arrayOf(cleanSrc, cleanDst)
                ).use { c ->
                    if (c.moveToFirst()) {
                        if (overrideType == null) relType = GraphRelationType.fromWire(c.getString(0))
                        if (reason.isBlank()) reason = c.getString(1) ?: ""
                        if (c.columnCount > 2) predicateLabel = c.getString(2) ?: ""
                    }
                }
                if (KnowledgeGraphSqlSupport.getEntityByIdTx(db, cleanSrc) != null && KnowledgeGraphSqlSupport.getEntityByIdTx(db, cleanDst) != null) {
                    KnowledgeGraphSqlSupport.upsertRelationTx(db, cleanSrc, cleanDst, relType, 1.0f, reason, now, predicateLabel)
                    db.delete(
                        KnowledgeGraphSchema.TABLE_SUGGESTED_LINKS,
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
            val db = writableDb()
            KnowledgeGraphSchema.ensureIntelligentLinkTables(db)
            db.beginTransaction()
            try {
                val cv = ContentValues().apply {
                    put("pair_key", KnowledgeGraphSchema.canonicalPairKey(cleanSrc, cleanDst))
                    put("dismissed_at", System.currentTimeMillis())
                }
                db.insertWithOnConflict(KnowledgeGraphSchema.TABLE_DISMISSED_LINKS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                db.delete(
                    KnowledgeGraphSchema.TABLE_SUGGESTED_LINKS,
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
            val db = writableDb()
            KnowledgeGraphSchema.ensurePinnedPositionsTable(db)
            val cv = ContentValues().apply {
                put("entity_id", entityId)
                put("layout_key", layoutKey)
                put("x", x.toDouble())
                put("y", y.toDouble())
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict(KnowledgeGraphSchema.TABLE_PINNED_POSITIONS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** Loads all user-pinned node coordinates for [layoutKey]. */
    fun loadPinnedPositions(layoutKey: String): Map<String, Pair<Float, Float>> {
        if (layoutKey.isBlank()) return emptyMap()
        val out = HashMap<String, Pair<Float, Float>>()
        runCatching {
            val db = readableDb()
            db.rawQuery(
                "SELECT entity_id, x, y FROM ${KnowledgeGraphSchema.TABLE_PINNED_POSITIONS} WHERE layout_key = ?",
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
            writableDb().delete(
                KnowledgeGraphSchema.TABLE_PINNED_POSITIONS,
                "entity_id = ? AND layout_key = ?",
                arrayOf(entityId, layoutKey)
            )
        }
    }

    fun clearPinnedPositions(layoutKey: String) {
        if (layoutKey.isBlank()) return
        runCatching {
            writableDb().delete(
                KnowledgeGraphSchema.TABLE_PINNED_POSITIONS,
                "layout_key = ?",
                arrayOf(layoutKey)
            )
        }
    }

    fun clearAll() {
        runCatching {
            val db = writableDb()
            KnowledgeGraphSchema.ensurePinnedPositionsTable(db)
            KnowledgeGraphSchema.ensureIntelligentLinkTables(db)
            db.beginTransaction()
            try {
                db.delete(KnowledgeGraphSchema.TABLE_RELATIONS, null, null)
                db.delete(KnowledgeGraphSchema.TABLE_ENTITIES, null, null)
                db.delete(KnowledgeGraphSchema.TABLE_PINNED_POSITIONS, null, null)
                db.delete(KnowledgeGraphSchema.TABLE_SUGGESTED_LINKS, null, null)
                db.delete(KnowledgeGraphSchema.TABLE_DISMISSED_LINKS, null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            KnowledgeGraphExtractor.clearEnrichedHistory(appContext)
            KnowledgeGraphEvents.notifyChanged()
        }
    }
}
