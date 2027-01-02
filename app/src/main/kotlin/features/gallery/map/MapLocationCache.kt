package com.amresalehin.emre.gallery.map

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.osmdroid.util.GeoPoint
import java.io.File
import com.amresalehin.emre.core.catalog.MediaItem

/**
 * Explicit location access state so permission-blocked reads are never conflated with confirmed missing GPS.
 */
enum class PhotoLocationAccessState {
    LOCATED,
    CONFIRMED_NO_GPS,
    LOCATION_NOT_ACCESSIBLE
}

/**
 * Persistent SQLite cache for image and video GPS metadata, including media with no GPS coordinates.
 */
class PhotoMapLocationCache(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "photo_map_locations.db", null, 5) {

    data class CachedLocation(
        val point: GeoPoint?,
        val source: String = SOURCE_EXIF,
        val accuracyMeters: Double? = null
    ) {
        val isEstimated: Boolean
            get() = source.startsWith("estimated") ||
                source == "visit_lock" ||
                source == "rts_knot" ||
                source == "rts_interpolated" ||
                source == "rts_boundary"

        val isUnconfirmedAiEstimated: Boolean
            get() = source.startsWith("estimated_ai_")

        val isAiEstimated: Boolean
            get() = source.startsWith("estimated_ai_") ||
                source.startsWith("user_confirmed_ai_")
    }
    data class CachedGeocodePlace(val placeName: String, val subtitle: String = "")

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
            "CREATE TABLE IF NOT EXISTS photo_locations (uri TEXT PRIMARY KEY NOT NULL, latitude REAL, longitude REAL, source TEXT NOT NULL DEFAULT 'exif', accuracy_meters REAL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS geocode_cache (bucket_key TEXT PRIMARY KEY NOT NULL, place_name TEXT NOT NULL, subtitle TEXT NOT NULL DEFAULT '')"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) {
            db.execSQL("DROP TABLE IF EXISTS photo_locations")
        }
        onCreate(db)
        if (oldVersion in 3..4) {
            runCatching { db.execSQL("ALTER TABLE photo_locations ADD COLUMN source TEXT NOT NULL DEFAULT 'exif'") }
            runCatching { db.execSQL("ALTER TABLE photo_locations ADD COLUMN accuracy_meters REAL") }
        }
    }

    /**
     * Deletes cached "no GPS" rows (where latitude IS NULL) without discarding already-located photos,
     * used when ACCESS_MEDIA_LOCATION permission is granted or revoked.
     */
    @Synchronized
    fun invalidateUnlocatedEntries() {
        runCatching {
            writableDatabase.delete("photo_locations", "latitude IS NULL OR longitude IS NULL", null)
            notifyChanged()
        }
    }

    @Synchronized
    fun clearAll() {
        runCatching {
            val db = writableDatabase
            db.delete("photo_locations", null, null)
            db.delete("geocode_cache", null, null)
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.execSQL("VACUUM")
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            notifyChanged()
        }
    }

    fun loadAllGeocodeBuckets(): Map<String, CachedGeocodePlace> {
        val result = HashMap<String, CachedGeocodePlace>()
        runCatching {
            readableDatabase.query(
                "geocode_cache",
                arrayOf("bucket_key", "place_name", "subtitle"),
                null, null, null, null, null
            ).use { cursor ->
                val keyCol = cursor.getColumnIndexOrThrow("bucket_key")
                val nameCol = cursor.getColumnIndexOrThrow("place_name")
                val subCol = cursor.getColumnIndexOrThrow("subtitle")
                while (cursor.moveToNext()) {
                    val key = cursor.getString(keyCol)
                    val name = cursor.getString(nameCol)
                    val sub = cursor.getString(subCol) ?: ""
                    result[key] = CachedGeocodePlace(placeName = name, subtitle = sub)
                }
            }
        }
        return result
    }

    @Synchronized
    fun saveGeocodeBucket(bucketKey: String, placeName: String, subtitle: String = "") {
        runCatching {
            val values = ContentValues().apply {
                put("bucket_key", bucketKey)
                put("place_name", placeName)
                put("subtitle", subtitle)
            }
            writableDatabase.insertWithOnConflict(
                "geocode_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    @Synchronized
    fun deleteBatch(uris: Collection<String>) {
        if (uris.isEmpty()) return
        val distinct = uris.distinct()
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                distinct.chunked(500).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.delete("photo_locations", "uri IN ($placeholders)", chunk.toTypedArray())
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            runCatching {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
            notifyChanged()
        }
    }

    /**
     * Atomically clears AI-estimated coordinates directly in SQLite and checkpoints the WAL.
     *
     * Unconfirmed AI rows (`estimated_ai_%`) are reset in-place to `(NULL, NULL, 'exif', NULL)`
     * so they are immediately unlocated while staying marked as EXIF-scanned (preventing
     * unnecessary full EXIF re-scans). When [includeUserConfirmed] is true, `user_confirmed_ai_%`
     * rows are deleted so any real EXIF GPS written to disk can still be re-read on demand while
     * map-only AI pins are removed from the cache.
     */
    @Synchronized
    fun clearAiEstimatedEntries(includeUserConfirmed: Boolean): Set<String> {
        val clearedUris = LinkedHashSet<String>()
        runCatching {
            val db = writableDatabase
            val whereClause = if (includeUserConfirmed) {
                "source LIKE 'estimated_ai_%' OR source LIKE 'user_confirmed_ai_%'"
            } else {
                "source LIKE 'estimated_ai_%'"
            }
            db.beginTransaction()
            try {
                db.query(
                    "photo_locations",
                    arrayOf("uri"),
                    whereClause,
                    null,
                    null,
                    null,
                    null
                ).use { cursor ->
                    val uriCol = cursor.getColumnIndexOrThrow("uri")
                    while (cursor.moveToNext()) {
                        clearedUris.add(cursor.getString(uriCol))
                    }
                }
                if (clearedUris.isNotEmpty()) {
                    db.execSQL(
                        "UPDATE photo_locations SET latitude = NULL, longitude = NULL, source = ?, accuracy_meters = NULL WHERE source LIKE 'estimated_ai_%'",
                        arrayOf(SOURCE_EXIF)
                    )
                    if (includeUserConfirmed) {
                        db.delete("photo_locations", "source LIKE 'user_confirmed_ai_%'", null)
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (clearedUris.isNotEmpty()) {
                runCatching {
                    db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                }
                notifyChanged()
            }
        }
        return clearedUris
    }

    fun loadAll(): Map<String, CachedLocation> {
        val result = mutableMapOf<String, CachedLocation>()
        readableDatabase.query(
            "photo_locations", arrayOf("uri", "latitude", "longitude", "source", "accuracy_meters"),
            null, null, null, null, null
        ).use { cursor ->
            val uriColumn = cursor.getColumnIndexOrThrow("uri")
            val latitudeColumn = cursor.getColumnIndexOrThrow("latitude")
            val longitudeColumn = cursor.getColumnIndexOrThrow("longitude")
            val sourceColumn = cursor.getColumnIndex("source")
            val accuracyColumn = cursor.getColumnIndex("accuracy_meters")
            while (cursor.moveToNext()) {
                val uri = cursor.getString(uriColumn)
                val hasCoordinates = !cursor.isNull(latitudeColumn) && !cursor.isNull(longitudeColumn)
                val point = if (!hasCoordinates) {
                    null
                } else {
                    val lat = cursor.getDouble(latitudeColumn)
                    val lon = cursor.getDouble(longitudeColumn)
                    if (
                        lat.isFinite() && lon.isFinite() &&
                        lat in -90.0..90.0 && lon in -180.0..180.0 &&
                        !(lat == 0.0 && lon == 0.0)
                    ) {
                        GeoPoint(lat, lon)
                    } else {
                        null
                    }
                }

                // Old builds could cache (0, 0) as a real GPS coordinate. Do not turn
                // an invalid coordinate into a permanent "no GPS" cache entry: omit it
                // so the next scan re-reads the source metadata.
                if (hasCoordinates && point == null) continue
                val source = if (sourceColumn >= 0 && !cursor.isNull(sourceColumn)) {
                    cursor.getString(sourceColumn).ifBlank { SOURCE_EXIF }
                } else {
                    SOURCE_EXIF
                }
                val accuracy = if (accuracyColumn >= 0 && !cursor.isNull(accuracyColumn)) {
                    cursor.getDouble(accuracyColumn).takeIf { it.isFinite() && it > 0.0 }
                } else {
                    null
                }
                result[uri] = CachedLocation(point = point, source = source, accuracyMeters = accuracy)
            }
        }
        return result
    }

    fun get(uri: String): CachedLocation? {
        readableDatabase.query(
            "photo_locations",
            arrayOf("latitude", "longitude", "source", "accuracy_meters"),
            "uri = ?",
            arrayOf(uri),
            null, null, null, "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val latitudeColumn = cursor.getColumnIndexOrThrow("latitude")
            val longitudeColumn = cursor.getColumnIndexOrThrow("longitude")
            val sourceColumn = cursor.getColumnIndex("source")
            val accuracyColumn = cursor.getColumnIndex("accuracy_meters")
            if (cursor.isNull(latitudeColumn) || cursor.isNull(longitudeColumn)) return null
            val lat = cursor.getDouble(latitudeColumn)
            val lon = cursor.getDouble(longitudeColumn)
            if (
                !lat.isFinite() || !lon.isFinite() ||
                lat !in -90.0..90.0 || lon !in -180.0..180.0 ||
                (lat == 0.0 && lon == 0.0)
            ) {
                return null
            }
            val source = if (sourceColumn >= 0 && !cursor.isNull(sourceColumn)) {
                cursor.getString(sourceColumn).ifBlank { SOURCE_EXIF }
            } else {
                SOURCE_EXIF
            }
            val accuracy = if (accuracyColumn >= 0 && !cursor.isNull(accuracyColumn)) {
                cursor.getDouble(accuracyColumn).takeIf { it.isFinite() && it > 0.0 }
            } else {
                null
            }
            return CachedLocation(point = GeoPoint(lat, lon), source = source, accuracyMeters = accuracy)
        }
    }

    @Synchronized
    fun save(
        uri: String,
        point: GeoPoint?,
        source: String = SOURCE_EXIF,
        accuracyMeters: Double? = null
    ) {
        val values = ContentValues().apply {
            put("uri", uri)
            if (point == null) {
                putNull("latitude")
                putNull("longitude")
                put("source", SOURCE_EXIF)
                putNull("accuracy_meters")
            } else {
                put("latitude", point.latitude)
                put("longitude", point.longitude)
                put("source", source.ifBlank { SOURCE_EXIF })
                if (accuracyMeters != null && accuracyMeters.isFinite() && accuracyMeters > 0.0) {
                    put("accuracy_meters", accuracyMeters)
                } else {
                    putNull("accuracy_meters")
                }
            }
        }
        writableDatabase.insertWithOnConflict(
            "photo_locations", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
        notifyChanged()
    }

    /**
     * Persists a batch of extracted locations in a single SQLite transaction with a compiled
     * statement, eliminating thousands of individual per-photo WAL commits during map indexing.
     */
    @Synchronized
    fun saveBatch(entries: List<Pair<String, CachedLocation?>>) {
        if (entries.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement(
                "INSERT OR REPLACE INTO photo_locations (uri, latitude, longitude, source, accuracy_meters) VALUES (?, ?, ?, ?, ?)"
            )
            try {
                for ((uri, loc) in entries) {
                    val point = loc?.point
                    stmt.clearBindings()
                    stmt.bindString(1, uri)
                    if (point == null) {
                        stmt.bindNull(2)
                        stmt.bindNull(3)
                        stmt.bindString(4, SOURCE_EXIF)
                        stmt.bindNull(5)
                    } else {
                        stmt.bindDouble(2, point.latitude)
                        stmt.bindDouble(3, point.longitude)
                        stmt.bindString(4, loc.source.ifBlank { SOURCE_EXIF })
                        val acc = loc.accuracyMeters
                        if (acc != null && acc.isFinite() && acc > 0.0) {
                            stmt.bindDouble(5, acc)
                        } else {
                            stmt.bindNull(5)
                        }
                    }
                    stmt.executeInsert()
                }
            } finally {
                stmt.close()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    /**
     * Removes negative location results so they can be re-read after media-location
     * permission becomes available. Older app versions could cache redacted EXIF data
     * as "no GPS", which is not a reliable result.
     */
    @Synchronized
    fun clearUnlocatedEntries() {
        writableDatabase.delete(
            "photo_locations",
            "latitude IS NULL OR longitude IS NULL",
            null
        )
    }

    /**
     * Invalidates old negative results exactly once when the runtime permission changes
     * from denied to granted. Permission revocation is remembered so a later grant also
     * triggers a clean re-read.
     */
    @Synchronized
    fun prepareForMediaLocationPermission(context: Context): Boolean {
        val granted = hasMediaLocationPermission(context)
        val preferences = context.getSharedPreferences(
            LOCATION_PERMISSION_PREFS,
            Context.MODE_PRIVATE
        )
        val wasGranted = preferences.getBoolean(LOCATION_PERMISSION_GRANTED, false)
        if (granted && !wasGranted) {
            clearUnlocatedEntries()
        }
        preferences.edit().putBoolean(LOCATION_PERMISSION_GRANTED, granted).apply()
        return granted
    }

    /**
     * Scans a batch of media items, caching GPS coordinates to the database.
     * Can be safely called from background services or foreground screens.
     */
    fun scanMediaBatch(
        context: Context,
        media: List<MediaItem>,
        forceRescan: Boolean = false,
        onProgress: ((scanned: Int, total: Int, located: Int) -> Unit)? = null
    ): Int {
        // Enforce background priority so this scanner never contends with the UI thread or RenderThread
        runCatching {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        }
        val items = media
        val hasLocationPermission = prepareForMediaLocationPermission(context)
        val containsMediaStoreItems = items.any {
            Uri.parse(it.uri).scheme == ContentResolver.SCHEME_CONTENT
        }
        if (!hasLocationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && containsMediaStoreItems) {
            return 0
        }
        if (forceRescan) {
            clearAll()
        }
        val scannedUris = if (forceRescan) emptySet() else loadScannedUris()
        val pending = if (forceRescan) items else items.filterNot { it.uri in scannedUris }
        if (pending.isEmpty()) return 0

        var scannedCount = 0
        var newlyLocated = 0
        var totalLocated = if (forceRescan) 0 else countLocated()

        // Process in throttled batches with batched transactions to minimize disk sync and CPU usage
        val batchSize = 25
        for (batch in pending.chunked(batchSize)) {
            // Parse media before starting the DB transaction. ContentResolver/EXIF I/O can be
            // slow; holding a write lock during it blocks other location-cache readers/writers.
            val extracted = batch.map { item ->
                item to extractLocationWithMeta(context, item.uri, isVideo = item.isVideo)
            }

            val db = writableDatabase
            db.beginTransaction()
            try {
                val stmt = db.compileStatement(
                    "INSERT OR REPLACE INTO photo_locations (uri, latitude, longitude, source, accuracy_meters) VALUES (?, ?, ?, ?, ?)"
                )
                try {
                    for ((item, loc) in extracted) {
                        val point = loc?.point
                        stmt.clearBindings()
                        stmt.bindString(1, item.uri)
                        if (point == null) {
                            stmt.bindNull(2)
                            stmt.bindNull(3)
                            stmt.bindString(4, SOURCE_EXIF)
                            stmt.bindNull(5)
                        } else {
                            stmt.bindDouble(2, point.latitude)
                            stmt.bindDouble(3, point.longitude)
                            stmt.bindString(4, loc.source.ifBlank { SOURCE_EXIF })
                            val acc = loc.accuracyMeters
                            if (acc != null && acc.isFinite() && acc > 0.0) {
                                stmt.bindDouble(5, acc)
                            } else {
                                stmt.bindNull(5)
                            }
                            newlyLocated++
                            totalLocated++
                        }
                        stmt.executeInsert()
                    }
                } finally {
                    stmt.close()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            scannedCount += batch.size
            onProgress?.invoke(scannedCount, pending.size, totalLocated)
        }
        return newlyLocated
    }

    private fun loadScannedUris(): Set<String> {
        val uris = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT uri FROM photo_locations WHERE latitude IS NULL OR (latitude BETWEEN -90.0 AND 90.0 AND longitude BETWEEN -180.0 AND 180.0 AND NOT (latitude = 0.0 AND longitude = 0.0))",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                uris.add(cursor.getString(0))
            }
        }
        return uris
    }

    private fun countLocated(): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM photo_locations WHERE latitude IS NOT NULL AND longitude IS NOT NULL AND NOT (latitude = 0.0 AND longitude = 0.0)",
            null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    companion object {
        private val _cacheVersion = MutableStateFlow(0L)
        val cacheVersion: StateFlow<Long> = _cacheVersion.asStateFlow()

        private fun notifyChanged() {
            _cacheVersion.value = _cacheVersion.value + 1L
        }

        @Volatile
        private var sharedInstance: PhotoMapLocationCache? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): PhotoMapLocationCache {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    PhotoMapLocationCache(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }

        const val DB_NAME = "photo_map_locations.db"
        const val SOURCE_EXIF = "exif"
        const val SOURCE_ESTIMATED = "estimated"

        fun clearIfPresent(context: Context) {
            val appCtx = context.applicationContext
            val dbFile = appCtx.getDatabasePath(DB_NAME)
            val walFile = File("${dbFile.path}-wal")
            val shmFile = File("${dbFile.path}-shm")
            if (!dbFile.exists() && !walFile.exists() && !shmFile.exists()) return
            getInstance(appCtx).clearAll()
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                sharedInstance?.let { runCatching { it.close() } }
                sharedInstance = null
                sharedAppContext = null
            }
        }

        private const val LOCATION_PERMISSION_PREFS = "photo_map_location_permission_state"
        private const val LOCATION_PERMISSION_GRANTED = "access_media_location_granted"

        fun classifyLocationState(
            context: Context,
            uri: String,
            cached: Map<String, CachedLocation>,
            scanComplete: Boolean
        ): PhotoLocationAccessState {
            val entry = cached[uri]
            if (entry?.point != null) return PhotoLocationAccessState.LOCATED
            if (!hasMediaLocationPermission(context)) return PhotoLocationAccessState.LOCATION_NOT_ACCESSIBLE
            return if (scanComplete && entry != null) {
                PhotoLocationAccessState.CONFIRMED_NO_GPS
            } else {
                PhotoLocationAccessState.LOCATION_NOT_ACCESSIBLE
            }
        }

        fun hasMediaLocationPermission(context: Context): Boolean {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_MEDIA_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
        }

        private val ISO_6709_REGEX = Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)")
        /**
         * Safely extracts latitude and longitude from an image URI's EXIF data or video metadata.
         * Handles unredacted MediaStore URIs (via ACCESS_MEDIA_LOCATION and MediaStore.setRequireOriginal),
         * seekable FileDescriptors, stream fallbacks, and ISO 6709 coordinates.
         */
        fun extractLocation(
            context: Context,
            uriString: String,
            isVideo: Boolean = false
        ): GeoPoint? = extractLocationWithMeta(context, uriString, isVideo)?.point

        fun extractLocationWithMeta(
            context: Context,
            uriString: String,
            isVideo: Boolean = false
        ): CachedLocation? {
            val uri = Uri.parse(uriString)

            // On Android 10+ (API 29+), content URIs require MediaStore.setRequireOriginal(uri)
            // with ACCESS_MEDIA_LOCATION to prevent stripping of EXIF GPS coordinates.
            val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == ContentResolver.SCHEME_CONTENT) {
                runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
            } else {
                uri
            }

            // Videos store ISO 6709 coordinates in container metadata, not JPEG/TIFF EXIF.
            // Skip ExifInterface entirely for videos to avoid up to 4 failed stream/FD opens per video.
            if (!isVideo) {
                // Direct local file support
                if (uri.scheme == null || uri.scheme == ContentResolver.SCHEME_FILE) {
                    val path = uri.path ?: uriString
                    val file = File(path)
                    if (file.exists() && file.canRead()) {
                        val directLoc = runCatching {
                            val exif = ExifInterface(file)
                            getCachedLocationFromExif(exif)
                        }.getOrNull()
                        if (directLoc != null) return directLoc
                    }
                }

                // 1. Try ExifInterface with FileDescriptor (handles seekable streams correctly for TIFF/EXIF headers)
                var parsedCleanly = false
                val fromFd = runCatching {
                    context.contentResolver.openFileDescriptor(targetUri, "r")?.use { pfd ->
                        val exif = ExifInterface(pfd.fileDescriptor)
                        parsedCleanly = true
                        getCachedLocationFromExif(exif)
                    }
                }.getOrNull()
                if (fromFd != null) return fromFd
                if (parsedCleanly) return null

                // 2. Try ExifInterface with InputStream on targetUri
                val fromStream = runCatching {
                    context.contentResolver.openInputStream(targetUri)?.use { stream ->
                        val exif = ExifInterface(stream)
                        parsedCleanly = true
                        getCachedLocationFromExif(exif)
                    }
                }.getOrNull()
                if (fromStream != null) return fromStream
                if (parsedCleanly) return null

                // 3. Fallback to original uri (in case setRequireOriginal failed due to provider quirks)
                if (targetUri != uri) {
                    val fromOrigFd = runCatching {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                            val exif = ExifInterface(pfd.fileDescriptor)
                            getCachedLocationFromExif(exif)
                        }
                    }.getOrNull()
                    if (fromOrigFd != null) return fromOrigFd

                    val fromOrigStream = runCatching {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val exif = ExifInterface(stream)
                            getCachedLocationFromExif(exif)
                        }
                    }.getOrNull()
                    if (fromOrigStream != null) return fromOrigStream
                }
            }

            // Avoid spinning up native media decoders for photos. This fallback is for video
            // container metadata (ISO 6709) only; invoking it for every photo without EXIF GPS
            // is expensive across large libraries and can exhaust native media resources.
            if (isVideo) {
                val fromMetadata = runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        try {
                            retriever.setDataSource(context, targetUri)
                        } catch (e: SecurityException) {
                            if (targetUri != uri) {
                                retriever.setDataSource(context, uri)
                            } else {
                                throw e
                            }
                        }
                        val locStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)
                        parseIso6709(locStr)
                    } finally {
                        retriever.release()
                    }
                }.getOrNull()
                if (fromMetadata != null) return CachedLocation(point = fromMetadata, source = "video", accuracyMeters = null)
            }

            return null
        }

        private fun getCachedLocationFromExif(exif: ExifInterface): CachedLocation? {
            val point = getGeoPointFromExif(exif) ?: return null
            val method = exif.getAttribute(ExifInterface.TAG_GPS_PROCESSING_METHOD)?.trim()?.uppercase()
            val source = if (method != null && method.contains("ESTIMATED")) {
                SOURCE_ESTIMATED
            } else {
                SOURCE_EXIF
            }
            val hErr = exif.getAttributeDouble(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, Double.NaN)
                .takeIf { it.isFinite() && it > 0.0 }
                ?: exif.getAttributeDouble(ExifInterface.TAG_GPS_DOP, Double.NaN)
                    .takeIf { it.isFinite() && it > 0.0 }
                    ?.let { (it * 5.0).coerceIn(5.0, 250.0) }
            return CachedLocation(point = point, source = source, accuracyMeters = hErr)
        }

        private fun getGeoPointFromExif(exif: ExifInterface): GeoPoint? {
            // First check the standard latLong property
            val latLong = exif.latLong
            if (latLong != null && latLong.size >= 2) {
                val lat = latLong[0]
                val lon = latLong[1]
                if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) {
                    return GeoPoint(lat, lon)
                }
            }

            // Fallback: parse raw GPS EXIF tags manually if latLong parser failed
            val latStr = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)
            val latRef = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF)
            val lonStr = exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE)
            val lonRef = exif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF)
            if (!latStr.isNullOrBlank() && !lonStr.isNullOrBlank()) {
                val lat = parseDms(latStr, latRef)
                val lon = parseDms(lonStr, lonRef)
                if (lat != null && lon != null && lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) {
                    return GeoPoint(lat, lon)
                }
            }

            return null
        }

        private fun parseDms(dms: String, ref: String?): Double? {
            return runCatching {
                val parts = dms.split(',', ' ').filter { it.isNotBlank() }
                val degrees: Double
                val minutes: Double
                val seconds: Double
                if (parts.size >= 3) {
                    degrees = parseRational(parts[0])
                    minutes = parseRational(parts[1])
                    seconds = parseRational(parts[2])
                } else if (parts.size == 1) {
                    degrees = parseRational(parts[0])
                    minutes = 0.0
                    seconds = 0.0
                } else {
                    return null
                }
                var decimal = degrees + (minutes / 60.0) + (seconds / 3600.0)
                val r = ref?.trim()?.uppercase()
                if (r == "S" || r == "W") {
                    decimal = -decimal
                }
                decimal
            }.getOrNull()
        }

        private fun parseRational(part: String): Double {
            val sub = part.split('/')
            return if (sub.size == 2) {
                val denom = sub[1].toDoubleOrNull() ?: 1.0
                if (denom != 0.0) (sub[0].toDoubleOrNull() ?: 0.0) / denom else 0.0
            } else {
                part.toDoubleOrNull() ?: 0.0
            }
        }

        private fun parseIso6709(raw: String?): GeoPoint? {
            if (raw.isNullOrBlank()) return null
            val match = ISO_6709_REGEX.find(raw.trim()) ?: return null
            val lat = match.groupValues[1].toDoubleOrNull() ?: return null
            val lon = match.groupValues[2].toDoubleOrNull() ?: return null
            return if (lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) {
                GeoPoint(lat, lon)
            } else null
        }
    }
}
