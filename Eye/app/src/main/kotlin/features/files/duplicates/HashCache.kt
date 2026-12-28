package com.amresalehin.emregallery.files.duplicates

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.files.disktree.*

/**
 * Bulk RAM-backed SQLite hash cache:
 * - Loads an algorithm partition in ONE SELECT before workers start.
 * - Lock-free O(1) reads from ConcurrentHashMap across all parallel workers.
 * - Flushes only dirty entries in ONE batched transaction at scan end.
 */
internal class DuplicateHashCacheDb(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS hash_cache (
                path TEXT NOT NULL,
                algo TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                mtime_ms INTEGER NOT NULL,
                prehash TEXT,
                full_hash TEXT,
                PRIMARY KEY (path, algo)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_hash_cache_algo ON hash_cache(algo)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS hash_cache")
        onCreate(db)
    }

    fun loadPartition(algo: String): ConcurrentHashMap<String, CachedHashEntry> {
        val map = ConcurrentHashMap<String, CachedHashEntry>()
        runCatching {
            readableDatabase.query(
                "hash_cache",
                arrayOf("path", "size_bytes", "mtime_ms", "prehash", "full_hash"),
                "algo = ?",
                arrayOf(algo),
                null,
                null,
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    map[cursor.getString(0)] = CachedHashEntry(
                        sizeBytes = cursor.getLong(1),
                        mtimeMillis = cursor.getLong(2),
                        prehash = if (cursor.isNull(3)) null else cursor.getString(3),
                        fullHash = if (cursor.isNull(4)) null else cursor.getString(4)
                    )
                }
            }
        }
        return map
    }

    fun flushDirty(algo: String, dirty: Map<String, CachedHashEntry>) {
        if (dirty.isEmpty()) return
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                val values = ContentValues()
                for ((path, entry) in dirty) {
                    values.clear()
                    values.put("path", path)
                    values.put("algo", algo)
                    values.put("size_bytes", entry.sizeBytes)
                    values.put("mtime_ms", entry.mtimeMillis)
                    values.put("prehash", entry.prehash)
                    values.put("full_hash", entry.fullHash)
                    db.insertWithOnConflict("hash_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun clearAll() {
        runCatching {
            writableDatabase.delete("hash_cache", null, null)
        }
    }

    companion object {
        private const val DB_NAME = "eye_duplicate_hash_cache.db"
        private const val DB_VERSION = 2
    }
}

internal class BulkCacheSession(
    private val db: DuplicateHashCacheDb?,
    private val algo: String
) {
    private val entries: ConcurrentHashMap<String, CachedHashEntry> =
        db?.loadPartition(algo) ?: ConcurrentHashMap()
    private val dirty = ConcurrentHashMap<String, CachedHashEntry>()

    fun getValid(path: String, sizeBytes: Long, mtimeMillis: Long): CachedHashEntry? {
        val hit = entries[path] ?: return null
        return if (hit.sizeBytes == sizeBytes && hit.mtimeMillis == mtimeMillis) hit else null
    }

    fun put(path: String, sizeBytes: Long, mtimeMillis: Long, prehash: String?, fullHash: String?) {
        val prev = entries[path]
        val merged = CachedHashEntry(
            sizeBytes = sizeBytes,
            mtimeMillis = mtimeMillis,
            prehash = prehash ?: if (prev?.sizeBytes == sizeBytes && prev.mtimeMillis == mtimeMillis) prev.prehash else null,
            fullHash = fullHash ?: if (prev?.sizeBytes == sizeBytes && prev.mtimeMillis == mtimeMillis) prev.fullHash else null
        )
        entries[path] = merged
        dirty[path] = merged
    }

    fun flush() {
        db?.flushDirty(algo, dirty)
    }
}

/** Singleton SQLite hash-cache holder for [DuplicateFinderEngine]. */
internal object DuplicateHashCacheManager {

    @Volatile
    private var cacheDb: DuplicateHashCacheDb? = null

    fun getCacheDb(context: Context?): DuplicateHashCacheDb? {
        val appCtx = context?.applicationContext ?: return null
        return cacheDb ?: synchronized(this) {
            cacheDb ?: DuplicateHashCacheDb(appCtx).also { cacheDb = it }
        }
    }

    fun clearPersistentCache(context: Context?) {
        getCacheDb(context)?.clearAll()
    }
}
