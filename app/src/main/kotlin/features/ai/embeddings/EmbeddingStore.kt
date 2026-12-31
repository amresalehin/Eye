package com.amresalehin.emre.ai.embeddings

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emre.ai.gallery3d.*

data class SemanticSearchHit(
    val mediaUri: String,
    val similarity: Float
)

object SemanticStoreEvents {
    private val _updates = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val updates: SharedFlow<String> = _updates.asSharedFlow()

    fun notifyUpdated(uri: String = "") {
        _updates.tryEmit(uri)
    }
}

/**
 * WAL-mode SQLite store for L2-normalized visual-semantic image embeddings (CLIP / SigLIP 2)
 * keyed by `(media_uri, model_id)` with an atomic, incrementally-updated in-memory vector cache
 * and per-model failed-item tracking so unreadable files do not block indexing completion.
 */
class SemanticEmbeddingStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    private class VectorCache(
        val modelId: String,
        val vectors: ConcurrentHashMap<String, QuantizedVector>
    )

    @Volatile
    private var vectorCache: VectorCache? = null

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
            CREATE TABLE IF NOT EXISTS $TABLE_EMBEDDINGS (
                media_uri TEXT NOT NULL,
                model_id TEXT NOT NULL,
                dim INTEGER NOT NULL,
                embedding BLOB NOT NULL,
                indexed_at_millis INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_semantic_model ON $TABLE_EMBEDDINGS(model_id)")
        createFailedTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.beginTransaction()
            try {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ${TABLE_EMBEDDINGS}_v2 (
                        media_uri TEXT NOT NULL,
                        model_id TEXT NOT NULL,
                        dim INTEGER NOT NULL,
                        embedding BLOB NOT NULL,
                        indexed_at_millis INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY (media_uri, model_id)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO ${TABLE_EMBEDDINGS}_v2 (media_uri, model_id, dim, embedding, indexed_at_millis)
                    SELECT media_uri, model_id, dim, embedding, indexed_at_millis FROM $TABLE_EMBEDDINGS
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE $TABLE_EMBEDDINGS")
                db.execSQL("ALTER TABLE ${TABLE_EMBEDDINGS}_v2 RENAME TO $TABLE_EMBEDDINGS")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_semantic_model ON $TABLE_EMBEDDINGS(model_id)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        if (oldVersion < 3) {
            createFailedTable(db)
        }
    }

    private fun createFailedTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_FAILED (
                media_uri TEXT NOT NULL,
                model_id TEXT NOT NULL,
                error_reason TEXT NOT NULL DEFAULT '',
                failed_at_millis INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (media_uri, model_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_semantic_failed_model ON $TABLE_FAILED(model_id)")
    }

    @Synchronized
    fun saveEmbedding(
        mediaUri: String,
        embedding: FloatArray,
        modelId: String = SemanticSearchConstants.MODEL_ID
    ) {
        if (embedding.isEmpty() || embedding.any { !it.isFinite() }) {
            recordFailure(mediaUri, modelId, "Invalid non-finite or empty embedding")
            return
        }
        val normalized = SemanticVectorMath.l2Normalize(embedding)
        if (normalized.all { it == 0f }) {
            recordFailure(mediaUri, modelId, "Zero-norm embedding")
            return
        }
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("model_id", modelId)
            put("dim", normalized.size)
            put("embedding", SemanticVectorMath.toByteArray(normalized))
            put("indexed_at_millis", System.currentTimeMillis())
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(TABLE_EMBEDDINGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.delete(TABLE_FAILED, "media_uri = ? AND model_id = ?", arrayOf(mediaUri, modelId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        // Update in-memory cache incrementally if already loaded for this model
        val currentCache = vectorCache
        if (currentCache != null && currentCache.modelId == modelId) {
            currentCache.vectors[mediaUri] = SemanticVectorMath.quantizeInt8(normalized)
        }
        SemanticStoreEvents.notifyUpdated(mediaUri)
    }

    /**
     * Commits multiple embeddings inside a single SQLite transaction and emits a single
     * update event, dramatically reducing WAL fsync overhead during bulk visual indexing.
     */
    @Synchronized
    fun saveEmbeddingsBatch(
        entries: List<Pair<String, FloatArray>>,
        modelId: String = SemanticSearchConstants.MODEL_ID
    ) {
        if (entries.isEmpty()) return
        val validNormalized = ArrayList<Pair<String, FloatArray>>(entries.size)
        val failures = ArrayList<Pair<String, String>>()
        for ((mediaUri, embedding) in entries) {
            if (embedding.isEmpty() || embedding.any { !it.isFinite() }) {
                failures.add(mediaUri to "Invalid non-finite or empty embedding")
                continue
            }
            val normalized = SemanticVectorMath.l2Normalize(embedding)
            if (normalized.all { it == 0f }) {
                failures.add(mediaUri to "Zero-norm embedding")
                continue
            }
            validNormalized.add(mediaUri to normalized)
        }

        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues(5)
            for ((mediaUri, normalized) in validNormalized) {
                cv.clear()
                cv.put("media_uri", mediaUri)
                cv.put("model_id", modelId)
                cv.put("dim", normalized.size)
                cv.put("embedding", SemanticVectorMath.toByteArray(normalized))
                cv.put("indexed_at_millis", now)
                db.insertWithOnConflict(TABLE_EMBEDDINGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                db.delete(TABLE_FAILED, "media_uri = ? AND model_id = ?", arrayOf(mediaUri, modelId))
            }
            val failCv = ContentValues(4)
            for ((mediaUri, reason) in failures) {
                failCv.clear()
                failCv.put("media_uri", mediaUri)
                failCv.put("model_id", modelId)
                failCv.put("error_reason", reason.take(240))
                failCv.put("failed_at_millis", now)
                db.insertWithOnConflict(TABLE_FAILED, null, failCv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        val currentCache = vectorCache
        if (currentCache != null && currentCache.modelId == modelId) {
            for ((mediaUri, normalized) in validNormalized) {
                currentCache.vectors[mediaUri] = SemanticVectorMath.quantizeInt8(normalized)
            }
        }
        if (validNormalized.isNotEmpty()) {
            SemanticStoreEvents.notifyUpdated(if (validNormalized.size == 1) validNormalized[0].first else "")
        }
    }

    @Synchronized
    fun recordFailure(
        mediaUri: String,
        modelId: String = SemanticSearchConstants.MODEL_ID,
        reason: String = ""
    ) {
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("model_id", modelId)
            put("error_reason", reason.take(240))
            put("failed_at_millis", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(TABLE_FAILED, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getFailedUris(modelId: String = SemanticSearchConstants.MODEL_ID): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT media_uri FROM $TABLE_FAILED WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                set.add(cursor.getString(0))
            }
        }
        return set
    }

    @Synchronized
    fun clearFailuresForModel(modelId: String) {
        writableDatabase.delete(TABLE_FAILED, "model_id = ?", arrayOf(modelId))
    }

    fun getIndexedUris(modelId: String = SemanticSearchConstants.MODEL_ID): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT media_uri FROM $TABLE_EMBEDDINGS WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                set.add(cursor.getString(0))
            }
        }
        return set
    }

    fun getIndexedCount(
        uris: Collection<String>,
        modelId: String = SemanticSearchConstants.MODEL_ID
    ): Int {
        if (uris.isEmpty()) return 0
        val indexed = getIndexedUris(modelId)
        return uris.count { it in indexed }
    }

    fun getTotalIndexedCount(modelId: String = SemanticSearchConstants.MODEL_ID): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_EMBEDDINGS WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun loadAllQuantizedVectors(
        modelId: String = SemanticSearchConstants.MODEL_ID
    ): Map<String, QuantizedVector> {
        val existing = vectorCache
        if (existing != null && existing.modelId == modelId) {
            return existing.vectors
        }
        synchronized(this) {
            val current = vectorCache
            if (current != null && current.modelId == modelId) {
                return current.vectors
            }
            val map = ConcurrentHashMap<String, QuantizedVector>()
            readableDatabase.rawQuery(
                "SELECT media_uri, dim, embedding FROM $TABLE_EMBEDDINGS WHERE model_id = ?",
                arrayOf(modelId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val dim = cursor.getInt(1)
                    val blob = cursor.getBlob(2)
                    val vec = SemanticVectorMath.fromByteArray(blob, dim)
                    if (vec != null) {
                        map[uri] = SemanticVectorMath.quantizeInt8(vec)
                    }
                }
            }
            vectorCache = VectorCache(modelId = modelId, vectors = map)
            return map
        }
    }

    /**
     * Returns the compact Int8-quantized vector cache (4x lower RAM for 50k+ libraries).
     */
    fun getAllQuantizedVectors(
        modelId: String = SemanticSearchConstants.MODEL_ID
    ): Map<String, QuantizedVector> = loadAllQuantizedVectors(modelId)

    fun searchSimilar(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.DEFAULT_MIN_SIMILARITY,
        limit: Int = SemanticSearchConstants.DEFAULT_MAX_RESULTS,
        modelId: String = SemanticSearchConstants.MODEL_ID
    ): List<SemanticSearchHit> {
        if (queryEmbedding.isEmpty()) return emptyList()
        val vectors = loadAllQuantizedVectors(modelId)
        if (vectors.isEmpty()) return emptyList()

        val qNorm = SemanticVectorMath.l2Normalize(queryEmbedding)
        if (qNorm.all { it == 0f }) return emptyList()
        val qQuant = SemanticVectorMath.quantizeInt8(qNorm)
        val uncapped = limit <= 0 || limit == Int.MAX_VALUE
        if (uncapped) {
            val allHits = ArrayList<SemanticSearchHit>(128)
            for ((uri, vec) in vectors) {
                if (candidateUris != null && uri !in candidateUris) continue
                if (vec.dim != qQuant.dim) continue
                val sim = SemanticVectorMath.dotProductQuantized(qQuant, vec)
                if (sim >= minSimilarity) {
                    allHits.add(SemanticSearchHit(mediaUri = uri, similarity = sim))
                }
            }
            allHits.sortByDescending { it.similarity }
            return allHits
        }
        val topHits = ArrayList<SemanticSearchHit>(minOf(limit + 1, 256))
        var minTopSim = minSimilarity
        for ((uri, vec) in vectors) {
            if (candidateUris != null && uri !in candidateUris) continue
            if (vec.dim != qQuant.dim) continue
            val sim = SemanticVectorMath.dotProductQuantized(qQuant, vec)
            if (sim < minTopSim) continue
            insertBoundedHit(topHits, SemanticSearchHit(mediaUri = uri, similarity = sim), limit)
            if (topHits.size == limit) {
                minTopSim = maxOf(minSimilarity, topHits.last().similarity)
            }
        }
        return topHits
    }

    /**
     * Finds the top visually similar items to [mediaUri] from the cached embedding index.
     */
    fun findSimilarToMedia(
        mediaUri: String,
        minSimilarity: Float = SemanticSearchConstants.DEFAULT_MIN_SIMILARITY,
        limit: Int = 12,
        modelId: String = SemanticSearchConstants.MODEL_ID
    ): List<SemanticSearchHit> {
        if (limit <= 0) return emptyList()
        val vectors = loadAllQuantizedVectors(modelId)
        val queryVec = vectors[mediaUri] ?: return emptyList()
        val topHits = ArrayList<SemanticSearchHit>(minOf(limit + 1, 64))
        var minTopSim = minSimilarity
        for ((uri, vec) in vectors) {
            if (uri == mediaUri || vec.dim != queryVec.dim) continue
            val sim = SemanticVectorMath.dotProductQuantized(queryVec, vec)
            if (sim < minTopSim) continue
            insertBoundedHit(topHits, SemanticSearchHit(mediaUri = uri, similarity = sim), limit)
            if (topHits.size == limit) {
                minTopSim = maxOf(minSimilarity, topHits.last().similarity)
            }
        }
        return topHits
    }

    private fun insertBoundedHit(
        hits: ArrayList<SemanticSearchHit>,
        candidate: SemanticSearchHit,
        limit: Int
    ) {
        var pos = hits.size
        while (pos > 0 && hits[pos - 1].similarity < candidate.similarity) {
            pos--
        }
        if (pos >= limit) return
        hits.add(pos, candidate)
        if (hits.size > limit) {
            hits.removeAt(hits.lastIndex)
        }
    }

    @Synchronized
    fun trimCache() {
        vectorCache = null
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
                    db.delete(TABLE_EMBEDDINGS, "model_id = ? AND media_uri IN ($placeholders)", args)
                    db.delete(TABLE_FAILED, "model_id = ? AND media_uri IN ($placeholders)", args)
                } else {
                    val args = chunk.toTypedArray()
                    db.delete(TABLE_EMBEDDINGS, "media_uri IN ($placeholders)", args)
                    db.delete(TABLE_FAILED, "media_uri IN ($placeholders)", args)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val currentCache = vectorCache
        if (currentCache != null && (modelId == null || currentCache.modelId == modelId)) {
            distinct.forEach { currentCache.vectors.remove(it) }
        }
        SemanticStoreEvents.notifyUpdated()
    }

    @Synchronized
    fun clearForModel(modelId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_EMBEDDINGS, "model_id = ?", arrayOf(modelId))
            db.delete(TABLE_FAILED, "model_id = ?", arrayOf(modelId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (vectorCache?.modelId == modelId) {
            vectorCache = null
        }
        SemanticStoreEvents.notifyUpdated()
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(TABLE_EMBEDDINGS, null, null)
            db.delete(TABLE_FAILED, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        vectorCache = null
        SemanticStoreEvents.notifyUpdated()
    }

    companion object {
        private const val DB_NAME = "emre_semantic_embeddings.db"
        private const val DB_VERSION = 3
        private const val TABLE_EMBEDDINGS = "semantic_embeddings"
        private const val TABLE_FAILED = "semantic_failed"

        @Volatile
        private var sharedInstance: SemanticEmbeddingStore? = null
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

        fun getInstance(context: Context): SemanticEmbeddingStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    SemanticEmbeddingStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}
