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
 * chunked L2-normalized embeddings (`media_knowledge_chunks`) keyed by
 * `(media_uri, model_id, field_type, chunk_index)` so:
 * - `SEARCH_DOC` powers full-document natural-language search & Q&A,
 * - `CAPTION` isolates clean AI title/description/tags/meaningful folder embeddings,
 * - `OCR` isolates pure extracted text embeddings without metadata boilerplate.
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

    private class ChannelVectorCache(
        val modelId: String,
        val channels: ConcurrentHashMap<KnowledgeFieldType, ConcurrentHashMap<String, QuantizedVector>>
    )

    @Volatile
    private var chunkCache: ChunkCache? = null

    @Volatile
    private var channelCache: ChannelVectorCache? = null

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
                    SELECT media_uri, chunk_index, chunk_text, dim, embedding, model_id, '${KnowledgeFieldType.SEARCH_DOC.id}' FROM $TABLE_CHUNKS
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

    fun getDocumentText(mediaUri: String, modelId: String? = null): String? {
        val sql = if (modelId != null) {
            "SELECT full_text FROM $TABLE_DOCS WHERE media_uri = ? AND model_id = ? LIMIT 1"
        } else {
            "SELECT full_text FROM $TABLE_DOCS WHERE media_uri = ? ORDER BY indexed_at_millis DESC LIMIT 1"
        }
        val args = if (modelId != null) arrayOf(mediaUri, modelId) else arrayOf(mediaUri)
        readableDatabase.rawQuery(sql, args).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    fun getDocumentTexts(mediaUris: Collection<String>, modelId: String? = null): Map<String, String> {
        val distinct = mediaUris.distinct()
        if (distinct.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>(distinct.size)
        distinct.chunked(900).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val sql = if (modelId != null) {
                "SELECT media_uri, full_text FROM $TABLE_DOCS WHERE model_id = ? AND media_uri IN ($placeholders)"
            } else {
                "SELECT media_uri, full_text FROM $TABLE_DOCS WHERE media_uri IN ($placeholders) ORDER BY indexed_at_millis ASC"
            }
            val args = if (modelId != null) arrayOf(modelId) + chunk.toTypedArray() else chunk.toTypedArray()
            readableDatabase.rawQuery(sql, args).use { cursor ->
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
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        captionEmbedding: FloatArray? = null,
        ocrEmbeddings: List<FloatArray> = emptyList()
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
        val normCaption = captionEmbedding
            ?.takeIf { doc.captionText.isNotBlank() && it.isNotEmpty() && it.all { v -> v.isFinite() } }
            ?.let { SemanticVectorMath.l2Normalize(it) }
            ?.takeUnless { it.all { v -> v == 0f } }
        val normOcrList = if (ocrEmbeddings.isNotEmpty() && doc.ocrChunks.isNotEmpty()) {
            val count = minOf(ocrEmbeddings.size, doc.ocrChunks.size)
            (0 until count).mapNotNull { i ->
                val raw = ocrEmbeddings[i]
                if (raw.isEmpty() || raw.any { !it.isFinite() }) null
                else SemanticVectorMath.l2Normalize(raw).takeUnless { v -> v.all { it == 0f } }
            }
        } else {
            emptyList()
        }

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
                    put("field_type", KnowledgeFieldType.SEARCH_DOC.id)
                }
                db.insertWithOnConflict(TABLE_CHUNKS, null, chunkValues, SQLiteDatabase.CONFLICT_REPLACE)
            }

            if (normCaption != null) {
                val capValues = ContentValues().apply {
                    put("media_uri", doc.mediaUri)
                    put("chunk_index", 0)
                    put("chunk_text", doc.captionText)
                    put("dim", normCaption.size)
                    put("embedding", SemanticVectorMath.toByteArray(normCaption))
                    put("model_id", modelId)
                    put("field_type", KnowledgeFieldType.CAPTION.id)
                }
                db.insertWithOnConflict(TABLE_CHUNKS, null, capValues, SQLiteDatabase.CONFLICT_REPLACE)
            }

            for (i in normOcrList.indices) {
                val norm = normOcrList[i]
                val ocrValues = ContentValues().apply {
                    put("media_uri", doc.mediaUri)
                    put("chunk_index", i)
                    put("chunk_text", doc.ocrChunks[i])
                    put("dim", norm.size)
                    put("embedding", SemanticVectorMath.toByteArray(norm))
                    put("model_id", modelId)
                    put("field_type", KnowledgeFieldType.OCR.id)
                }
                db.insertWithOnConflict(TABLE_CHUNKS, null, ocrValues, SQLiteDatabase.CONFLICT_REPLACE)
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // Incrementally update caches if already loaded for this model
        val currentCache = chunkCache
        if (currentCache != null && currentCache.modelId == modelId) {
            currentCache.chunksByUri[doc.mediaUri] = cachedVectors
        }
        val currentChanCache = channelCache
        if (currentChanCache != null && currentChanCache.modelId == modelId) {
            val meanSearchDoc = meanPoolFloatArrays(normChunks)
            if (meanSearchDoc != null) {
                currentChanCache.channels[KnowledgeFieldType.SEARCH_DOC]?.put(
                    doc.mediaUri,
                    SemanticVectorMath.quantizeInt8(meanSearchDoc)
                )
            } else {
                currentChanCache.channels[KnowledgeFieldType.SEARCH_DOC]?.remove(doc.mediaUri)
            }
            if (normCaption != null) {
                currentChanCache.channels[KnowledgeFieldType.CAPTION]?.put(
                    doc.mediaUri,
                    SemanticVectorMath.quantizeInt8(normCaption)
                )
            } else {
                currentChanCache.channels[KnowledgeFieldType.CAPTION]?.remove(doc.mediaUri)
            }
            if (normOcrList.isNotEmpty()) {
                meanPoolFloatArrays(normOcrList)?.let { meanOcr ->
                    currentChanCache.channels[KnowledgeFieldType.OCR]?.put(
                        doc.mediaUri,
                        SemanticVectorMath.quantizeInt8(meanOcr)
                    )
                }
            } else {
                currentChanCache.channels[KnowledgeFieldType.OCR]?.remove(doc.mediaUri)
            }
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
                arrayOf(modelId, KnowledgeFieldType.SEARCH_DOC.id)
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
     * Returns one L2-normalized mean vector per media URI for the given [fieldType]
     * (`SEARCH_DOC`, `CAPTION`, or `OCR`), cached in memory per model.
     */
    fun getQuantizedChannelVectors(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        fieldType: KnowledgeFieldType = KnowledgeFieldType.SEARCH_DOC
    ): Map<String, QuantizedVector> {
        val existingHolder = channelCache
        if (existingHolder != null && existingHolder.modelId == modelId) {
            existingHolder.channels[fieldType]?.let { return it }
        }
        synchronized(this) {
            var holder = channelCache
            if (holder == null || holder.modelId != modelId) {
                holder = ChannelVectorCache(modelId = modelId, channels = ConcurrentHashMap())
                channelCache = holder
            }
            holder.channels[fieldType]?.let { return it }

            val grouped = HashMap<String, MutableList<FloatArray>>()
            readableDatabase.rawQuery(
                "SELECT media_uri, dim, embedding FROM $TABLE_CHUNKS WHERE model_id = ? AND field_type = ?",
                arrayOf(modelId, fieldType.id)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val dim = cursor.getInt(1)
                    val blob = cursor.getBlob(2)
                    val vec = SemanticVectorMath.fromByteArray(blob, dim)
                    if (vec != null) {
                        grouped.getOrPut(uri) { ArrayList(2) }.add(vec)
                    }
                }
            }
            val result = ConcurrentHashMap<String, QuantizedVector>(grouped.size)
            for ((uri, vecs) in grouped) {
                meanPoolFloatArrays(vecs)?.let { result[uri] = SemanticVectorMath.quantizeInt8(it) }
            }
            holder.channels[fieldType] = result
            return result
        }
    }

    fun getChannelVectors(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        fieldType: KnowledgeFieldType = KnowledgeFieldType.SEARCH_DOC
    ): Map<String, FloatArray> {
        val quantized = getQuantizedChannelVectors(modelId, fieldType)
        val out = HashMap<String, FloatArray>(quantized.size)
        for ((uri, qv) in quantized) {
            out[uri] = SemanticVectorMath.dequantizeInt8(qv)
        }
        return out
    }

    private fun meanPoolChunks(chunks: List<CachedChunkVector>): FloatArray? {
        if (chunks.isEmpty()) return null
        val dim = chunks.first().embedding.dim
        if (dim <= 0) return null
        val mean = FloatArray(dim)
        var count = 0
        for (c in chunks) {
            if (c.embedding.dim != dim) continue
            val deq = SemanticVectorMath.dequantizeInt8(c.embedding)
            for (k in 0 until dim) mean[k] += deq[k]
            count++
        }
        return if (count > 0) SemanticVectorMath.l2Normalize(mean) else null
    }

    private fun meanPoolFloatArrays(vecs: List<FloatArray>): FloatArray? {
        if (vecs.isEmpty()) return null
        if (vecs.size == 1) return vecs.first()
        val dim = vecs.first().size
        if (dim <= 0) return null
        val mean = FloatArray(dim)
        var count = 0
        for (v in vecs) {
            if (v.size != dim) continue
            for (k in 0 until dim) mean[k] += v[k]
            count++
        }
        return if (count > 0) SemanticVectorMath.l2Normalize(mean) else null
    }

    private fun loadChunkTexts(
        keys: List<Pair<String, Int>>,
        modelId: String
    ): Map<Pair<String, Int>, String> {
        if (keys.isEmpty()) return emptyMap()
        val result = HashMap<Pair<String, Int>, String>(keys.size)
        val uris = keys.map { it.first }.distinct()
        val wantedByUri = keys.groupBy({ it.first }, { it.second })
        uris.chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val args = arrayOf(modelId, KnowledgeFieldType.SEARCH_DOC.id) + chunk.toTypedArray()
            readableDatabase.rawQuery(
                "SELECT media_uri, chunk_index, chunk_text FROM $TABLE_CHUNKS WHERE model_id = ? AND field_type = ? AND media_uri IN ($placeholders)",
                args
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val idx = cursor.getInt(1)
                    if (wantedByUri[uri]?.contains(idx) == true) {
                        result[uri to idx] = cursor.getString(2)
                    }
                }
            }
        }
        return result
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
        val texts = loadChunkTexts(topHits.map { it.uri to it.chunkIndex }, modelId)
        return topHits.map { hit ->
            KnowledgeSearchHit(
                mediaUri = hit.uri,
                similarity = hit.similarity,
                matchedChunkText = texts[hit.uri to hit.chunkIndex].orEmpty()
            )
        }
    }

    /**
     * Computes true cosine-similarity semantic neighbors across indexed media items
     * using cached L2-normalized chunk embeddings.
     */
    fun findTopSemanticNeighbors(
        mediaUris: List<String>,
        minSimilarity: Float = 0.62f,
        maxNeighborsPerItem: Int = 3,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): List<Triple<String, String, Float>> {
        if (mediaUris.size < 2) return emptyList()
        val chunksByUri = loadAllChunkVectors(modelId)
        if (chunksByUri.size < 2) return emptyList()

        // Compute one L2-normalized mean document vector per requested URI for fast O(N*M) comparison
        val docVecs = ArrayList<Pair<String, FloatArray>>(mediaUris.size)
        for (uri in mediaUris) {
            val chunks = chunksByUri[uri] ?: continue
            meanPoolChunks(chunks)?.let { docVecs.add(uri to it) }
        }
        if (docVecs.size < 2) return emptyList()

        val seenPairs = HashSet<String>()
        val results = ArrayList<Triple<String, String, Float>>()
        for (i in 0 until docVecs.size) {
            val (u1, v1) = docVecs[i]
            val bestForItem = ArrayList<Pair<String, Float>>()
            for (j in 0 until docVecs.size) {
                if (i == j) continue
                val (u2, v2) = docVecs[j]
                if (v1.size != v2.size) continue
                val sim = SemanticVectorMath.dotProduct(v1, v2)
                if (sim >= minSimilarity) {
                    bestForItem.add(u2 to sim)
                }
            }
            bestForItem.sortByDescending { it.second }
            for ((u2, sim) in bestForItem.take(maxNeighborsPerItem)) {
                val pairKey = if (u1 < u2) "$u1||$u2" else "$u2||$u1"
                if (seenPairs.add(pairKey)) {
                    results.add(Triple(u1, u2, sim))
                }
            }
        }
        return results
    }

    @Synchronized
    fun trimCache() {
        chunkCache = null
        channelCache = null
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
        val currentChanCache = channelCache
        if (currentChanCache != null && (modelId == null || currentChanCache.modelId == modelId)) {
            distinct.forEach { uri ->
                currentChanCache.channels.values.forEach { it.remove(uri) }
            }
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
        if (channelCache?.modelId == modelId) {
            channelCache = null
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
        channelCache = null
        MediaKnowledgeEvents.notifyUpdated()
    }

    companion object {
        private const val DB_NAME = "emre_media_knowledge.db"
        private const val DB_VERSION = 4
        private const val TABLE_DOCS = "media_knowledge_docs"
        private const val TABLE_CHUNKS = "media_knowledge_chunks"
        private const val TABLE_FAILED = "media_knowledge_failed"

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
