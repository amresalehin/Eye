package com.amresalehin.emregallery.intelligence.semantic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emregallery.intelligence.research.EmreKhojContentChunker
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

data class IndexedKnowledgeDoc(
    val mediaUri: String,
    val title: String,
    val chunkCount: Int,
    val indexedAtMillis: Long,
    val fileFingerprint: String = ""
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

    private data class IvfPosting(
        val uri: String,
        val chunkIndex: Int,
        val embedding: QuantizedVector
    )

    private class IvfIndex(
        val centroids: Array<QuantizedVector>,
        val buckets: Array<MutableList<IvfPosting>>,
        val totalChunks: Int
    )

    private class ChunkCache(
        val modelId: String,
        val chunksByUri: ConcurrentHashMap<String, List<CachedChunkVector>>,
        @Volatile var ivfIndex: IvfIndex? = null,
        @Volatile var ivfDirty: Boolean = false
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
                file_fingerprint TEXT NOT NULL DEFAULT '',
                doc_title TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        createV3ChunksTable(db, TABLE_CHUNKS)
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model ON $TABLE_CHUNKS(model_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kb_chunks_model_field ON $TABLE_CHUNKS(model_id, field_type)")
        createFailedTable(db)
        createFtsTable(db)
    }

    private fun createFtsTable(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                    media_uri,
                    model_id,
                    chunk_index,
                    doc_title,
                    chunk_text,
                    notindexed=media_uri,
                    notindexed=model_id,
                    notindexed=chunk_index
                )
                """.trimIndent()
            )
        }.onFailure {
            runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                        media_uri,
                        model_id,
                        chunk_index,
                        doc_title,
                        chunk_text
                    )
                    """.trimIndent()
                )
            }
        }
    }

    private fun hasFtsTable(db: SQLiteDatabase): Boolean = runCatching {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
            arrayOf(TABLE_FTS)
        ).use { it.moveToFirst() }
    }.getOrDefault(false)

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
        if (oldVersion < 5) {
            runCatching {
                db.execSQL("ALTER TABLE $TABLE_DOCS ADD COLUMN file_fingerprint TEXT NOT NULL DEFAULT ''")
            }
            runCatching {
                db.execSQL("ALTER TABLE $TABLE_DOCS ADD COLUMN doc_title TEXT NOT NULL DEFAULT ''")
            }
            createFtsTable(db)
            if (hasFtsTable(db)) {
                runCatching {
                    db.execSQL("DELETE FROM $TABLE_FTS")
                    db.execSQL(
                        """
                        INSERT INTO $TABLE_FTS (media_uri, model_id, chunk_index, doc_title, chunk_text)
                        SELECT c.media_uri, c.model_id, c.chunk_index, COALESCE(d.doc_title, ''), c.chunk_text
                        FROM $TABLE_CHUNKS c
                        LEFT JOIN $TABLE_DOCS d ON d.media_uri = c.media_uri AND d.model_id = c.model_id
                        WHERE c.field_type = '$FIELD_TYPE_SEARCH_DOC'
                        """.trimIndent()
                    )
                }
            }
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
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        fileFingerprint: String = "",
        docTitle: String = doc.title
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
            val ftsAvailable = hasFtsTable(db)
            val resolvedTitle = docTitle.ifBlank { doc.title }
            db.delete(TABLE_CHUNKS, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            db.delete(TABLE_FAILED, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            if (ftsAvailable) {
                db.delete(TABLE_FTS, "media_uri = ? AND model_id = ?", arrayOf(doc.mediaUri, modelId))
            }
            val docValues = ContentValues().apply {
                put("media_uri", doc.mediaUri)
                put("content_hash", doc.contentHash)
                put("full_text", doc.fullText)
                put("model_id", modelId)
                put("indexed_at_millis", System.currentTimeMillis())
                put("file_fingerprint", fileFingerprint)
                put("doc_title", resolvedTitle)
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
                if (ftsAvailable) {
                    val ftsValues = ContentValues().apply {
                        put("media_uri", doc.mediaUri)
                        put("model_id", modelId)
                        put("chunk_index", i)
                        put("doc_title", resolvedTitle)
                        put("chunk_text", doc.chunks[i])
                    }
                    db.insert(TABLE_FTS, null, ftsValues)
                }
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // Incrementally update cache if already loaded for this model
        val currentCache = chunkCache
        if (currentCache != null && currentCache.modelId == modelId) {
            currentCache.chunksByUri[doc.mediaUri] = cachedVectors
            currentCache.ivfDirty = true
        }
        MediaKnowledgeEvents.notifyUpdated(doc.mediaUri)
    }

    /**
     * Khoj-style chunk-level incremental indexing helper:
     * Returns existing chunk embeddings keyed by SHA-256(chunk_text) for a document so
     * unchanged chunks skip ONNX re-embedding when a note is edited.
     */
    fun getChunkEmbeddingsByHash(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): Map<String, FloatArray> {
        val map = HashMap<String, FloatArray>()
        readableDatabase.rawQuery(
            "SELECT chunk_text, dim, embedding FROM $TABLE_CHUNKS WHERE media_uri = ? AND model_id = ? AND field_type = ?",
            arrayOf(mediaUri, modelId, FIELD_TYPE_SEARCH_DOC)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val text = cursor.getString(0) ?: continue
                val dim = cursor.getInt(1)
                val blob = cursor.getBlob(2) ?: continue
                val vec = SemanticVectorMath.fromByteArray(blob, dim) ?: continue
                map[EmreKhojContentChunker.sha256(text)] = vec
            }
        }
        return map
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
            val cache = ChunkCache(modelId = modelId, chunksByUri = map)
            cache.ivfIndex = buildIvfIndexIfLarge(map)
            chunkCache = cache
            return map
        }
    }

    private fun ensureIvfIndex(cache: ChunkCache): IvfIndex? {
        if (!cache.ivfDirty && cache.ivfIndex != null) return cache.ivfIndex
        var total = 0
        for (chunks in cache.chunksByUri.values) total += chunks.size
        if (total < IVF_MIN_CHUNKS) {
            cache.ivfIndex = null
            cache.ivfDirty = false
            return null
        }
        synchronized(this) {
            if (!cache.ivfDirty && cache.ivfIndex != null) return cache.ivfIndex
            val built = buildIvfIndexIfLarge(cache.chunksByUri)
            cache.ivfIndex = built
            cache.ivfDirty = false
            return built
        }
    }

    /**
     * Builds a lightweight multi-probe IVF (centroid-partitioned) index in RAM when the vault
     * exceeds [IVF_MIN_CHUNKS], avoiding full linear O(N) scans at 10k–100k+ chunks.
     */
    private fun buildIvfIndexIfLarge(chunksByUri: Map<String, List<CachedChunkVector>>): IvfIndex? {
        val allPostings = ArrayList<IvfPosting>()
        for ((uri, chunks) in chunksByUri) {
            for (c in chunks) {
                allPostings.add(IvfPosting(uri = uri, chunkIndex = c.chunkIndex, embedding = c.embedding))
            }
        }
        val n = allPostings.size
        if (n < IVF_MIN_CHUNKS) return null
        val dim = allPostings[0].embedding.dim
        val k = kotlin.math.sqrt(n.toDouble()).toInt().coerceIn(32, 256)
        val stride = (n / k).coerceAtLeast(1)

        // Stratified deterministic seeding + 1 fast K-means refinement pass
        val centroids = Array(k) { idx ->
            allPostings[(idx * stride) % n].embedding
        }
        val buckets = Array<MutableList<IvfPosting>>(k) { ArrayList(n / k + 4) }
        for (p in allPostings) {
            if (p.embedding.dim != dim) continue
            var bestC = 0
            var bestSim = Float.NEGATIVE_INFINITY
            for (cIdx in 0 until k) {
                val sim = SemanticVectorMath.dotProductQuantized(p.embedding, centroids[cIdx])
                if (sim > bestSim) {
                    bestSim = sim
                    bestC = cIdx
                }
            }
            buckets[bestC].add(p)
        }
        return IvfIndex(centroids = centroids, buckets = buckets, totalChunks = n)
    }

    private fun selectProbeBuckets(ivf: IvfIndex, qQuant: QuantizedVector): List<MutableList<IvfPosting>> {
        val k = ivf.centroids.size
        val nProbe = (k / 6).coerceIn(6, 24)
        val scored = ArrayList<Pair<Int, Float>>(k)
        for (i in 0 until k) {
            val c = ivf.centroids[i]
            if (c.dim != qQuant.dim) continue
            scored.add(i to SemanticVectorMath.dotProductQuantized(qQuant, c))
        }
        scored.sortByDescending { it.second }
        val limit = minOf(nProbe, scored.size)
        val selected = ArrayList<MutableList<IvfPosting>>(limit)
        for (i in 0 until limit) {
            selected.add(ivf.buckets[scored[i].first])
        }
        return selected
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

        val activeCache = chunkCache?.takeIf { it.modelId == modelId }
        val ivf = if (candidateUris == null && activeCache != null) ensureIvfIndex(activeCache) else null

        if (ivf != null) {
            val probeBuckets = selectProbeBuckets(ivf, qQuant)
            val hitsByUri = HashMap<String, MutableList<ScoredChunk>>()
            for (bucket in probeBuckets) {
                for (posting in bucket) {
                    if (posting.embedding.dim != qQuant.dim) continue
                    val sim = SemanticVectorMath.dotProductQuantized(qQuant, posting.embedding)
                    if (sim >= minSimilarity) {
                        hitsByUri.getOrPut(posting.uri) { ArrayList(2) }
                            .add(ScoredChunk(uri = posting.uri, chunkIndex = posting.chunkIndex, similarity = sim))
                    }
                }
            }
            for (docHits in hitsByUri.values) {
                docHits.sortByDescending { it.similarity }
                scored.addAll(docHits.take(perUriLimit))
            }
        } else {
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

    /**
     * Returns persistent `(media_uri -> file_fingerprint)` map so incremental crawlers
     * can skip unchanged files across app restarts without re-extracting or re-hashing.
     */
    fun getIndexedFingerprints(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, String> {
        val result = HashMap<String, String>()
        readableDatabase.rawQuery(
            "SELECT media_uri, file_fingerprint FROM $TABLE_DOCS WHERE model_id = ? AND file_fingerprint != ''",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return result
    }

    /**
     * Reads the full indexed text for a document (used for AnythingLLM-style pinned document
     * full-context injection, including PDFs and Office docs).
     */
    fun getDocumentFullText(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): String? {
        readableDatabase.rawQuery(
            "SELECT full_text FROM $TABLE_DOCS WHERE media_uri = ? AND model_id = ? LIMIT 1",
            arrayOf(mediaUri, modelId)
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        // Fallback: any model if user switched embedding profile
        readableDatabase.rawQuery(
            "SELECT full_text FROM $TABLE_DOCS WHERE media_uri = ? ORDER BY indexed_at_millis DESC LIMIT 1",
            arrayOf(mediaUri)
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return null
    }

    /**
     * Lists indexed documents (excluding content:// media unless requested) for AnythingLLM-style
     * Document Manager inspection, per-document deletion, and stale-file pruning.
     */
    fun listIndexedDocuments(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        limit: Int = 500
    ): List<IndexedKnowledgeDoc> {
        val wherePrefix = if (onlyFilesAndNotes) {
            "(d.media_uri LIKE 'file://%' OR d.media_uri LIKE 'note://%') AND "
        } else {
            ""
        }
        val sql = """
            SELECT d.media_uri, d.doc_title, d.indexed_at_millis, d.file_fingerprint, COUNT(c.chunk_index)
            FROM $TABLE_DOCS d
            LEFT JOIN $TABLE_CHUNKS c ON c.media_uri = d.media_uri AND c.model_id = d.model_id
            WHERE ${wherePrefix}d.model_id = ?
            GROUP BY d.media_uri, d.model_id
            ORDER BY d.indexed_at_millis DESC
            LIMIT ?
        """.trimIndent()
        val out = ArrayList<IndexedKnowledgeDoc>()
        readableDatabase.rawQuery(sql, arrayOf(modelId, limit.coerceAtLeast(1).toString())).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val rawTitle = cursor.getString(1).orEmpty()
                val title = rawTitle.ifBlank {
                    uri.substringAfterLast('/').ifBlank { uri }
                }
                out.add(
                    IndexedKnowledgeDoc(
                        mediaUri = uri,
                        title = title,
                        indexedAtMillis = cursor.getLong(2),
                        fileFingerprint = cursor.getString(3).orEmpty(),
                        chunkCount = cursor.getInt(4)
                    )
                )
            }
        }
        return out
    }

    private fun isDocumentUri(uri: String): Boolean =
        uri.startsWith("note://") || uri.startsWith("file://") || uri.startsWith("web://")

    private fun isPhotoUri(uri: String): Boolean =
        uri.startsWith("content://")

    private fun maxPairwiseChunkSim(
        chunksA: Array<QuantizedVector>,
        chunksB: Array<QuantizedVector>
    ): Float {
        var best = Float.NEGATIVE_INFINITY
        for (i in chunksA.indices) {
            val a = chunksA[i]
            val dimA = a.dim
            for (j in chunksB.indices) {
                val b = chunksB[j]
                if (dimA != b.dim) continue
                val sim = SemanticVectorMath.dotProductQuantized(a, b)
                if (sim > best) best = sim
            }
        }
        return best
    }

    /**
     * Finds the top-[topK] semantically similar indexed documents for a single [sourceUri]
     * by comparing already-stored Int8 embeddings in memory (zero ONNX inference, fixed-size top-K).
     */
    fun findSimilarDocumentsForUri(
        sourceUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        includeCrossModalPhotos: Boolean = true,
        topK: Int = 3,
        minSimilarity: Float = 0.60f
    ): List<Pair<String, Float>> {
        if (sourceUri.isBlank() || topK <= 0) return emptyList()
        val chunksByUri = loadAllChunkVectors(modelId)
        val rawSource = chunksByUri[sourceUri] ?: return emptyList()
        if (rawSource.isEmpty()) return emptyList()
        val sourceIsPhoto = isPhotoUri(sourceUri)
        val srcCount = minOf(rawSource.size, 3)
        val sourceVecs = Array(srcCount) { rawSource[it].embedding }

        val topUris = arrayOfNulls<String>(topK)
        val topSims = FloatArray(topK) { Float.NEGATIVE_INFINITY }
        var filled = 0
        var minTopSim = minSimilarity

        for ((candidateUri, candidateChunks) in chunksByUri) {
            if (candidateUri == sourceUri || candidateChunks.isEmpty()) continue
            val candIsDoc = isDocumentUri(candidateUri)
            val candIsPhoto = isPhotoUri(candidateUri)
            if (onlyFilesAndNotes) {
                val allowed = if (includeCrossModalPhotos) {
                    if (sourceIsPhoto) candIsDoc else (candIsDoc || candIsPhoto)
                } else {
                    candIsDoc
                }
                if (!allowed) continue
            }
            val candCount = minOf(candidateChunks.size, 3)
            var bestSim = Float.NEGATIVE_INFINITY
            for (i in 0 until srcCount) {
                val a = sourceVecs[i]
                val dimA = a.dim
                for (j in 0 until candCount) {
                    val b = candidateChunks[j].embedding
                    if (dimA != b.dim) continue
                    val sim = SemanticVectorMath.dotProductQuantized(a, b)
                    if (sim > bestSim) bestSim = sim
                }
            }
            if (bestSim < minTopSim) continue
            var pos = filled
            while (pos > 0 && topSims[pos - 1] < bestSim) {
                if (pos < topK) {
                    topSims[pos] = topSims[pos - 1]
                    topUris[pos] = topUris[pos - 1]
                }
                pos--
            }
            if (pos < topK) {
                topSims[pos] = bestSim
                topUris[pos] = candidateUri
                if (filled < topK) filled++
                if (filled == topK) {
                    minTopSim = maxOf(minSimilarity, topSims[topK - 1])
                }
            }
        }
        if (filled == 0) return emptyList()
        val out = ArrayList<Pair<String, Float>>(filled)
        for (i in 0 until filled) {
            val u = topUris[i] ?: continue
            out.add(u to topSims[i])
        }
        return out
    }

    /**
     * Computes top-[topK] cosine-similarity document pairs across up to [maxDocs] indexed
     * documents using already-cached Int8 chunk embeddings (zero ONNX inference).
     * Evaluates only the upper triangle (2x fewer dot products) with fixed-size primitive
     * top-K slots per document. Returns deduplicated undirected pairs `(uriA, uriB, similarity)`.
     */
    fun findTopSimilarDocumentPairs(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        includeCrossModalPhotos: Boolean = true,
        topK: Int = 3,
        minSimilarity: Float = 0.60f,
        maxDocs: Int = 400
    ): List<Triple<String, String, Float>> {
        if (topK <= 0 || maxDocs <= 1) return emptyList()
        val chunksByUri = loadAllChunkVectors(modelId)
        if (chunksByUri.size < 2) return emptyList()

        val uriList = ArrayList<String>(minOf(chunksByUri.size, maxDocs))
        val vecList = ArrayList<Array<QuantizedVector>>(minOf(chunksByUri.size, maxDocs))
        val isPhotoList = ArrayList<Boolean>(minOf(chunksByUri.size, maxDocs))
        // Prioritize documents first so photos never crowd out notes/files
        for ((uri, chunks) in chunksByUri) {
            if (chunks.isEmpty()) continue
            if (!isDocumentUri(uri)) continue
            uriList.add(uri)
            isPhotoList.add(false)
            val cnt = minOf(chunks.size, 3)
            vecList.add(Array(cnt) { chunks[it].embedding })
            if (uriList.size >= maxDocs) break
        }
        if (includeCrossModalPhotos && uriList.size < maxDocs) {
            val photoCap = minOf(maxDocs, uriList.size + 160)
            for ((uri, chunks) in chunksByUri) {
                if (chunks.isEmpty()) continue
                if (!isPhotoUri(uri)) continue
                uriList.add(uri)
                isPhotoList.add(true)
                val cnt = minOf(chunks.size, 2)
                vecList.add(Array(cnt) { chunks[it].embedding })
                if (uriList.size >= photoCap) break
            }
        } else if (!onlyFilesAndNotes && uriList.size < maxDocs) {
            for ((uri, chunks) in chunksByUri) {
                if (chunks.isEmpty() || isDocumentUri(uri)) continue
                uriList.add(uri)
                isPhotoList.add(isPhotoUri(uri))
                val cnt = minOf(chunks.size, 3)
                vecList.add(Array(cnt) { chunks[it].embedding })
                if (uriList.size >= maxDocs) break
            }
        }
        val m = uriList.size
        if (m < 2) return emptyList()

        val uris = uriList.toTypedArray()
        val vecs = vecList.toTypedArray()
        val isPhoto = BooleanArray(m) { isPhotoList[it] }
        val nbrIdx = IntArray(m * topK) { -1 }
        val nbrSim = FloatArray(m * topK) { Float.NEGATIVE_INFINITY }
        val nbrCount = IntArray(m)

        fun offerNeighbor(owner: Int, other: Int, sim: Float) {
            val baseOff = owner * topK
            val count = nbrCount[owner]
            if (count == topK && sim <= nbrSim[baseOff + topK - 1]) return
            var pos = count
            while (pos > 0 && nbrSim[baseOff + pos - 1] < sim) {
                if (pos < topK) {
                    nbrSim[baseOff + pos] = nbrSim[baseOff + pos - 1]
                    nbrIdx[baseOff + pos] = nbrIdx[baseOff + pos - 1]
                }
                pos--
            }
            if (pos < topK) {
                nbrSim[baseOff + pos] = sim
                nbrIdx[baseOff + pos] = other
                if (count < topK) nbrCount[owner] = count + 1
            }
        }

        fun hasNeighbor(owner: Int, target: Int): Boolean {
            val baseOff = owner * topK
            val count = nbrCount[owner]
            for (k in 0 until count) {
                if (nbrIdx[baseOff + k] == target) return true
            }
            return false
        }

        // Upper triangle only: exact 2x fewer Int8 dot products; skip photo-to-photo spam
        for (i in 0 until m) {
            val chunksA = vecs[i]
            val photoA = isPhoto[i]
            for (j in i + 1 until m) {
                if (photoA && isPhoto[j]) continue
                val sim = maxPairwiseChunkSim(chunksA, vecs[j])
                if (sim >= minSimilarity) {
                    offerNeighbor(i, j, sim)
                    offerNeighbor(j, i, sim)
                }
            }
        }

        // Mutual-kNN boost: mutual pairs pass at minSimilarity with 1.06x weight bonus;
        // one-way hub-gravity pairs require a stricter margin (+0.03)
        val oneWayFloor = (minSimilarity + 0.03f).coerceAtMost(0.98f)
        val seenPacked = HashSet<Long>(m * topK)
        val result = ArrayList<Triple<String, String, Float>>(m * topK)
        for (i in 0 until m) {
            val baseOff = i * topK
            val count = nbrCount[i]
            for (k in 0 until count) {
                val j = nbrIdx[baseOff + k]
                if (j < 0) continue
                val lo = if (i < j) i else j
                val hi = if (i < j) j else i
                val packed = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
                if (!seenPacked.add(packed)) continue
                val rawSim = nbrSim[baseOff + k]
                val mutual = hasNeighbor(j, i)
                if (!mutual && rawSim < oneWayFloor) continue
                val effectiveSim = if (mutual) (rawSim * 1.06f).coerceAtMost(1.0f) else rawSim
                val uA = uris[i]
                val uB = uris[j]
                val (a, b) = if (uA < uB) uA to uB else uB to uA
                result.add(Triple(a, b, effectiveSim))
            }
        }
        result.sortByDescending { it.third }
        return result
    }

    /**
     * Full-text lexical chunk search backed by SQLite FTS4 + BM25-style TF-IDF & exact-phrase
     * reranking over the entire indexed corpus (including full PDFs, DOCX, XLSX, PPTX, notes,
     * and web clips).
     */
    fun searchLexicalChunks(
        query: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        candidateUris: Set<String>? = null,
        limit: Int = 24,
        maxChunksPerUri: Int = 3
    ): List<KnowledgeChunkHit> {
        val cleanedQuery = query.trim()
        if (cleanedQuery.isEmpty() || limit <= 0) return emptyList()
        if (candidateUris != null && candidateUris.isEmpty()) return emptyList()

        val terms = cleanedQuery
            .lowercase(java.util.Locale.ROOT)
            .split(FTS_TOKEN_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
            .take(10)
        if (terms.isEmpty()) return emptyList()

        val db = readableDatabase
        data class RawLexCandidate(
            val mediaUri: String,
            val chunkIndex: Int,
            val title: String,
            val chunkText: String
        )

        val candidates = ArrayList<RawLexCandidate>()
        val ftsAvailable = hasFtsTable(db)
        if (ftsAvailable) {
            // Try strict AND prefix match first; if too narrow, fall back to top distinctive terms.
            val ftsQueries = buildList {
                add(terms.joinToString(" ") { "$it*" })
                if (terms.size > 2) {
                    add(terms.sortedByDescending { it.length }.take(2).joinToString(" ") { "$it*" })
                }
                if (terms.size > 1) {
                    add("${terms.maxByOrNull { it.length } ?: terms.first()}*")
                }
            }.distinct()

            val seen = HashSet<String>()
            for (ftsQuery in ftsQueries) {
                if (candidates.size >= limit * 4) break
                runCatching {
                    db.rawQuery(
                        """
                        SELECT media_uri, chunk_index, doc_title, chunk_text
                        FROM $TABLE_FTS
                        WHERE $TABLE_FTS MATCH ? AND model_id = ?
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(ftsQuery, modelId, (limit * 6).coerceAtLeast(60).toString())
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val uri = cursor.getString(0)
                            if (candidateUris != null && uri !in candidateUris) continue
                            val chunkIdx = cursor.getInt(1)
                            val key = "$uri#$chunkIdx"
                            if (!seen.add(key)) continue
                            candidates.add(
                                RawLexCandidate(
                                    mediaUri = uri,
                                    chunkIndex = chunkIdx,
                                    title = cursor.getString(2).orEmpty(),
                                    chunkText = cursor.getString(3).orEmpty()
                                )
                            )
                        }
                    }
                }
                if (candidates.size >= limit) break
            }
        }

        // Compute BM25-style score across candidates: term coverage + saturation TF + title/phrase boost
        if (candidates.isEmpty()) return emptyList()
        val avgLen = candidates.map { it.chunkText.length.coerceAtLeast(1) }.average().coerceAtLeast(100.0)
        val df = HashMap<String, Int>(terms.size)
        val lowerBodies = candidates.map { it.chunkText.lowercase(java.util.Locale.ROOT) }
        for (t in terms) {
            var count = 0
            for (body in lowerBodies) {
                if (body.contains(t)) count++
            }
            df[t] = count
        }
        val nDocs = candidates.size.toDouble().coerceAtLeast(1.0)
        val lowerPhrase = cleanedQuery.lowercase(java.util.Locale.ROOT)

        val scored = ArrayList<KnowledgeChunkHit>(candidates.size)
        val k1 = 1.5
        val b = 0.75
        for (i in candidates.indices) {
            val cand = candidates[i]
            val bodyLower = lowerBodies[i]
            val titleLower = cand.title.lowercase(java.util.Locale.ROOT)
            val dl = cand.chunkText.length.toDouble().coerceAtLeast(1.0)

            var bm25 = 0.0
            var matchedTerms = 0
            for (t in terms) {
                val tf = countOccurrences(bodyLower, t)
                if (tf > 0) {
                    matchedTerms++
                    val docFreq = (df[t] ?: 1).toDouble()
                    val idf = kotlin.math.ln(1.0 + (nDocs - docFreq + 0.5) / (docFreq + 0.5))
                    val denom = tf + k1 * (1.0 - b + b * (dl / avgLen))
                    bm25 += idf * ((tf * (k1 + 1.0)) / denom)
                }
                if (titleLower.contains(t)) {
                    bm25 += 0.65
                }
            }
            if (matchedTerms == 0 && bm25 <= 0.0) continue
            if (lowerPhrase.length >= 4 && bodyLower.contains(lowerPhrase)) {
                bm25 += 1.25
            }
            // Normalize into a smooth (0, 1) similarity-like range for clean RRF & thresholding
            val normalized = (bm25 / (bm25 + 2.5)).toFloat().coerceIn(0.01f, 0.99f)
            scored.add(
                KnowledgeChunkHit(
                    mediaUri = cand.mediaUri,
                    chunkIndex = cand.chunkIndex,
                    chunkText = cand.chunkText,
                    similarity = normalized
                )
            )
        }

        scored.sortByDescending { it.similarity }
        val perUriCount = HashMap<String, Int>()
        val finalHits = ArrayList<KnowledgeChunkHit>(limit)
        for (hit in scored) {
            val c = perUriCount[hit.mediaUri] ?: 0
            if (c >= maxChunksPerUri) continue
            perUriCount[hit.mediaUri] = c + 1
            finalHits.add(hit)
            if (finalHits.size >= limit) break
        }
        return finalHits
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var idx = haystack.indexOf(needle)
        while (idx >= 0 && count < 12) {
            count++
            idx = haystack.indexOf(needle, idx + needle.length)
        }
        return count
    }

    @Synchronized
    fun deleteDocument(uri: String) {
        deleteBatch(listOf(uri), modelId = null)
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
                    if (hasFtsTable(db)) {
                        db.delete(TABLE_FTS, "model_id = ? AND media_uri IN ($placeholders)", args)
                    }
                } else {
                    val args = chunk.toTypedArray()
                    db.delete(TABLE_CHUNKS, "media_uri IN ($placeholders)", args)
                    db.delete(TABLE_DOCS, "media_uri IN ($placeholders)", args)
                    db.delete(TABLE_FAILED, "media_uri IN ($placeholders)", args)
                    if (hasFtsTable(db)) {
                        db.delete(TABLE_FTS, "media_uri IN ($placeholders)", args)
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val currentCache = chunkCache
        if (currentCache != null && (modelId == null || currentCache.modelId == modelId)) {
            distinct.forEach { currentCache.chunksByUri.remove(it) }
            currentCache.ivfDirty = true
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
            if (hasFtsTable(db)) {
                db.delete(TABLE_FTS, "model_id = ?", arrayOf(modelId))
            }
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
            if (hasFtsTable(db)) {
                db.delete(TABLE_FTS, null, null)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        chunkCache = null
        MediaKnowledgeEvents.notifyUpdated()
    }

    companion object {
        private const val DB_NAME = "emre_media_knowledge.db"
        private const val DB_VERSION = 5
        private const val TABLE_DOCS = "media_knowledge_docs"
        private const val TABLE_CHUNKS = "media_knowledge_chunks"
        private const val TABLE_FAILED = "media_knowledge_failed"
        private const val TABLE_FTS = "media_knowledge_fts"
        private const val IVF_MIN_CHUNKS = 2048
        private const val FIELD_TYPE_SEARCH_DOC = "search_doc"
        private val FTS_TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{Nd}_]+")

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
