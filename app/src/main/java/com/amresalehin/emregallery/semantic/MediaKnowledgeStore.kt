package com.amresalehin.emregallery.semantic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap

data class KnowledgeSearchHit(
    val mediaUri: String,
    val similarity: Float
)

data class KnowledgeChunkHit(
    val mediaUri: String,
    val chunkIndex: Int,
    val chunkText: String,
    val similarity: Float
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
 * chunked L2-normalized `search_doc` embeddings (`media_knowledge_chunks`) keyed by
 * `(media_uri, model_id, field_type, chunk_index)` for natural-language semantic search.
 */
class MediaKnowledgeStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    private data class CachedChunkVector(
        val chunkIndex: Int,
        val embedding: QuantizedVector
    )

    private class ChunkCache(
        val modelId: String,
        val chunksByUri: ConcurrentHashMap<String, List<CachedChunkVector>>
    )

    @Volatile
    private var chunkCache: ChunkCache? = null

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
        createV3ChunksTable(db, TABLE_CHUNKS)
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model_field ON $TABLE_CHUNKS(model_id, field_type)")
        createFailedTable(db)
    }

    private fun createFailedTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_FAILED (
                media_uri TEXT NOT NULL,
                model_id TEXT NOT NULL,
                content_hash TEXT NOT NULL DEFAULT '',
                error_reason TEXT NOT NULL DEFAULT '',
                failed_at_millis INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_failed_model ON $TABLE_FAILED(model_id)")
    }

    private fun createV3ChunksTable(db: SQLiteDatabase, tableName: String) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $tableName (
                media_uri TEXT NOT NULL,
                chunk_index INTEGER NOT NULL,
                chunk_text TEXT NOT NULL,
                dim INTEGER NOT NULL,
                embedding BLOB NOT NULL,
                model_id TEXT NOT NULL,
                field_type TEXT NOT NULL DEFAULT 'search_doc',
                PRIMARY KEY (media_uri, model_id, field_type, chunk_index)
            )
            """.trimIndent()
        )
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
        if (oldVersion < 3) {
            db.beginTransaction()
            try {
                createV3ChunksTable(db, "${TABLE_CHUNKS}_v3")
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO ${TABLE_CHUNKS}_v3 (media_uri, chunk_index, chunk_text, dim, embedding, model_id, field_type)
                    SELECT media_uri, chunk_index, chunk_text, dim, embedding, model_id, '$FIELD_TYPE_SEARCH_DOC' FROM $TABLE_CHUNKS
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE $TABLE_CHUNKS")
                db.execSQL("ALTER TABLE ${TABLE_CHUNKS}_v3 RENAME TO $TABLE_CHUNKS")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model_field ON $TABLE_CHUNKS(model_id, field_type)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (oldVersion < 4) {
            createFailedTable(db)
        }
    }

    @Synchronized
    fun recordFailure(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        contentHash: String = "",
        reason: String = ""
    ) {
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("model_id", modelId)
            put("content_hash", contentHash)
            put("error_reason", reason.take(240))
            put("failed_at_millis", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(TABLE_FAILED, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getFailedHashes(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> {
        val map = HashMap<String, String>()
        readableDatabase.rawQuery(
            "SELECT media_uri, content_hash FROM $TABLE_FAILED WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                map[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return map
    }

    @Synchronized
    fun clearFailuresForModel(modelId: String) {
        writableDatabase.delete(TABLE_FAILED, "model_id = ?", arrayOf(modelId))
    }

    fun getIndexedHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        readableDatabase.rawQuery(
            "SELECT content_hash FROM $TABLE_DOCS WHERE media_uri = ? AND model_id = ? LIMIT 1",
            arrayOf(mediaUri, modelId)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    fun getFailedHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        readableDatabase.rawQuery(
            "SELECT content_hash FROM $TABLE_FAILED WHERE media_uri = ? AND model_id = ? LIMIT 1",
            arrayOf(mediaUri, modelId)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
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

    @Synchronized
    fun saveDocumentWithEmbeddings(
        doc: MediaKnowledgeDocument,
        chunkEmbeddings: List<FloatArray>,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ) {
        require(doc.chunks.size == chunkEmbeddings.size) {
            "Chunk text count (${doc.chunks.size}) must match embedding count (${chunkEmbeddings.size})"
        }
        val normChunks = ArrayList<FloatArray>(doc.chunks.size)
        for (i in doc.chunks.indices) {
            val raw = chunkEmbeddings[i]
            if (raw.isEmpty() || raw.any { !it.isFinite() }) {
                recordFailure(doc.mediaUri, modelId, doc.contentHash, "Invalid non-finite or empty chunk embedding")
                return
            }
            val norm = SemanticVectorMath.l2Normalize(raw)
            if (norm.all { it == 0f }) {
                recordFailure(doc.mediaUri, modelId, doc.contentHash, "Zero-norm chunk embedding")
                return
            }
            normChunks.add(norm)
        }
        val cachedVectors = ArrayList<CachedChunkVector>(doc.chunks.size)

        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_CHUNKS, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            db.delete(TABLE_FAILED, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            val docValues = ContentValues().apply {
                put("media_uri", doc.mediaUri)
                put("content_hash", doc.contentHash)
                put("full_text", doc.fullText)
                put("model_id", modelId)
                put("indexed_at_millis", System.currentTimeMillis())
            }
            db.insertWithOnConflict(TABLE_DOCS, null, docValues, SQLiteDatabase.CONFLICT_REPLACE)

            for (i in doc.chunks.indices) {
                val norm = normChunks[i]
                cachedVectors.add(CachedChunkVector(chunkIndex = i, embedding = SemanticVectorMath.quantizeInt8(norm)))
                val chunkValues = ContentValues().apply {
                    put("media_uri", doc.mediaUri)
                    put("chunk_index", i)
                    put("chunk_text", doc.chunks[i])
                    put("dim", norm.size)
                    put("embedding", SemanticVectorMath.toByteArray(norm))
                    put("model_id", modelId)
                    put("field_type", FIELD_TYPE_SEARCH_DOC)
                }
                db.insertWithOnConflict(TABLE_CHUNKS, null, chunkValues, SQLiteDatabase.CONFLICT_REPLACE)
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // Incrementally update cache if already loaded for this model
        val currentCache = chunkCache
        if (currentCache != null && currentCache.modelId == modelId) {
            currentCache.chunksByUri[doc.mediaUri] = cachedVectors
        }
        MediaKnowledgeEvents.notifyUpdated(doc.mediaUri)
    }

    private fun loadAllChunkVectors(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, List<CachedChunkVector>> {
        val existing = chunkCache
        if (existing != null && existing.modelId == modelId) {
            return existing.chunksByUri
        }
        synchronized(this) {
            val current = chunkCache
            if (current != null && current.modelId == modelId) {
                return current.chunksByUri
            }
            val grouped = HashMap<String, MutableList<CachedChunkVector>>()
            readableDatabase.rawQuery(
                "SELECT media_uri, chunk_index, dim, embedding FROM $TABLE_CHUNKS WHERE model_id = ? AND field_type = ?",
                arrayOf(modelId, FIELD_TYPE_SEARCH_DOC)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val chunkIdx = cursor.getInt(1)
                    val dim = cursor.getInt(2)
                    val blob = cursor.getBlob(3)
                    val vec = SemanticVectorMath.fromByteArray(blob, dim)
                    if (vec != null) {
                        grouped.getOrPut(uri) { ArrayList(2) }
                            .add(CachedChunkVector(chunkIdx, SemanticVectorMath.quantizeInt8(vec)))
                    }
                }
            }
            val map = ConcurrentHashMap<String, List<CachedChunkVector>>(grouped.size)
            for ((uri, list) in grouped) {
                map[uri] = list
            }
            chunkCache = ChunkCache(modelId = modelId, chunksByUri = map)
            return map
        }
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
        if (queryEmbedding.isEmpty()) return emptyList()
        val chunksByUri = loadAllChunkVectors(modelId)
        if (chunksByUri.isEmpty()) return emptyList()

        val qNorm = SemanticVectorMath.l2Normalize(queryEmbedding)
        if (qNorm.all { it == 0f }) return emptyList()
        val qQuant = SemanticVectorMath.quantizeInt8(qNorm)
        data class RawHit(val uri: String, val chunkIndex: Int, val similarity: Float)
        val uncapped = limit <= 0 || limit == Int.MAX_VALUE
        val topHits = ArrayList<RawHit>(if (uncapped) 128 else minOf(limit + 1, 256))
        var minTopSim = minSimilarity

        for ((uri, chunks) in chunksByUri) {
            if (candidateUris != null && uri !in candidateUris) continue
            var bestSim = Float.NEGATIVE_INFINITY
            var bestIdx = -1
            for (chunk in chunks) {
                if (chunk.embedding.dim != qQuant.dim) continue
                val sim = SemanticVectorMath.dotProductQuantized(qQuant, chunk.embedding)
                if (sim >= minTopSim && sim > bestSim) {
                    bestSim = sim
                    bestIdx = chunk.chunkIndex
                }
            }
            if (bestIdx >= 0) {
                if (uncapped) {
                    topHits.add(RawHit(uri = uri, chunkIndex = bestIdx, similarity = bestSim))
                } else {
                    var pos = topHits.size
                    while (pos > 0 && topHits[pos - 1].similarity < bestSim) {
                        pos--
                    }
                    if (pos < limit) {
                        topHits.add(pos, RawHit(uri = uri, chunkIndex = bestIdx, similarity = bestSim))
                        if (topHits.size > limit) {
                            topHits.removeAt(topHits.lastIndex)
                        }
                        if (topHits.size == limit) {
                            minTopSim = maxOf(minSimilarity, topHits.last().similarity)
                        }
                    }
                }
            }
        }
        if (uncapped) {
            topHits.sortByDescending { it.similarity }
        }
        if (topHits.isEmpty()) return emptyList()
        return topHits.map { hit ->
            KnowledgeSearchHit(
                mediaUri = hit.uri,
                similarity = hit.similarity
            )
        }
    }

    /**
     * Passage-level semantic chunk retrieval for RAG Q&A.
     *
     * Unlike [searchSimilar] (which collapses each document to a single hit and discards chunk text),
     * this returns up to [maxChunksPerUri] highest-scoring passages per document hydrated with their
     * exact stored `chunk_text`, so long PDFs and multi-section notes can be cited by passage.
     */
    fun searchSimilarChunks(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.KNOWLEDGE_MIN_SIMILARITY,
        limit: Int = 12,
        maxChunksPerUri: Int = 3,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): List<KnowledgeChunkHit> {
        if (queryEmbedding.isEmpty() || limit <= 0) return emptyList()
        val chunksByUri = loadAllChunkVectors(modelId)
        if (chunksByUri.isEmpty()) return emptyList()

        val qNorm = SemanticVectorMath.l2Normalize(queryEmbedding)
        if (qNorm.all { it == 0f }) return emptyList()
        val qQuant = SemanticVectorMath.quantizeInt8(qNorm)

        data class ScoredChunk(val uri: String, val chunkIndex: Int, val similarity: Float)
        val perUriLimit = maxChunksPerUri.coerceAtLeast(1)
        val scored = ArrayList<ScoredChunk>(limit * 2)

        for ((uri, chunks) in chunksByUri) {
            if (candidateUris != null && uri !in candidateUris) continue
            val docHits = ArrayList<ScoredChunk>(chunks.size)
            for (chunk in chunks) {
                if (chunk.embedding.dim != qQuant.dim) continue
                val sim = SemanticVectorMath.dotProductQuantized(qQuant, chunk.embedding)
                if (sim >= minSimilarity) {
                    docHits.add(ScoredChunk(uri = uri, chunkIndex = chunk.chunkIndex, similarity = sim))
                }
            }
            if (docHits.isNotEmpty()) {
                docHits.sortByDescending { it.similarity }
                scored.addAll(docHits.take(perUriLimit))
            }
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortByDescending { it.similarity }
        val top = scored.take(limit)

        val result = ArrayList<KnowledgeChunkHit>(top.size)
        for (item in top) {
            val text = getChunkText(item.uri, item.chunkIndex, modelId) ?: continue
            if (text.isNotBlank()) {
                result.add(
                    KnowledgeChunkHit(
                        mediaUri = item.uri,
                        chunkIndex = item.chunkIndex,
                        chunkText = text,
                        similarity = item.similarity
                    )
                )
            }
        }
        return result
    }

    fun getChunkText(
        mediaUri: String,
        chunkIndex: Int,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        readableDatabase.rawQuery(
            "SELECT chunk_text FROM $TABLE_CHUNKS WHERE media_uri = ? AND model_id = ? AND field_type = ? AND chunk_index = ? LIMIT 1",
            arrayOf(mediaUri, modelId, FIELD_TYPE_SEARCH_DOC, chunkIndex.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }

    @Synchronized
    fun trimCache() {
        chunkCache = null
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
                    db.delete(TABLE_FAILED, "model_id = ? AND media_uri IN ($placeholders)", args)
                } else {
                    val args = chunk.toTypedArray()
                    db.delete(TABLE_CHUNKS, "media_uri IN ($placeholders)", args)
                    db.delete(TABLE_DOCS, "media_uri IN ($placeholders)", args)
                    db.delete(TABLE_FAILED, "media_uri IN ($placeholders)", args)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val currentCache = chunkCache
        if (currentCache != null && (modelId == null || currentCache.modelId == modelId)) {
            distinct.forEach { currentCache.chunksByUri.remove(it) }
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
            db.delete(TABLE_FAILED, "model_id = ?", arrayOf(modelId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (chunkCache?.modelId == modelId) {
            chunkCache = null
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
            db.delete(TABLE_FAILED, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        chunkCache = null
        MediaKnowledgeEvents.notifyUpdated()
    }

    companion object {
        private const val DB_NAME = "emre_media_knowledge.db"
        private const val DB_VERSION = 4
        private const val TABLE_DOCS = "media_knowledge_docs"
        private const val TABLE_CHUNKS = "media_knowledge_chunks"
        private const val TABLE_FAILED = "media_knowledge_failed"
        private const val FIELD_TYPE_SEARCH_DOC = "search_doc"

        @Volatile
        private var sharedInstance: MediaKnowledgeStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun trimCacheIfInitialized() {
            sharedInstance?.trimCache()
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                sharedInstance?.let {
                    runCatching { it.trimCache() }
                    runCatching { it.close() }
                }
                sharedInstance = null
                sharedAppContext = null
            }
        }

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
