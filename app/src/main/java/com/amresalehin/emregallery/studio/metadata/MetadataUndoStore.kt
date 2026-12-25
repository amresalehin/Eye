package com.amresalehin.emregallery.studio.metadata

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Snapshot of a media item's pre-edit metadata state so single or bulk edits can be
 * reverted atomically by [batchId].
 */
data class MetadataUndoSnapshot(
    val id: Long = 0L,
    val batchId: String,
    val batchSummary: String,
    val createdAtMillis: Long,
    val mediaUri: String,
    val mediaName: String,
    val title: String,
    val description: String,
    val author: String,
    val copyright: String,
    val rating: Int?,
    val label: String,
    val keywords: List<String>,
    val captureDateMillis: Long?,
    val offsetTimeOriginal: String,
    val latitude: Double?,
    val longitude: Double?,
    val altitudeMeters: Double?,
    val city: String,
    val state: String,
    val country: String,
    val hadSidecarXmp: Boolean,
    val sidecarXmpPath: String,
    val previousSidecarXml: String?,
    val writeMode: MetadataWriteMode,
    val wroteEmbedded: Boolean = writeMode != MetadataWriteMode.SIDECAR_ONLY
)

data class MetadataUndoBatchSummary(
    val batchId: String,
    val summary: String,
    val createdAtMillis: Long,
    val itemCount: Int
)

/**
 * Persistent WAL-mode SQLite undo journal (`emre_metadata_undo.db`) modeled after
 * `FaceClusterStore`'s `correction_history` table.
 */
class MetadataUndoStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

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
            CREATE TABLE IF NOT EXISTS $TABLE_UNDO (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                batch_id TEXT NOT NULL,
                batch_summary TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                media_uri TEXT NOT NULL,
                media_name TEXT NOT NULL DEFAULT '',
                snapshot_json TEXT NOT NULL,
                reverted INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_undo_batch ON $TABLE_UNDO(batch_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_undo_created ON $TABLE_UNDO(created_at_ms DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_UNDO")
        onCreate(db)
    }

    fun newBatchId(): String = UUID.randomUUID().toString()

    fun recordSnapshots(snapshots: List<MetadataUndoSnapshot>) {
        if (snapshots.isEmpty()) return
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (snap in snapshots) {
                    val cv = ContentValues().apply {
                        put("batch_id", snap.batchId)
                        put("batch_summary", snap.batchSummary)
                        put("created_at_ms", snap.createdAtMillis)
                        put("media_uri", snap.mediaUri)
                        put("media_name", snap.mediaName)
                        put("snapshot_json", serializeSnapshot(snap))
                        put("reverted", 0)
                    }
                    db.insert(TABLE_UNDO, null, cv)
                }
                // Keep journal bounded to most recent 100 batches
                db.execSQL(
                    """
                    DELETE FROM $TABLE_UNDO WHERE batch_id NOT IN (
                        SELECT batch_id FROM (
                            SELECT batch_id, MAX(created_at_ms) AS ts
                            FROM $TABLE_UNDO
                            WHERE reverted = 0
                            GROUP BY batch_id
                            ORDER BY ts DESC
                            LIMIT 100
                        )
                    )
                    """.trimIndent()
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun listRecentBatches(limit: Int = 30): List<MetadataUndoBatchSummary> {
        val result = ArrayList<MetadataUndoBatchSummary>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT batch_id, batch_summary, MAX(created_at_ms) AS ts, COUNT(*) AS cnt
                FROM $TABLE_UNDO
                WHERE reverted = 0
                GROUP BY batch_id
                ORDER BY ts DESC, MAX(rowid) DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(limit.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    result.add(
                        MetadataUndoBatchSummary(
                            batchId = c.getString(0),
                            summary = c.getString(1),
                            createdAtMillis = c.getLong(2),
                            itemCount = c.getInt(3)
                        )
                    )
                }
            }
        }
        return result
    }

    fun getSnapshotsForBatch(batchId: String): List<MetadataUndoSnapshot> {
        val list = ArrayList<MetadataUndoSnapshot>()
        runCatching {
            readableDatabase.query(
                TABLE_UNDO,
                arrayOf("id", "batch_id", "batch_summary", "created_at_ms", "media_uri", "media_name", "snapshot_json"),
                "batch_id = ? AND reverted = 0",
                arrayOf(batchId),
                null, null, "id DESC"
            ).use { c ->
                while (c.moveToNext()) {
                    deserializeSnapshot(
                        id = c.getLong(0),
                        batchId = c.getString(1),
                        batchSummary = c.getString(2),
                        createdAtMillis = c.getLong(3),
                        mediaUri = c.getString(4),
                        mediaName = c.getString(5),
                        json = c.getString(6)
                    )?.let { list.add(it) }
                }
            }
        }
        return list
    }

    fun markBatchReverted(batchId: String) {
        runCatching {
            val cv = ContentValues().apply { put("reverted", 1) }
            writableDatabase.update(TABLE_UNDO, cv, "batch_id = ?", arrayOf(batchId))
        }
    }

    fun clearAll() {
        runCatching {
            val db = writableDatabase
            db.delete(TABLE_UNDO, null, null)
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.execSQL("VACUUM")
        }
    }

    private fun serializeSnapshot(s: MetadataUndoSnapshot): String = JSONObject().apply {
        put("title", s.title)
        put("description", s.description)
        put("author", s.author)
        put("copyright", s.copyright)
        s.rating?.let { put("rating", it) }
        put("label", s.label)
        put("keywords", JSONArray(s.keywords))
        s.captureDateMillis?.let { put("captureDateMillis", it) }
        put("offsetTimeOriginal", s.offsetTimeOriginal)
        s.latitude?.let { put("latitude", it) }
        s.longitude?.let { put("longitude", it) }
        s.altitudeMeters?.let { put("altitudeMeters", it) }
        put("city", s.city)
        put("state", s.state)
        put("country", s.country)
        put("hadSidecarXmp", s.hadSidecarXmp)
        put("sidecarXmpPath", s.sidecarXmpPath)
        s.previousSidecarXml?.let { put("previousSidecarXml", it) }
        put("writeMode", s.writeMode.name)
        put("wroteEmbedded", s.wroteEmbedded)
    }.toString()

    private fun deserializeSnapshot(
        id: Long,
        batchId: String,
        batchSummary: String,
        createdAtMillis: Long,
        mediaUri: String,
        mediaName: String,
        json: String
    ): MetadataUndoSnapshot? = runCatching {
        val j = JSONObject(json)
        val kw = ArrayList<String>()
        val arr = j.optJSONArray("keywords")
        if (arr != null) {
            for (i in 0 until arr.length()) kw.add(arr.optString(i))
        }
        MetadataUndoSnapshot(
            id = id,
            batchId = batchId,
            batchSummary = batchSummary,
            createdAtMillis = createdAtMillis,
            mediaUri = mediaUri,
            mediaName = mediaName,
            title = j.optString("title"),
            description = j.optString("description"),
            author = j.optString("author"),
            copyright = j.optString("copyright"),
            rating = if (j.has("rating")) j.optInt("rating") else null,
            label = j.optString("label"),
            keywords = kw,
            captureDateMillis = if (j.has("captureDateMillis")) j.optLong("captureDateMillis") else null,
            offsetTimeOriginal = j.optString("offsetTimeOriginal"),
            latitude = if (j.has("latitude")) j.optDouble("latitude") else null,
            longitude = if (j.has("longitude")) j.optDouble("longitude") else null,
            altitudeMeters = if (j.has("altitudeMeters")) j.optDouble("altitudeMeters") else null,
            city = j.optString("city"),
            state = j.optString("state"),
            country = j.optString("country"),
            hadSidecarXmp = j.optBoolean("hadSidecarXmp", false),
            sidecarXmpPath = j.optString("sidecarXmpPath"),
            previousSidecarXml = if (j.has("previousSidecarXml")) j.optString("previousSidecarXml") else null,
            writeMode = runCatching { MetadataWriteMode.valueOf(j.optString("writeMode")) }
                .getOrDefault(MetadataWriteMode.AUTO),
            wroteEmbedded = run {
                val mode = runCatching { MetadataWriteMode.valueOf(j.optString("writeMode")) }
                    .getOrDefault(MetadataWriteMode.AUTO)
                if (j.has("wroteEmbedded")) {
                    j.optBoolean("wroteEmbedded", mode != MetadataWriteMode.SIDECAR_ONLY)
                } else {
                    mode != MetadataWriteMode.SIDECAR_ONLY
                }
            }
        )
    }.getOrNull()

    companion object {
        const val DB_NAME = "emre_metadata_undo.db"
        private const val DB_VERSION = 1
        private const val TABLE_UNDO = "metadata_undo_journal"

        @Volatile
        private var instance: MetadataUndoStore? = null

        fun getInstance(context: Context): MetadataUndoStore =
            instance ?: synchronized(this) {
                instance ?: MetadataUndoStore(context.applicationContext).also { instance = it }
            }

        fun clearIfPresent(context: Context) {
            val appCtx = context.applicationContext
            val dbFile = appCtx.getDatabasePath(DB_NAME)
            if (instance == null && !dbFile.exists()) return
            getInstance(appCtx).clearAll()
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                instance?.let { runCatching { it.close() } }
                instance = null
            }
        }
    }
}
