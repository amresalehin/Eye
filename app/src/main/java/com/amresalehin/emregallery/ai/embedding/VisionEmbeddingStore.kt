package com.amresalehin.emregallery.ai.embedding

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class VectorSearchHit(
    val mediaUri: String,
    val score: Float
)

/**
 * Local SQLite vector store for normalized dual-encoder vision embeddings and
 * zero-shot auto-tags. Supports fast offline cosine similarity search across
 * the entire gallery without cloud dependencies.
 */
class VisionEmbeddingStore(
    context: Context,
    databaseName: String = DB_NAME
) : SQLiteOpenHelper(
    context.applicationContext,
    databaseName,
    null,
    DB_VERSION
) {
    private val appContext: Context = context.applicationContext

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_MEDIA_EMBEDDINGS (
                media_uri TEXT PRIMARY KEY,
                model_id TEXT NOT NULL,
                dim INTEGER NOT NULL,
                vector_blob BLOB NOT NULL,
                zero_shot_tags_json TEXT NOT NULL DEFAULT '[]',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_embed_model ON $TABLE_MEDIA_EMBEDDINGS(model_id)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_TAG_EMBEDDINGS (
                tag_name TEXT NOT NULL,
                model_id TEXT NOT NULL,
                dim INTEGER NOT NULL,
                vector_blob BLOB NOT NULL,
                PRIMARY KEY(tag_name, model_id)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial v1 schema
    }

    @Synchronized
    fun saveMediaEmbedding(
        mediaUri: String,
        modelId: String,
        embedding: FloatArray,
        zeroShotTags: List<String> = emptyList()
    ) {
        val normalized = l2Normalize(embedding)
        val tagsJson = JSONArray().apply {
            zeroShotTags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { put(it) }
        }.toString()
        val cv = ContentValues().apply {
            put("media_uri", mediaUri)
            put("model_id", modelId)
            put("dim", normalized.size)
            put("vector_blob", encodeFloatArray(normalized))
            put("zero_shot_tags_json", tagsJson)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            TABLE_MEDIA_EMBEDDINGS,
            null,
            cv,
            SQLiteDatabase.CONFLICT_REPLACE
        )
        if (zeroShotTags.isNotEmpty()) {
            runCatching {
                com.amresalehin.emregallery.data.UnifiedMediaSearchIndex.getInstance(appContext)
                    .upsertZeroShotTags(mediaUri, zeroShotTags)
            }
        }
    }

    fun hasMediaEmbedding(mediaUri: String, modelId: String): Boolean =
        readableDatabase.rawQuery(
            "SELECT 1 FROM $TABLE_MEDIA_EMBEDDINGS WHERE media_uri = ? AND model_id = ? LIMIT 1",
            arrayOf(mediaUri, modelId)
        ).use { it.moveToFirst() }

    fun getIndexedUris(modelId: String): Set<String> {
        val set = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT media_uri FROM $TABLE_MEDIA_EMBEDDINGS WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) set.add(cursor.getString(0))
        }
        return set
    }

    fun getZeroShotTags(mediaUri: String): List<String> {
        readableDatabase.rawQuery(
            "SELECT zero_shot_tags_json FROM $TABLE_MEDIA_EMBEDDINGS WHERE media_uri = ? LIMIT 1",
            arrayOf(mediaUri)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return emptyList()
            return decodeStringList(cursor.getString(0))
        }
    }

    fun searchByVector(
        queryVector: FloatArray,
        modelId: String,
        topK: Int = 60,
        minScore: Float = 0.22f
    ): List<VectorSearchHit> {
        if (queryVector.isEmpty()) return emptyList()
        val normalizedQuery = l2Normalize(queryVector)
        val hits = ArrayList<VectorSearchHit>()
        readableDatabase.rawQuery(
            "SELECT media_uri, dim, vector_blob FROM $TABLE_MEDIA_EMBEDDINGS WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val dim = cursor.getInt(1)
                if (dim != normalizedQuery.size) continue
                val blob = cursor.getBlob(2) ?: continue
                val vec = decodeFloatArray(blob, dim)
                val score = dotProduct(normalizedQuery, vec)
                if (score >= minScore) {
                    hits.add(VectorSearchHit(mediaUri = cursor.getString(0), score = score))
                }
            }
        }
        hits.sortByDescending { it.score }
        return if (topK > 0 && hits.size > topK) hits.subList(0, topK) else hits
    }

    @Synchronized
    fun saveTagEmbeddings(modelId: String, tagVectors: Map<String, FloatArray>) {
        if (tagVectors.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            tagVectors.forEach { (tag, vector) ->
                val normalized = l2Normalize(vector)
                val cv = ContentValues().apply {
                    put("tag_name", tag)
                    put("model_id", modelId)
                    put("dim", normalized.size)
                    put("vector_blob", encodeFloatArray(normalized))
                }
                db.insertWithOnConflict(TABLE_TAG_EMBEDDINGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadTagEmbeddings(modelId: String): Map<String, FloatArray> {
        val map = LinkedHashMap<String, FloatArray>()
        readableDatabase.rawQuery(
            "SELECT tag_name, dim, vector_blob FROM $TABLE_TAG_EMBEDDINGS WHERE model_id = ?",
            arrayOf(modelId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val tag = cursor.getString(0)
                val dim = cursor.getInt(1)
                val blob = cursor.getBlob(2) ?: continue
                map[tag] = decodeFloatArray(blob, dim)
            }
        }
        return map
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.delete(TABLE_MEDIA_EMBEDDINGS, null, null)
        db.delete(TABLE_TAG_EMBEDDINGS, null, null)
    }

    private fun decodeStringList(json: String?): List<String> =
        runCatching {
            val arr = JSONArray(json ?: "[]")
            (0 until arr.length()).map { arr.optString(it, "").trim() }.filter { it.isNotEmpty() }
        }.getOrDefault(emptyList())

    companion object {
        private const val DB_NAME = "emre_vision_embeddings.db"
        private const val DB_VERSION = 1
        private const val TABLE_MEDIA_EMBEDDINGS = "media_embeddings"
        private const val TABLE_TAG_EMBEDDINGS = "tag_embeddings"

        @Volatile
        private var sharedInstance: VisionEmbeddingStore? = null

        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): VisionEmbeddingStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    VisionEmbeddingStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }

        fun l2Normalize(vector: FloatArray): FloatArray {
            var sumSq = 0.0
            for (v in vector) {
                if (v.isFinite()) sumSq += v.toDouble() * v.toDouble()
            }
            val norm = sqrt(sumSq).toFloat()
            if (norm <= 1e-12f) return FloatArray(vector.size)
            return FloatArray(vector.size) { i ->
                val v = vector[i]
                if (v.isFinite()) v / norm else 0f
            }
        }

        fun dotProduct(a: FloatArray, b: FloatArray): Float {
            val len = minOf(a.size, b.size)
            var sum = 0f
            for (i in 0 until len) {
                sum += a[i] * b[i]
            }
            return sum
        }

        fun encodeFloatArray(values: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in values) buf.putFloat(v)
            return buf.array()
        }

        fun decodeFloatArray(bytes: ByteArray, expectedDim: Int): FloatArray {
            val count = minOf(expectedDim, bytes.size / 4)
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(count) { buf.getFloat() }
        }
    }
}
