package com.amresalehin.emregallery.semantic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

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
 * keyed by `(media_uri, model_id)` with an in-memory vector cache for fast cosine similarity search.
 */
class SemanticEmbeddingStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    @Volatile
    private var cachedVectors: Map<String, FloatArray>? = null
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
    }

    @Synchronized
    fun saveEmbedding(
        mediaUri: String,
        embedding: FloatArray,
        modelId: String = SemanticSearchConstants.MODEL_ID
    ) {
        val normalized = SemanticVectorMath.l2Normalize(embedding)
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("model_id", modelId)
            put("dim", normalized.size)
            put("embedding", SemanticVectorMath.toByteArray(normalized))
            put("indexed_at_millis", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(TABLE_EMBEDDINGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        if (cachedModelId == modelId) {
            cachedVectors = null
        }
        SemanticStoreEvents.notifyUpdated(mediaUri)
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

    private fun loadAllVectors(modelId: String = SemanticSearchConstants.MODEL_ID): Map<String, FloatArray> {
        if (cachedModelId == modelId) {
            cachedVectors?.let { return it }
        }
        val map = HashMap<String, FloatArray>()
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
                    map[uri] = vec
                }
            }
        }
        cachedModelId = modelId
        cachedVectors = map
        return map
    }

    fun searchSimilar(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.DEFAULT_MIN_SIMILARITY,
        limit: Int = SemanticSearchConstants.DEFAULT_MAX_RESULTS,
        modelId: String = SemanticSearchConstants.MODEL_ID
    ): List<SemanticSearchHit> {
        val vectors = loadAllVectors(modelId)
        if (vectors.isEmpty()) return emptyList()

        val qNorm = SemanticVectorMath.l2Normalize(queryEmbedding)
        val hits = ArrayList<SemanticSearchHit>()
        for ((uri, vec) in vectors) {
            if (candidateUris != null && uri !in candidateUris) continue
            if (vec.size != qNorm.size) continue
            val sim = SemanticVectorMath.dotProduct(qNorm, vec)
            if (sim >= minSimilarity) {
                hits.add(SemanticSearchHit(mediaUri = uri, similarity = sim))
            }
        }
        hits.sortByDescending { it.similarity }
        return if (hits.size > limit) hits.subList(0, limit) else hits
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
                    db.delete(
                        TABLE_EMBEDDINGS,
                        "model_id = ? AND media_uri IN ($placeholders)",
                        arrayOf(modelId) + chunk.toTypedArray()
                    )
                } else {
                    db.delete(TABLE_EMBEDDINGS, "media_uri IN ($placeholders)", chunk.toTypedArray())
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (modelId == null || cachedModelId == modelId) {
            cachedVectors = null
        }
        SemanticStoreEvents.notifyUpdated()
    }

    @Synchronized
    fun clearForModel(modelId: String) {
        writableDatabase.delete(TABLE_EMBEDDINGS, "model_id = ?", arrayOf(modelId))
        if (cachedModelId == modelId) {
            cachedVectors = null
        }
        SemanticStoreEvents.notifyUpdated()
    }

    @Synchronized
    fun clearAll() {
        writableDatabase.delete(TABLE_EMBEDDINGS, null, null)
        cachedVectors = null
        cachedModelId = null
        SemanticStoreEvents.notifyUpdated()
    }

    companion object {
        private const val DB_NAME = "emre_semantic_embeddings.db"
        private const val DB_VERSION = 2
        private const val TABLE_EMBEDDINGS = "semantic_embeddings"

        @Volatile
        private var sharedInstance: SemanticEmbeddingStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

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
