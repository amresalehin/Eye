package com.amresalehin.emre.ai.connections

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max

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
    val updatedAt: Long = System.currentTimeMillis(),
    val kindLabel: String = ""
)

data class GraphRelation(
    val sourceId: String,
    val targetId: String,
    val relationType: GraphRelationType,
    val weight: Float = 1f,
    val description: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val predicateLabel: String = "",
    val sourceUri: String = "",
    val validFrom: Long = 0L,
    val invalidAt: Long = 0L,
    val evidenceQuote: String = "",
    val usageCount: Int = 0,
    val lastAccessedAt: Long = 0L
) {
    val isActive: Boolean get() = invalidAt <= 0L
}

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

/** Lightweight 4-column projection for uncapped, low-RAM entity deduplication. */
data class EntityDedupStub(
    val id: String,
    val kind: GraphNodeKind,
    val label: String,
    val normalizedKey: String
)

/**
 * Lightweight, SQLite-computed Knowledge Health & Gap Detection snapshot
 * (computed via indexed SQL counts without loading the graph into JVM heap).
 */
data class GraphHealthReport(
    val totalNodes: Int,
    val totalEdges: Int,
    val orphanCount: Int,
    val stubCount: Int,
    val staleCount: Int,
    val brokenLinkCount: Int,
    val freshnessScore: Int,
    val sampleOrphans: List<GraphEntity> = emptyList(),
    val sampleStubs: List<GraphEntity> = emptyList()
)

object KnowledgeGraphEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.update { it + 1L }
    }
}

internal object KnowledgeGraphSchema {
    const val DB_NAME = "emre_knowledge_graph.db"
    const val DB_VERSION = 5
    const val TABLE_ENTITIES = "kg_entities"
    const val TABLE_RELATIONS = "kg_relations"
    const val TABLE_PINNED_POSITIONS = "kg_pinned_positions"
    const val TABLE_SUGGESTED_LINKS = "kg_suggested_links"
    const val TABLE_DISMISSED_LINKS = "kg_dismissed_links"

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

    fun diceCoefficient(a: String, b: String): Double {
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

    fun createAllTables(db: SQLiteDatabase) {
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
                updated_at INTEGER NOT NULL,
                kind_label TEXT NOT NULL DEFAULT ''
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
                predicate_label TEXT NOT NULL DEFAULT '',
                source_uri TEXT NOT NULL DEFAULT '',
                valid_from INTEGER NOT NULL DEFAULT 0,
                invalid_at INTEGER NOT NULL DEFAULT 0,
                evidence_quote TEXT NOT NULL DEFAULT '',
                usage_count INTEGER NOT NULL DEFAULT 0,
                last_accessed_at INTEGER NOT NULL DEFAULT 0,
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
        ensureOpenOntologyColumns(db)
    }

    fun ensurePinnedPositionsTable(db: SQLiteDatabase) {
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

    fun ensureIntelligentLinkTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_SUGGESTED_LINKS (
                source_id TEXT NOT NULL,
                target_id TEXT NOT NULL,
                relation_type TEXT NOT NULL,
                confidence REAL NOT NULL DEFAULT 0.8,
                reason TEXT NOT NULL DEFAULT '',
                method TEXT NOT NULL DEFAULT 'ai_bridge',
                created_at INTEGER NOT NULL,
                predicate_label TEXT NOT NULL DEFAULT '',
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

    fun ensureOpenOntologyColumns(db: SQLiteDatabase) {
        addColumnIfMissing(db, TABLE_ENTITIES, "kind_label", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, TABLE_RELATIONS, "predicate_label", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, TABLE_RELATIONS, "source_uri", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, TABLE_RELATIONS, "valid_from", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, TABLE_RELATIONS, "invalid_at", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, TABLE_RELATIONS, "evidence_quote", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, TABLE_RELATIONS, "usage_count", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, TABLE_RELATIONS, "last_accessed_at", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, TABLE_SUGGESTED_LINKS, "predicate_label", "TEXT NOT NULL DEFAULT ''")
        runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_ent_updated ON $TABLE_ENTITIES(updated_at DESC)") }
        runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_ent_norm ON $TABLE_ENTITIES(normalized_key)") }
        runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_rel_source_uri ON $TABLE_RELATIONS(source_uri)") }
        runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_kg_rel_active ON $TABLE_RELATIONS(invalid_at)") }
    }

    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, spec: String) {
        var exists = false
        runCatching {
            db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1).equals(column, ignoreCase = true)) {
                        exists = true
                        break
                    }
                }
            }
            if (!exists) {
                db.execSQL("ALTER TABLE $table ADD COLUMN $column $spec")
            }
        }
    }
}
