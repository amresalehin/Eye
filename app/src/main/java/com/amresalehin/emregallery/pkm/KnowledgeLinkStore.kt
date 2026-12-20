package com.amresalehin.emregallery.pkm

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

enum class KnowledgeLinkType(val wire: String) {
    WIKILINK("wikilink"),
    MEDIA_EMBED("media_embed"),
    FILE_LINK("file_link"),
    WEB_CLIP("web_clip"),
    TAG("tag");

    companion object {
        fun fromWire(value: String?): KnowledgeLinkType {
            return entries.firstOrNull { it.wire == value } ?: WIKILINK
        }
    }
}

data class KnowledgeLinkEdge(
    val sourceUri: String,
    val targetUri: String,
    val targetLabel: String,
    val linkType: KnowledgeLinkType,
    val updatedAt: Long
)

data class ParsedLink(
    val targetUri: String,
    val targetLabel: String,
    val linkType: KnowledgeLinkType
)

object KnowledgeLinkEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.update { it + 1L }
    }
}

/**
 * Extracts explicit bidirectional references (`[[wikilinks]]`, `media://`, `file://`,
 * `content://`, `web://`, and inline `#tags`) from Markdown notes and media captions.
 */
object WikilinkParser {

    private val WIKILINK_REGEX = Regex("\\[\\[([^\\[\\]|#]+?)(?:#[^\\[\\]|]+)?(?:\\|([^\\[\\]]+))?]]")
    private val TYPED_URI_REGEX = Regex("(?<![\\w/])((?:content|media|file|note|web)://[^\\s)\"'<>\\]]+)")
    private val INLINE_TAG_REGEX = Regex("(?<=^|[\\s(])#([\\p{L}\\p{N}_/-]{2,48})(?=$|[\\s),.;:!?])")

    fun parseLinks(text: String): List<ParsedLink> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        val results = ArrayList<ParsedLink>()

        for (match in WIKILINK_REGEX.findAll(text)) {
            val rawTarget = match.groupValues[1].trim()
            if (rawTarget.isEmpty()) continue
            val alias = match.groupValues[2].trim().ifEmpty { rawTarget }
            val normalizedTarget = "wikilink://${rawTarget.lowercase(Locale.ROOT)}"
            if (seen.add("w|$normalizedTarget")) {
                results.add(
                    ParsedLink(
                        targetUri = normalizedTarget,
                        targetLabel = alias,
                        linkType = KnowledgeLinkType.WIKILINK
                    )
                )
            }
        }

        for (match in TYPED_URI_REGEX.findAll(text)) {
            val rawUri = match.groupValues[1].trim().trimEnd('.', ',', ';', ')')
            if (rawUri.isEmpty()) continue
            val type = when {
                rawUri.startsWith("content://", ignoreCase = true) ||
                    rawUri.startsWith("media://", ignoreCase = true) -> KnowledgeLinkType.MEDIA_EMBED
                rawUri.startsWith("web://", ignoreCase = true) -> KnowledgeLinkType.WEB_CLIP
                else -> KnowledgeLinkType.FILE_LINK
            }
            val canonical = if (rawUri.startsWith("media://", ignoreCase = true)) {
                rawUri.removePrefix("media://")
            } else {
                rawUri
            }
            if (seen.add("u|$canonical")) {
                results.add(
                    ParsedLink(
                        targetUri = canonical,
                        targetLabel = KnowledgeUri.displayLabel(canonical),
                        linkType = type
                    )
                )
            }
        }

        for (match in INLINE_TAG_REGEX.findAll(text)) {
            val tag = match.groupValues[1].trim().lowercase(Locale.ROOT)
            if (tag.isEmpty()) continue
            val target = "tag://$tag"
            if (seen.add("t|$target")) {
                results.add(
                    ParsedLink(
                        targetUri = target,
                        targetLabel = "#$tag",
                        linkType = KnowledgeLinkType.TAG
                    )
                )
            }
        }

        return results
    }
}

/**
 * Local-first SQLite WAL store for explicit bidirectional links and backlinks across
 * photos, videos, Markdown vault notes, local files, and clipped web pages.
 */
class KnowledgeLinkStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching { db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_LINKS (
                source_uri TEXT NOT NULL,
                target_uri TEXT NOT NULL,
                target_label TEXT NOT NULL,
                link_type TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (source_uri, target_uri, link_type)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_klinks_target ON $TABLE_LINKS(target_uri)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_klinks_source ON $TABLE_LINKS(source_uri)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun syncLinksFromText(sourceUri: String, text: String, extraLinks: List<ParsedLink> = emptyList()) {
        if (sourceUri.isBlank()) return
        val parsed = buildList {
            addAll(WikilinkParser.parseLinks(text))
            addAll(extraLinks)
        }.distinctBy { "${it.linkType.wire}|${it.targetUri}" }
            .filter { it.targetUri != sourceUri }

        val now = System.currentTimeMillis()
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.delete(TABLE_LINKS, "source_uri = ?", arrayOf(sourceUri))
                for (link in parsed) {
                    val values = ContentValues().apply {
                        put("source_uri", sourceUri)
                        put("target_uri", link.targetUri)
                        put("target_label", link.targetLabel)
                        put("link_type", link.linkType.wire)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict(TABLE_LINKS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        KnowledgeLinkEvents.notifyChanged()
    }

    fun addLink(
        sourceUri: String,
        targetUri: String,
        targetLabel: String = KnowledgeUri.displayLabel(targetUri),
        linkType: KnowledgeLinkType = KnowledgeLinkType.WIKILINK
    ) {
        if (sourceUri.isBlank() || targetUri.isBlank() || sourceUri == targetUri) return
        runCatching {
            val values = ContentValues().apply {
                put("source_uri", sourceUri)
                put("target_uri", targetUri)
                put("target_label", targetLabel)
                put("link_type", linkType.wire)
                put("updated_at", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict(TABLE_LINKS, null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
        KnowledgeLinkEvents.notifyChanged()
    }

    fun getOutgoingLinks(sourceUri: String, excludeTags: Boolean = false): List<KnowledgeLinkEdge> {
        if (sourceUri.isBlank()) return emptyList()
        val sql = if (excludeTags) {
            "SELECT source_uri, target_uri, target_label, link_type, updated_at FROM $TABLE_LINKS WHERE source_uri = ? AND link_type != ? ORDER BY updated_at DESC"
        } else {
            "SELECT source_uri, target_uri, target_label, link_type, updated_at FROM $TABLE_LINKS WHERE source_uri = ? ORDER BY updated_at DESC"
        }
        val args = if (excludeTags) arrayOf(sourceUri, KnowledgeLinkType.TAG.wire) else arrayOf(sourceUri)
        return queryEdges(sql, args)
    }

    fun getBacklinks(targetUri: String): List<KnowledgeLinkEdge> {
        if (targetUri.isBlank()) return emptyList()
        val sql = "SELECT source_uri, target_uri, target_label, link_type, updated_at FROM $TABLE_LINKS WHERE target_uri = ? ORDER BY updated_at DESC"
        return queryEdges(sql, arrayOf(targetUri))
    }

    fun deleteSource(sourceUri: String) {
        if (sourceUri.isBlank()) return
        runCatching {
            writableDatabase.delete(TABLE_LINKS, "source_uri = ? OR target_uri = ?", arrayOf(sourceUri, sourceUri))
        }
        KnowledgeLinkEvents.notifyChanged()
    }

    private fun queryEdges(sql: String, args: Array<String>): List<KnowledgeLinkEdge> {
        return runCatching {
            val out = ArrayList<KnowledgeLinkEdge>()
            readableDatabase.rawQuery(sql, args).use { cursor ->
                while (cursor.moveToNext()) {
                    out.add(
                        KnowledgeLinkEdge(
                            sourceUri = cursor.getString(0) ?: continue,
                            targetUri = cursor.getString(1) ?: continue,
                            targetLabel = cursor.getString(2) ?: "",
                            linkType = KnowledgeLinkType.fromWire(cursor.getString(3)),
                            updatedAt = cursor.getLong(4)
                        )
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    companion object {
        const val DB_NAME = "emre_knowledge_links.db"
        private const val DB_VERSION = 1
        private const val TABLE_LINKS = "knowledge_links"

        @Volatile
        private var instance: KnowledgeLinkStore? = null

        fun getInstance(context: Context): KnowledgeLinkStore {
            return instance ?: synchronized(this) {
                instance ?: KnowledgeLinkStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }
    }
}
