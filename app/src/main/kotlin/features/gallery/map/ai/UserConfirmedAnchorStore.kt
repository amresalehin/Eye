package com.amresalehin.emre.gallery.map

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Persistent on-device SQLite store (`emre_confirmed_geo_anchors.db`) powering Emre's
 * Human-in-the-Loop Visual Anchor Feedback Loop (works for both indoor and outdoor photos):
 *
 * 1. `confirmed_anchors`: Every photo whose AI estimate (or manual pin) the user explicitly
 *    confirmed is promoted to a verified Ground-Truth Anchor for future VPR & temporal matching.
 * 2. `rejected_locations`: Negative feedback guard — if the user taps "Wrong" on an estimate,
 *    that coordinate radius is suppressed for that photo so Emre never repeats the mistake.
 */
class UserConfirmedAnchorStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    data class ConfirmedAnchorRecord(
        val mediaUri: String,
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Double,
        val placeName: String?,
        val sourceKey: String,
        val confirmedAtMillis: Long
    )

    data class RejectedLocationRecord(
        val mediaUri: String,
        val latitude: Double,
        val longitude: Double,
        val suppressRadiusMeters: Double,
        val rejectedAtMillis: Long
    )

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        try {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
        } catch (_: Throwable) {}
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CONFIRMED (
                media_uri TEXT PRIMARY KEY NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                accuracy_meters REAL NOT NULL DEFAULT 35.0,
                place_name TEXT NOT NULL DEFAULT '',
                source_key TEXT NOT NULL DEFAULT 'user_confirmed',
                confirmed_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_REJECTED (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                media_uri TEXT NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                suppress_radius_meters REAL NOT NULL DEFAULT 1500.0,
                rejected_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_rejected_media_uri ON $TABLE_REJECTED(media_uri)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun recordConfirmations(records: List<ConfirmedAnchorRecord>) {
        if (records.isEmpty()) return
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (r in records) {
                    val cv = ContentValues().apply {
                        put("media_uri", r.mediaUri)
                        put("latitude", r.latitude)
                        put("longitude", r.longitude)
                        put("accuracy_meters", r.accuracyMeters.coerceIn(10.0, 2_000.0))
                        put("place_name", r.placeName.orEmpty())
                        put("source_key", r.sourceKey)
                        put("confirmed_at_ms", r.confirmedAtMillis)
                    }
                    db.insertWithOnConflict(TABLE_CONFIRMED, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (_: Throwable) {}
    }

    fun deleteConfirmed(uris: Collection<String>) {
        if (uris.isEmpty()) return
        val distinct = uris.distinct()
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                distinct.chunked(500).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.delete(TABLE_CONFIRMED, "media_uri IN ($placeholders)", chunk.toTypedArray())
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            runCatching {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        } catch (_: Throwable) {}
    }

    @Synchronized
    fun clearAllConfirmed(): Int {
        var deleted = 0
        try {
            val db = writableDatabase
            deleted = db.delete(TABLE_CONFIRMED, null, null)
            runCatching {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        } catch (_: Throwable) {}
        return deleted
    }

    fun recordRejection(
        mediaUri: String,
        latitude: Double,
        longitude: Double,
        suppressRadiusMeters: Double = DEFAULT_SUPPRESS_RADIUS_METERS
    ) {
        if (mediaUri.isBlank() || !CustomMapPlace.isValidCoordinate(latitude, longitude)) return
        try {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("media_uri", mediaUri)
                put("latitude", latitude)
                put("longitude", longitude)
                put("suppress_radius_meters", suppressRadiusMeters.coerceIn(250.0, 25_000.0))
                put("rejected_at_ms", System.currentTimeMillis())
            }
            db.insert(TABLE_REJECTED, null, cv)
        } catch (_: Throwable) {}
    }

    fun loadAllConfirmed(): List<ConfirmedAnchorRecord> {
        val list = ArrayList<ConfirmedAnchorRecord>()
        try {
            readableDatabase.query(TABLE_CONFIRMED, null, null, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    list.add(
                        ConfirmedAnchorRecord(
                            mediaUri = c.getString(0),
                            latitude = c.getDouble(1),
                            longitude = c.getDouble(2),
                            accuracyMeters = c.getDouble(3),
                            placeName = c.getString(4).takeIf { it.isNotBlank() },
                            sourceKey = c.getString(5),
                            confirmedAtMillis = c.getLong(6)
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
        return list
    }

    fun loadAllRejectionsByUri(): Map<String, List<RejectedLocationRecord>> {
        val map = HashMap<String, MutableList<RejectedLocationRecord>>()
        try {
            readableDatabase.query(TABLE_REJECTED, null, null, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    val rec = RejectedLocationRecord(
                        mediaUri = c.getString(1),
                        latitude = c.getDouble(2),
                        longitude = c.getDouble(3),
                        suppressRadiusMeters = c.getDouble(4),
                        rejectedAtMillis = c.getLong(5)
                    )
                    map.getOrPut(rec.mediaUri) { ArrayList(2) }.add(rec)
                }
            }
        } catch (_: Throwable) {}
        return map
    }

    fun loadRejectionsForMedia(mediaUri: String): List<RejectedLocationRecord> {
        val list = ArrayList<RejectedLocationRecord>()
        try {
            readableDatabase.query(
                TABLE_REJECTED,
                null,
                "media_uri = ?",
                arrayOf(mediaUri),
                null,
                null,
                null
            ).use { c ->
                while (c.moveToNext()) {
                    list.add(
                        RejectedLocationRecord(
                            mediaUri = c.getString(1),
                            latitude = c.getDouble(2),
                            longitude = c.getDouble(3),
                            suppressRadiusMeters = c.getDouble(4),
                            rejectedAtMillis = c.getLong(5)
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
        return list
    }

    companion object {
        private const val DB_NAME = "emre_confirmed_geo_anchors.db"
        private const val DB_VERSION = 1
        private const val TABLE_CONFIRMED = "confirmed_anchors"
        private const val TABLE_REJECTED = "rejected_locations"
        const val DEFAULT_SUPPRESS_RADIUS_METERS = 1_500.0

        @Volatile
        private var instance: UserConfirmedAnchorStore? = null

        fun getInstance(context: Context): UserConfirmedAnchorStore {
            return instance ?: synchronized(this) {
                instance ?: UserConfirmedAnchorStore(context.applicationContext).also { instance = it }
            }
        }

        /**
         * Pure deterministic check (unit-testable): returns true if `(latitude, longitude)` falls
         * inside any user-rejected suppression radius for the target media item.
         */
        fun isLocationRejected(
            latitude: Double,
            longitude: Double,
            rejections: List<RejectedLocationRecord>
        ): Boolean {
            if (rejections.isEmpty()) return false
            return rejections.any { rej ->
                CustomMapPlace.haversineMeters(latitude, longitude, rej.latitude, rej.longitude) <= rej.suppressRadiusMeters
            }
        }
    }
}
