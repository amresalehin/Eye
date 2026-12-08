package com.amresalehin.emregallery.semantic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class KnowledgeSearchHit(
    val mediaUri: String,
    val similarity: Float,
    val matchedChunkText: String
)

object MediaKnowledgeEvents {
    private val _updates = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val updates: SharedFlow<String> = _updates.asSharedFlow()

    fun notifyUpdated(uri: String = "") {
        _updates.tryEmit(uri)
    }
}

/**
 * Local WAL-mode SQLite Vector Knowledge Base over the full MediaStore.
 *
 * Each media item is stored as a synthesized document (`media_knowledge_docs`) plus
 * one or more chunked L2-normalized embeddings (`media_knowledge_chunks`) keyed by
 * `(media_uri, model_id)` so Fast (MiniLM 384-dim) and Accurate Multilingual (E5-Base 768-dim)
 * indexes coexist cleanly.
 */
class MediaKnowledgeStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    private data class CachedChunk(
        val mediaUri: String,
        val chunkText: String,
        val embedding: FloatArray
    )

    @Volatile
    private var cachedChunks: List<CachedChunk>? = null
    @Volatile
    private var cachedModelId: String? = null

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
            CREATE TABLE IF NOT EXISTS $TABLE_DOCS (
                media_uri TEXT NOT NULL,
                content_hash TEXT NOT NULL,
                full_text TEXT NOT NULL,
                model_id TEXT NOT NULL,
                indexed_at_millis INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CHUNKS (
                media_uri TEXT NOT NULL,
                chunk_index INTEGER NOT NULL,
                chunk_text TEXT NOT NULL,
                dim INTEGER NOT NULL,
                embedding BLOB NOT NULL,
                model_id TEXT NOT NULL,
                PRIMARY KEY (media_uri, model_id, chunk_index)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.beginTransaction()
            try {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ${TABLE_DOCS}_v2 (
                        media_uri TEXT NOT NULL,
                        content_hash TEXT NOT NULL,
                        full_text TEXT NOT NULL,
                        model_id TEXT NOT NULL,
                        indexed_at_millis INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY (media_uri, model_id)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO ${TABLE_DOCS}_v2 (media_uri, content_hash, full_text, model_id, indexed_at_millis)
                    SELECT media_uri, content_hash, full_text, model_id, indexed_at_millis FROM $TABLE_DOCS
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE $TABLE_DOCS")
                db.execSQL("ALTER TABLE ${TABLE_DOCS}_v2 RENAME TO $TABLE_DOCS")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ${TABLE_CHUNKS}_v2 (
                        media_uri TEXT NOT NULL,
                        chunk_index INTEGER NOT NULL,
                        chunk_text TEXT NOT NULL,
                        dim INTEGER NOT NULL,
                        embedding BLOB NOT NULL,
                        model_id TEXT NOT NULL,
                        PRIMARY KEY (media_uri, model_id, chunk_index)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO ${TABLE_CHUNKS}_v2 (media_uri, chunk_index, chunk_text, dim, embedding, model_id)
                    SELECT media_uri, chunk_index, chunk_text, dim, embedding, model_id FROM $TABLE_CHUNKS
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE $TABLE_CHUNKS")
                db.execSQL("ALTER TABLE ${TABLE_CHUNKS}_v2 RENAME TO $TABLE_CHUNKS")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun getIndexedHashes(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> {
        val map = HashMap<String, String>()
        readableDatabase.rawQuery(
            "SELECT media_uri, content_hash FROM $TABLE_DOCS WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                map[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return map
    }

    fun getIndexedCount(
        uris: Collection<String>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Int {
        if (uris.isEmpty()) return 0
        val indexed = getIndexedHashes(modelId).keys
        return uris.count { it in indexed }
    }

    fun getDocumentText(mediaUri: String): String? {
        readableDatabase.rawQuery(
            "SELECT full_text FROM $TABLE_DOCS WHERE media_uri = ? ORDER BY indexed_at_millis DESC LIMIT 1",
            arrayOf(mediaUri)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    fun getDocumentTexts(mediaUris: Collection<String>): Map<String, String> {
        val distinct = mediaUris.distinct()
        if (distinct.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>(distinct.size)
        distinct.chunked(900).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery(
                "SELECT media_uri, full_text FROM $TABLE_DOCS WHERE media_uri IN ($placeholders) ORDER BY indexed_at_millis ASC",
                chunk.toTypedArray()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result[cursor.getString(0)] = cursor.getString(1)
                }
            }
        }
        return result
    }

    @Synchronized
    fun saveDocumentWithEmbeddings(
        doc: MediaKnowledgeDocument,
        chunkEmbeddings: List<FloatArray>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ) {
        require(doc.chunks.size == chunkEmbeddings.size) {
            "Chunk text count (${doc.chunks.size}) must match embedding count (${chunkEmbeddings.size})"
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_CHUNKS, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            val docValues = ContentValues().apply {
                put("media_uri", doc.mediaUri)
                put("content_hash", doc.contentHash)
                put("full_text", doc.fullText)
                put("model_id", modelId)
                put("indexed_at_millis", System.currentTimeMillis())
            }
            db.insertWithOnConflict(TABLE_DOCS, null, docValues, SQLiteDatabase.CONFLICT_REPLACE)

            for (i in doc.chunks.indices) {
                val norm = SemanticVectorMath.l2Normalize(chunkEmbeddings[i])
                val chunkValues = ContentValues().apply {
                    put("media_uri", doc.mediaUri)
                    put("chunk_index", i)
                    put("chunk_text", doc.chunks[i])
                    put("dim", norm.size)
                    put("embedding", SemanticVectorMath.toByteArray(norm))
                    put("model_id", modelId)
                }
                db.insertWithOnConflict(TABLE_CHUNKS, null, chunkValues, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (cachedModelId == modelId) {
            cachedChunks = null
        }
        MediaKnowledgeEvents.notifyUpdated(doc.mediaUri)
    }

    private fun loadAllChunks(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): List<CachedChunk> {
        if (cachedModelId == modelId) {
            cachedChunks?.let { return it }
        }
        val list = ArrayList<CachedChunk>()
        readableDatabase.rawQuery(
            "SELECT media_uri, chunk_text, dim, embedding FROM $TABLE_CHUNKS WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val chunkText = cursor.getString(1)
                val dim = cursor.getInt(2)
                val blob = cursor.getBlob(3)
                val vec = SemanticVectorMath.fromByteArray(blob, dim)
                if (vec != null) {
                    list.add(CachedChunk(uri, chunkText, vec))
                }
            }
        }
        cachedModelId = modelId
        cachedChunks = list
        return list
    }

    /**
     * Searches across all indexed media chunks in the full MediaStore and returns
     * the highest-scoring hit per media item.
     */
    fun searchSimilar(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.KNOWLEDGE_MIN_SIMILARITY,
        limit: Int = SemanticSearchConstants.DEFAULT_MAX_RESULTS,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): List<KnowledgeSearchHit> {
        val chunks = loadAllChunks(modelId)
        if (chunks.isEmpty()) return emptyList()

        val qNorm = SemanticVectorMath.l2Normalize(queryEmbedding)
        val bestByUri = HashMap<String, KnowledgeSearchHit>()
        for (chunk in chunks) {
            if (candidateUris != null && chunk.mediaUri !in candidateUris) continue
            if (chunk.embedding.size != qNorm.size) continue
            val sim = SemanticVectorMath.dotProduct(qNorm, chunk.embedding)
            if (sim >= minSimilarity) {
                val prev = bestByUri[chunk.mediaUri]
                if (prev == null || sim > prev.similarity) {
                    bestByUri[chunk.mediaUri] = KnowledgeSearchHit(
                        mediaUri = chunk.mediaUri,
                        similarity = sim,
                        matchedChunkText = chunk.chunkText
                    )
                }
            }
        }
        val sorted = bestByUri.values.sortedByDescending { it.similarity }
        return if (sorted.size > limit) sorted.subList(0, limit) else sorted
    }

    @Synchronized
    fun deleteBatch(uris: Collection<String>, modelId: String? = null) {
        val distinct = uris.distinct()
        if (distinct.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            distinct.chunked(900).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                if (modelId != null) {
                    val args = arrayOf(modelId) + chunk.toTypedArray()
                    db.delete(TABLE_CHUNKS, "model_id = ? AND media_uri IN ($placeholders)", args)
                    db.delete(TABLE_DOCS, "model_id = ? AND media_uri IN ($placeholders)", args)
                } else {
                    val args = chunk.toTypedArray()
                    db.delete(TABLE_CHUNKS, "media_uri IN ($placeholders)", args)
                    db.delete(TABLE_DOCS, "media_uri IN ($placeholders)", args)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (modelId == null || cachedModelId == modelId) {
            cachedChunks = null
        }
        MediaKnowledgeEvents.notifyUpdated()
    }

    @Synchronized
    fun clearForModel(modelId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_CHUNKS, "model_id = ?", arrayOf(modelId))
            db.delete(TABLE_DOCS, "model_id = ?", arrayOf(modelId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (cachedModelId == modelId) {
            cachedChunks = null
        }
        MediaKnowledgeEvents.notifyUpdated()
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_CHUNKS, null, null)
            db.delete(TABLE_DOCS, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cachedChunks = null
        cachedModelId = null
        MediaKnowledgeEvents.notifyUpdated()
    }

    companion object {
        private const val DB_NAME = "emre_media_knowledge.db"
        private const val DB_VERSION = 2
        private const val TABLE_DOCS = "media_knowledge_docs"
        private const val TABLE_CHUNKS = "media_knowledge_chunks"

        @Volatile
        private var sharedInstance: MediaKnowledgeStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): MediaKnowledgeStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    MediaKnowledgeStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}
