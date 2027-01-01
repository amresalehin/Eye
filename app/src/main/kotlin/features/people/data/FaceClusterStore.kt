package com.amresalehin.emre.people.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emre.people.engine.RawFaceDetection
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class FaceClusterStoreDbHolder {
    lateinit var helper: SQLiteOpenHelper
    val readableDb: () -> SQLiteDatabase = { helper.readableDatabase }
    val writableDb: () -> SQLiteDatabase = { helper.writableDatabase }
}

internal class FaceClusterStoreDelegates(
    appContext: Context,
    dbHolder: FaceClusterStoreDbHolder
) {
    private val cache = FaceClusterCache(
        appContext = appContext,
        readableDb = dbHolder.readableDb,
        writableDb = dbHolder.writableDb
    )

    private val queryDao = FacePeopleQueryDao(
        appContext = appContext,
        readableDb = dbHolder.readableDb,
        writableDb = dbHolder.writableDb,
        cache = cache
    )

    private val ingestionDao = FaceIngestionDao(
        appContext = appContext,
        readableDb = dbHolder.readableDb,
        writableDb = dbHolder.writableDb,
        cache = cache,
        queryDao = queryDao
    )

    private val correctionsDao = FaceCorrectionHistoryDao(
        appContext = appContext,
        readableDb = dbHolder.readableDb,
        writableDb = dbHolder.writableDb,
        cache = cache
    )

    private val mutationDao = FacePersonMutationDao(
        appContext = appContext,
        readableDb = dbHolder.readableDb,
        writableDb = dbHolder.writableDb,
        cache = cache,
        queryDao = queryDao,
        correctionsDao = correctionsDao
    )

    private val petDao = FacePetClusteringDao(
        writableDb = dbHolder.writableDb,
        cache = cache,
        queryDao = queryDao
    )

    private val suggestionsEngine = FaceSuggestionsEngine(
        appContext = appContext,
        readableDb = dbHolder.readableDb,
        writableDb = dbHolder.writableDb,
        cache = cache,
        queryDao = queryDao,
        mutationDao = mutationDao
    )

    private val socialGraphDao = FaceSocialGraphDao(
        appContext = appContext,
        readableDb = dbHolder.readableDb,
        writableDb = dbHolder.writableDb,
        cache = cache,
        queryDao = queryDao
    )

    val ingestionAdapter = FaceClusterIngestionAdapter(ingestionDao)
    val queryAdapter = FaceClusterPeopleQueryAdapter(appContext, cache, queryDao)
    val mutationAdapter = FaceClusterMutationAdapter(appContext, mutationDao)
    val suggestionsAdapter = FaceClusterSuggestionsAdapter(appContext, suggestionsEngine, correctionsDao)
    val socialAndPetAdapter = FaceClusterSocialAndPetAdapter(appContext, socialGraphDao, petDao)
}

/**
 * Public facade for Emre's engine-isolated SQLite face & people store (`face_index.db`).
 *
 * Delegates domain responsibilities to focused single-responsibility collaborators:
 * - [FaceClusterSchema] for SQLite DDL, PRAGMAs, and schema migrations
 * - [FaceClusterCache] for in-memory & snapshot caching and cache invalidation
 * - [FacePeopleQueryDao] for people/face reads, portrait selection, and media indexes
 * - [FaceIngestionDao] for face detection persistence, clustering, and indexing snapshots
 * - [FacePersonMutationDao] for rename, hide, pin, merge, assign, split, and manual tags
 * - [FacePetClusteringDao] for pet tagging and pet detection clustering
 * - [FaceSuggestionsEngine] for Merge Suggestions and per-person Review Suggestions
 * - [FaceCorrectionHistoryDao] for correction audit logging and atomic undo
 * - [FaceSocialGraphDao] for "Me", relations, facts/aliases, co-appearances, and NL queries
 */
class FaceClusterStore private constructor(
    context: Context,
    dbHolder: FaceClusterStoreDbHolder,
    delegates: FaceClusterStoreDelegates
) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION),
    FaceClusterIngestionContract by delegates.ingestionAdapter,
    FaceClusterPeopleQueryContract by delegates.queryAdapter,
    FaceClusterMutationContract by delegates.mutationAdapter,
    FaceClusterSuggestionsContract by delegates.suggestionsAdapter,
    FaceClusterSocialAndPetContract by delegates.socialAndPetAdapter {

    private constructor(context: Context, dbHolder: FaceClusterStoreDbHolder) : this(
        context = context,
        dbHolder = dbHolder,
        delegates = FaceClusterStoreDelegates(context.applicationContext, dbHolder)
    )

    private constructor(context: Context) : this(
        context = context,
        dbHolder = FaceClusterStoreDbHolder()
    )

    override val appContext: Context = context.applicationContext

    init {
        dbHolder.helper = this
    }

    data class MediaIndexedInfo(
        val mediaUri: String,
        val engineId: String,
        val status: String,
        val faceCount: Int,
        val errorMessage: String?,
        val indexedAt: Long
    )

    data class EngineIndexingSnapshot(
        val indexedCount: Int,
        val mediaWithFacesCount: Int,
        val totalFacesCount: Int,
        val failedCount: Int,
        val failedMedia: List<Pair<String, String>>
    )

    data class MediaFacesBatchEntry(
        val mediaUri: String,
        val detections: List<RawFaceDetection>,
        val creationTimeMs: Long = System.currentTimeMillis(),
        val mediaModifiedSec: Long = 0L,
        val status: String = "DONE",
        val errorMessage: String? = null,
        val assignedClusterIds: List<String?> = emptyList()
    )


    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        FaceClusterSchema.configureDatabase(db)
    }

    override fun onCreate(db: SQLiteDatabase) {
        FaceClusterSchema.onCreate(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        FaceClusterSchema.ensureSchemaAndMigrate(db)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        FaceClusterSchema.ensureSchemaAndMigrate(db)
    }


    companion object {
        const val DB_NAME = "face_index.db"
        const val DATABASE_NAME = DB_NAME
        private const val DB_VERSION = 9

        @Volatile private var instance: FaceClusterStore? = null

        fun getInstance(context: Context): FaceClusterStore {
            return instance ?: synchronized(this) {
                instance ?: FaceClusterStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }

        internal fun encodeFloatArray(arr: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in arr) buf.putFloat(v)
            return buf.array()
        }

        internal fun decodeFloatArray(bytes: ByteArray?): FloatArray {
            if (bytes == null || bytes.size < 4) return FloatArray(0)
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bytes.size / 4) { buf.float }
        }

        fun normalize(vec: FloatArray): FloatArray {
            if (vec.isEmpty()) return FloatArray(0)
            var sumSq = 0.0
            for (v in vec) {
                if (!v.isFinite()) return FloatArray(vec.size)
                sumSq += v.toDouble() * v.toDouble()
            }
            val norm = kotlin.math.sqrt(sumSq)
            if (norm <= 1e-12) return FloatArray(vec.size)
            return FloatArray(vec.size) { i -> (vec[i] / norm).toFloat() }
        }

        fun cosineDistance(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 1f
            var dot = 0.0
            for (i in a.indices) dot += a[i].toDouble() * b[i].toDouble()
            return (1.0 - dot.coerceIn(-1.0, 1.0)).toFloat()
        }
    }
}
