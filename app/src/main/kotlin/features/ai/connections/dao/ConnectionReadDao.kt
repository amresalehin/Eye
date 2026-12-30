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
        db.rawQuery("SELECT COUNT(*) FROM ${KnowledgeGraphSchema.TABLE_RELATIONS} WHERE invalid_at = 0", null).use { c ->
            if (c.moveToFirst()) totalRelations = c.getInt(0)
        }
        KnowledgeGraphStats(
            totalEntities = totalEntities,
            totalRelations = totalRelations,
            countsByKind = counts
        )
    }.getOrDefault(KnowledgeGraphStats(0, 0, emptyMap()))

    fun getAllEntities(limit: Int = 0): List<GraphEntity> = runCatching {
        val sql = if (limit > 0) {
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} ORDER BY timestamp_millis DESC LIMIT ?"
        } else {
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM ${KnowledgeGraphSchema.TABLE_ENTITIES} ORDER BY timestamp_millis DESC"
        }
        val args = if (limit > 0) arrayOf(limit.toString()) else emptyArray()
        readableDb().rawQuery(sql, args).use { c ->
            val out = ArrayList<GraphEntity>(c.count.coerceAtLeast(0))
            while (c.moveToNext()) out.add(KnowledgeGraphSqlSupport.readEntity(c))
            out
        }
    }.getOrDefault(emptyList())

    fun getAllRelations(limit: Int = 0, includeInvalidated: Boolean = false): List<GraphRelation> = runCatching {
        val whereClause = if (includeInvalidated) "" else " WHERE invalid_at = 0"
        val cols = KnowledgeGraphSqlSupport.RELATION_SELECT_COLUMNS
        val sql = if (limit > 0) {
            "SELECT $cols FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}$whereClause LIMIT ?"
        } else {
            "SELECT $cols FROM ${KnowledgeGraphSchema.TABLE_RELATIONS}$whereClause"
        }
        val args = if (limit > 0) arrayOf(limit.toString()) else emptyArray()
        readableDb().rawQuery(sql, args).use { c ->
            val out = ArrayList<GraphRelation>(c.count.coerceAtLeast(0))
            while (c.moveToNext()) out.add(KnowledgeGraphSqlSupport.readRelation(c))
            out
        }
    }.getOrDefault(emptyList())

    /**
     * Uncapped lightweight 4-column projection for entity deduplication: skips loading
     * description and source_uri strings into JVM heap while covering 100% of entities.
     */
    fun getAllEntityDedupStubs(): List<EntityDedupStub> = runCatching {
        readableDb().rawQuery(
            "SELECT id, kind, label, normalized_key FROM ${KnowledgeGraphSchema.TABLE_ENTITIES}",
            null
        ).use { c ->
            val out = ArrayList<EntityDedupStub>(c.count.coerceAtLeast(0))
            while (c.moveToNext()) {
                out.add(
                    EntityDedupStub(
                        id = c.getString(0),
                        kind = GraphNodeKind.fromWire(c.getString(1)),
                        label = c.getString(2),
                        normalizedKey = c.getString(3)
                    )
                )
            }
            out
        }
    }.getOrDefault(emptyList())

    /**
     * RAM-efficient targeted Brain Map query: pulls at most [limit] matching or recently-updated
     * entities directly from SQLite instead of loading thousands of rows into JVM heap per file.
     */
    fun queryRelevantEntitiesForBrainMap(
        excludeId: String,
        tokens: List<String>,
        limit: Int = 40
    ): List<GraphEntity> = runCatching {
        val db = readableDb()
        val cap = limit.coerceAtLeast(1)
        val out = LinkedHashMap<String, GraphEntity>(cap * 2)
        val cleanTokens = tokens.asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.length >= 4 }
            .distinct()
            .take(10)
            .toList()

        // 1. Token-matched entities first (capped per token so SQLite scans stay tiny)
        for (tok in cleanTokens) {
            if (out.size >= cap) break
            val pat = "%$tok%"
            db.rawQuery(
                """
                SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label
                FROM ${KnowledgeGraphSchema.TABLE_ENTITIES}
                WHERE id != ? AND LENGTH(label) BETWEEN 2 AND 100
                  AND (normalized_key LIKE ? OR LOWER(label) LIKE ?)
                ORDER BY updated_at DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(excludeId, pat, pat, (cap - out.size).coerceAtMost(8).toString())
            ).use { c ->
                while (c.moveToNext() && out.size < cap) {
                    val e = KnowledgeGraphSqlSupport.readEntity(c)
                    out.putIfAbsent(e.id, e)
                }
            }
        }

        // 2. Fill remaining slots with most recently updated active nodes
        if (out.size < cap) {
            db.rawQuery(
                """
                SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label
                FROM ${KnowledgeGraphSchema.TABLE_ENTITIES}
                WHERE id != ? AND LENGTH(label) BETWEEN 2 AND 100
                ORDER BY updated_at DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(excludeId, (cap - out.size + 8).toString())
            ).use { c ->
                while (c.moveToNext() && out.size < cap) {
                    val e = KnowledgeGraphSqlSupport.readEntity(c)
                    out.putIfAbsent(e.id, e)
                }
            }
        }
        out.values.toList()
    }.getOrDefault(emptyList())

    /**
     * Computes degree per entity ID purely in SQLite without allocating any GraphRelation objects in heap.
     */
    fun getEntityDegrees(): HashMap<String, Int> = runCatching {
        val db = readableDb()
        val degrees = HashMap<String, Int>()
        val sql = """
            SELECT node_id, COUNT(*) FROM (
                SELECT source_id AS node_id FROM ${KnowledgeGraphSchema.TABLE_RELATIONS} WHERE invalid_at = 0
                UNION ALL
                SELECT target_id AS node_id FROM ${KnowledgeGraphSchema.TABLE_RELATIONS} WHERE invalid_at = 0
            ) GROUP BY node_id
        """.trimIndent()
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                degrees[c.getString(0)] = c.getInt(1)
            }
        }
        degrees
    }.getOrDefault(HashMap())

    /**
     * Returns canonical pair keys for relations touching any node in [nodeIds] — avoids loading
     * tens of thousands of relations during consolidation.
     */
    fun getExistingPairKeysForNodes(nodeIds: Collection<String>): HashSet<String> = runCatching {
        val ids = nodeIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return HashSet()
        val db = readableDb()
        val pairs = HashSet<String>()
        // Query in SQLite-safe chunks of 100 bindings
        for (chunk in ids.chunked(100)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = (chunk + chunk).toTypedArray()
            db.rawQuery(
                "SELECT source_id, target_id FROM ${KnowledgeGraphSchema.TABLE_RELATIONS} WHERE source_id IN ($placeholders) OR target_id IN ($placeholders)",
                args
            ).use { c ->
                while (c.moveToNext()) {
                    pairs.add(KnowledgeGraphSchema.canonicalPairKey(c.getString(0), c.getString(1)))
                }
            }
        }
        pairs
    }.getOrDefault(HashSet())

    /**
     * SQLite-native Knowledge Health & Gap Detection report:
     * - Orphans: nodes with 0 incident edges
     * - Stubs (gaps): connected nodes missing a real summary (< 12 chars)
     * - Stale: nodes not updated within [staleThresholdDays]
     * - Broken links: relations referencing missing entity IDs
     */
    fun computeGraphHealth(
        staleThresholdDays: Int = 30,
        sampleLimit: Int = 12
    ): GraphHealthReport = runCatching {
        val db = readableDb()
        val now = System.currentTimeMillis()
        val staleCutoff = now - staleThresholdDays.coerceAtLeast(1).toLong() * 86_400_000L
        val entTable = KnowledgeGraphSchema.TABLE_ENTITIES
        val relTable = KnowledgeGraphSchema.TABLE_RELATIONS

        fun queryCount(sql: String, args: Array<String>? = null): Int {
            return db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }

        val totalNodes = queryCount("SELECT COUNT(*) FROM $entTable")
        val totalEdges = queryCount("SELECT COUNT(*) FROM $relTable")

        val orphanSqlWhere = """
            NOT EXISTS (
                SELECT 1 FROM $relTable r WHERE r.source_id = e.id OR r.target_id = e.id
            )
        """.trimIndent()
        val orphanCount = queryCount("SELECT COUNT(*) FROM $entTable e WHERE $orphanSqlWhere")

        val stubSqlWhere = """
            LENGTH(TRIM(e.description)) < 12
            AND EXISTS (
                SELECT 1 FROM $relTable r WHERE r.source_id = e.id OR r.target_id = e.id
            )
        """.trimIndent()
        val stubCount = queryCount("SELECT COUNT(*) FROM $entTable e WHERE $stubSqlWhere")

        val staleCount = queryCount(
            "SELECT COUNT(*) FROM $entTable WHERE updated_at > 0 AND updated_at < ?",
            arrayOf(staleCutoff.toString())
        )

        val brokenLinkCount = queryCount(
            """
            SELECT COUNT(*) FROM $relTable r
            WHERE NOT EXISTS (SELECT 1 FROM $entTable e WHERE e.id = r.source_id)
               OR NOT EXISTS (SELECT 1 FROM $entTable e WHERE e.id = r.target_id)
            """.trimIndent()
        )

        val sampleOrphans = ArrayList<GraphEntity>(sampleLimit)
        db.rawQuery(
            """
            SELECT e.id, e.kind, e.label, e.normalized_key, e.description, e.source_uri, e.timestamp_millis, e.updated_at, e.kind_label
            FROM $entTable e
            WHERE $orphanSqlWhere AND LENGTH(e.label) BETWEEN 2 AND 100
            ORDER BY e.updated_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(sampleLimit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) sampleOrphans.add(KnowledgeGraphSqlSupport.readEntity(c))
        }

        val sampleStubs = ArrayList<GraphEntity>(sampleLimit)
        db.rawQuery(
            """
            SELECT e.id, e.kind, e.label, e.normalized_key, e.description, e.source_uri, e.timestamp_millis, e.updated_at, e.kind_label
            FROM $entTable e
            WHERE $stubSqlWhere AND LENGTH(e.label) BETWEEN 2 AND 100
            ORDER BY e.updated_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(sampleLimit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) sampleStubs.add(KnowledgeGraphSqlSupport.readEntity(c))
        }

        val freshnessScore = if (totalNodes == 0) {
            100
        } else {
            (((totalNodes - staleCount).coerceAtLeast(0).toFloat() / totalNodes.toFloat()) * 100f)
                .toInt().coerceIn(0, 100)
        }

        GraphHealthReport(
            totalNodes = totalNodes,
            totalEdges = totalEdges,
            orphanCount = orphanCount,
            stubCount = stubCount,
            staleCount = staleCount,
            brokenLinkCount = brokenLinkCount,
            freshnessScore = freshnessScore,
            sampleOrphans = sampleOrphans,
            sampleStubs = sampleStubs
        )
    }.getOrDefault(GraphHealthReport(0, 0, 0, 0, 0, 0, 100))

    /**
     * Fetches a RAM-tiny (~60 rows) balanced catalog for AI consolidation:
     * recently updated nodes + orphans (to bridge) + stubs/gaps (to elaborate) + stale nodes.
     */
    fun getConsolidationCatalog(
        limit: Int = 0,
        staleThresholdDays: Int = 30
    ): List<GraphEntity> = runCatching {
        val db = readableDb()
        val uncapped = limit <= 0
        val cap = if (uncapped) Int.MAX_VALUE else limit.coerceAtLeast(1)
        val out = LinkedHashMap<String, GraphEntity>(if (uncapped) 128 else (cap * 2).coerceAtMost(4096))
        val entTable = KnowledgeGraphSchema.TABLE_ENTITIES
        val relTable = KnowledgeGraphSchema.TABLE_RELATIONS
        val staleCutoff = System.currentTimeMillis() - staleThresholdDays.coerceAtLeast(1).toLong() * 86_400_000L

        fun appendQuery(sql: String, args: Array<String>) {
            if (out.size >= cap) return
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext() && out.size < cap) {
                    val e = KnowledgeGraphSqlSupport.readEntity(c)
                    out.putIfAbsent(e.id, e)
                }
            }
        }

        val orphanLim = if (uncapped) Int.MAX_VALUE else (cap * 30 / 100).coerceAtLeast(5)
        val stubLim = if (uncapped) Int.MAX_VALUE else (cap * 25 / 100).coerceAtLeast(5)
        val staleLim = if (uncapped) Int.MAX_VALUE else (cap * 20 / 100).coerceAtLeast(5)
        val recentLim = if (uncapped) Int.MAX_VALUE else (cap - orphanLim - stubLim - staleLim).coerceAtLeast(10)

        // 1. Isolated orphans first (highest priority to bridge)
        appendQuery(
            """
            SELECT e.id, e.kind, e.label, e.normalized_key, e.description, e.source_uri, e.timestamp_millis, e.updated_at, e.kind_label
            FROM $entTable e
            WHERE LENGTH(e.label) BETWEEN 2 AND 100
              AND NOT EXISTS (SELECT 1 FROM $relTable r WHERE r.source_id = e.id OR r.target_id = e.id)
            ORDER BY e.updated_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(orphanLim.toString())
        )
        // 2. Connected stubs missing summaries (knowledge gaps)
        appendQuery(
            """
            SELECT e.id, e.kind, e.label, e.normalized_key, e.description, e.source_uri, e.timestamp_millis, e.updated_at, e.kind_label
            FROM $entTable e
            WHERE LENGTH(e.label) BETWEEN 2 AND 100
              AND LENGTH(TRIM(e.description)) < 12
              AND EXISTS (SELECT 1 FROM $relTable r WHERE r.source_id = e.id OR r.target_id = e.id)
            ORDER BY e.updated_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(stubLim.toString())
        )
        // 3. Stale nodes needing refresh
        appendQuery(
            "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM $entTable WHERE LENGTH(label) BETWEEN 2 AND 100 AND updated_at > 0 AND updated_at < ? ORDER BY updated_at ASC LIMIT ?",
            arrayOf(staleCutoff.toString(), staleLim.toString())
        )
        // 4. Active recent nodes for cross-linking
        if (out.size < cap) {
            appendQuery(
                "SELECT id, kind, label, normalized_key, description, source_uri, timestamp_millis, updated_at, kind_label FROM $entTable WHERE LENGTH(label) BETWEEN 2 AND 100 ORDER BY updated_at DESC LIMIT ?",
                arrayOf((if (uncapped) recentLim else (cap - out.size)).toString())
            )
        }
        out.values.toList()
    }.getOrDefault(emptyList())
}
