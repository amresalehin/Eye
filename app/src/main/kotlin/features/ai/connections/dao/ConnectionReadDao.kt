package com.amresalehin.emre.ai.connections

import android.database.sqlite.SQLiteDatabase
import java.util.Locale

/** Read-only graph traversal, temporal range queries, entity search, and stats for [KnowledgeGraphStore]. */
internal class KnowledgeGraphQueryDao(
    private val readableDb: () -> SQLiteDatabase
) {

    /**
     * Bounded BFS traversal (1-hop or 2-hop) starting from [seedIds], used by:
     * - `VaultGroundedQaEngine` to expand vector/lexical hits with linked photos, notes, people, and places.
     * - `Gallery3DScreen` to expand a focused node's neighborhood in 3D space.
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
            val db = readableDb()
            for (depth in 1..maxDepth.coerceAtLeast(1)) {
                if (frontier.isEmpty() || results.size >= maxNodes) break
                val nextFrontier = ArrayList<String>()

                for (nodeId in frontier) {
                    if (results.size >= maxNodes) break
                    val edges = KnowledgeGraphSqlSupport.queryIncidentRelations(db, nodeId)
                    for (edge in edges) {
                        val neighborId = if (edge.sourceId == nodeId) edge.targetId else edge.sourceId
                        if (!visited.add(neighborId)) continue
                        val entity = KnowledgeGraphSqlSupport.getEntityByIdTx(db, neighborId) ?: continue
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
            val db = readableDb()
            val sql = """
                SELECT DISTINCT e.id, e.kind, e.label, e.normalized_key, e.description, e.source_uri, e.timestamp_millis, e.updated_at, e.kind_label
                FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} e
                WHERE e.kind IN ('photo', 'note', 'web_clip', 'file')
                  AND (
                    (e.timestamp_millis >= ? AND e.timestamp_millis < ?)
                    OR e.id IN (
                        SELECT r.source_id FROM ${KnowledgeGraphSchema.TABLE_RELATIONS} r
                        JOIN ${KnowledgeGraphSchema.TABLE_ENTITIES} d ON d.id = r.target_id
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
                while (c.moveToNext()) out.add(KnowledgeGraphSqlSupport.readEntity(c))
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
        val norm = KnowledgeGraphSchema.normalizeForMatching(raw)
        val out = LinkedHashMap<String, GraphEntity>()
        return runCatching {
            val db = readableDb()
            // 1. Exact ID match
            db.rawQuery(
                "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE id = ? LIMIT 1",
                arrayOf(raw)
            ).use { c ->
                while (c.moveToNext()) {
                    val e = KnowledgeGraphSqlSupport.readEntity(c)
                    out.putIfAbsent(e.id, e)
                }
            }
            // 2. Exact normalized_key or case-insensitive label match
            if (norm.isNotEmpty() && out.size < limit) {
                db.rawQuery(
                    "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE normalized_key = ? OR LOWER(label) = ? LIMIT ?",
                    arrayOf(norm, raw.lowercase(Locale.ROOT), limit.toString())
                ).use { c ->
                    while (c.moveToNext() && out.size < limit) {
                        val e = KnowledgeGraphSqlSupport.readEntity(c)
                        out.putIfAbsent(e.id, e)
                    }
                }
            }
            // 3. Substring / prefix match on normalized_key or label
            if (norm.length >= 2 && out.size < limit) {
                val pattern = "%$norm%"
                db.rawQuery(
                    "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} WHERE normalized_key LIKE ? OR LOWER(label) LIKE ? ORDER BY timestamp_millis DESC LIMIT ?",
                    arrayOf(pattern, "%${raw.lowercase(Locale.ROOT)}%", limit.toString())
                ).use { c ->
                    while (c.moveToNext() && out.size < limit) {
                        val e = KnowledgeGraphSqlSupport.readEntity(c)
                        out.putIfAbsent(e.id, e)
                    }
                }
            }
            out.values.toList()
        }.getOrDefault(emptyList())
    }

    fun getGraphStats(): KnowledgeGraphStats = runCatching {
        val db = readableDb()
        val counts = LinkedHashMap<GraphNodeKind, Int>()
        var totalEntities = 0
        db.rawQuery("SELECT kind, COUNT(*) FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} GROUP BY kind", null).use { c ->
            while (c.moveToNext()) {
                val kind = GraphNodeKind.fromWire(c.getString(0))
                val cnt = c.getInt(1)
                counts[kind] = cnt
                totalEntities += cnt
            }
        }
        var totalRelations = 0
        db.rawQuery("SELECT COUNT(*) FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}", null).use { c ->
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
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} ORDER BY timestamp_millis DESC LIMIT ?"
        } else {
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} ORDER BY timestamp_millis DESC"
        }
        val args = if (limit > 0) arrayOf(limit.toString()) else emptyArray()
        readableDb().rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(KnowledgeGraphSqlSupport.readEntity(c))
        }
        out
    }.getOrDefault(emptyList())

    fun getAllRelations(limit: Int = 0): List<GraphRelation> = runCatching {
        val out = ArrayList<GraphRelation>()
        val sql = if (limit > 0) {
            "SELECT source_id, target_id, relation_type, weight, description, updated_at, predicate_label FROM ${KnowledgeGraphSchema.TABLE_RELATIONS} LIMIT ?"
        } else {
            "SELECT source_id, target_id, relation_type, weight, description, updated_at, predicate_label FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}"
        }
        val args = if (limit > 0) arrayOf(limit.toString()) else emptyArray()
        readableDb().rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(KnowledgeGraphSqlSupport.readRelation(c))
        }
        out
    }.getOrDefault(emptyList())
}
