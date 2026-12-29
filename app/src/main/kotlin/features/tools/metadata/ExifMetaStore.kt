package com.amresalehin.emre.metadata

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emre.core.catalog.MediaItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Persistent WAL-mode SQLite store (`emre_metadata.db`) holding unified EXIF/XMP/IPTC/Video/C2PA
 * metadata, provenance sources, conflict flags, and an FTS4 full-text search table for instant
 * power-search queries across large libraries.
 */
class UnifiedMetadataStore(context: Context) :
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
            CREATE TABLE IF NOT EXISTS $TABLE_METADATA (
                media_uri TEXT PRIMARY KEY NOT NULL,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                date_modified INTEGER NOT NULL DEFAULT 0,
                make TEXT NOT NULL DEFAULT '',
                model TEXT NOT NULL DEFAULT '',
                lens TEXT NOT NULL DEFAULT '',
                software TEXT NOT NULL DEFAULT '',
                iso INTEGER,
                aperture REAL,
                shutter_seconds REAL,
                focal_length_mm REAL,
                focal_length_35mm INTEGER,
                flash_fired INTEGER,
                white_balance INTEGER,
                color_space TEXT NOT NULL DEFAULT '',
                orientation INTEGER NOT NULL DEFAULT 1,
                has_exif INTEGER NOT NULL DEFAULT 0,
                has_makernotes INTEGER NOT NULL DEFAULT 0,
                capture_date_millis INTEGER,
                capture_date_source TEXT NOT NULL DEFAULT 'UNKNOWN',
                offset_time_original TEXT NOT NULL DEFAULT '',
                latitude REAL,
                longitude REAL,
                altitude_meters REAL,
                gps_source TEXT NOT NULL DEFAULT 'UNKNOWN',
                city TEXT NOT NULL DEFAULT '',
                state TEXT NOT NULL DEFAULT '',
                country TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                author TEXT NOT NULL DEFAULT '',
                copyright TEXT NOT NULL DEFAULT '',
                keywords_json TEXT NOT NULL DEFAULT '[]',
                rating INTEGER,
                label TEXT NOT NULL DEFAULT '',
                has_xmp INTEGER NOT NULL DEFAULT 0,
                has_iptc INTEGER NOT NULL DEFAULT 0,
                has_sidecar_xmp INTEGER NOT NULL DEFAULT 0,
                sidecar_xmp_path TEXT NOT NULL DEFAULT '',
                has_takeout_json INTEGER NOT NULL DEFAULT 0,
                has_c2pa INTEGER NOT NULL DEFAULT 0,
                c2pa_ai_generated INTEGER NOT NULL DEFAULT 0,
                c2pa_json TEXT NOT NULL DEFAULT '',
                video_codec TEXT NOT NULL DEFAULT '',
                video_fps REAL,
                video_bitrate_bps INTEGER,
                video_hdr_format TEXT NOT NULL DEFAULT '',
                audio_codec TEXT NOT NULL DEFAULT '',
                video_json TEXT NOT NULL DEFAULT '',
                is_motion_photo INTEGER NOT NULL DEFAULT 0,
                is_ultra_hdr INTEGER NOT NULL DEFAULT 0,
                has_conflict INTEGER NOT NULL DEFAULT 0,
                conflicts_json TEXT NOT NULL DEFAULT '[]'
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_FTS USING fts4(
                media_uri,
                author,
                copyright,
                title,
                description,
                keywords,
                city,
                country,
                label,
                camera,
                video_codec,
                c2pa_text,
                tokenize=unicode61
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_FTS")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_METADATA")
        onCreate(db)
    }

    fun get(mediaUri: String): UnifiedMediaMetadata? {
        return runCatching {
            readableDatabase.query(
                TABLE_METADATA,
                null,
                "media_uri = ?",
                arrayOf(mediaUri),
                null, null, null
            ).use { c ->
                if (c.moveToFirst()) readRow(c) else null
            }
        }.getOrNull()
    }

    fun loadAll(): Map<String, UnifiedMediaMetadata> {
        val map = HashMap<String, UnifiedMediaMetadata>()
        runCatching {
            readableDatabase.query(TABLE_METADATA, null, null, null, null, null, null).use { c ->
                while (c.moveToNext()) {
                    val row = readRow(c)
                    map[row.mediaUri] = row
                }
            }
        }
        return map
    }

    fun save(meta: UnifiedMediaMetadata) {
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                upsertInternal(db, meta)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun saveBatch(entries: List<UnifiedMediaMetadata>) {
        if (entries.isEmpty()) return
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                entries.forEach { upsertInternal(db, it) }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun getBatch(mediaUris: Collection<String>): Map<String, UnifiedMediaMetadata> {
        if (mediaUris.isEmpty()) return emptyMap()
        val uniqueUris = mediaUris.asSequence().filter { it.isNotBlank() }.distinct().toList()
        if (uniqueUris.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, UnifiedMediaMetadata>(uniqueUris.size)
        runCatching {
            uniqueUris.chunked(400).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                readableDatabase.query(
                    TABLE_METADATA,
                    null,
                    "media_uri IN ($placeholders)",
                    chunk.toTypedArray(),
                    null, null, null
                ).use { c ->
                    while (c.moveToNext()) {
                        val meta = readRow(c)
                        result[meta.mediaUri] = meta
                    }
                }
            }
        }
        return result
    }

    fun scanMissing(context: Context, candidates: List<MediaItem>) {
        scanMissingBounded(context, candidates, maxNewPerPass = Int.MAX_VALUE)
    }

    fun scanMissingBounded(
        context: Context,
        candidates: List<MediaItem>,
        maxNewPerPass: Int = 250
    ): Int {
        if (candidates.isEmpty() || maxNewPerPass <= 0) return 0
        val existing = HashMap<String, Pair<Long, Long>>()
        runCatching {
            readableDatabase.query(
                TABLE_METADATA,
                arrayOf("media_uri", "size_bytes", "date_modified"),
                null, null, null, null, null
            ).use { c ->
                while (c.moveToNext()) {
                    existing[c.getString(0)] = c.getLong(1) to c.getLong(2)
                }
            }
        }

        val toScan = candidates.asSequence()
            .filter { item ->
                val sig = existing[item.uri]
                sig == null || sig.first != item.sizeBytes || sig.second != item.dateModifiedSeconds
            }
            .take(maxNewPerPass)
            .toList()
        if (toScan.isEmpty()) return 0

        var indexedCount = 0
        val batch = ArrayList<UnifiedMediaMetadata>(32)
        for (item in toScan) {
            val meta = runCatching {
                UnifiedMetadataExtractor.extract(context, item, includeAllTags = false)
            }.getOrNull() ?: continue
            batch.add(meta)
            indexedCount++
            if (batch.size >= 32) {
                saveBatch(batch)
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) saveBatch(batch)
        if (indexedCount > 0) {
            MetadataSyncEvents.notifyMutated(null)
        }
        return indexedCount
    }

    fun searchFts(query: String): Set<String> {
        val ftsQuery = buildFtsMatchQuery(query) ?: return emptySet()
        val results = LinkedHashSet<String>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT media_uri FROM $TABLE_FTS WHERE $TABLE_FTS MATCH ?",
                arrayOf(ftsQuery)
            ).use { c ->
                while (c.moveToNext()) results.add(c.getString(0))
            }
        }
        return results
    }

    fun deleteBatch(uris: Collection<String>) {
        if (uris.isEmpty()) return
        runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                uris.distinct().chunked(400).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    val args = chunk.toTypedArray()
                    db.delete(TABLE_METADATA, "media_uri IN ($placeholders)", args)
                    db.delete(TABLE_FTS, "media_uri IN ($placeholders)", args)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun clearAll() {
        runCatching {
            val db = writableDatabase
            db.delete(TABLE_METADATA, null, null)
            db.delete(TABLE_FTS, null, null)
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            db.execSQL("VACUUM")
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
    }

    data class MetadataAuditSummary(
        val totalScanned: Int,
        val missingCaptureDateCount: Int,
        val conflictCount: Int,
        val withGpsCount: Int,
        val withC2paCount: Int,
        val withSidecarCount: Int,
        val withTakeoutCount: Int,
        val hdrVideoCount: Int
    )

    fun computeAuditSummary(): MetadataAuditSummary {
        var total = 0
        var missingDate = 0
        var conflicts = 0
        var gps = 0
        var c2pa = 0
        var sidecar = 0
        var takeout = 0
        var hdr = 0
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT COUNT(*),
                       SUM(CASE WHEN capture_date_millis IS NULL OR capture_date_millis <= 0 THEN 1 ELSE 0 END),
                       SUM(CASE WHEN has_conflict = 1 THEN 1 ELSE 0 END),
                       SUM(CASE WHEN latitude IS NOT NULL AND longitude IS NOT NULL THEN 1 ELSE 0 END),
                       SUM(CASE WHEN has_c2pa = 1 THEN 1 ELSE 0 END),
                       SUM(CASE WHEN has_sidecar_xmp = 1 THEN 1 ELSE 0 END),
                       SUM(CASE WHEN has_takeout_json = 1 THEN 1 ELSE 0 END),
                       SUM(CASE WHEN video_hdr_format != '' AND video_hdr_format != 'SDR' THEN 1 ELSE 0 END)
                FROM $TABLE_METADATA
                """.trimIndent(),
                null
            ).use { c ->
                if (c.moveToFirst()) {
                    total = c.getInt(0)
                    missingDate = c.getInt(1)
                    conflicts = c.getInt(2)
                    gps = c.getInt(3)
                    c2pa = c.getInt(4)
                    sidecar = c.getInt(5)
                    takeout = c.getInt(6)
                    hdr = c.getInt(7)
                }
            }
        }
        return MetadataAuditSummary(total, missingDate, conflicts, gps, c2pa, sidecar, takeout, hdr)
    }

    enum class AuditFilterBucket(val label: String) {
        ALL_INDEXED("Indexed items"),
        MISSING_DATE("Missing date"),
        WITH_GPS("With GPS"),
        HDR_VIDEOS("HDR videos"),
        WITH_C2PA("C2PA credentials"),
        WITH_SIDECAR(".xmp sidecars"),
        WITH_TAKEOUT("Takeout JSON"),
        CONFLICTS("Metadata conflicts")
    }

    fun queryUrisForAuditBucket(bucket: AuditFilterBucket, limit: Int = Int.MAX_VALUE): List<String> {
        val where = when (bucket) {
            AuditFilterBucket.ALL_INDEXED -> "1 = 1"
            AuditFilterBucket.MISSING_DATE -> "capture_date_millis IS NULL OR capture_date_millis <= 0"
            AuditFilterBucket.WITH_GPS -> "latitude IS NOT NULL AND longitude IS NOT NULL"
            AuditFilterBucket.HDR_VIDEOS -> "video_hdr_format != '' AND video_hdr_format != 'SDR'"
            AuditFilterBucket.WITH_C2PA -> "has_c2pa = 1"
            AuditFilterBucket.WITH_SIDECAR -> "has_sidecar_xmp = 1"
            AuditFilterBucket.WITH_TAKEOUT -> "has_takeout_json = 1"
            AuditFilterBucket.CONFLICTS -> "has_conflict = 1"
        }
        val uris = ArrayList<String>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT media_uri FROM $TABLE_METADATA WHERE $where LIMIT ?",
                arrayOf(limit.coerceAtLeast(1).toString())
            ).use { c ->
                while (c.moveToNext()) uris.add(c.getString(0))
            }
        }
        return uris
    }

    /** Bulk set of media URIs that have valid non-zero GPS coordinates in unified metadata. */
    fun mediaUrisWithGps(): Set<String> {
        val uris = HashSet<String>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT media_uri FROM $TABLE_METADATA WHERE latitude IS NOT NULL AND longitude IS NOT NULL AND NOT (latitude = 0.0 AND longitude = 0.0)",
                null
            ).use { c ->
                while (c.moveToNext()) uris.add(c.getString(0))
            }
        }
        return uris
    }

    private fun upsertInternal(db: SQLiteDatabase, m: UnifiedMediaMetadata) {
        val cv = ContentValues().apply {
            put("media_uri", m.mediaUri)
            put("size_bytes", m.sizeBytes)
            put("date_modified", m.dateModifiedSeconds)
            put("make", m.make)
            put("model", m.model)
            put("lens", m.lens)
            put("software", m.software)
            if (m.iso != null) put("iso", m.iso) else putNull("iso")
            if (m.aperture != null) put("aperture", m.aperture) else putNull("aperture")
            if (m.shutterSeconds != null) put("shutter_seconds", m.shutterSeconds) else putNull("shutter_seconds")
            if (m.focalLengthMm != null) put("focal_length_mm", m.focalLengthMm) else putNull("focal_length_mm")
            if (m.focalLength35mm != null) put("focal_length_35mm", m.focalLength35mm) else putNull("focal_length_35mm")
            if (m.flashFired != null) put("flash_fired", if (m.flashFired) 1 else 0) else putNull("flash_fired")
            if (m.whiteBalance != null) put("white_balance", m.whiteBalance) else putNull("white_balance")
            put("color_space", m.colorSpace)
            put("orientation", m.orientation)
            put("has_exif", if (m.hasExif) 1 else 0)
            put("has_makernotes", if (m.hasMakerNotes) 1 else 0)
            if (m.captureDateMillis != null) put("capture_date_millis", m.captureDateMillis) else putNull("capture_date_millis")
            put("capture_date_source", m.captureDateSource.name)
            put("offset_time_original", m.offsetTimeOriginal)
            if (m.latitude != null) put("latitude", m.latitude) else putNull("latitude")
            if (m.longitude != null) put("longitude", m.longitude) else putNull("longitude")
            if (m.altitudeMeters != null) put("altitude_meters", m.altitudeMeters) else putNull("altitude_meters")
            put("gps_source", m.gpsSource.name)
            put("city", m.city)
            put("state", m.state)
            put("country", m.country)
            put("title", m.title)
            put("description", m.description)
            put("author", m.author)
            put("copyright", m.copyright)
            put("keywords_json", JSONArray(m.keywords).toString())
            if (m.rating != null) put("rating", m.rating) else putNull("rating")
            put("label", m.label)
            put("has_xmp", if (m.hasXmp) 1 else 0)
            put("has_iptc", if (m.hasIptc) 1 else 0)
            put("has_sidecar_xmp", if (m.hasSidecarXmp) 1 else 0)
            put("sidecar_xmp_path", m.sidecarXmpPath)
            put("has_takeout_json", if (m.hasTakeoutJson) 1 else 0)
            put("has_c2pa", if (m.c2pa.present) 1 else 0)
            put("c2pa_ai_generated", if (m.c2pa.aiGenerated) 1 else 0)
            put("c2pa_json", serializeC2pa(m.c2pa))
            put("video_codec", m.video?.videoCodec.orEmpty())
            if (m.video?.frameRate != null) put("video_fps", m.video.frameRate) else putNull("video_fps")
            if (m.video?.bitrateBps != null) put("video_bitrate_bps", m.video.bitrateBps) else putNull("video_bitrate_bps")
            put("video_hdr_format", m.video?.hdrFormat.orEmpty())
            put("audio_codec", m.video?.audioCodec.orEmpty())
            put("video_json", m.video?.let(::serializeVideo).orEmpty())
            put("is_motion_photo", if (m.computational.isMotionPhoto) 1 else 0)
            put("is_ultra_hdr", if (m.computational.isUltraHdr) 1 else 0)
            put("has_conflict", if (m.hasConflict) 1 else 0)
            put("conflicts_json", serializeConflicts(m.conflicts))
        }
        db.insertWithOnConflict(TABLE_METADATA, null, cv, SQLiteDatabase.CONFLICT_REPLACE)

        db.delete(TABLE_FTS, "media_uri = ?", arrayOf(m.mediaUri))
        val fts = ContentValues().apply {
            put("media_uri", m.mediaUri)
            put("author", m.author)
            put("copyright", m.copyright)
            put("title", m.title)
            put("description", m.description)
            put("keywords", m.keywords.joinToString(" "))
            put("city", m.city)
            put("country", m.country)
            put("label", m.label)
            put("camera", buildCameraFtsText(m))
            put("video_codec", "${m.video?.videoCodec.orEmpty()} ${m.video?.hdrFormat.orEmpty()} ${m.video?.audioCodec.orEmpty()}".trim())
            put("c2pa_text", buildC2paFtsText(m.c2pa))
        }
        db.insert(TABLE_FTS, null, fts)
    }

    private fun readRow(c: android.database.Cursor): UnifiedMediaMetadata {
        fun str(col: String) = c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getString(it) }.orEmpty()
        fun intOrNull(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) }
        fun longOrNull(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
        fun dblOrNull(col: String) = c.getColumnIndex(col).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getDouble(it) }
        fun bool(col: String) = (intOrNull(col) ?: 0) != 0

        val kwList = ArrayList<String>()
        runCatching {
            val arr = JSONArray(str("keywords_json"))
            for (i in 0 until arr.length()) kwList.add(arr.optString(i))
        }

        val c2paJson = str("c2pa_json")
        val c2pa = if (c2paJson.isNotBlank()) deserializeC2pa(c2paJson) else C2paManifestInfo(
            present = bool("has_c2pa"),
            aiGenerated = bool("c2pa_ai_generated")
        )
        val videoJson = str("video_json")
        val video = if (videoJson.isNotBlank()) deserializeVideo(videoJson) else null

        return UnifiedMediaMetadata(
            mediaUri = str("media_uri"),
            sizeBytes = longOrNull("size_bytes") ?: 0L,
            dateModifiedSeconds = longOrNull("date_modified") ?: 0L,
            make = str("make"),
            model = str("model"),
            lens = str("lens"),
            software = str("software"),
            iso = intOrNull("iso"),
            aperture = dblOrNull("aperture"),
            shutterSeconds = dblOrNull("shutter_seconds"),
            focalLengthMm = dblOrNull("focal_length_mm"),
            focalLength35mm = intOrNull("focal_length_35mm"),
            flashFired = intOrNull("flash_fired")?.let { it != 0 },
            whiteBalance = intOrNull("white_balance"),
            colorSpace = str("color_space"),
            orientation = intOrNull("orientation") ?: 1,
            hasExif = bool("has_exif"),
            hasMakerNotes = bool("has_makernotes"),
            captureDateMillis = longOrNull("capture_date_millis"),
            captureDateSource = MetadataSource.fromNameOrUnknown(str("capture_date_source")),
            offsetTimeOriginal = str("offset_time_original"),
            latitude = dblOrNull("latitude"),
            longitude = dblOrNull("longitude"),
            altitudeMeters = dblOrNull("altitude_meters"),
            gpsSource = MetadataSource.fromNameOrUnknown(str("gps_source")),
            city = str("city"),
            state = str("state"),
            country = str("country"),
            title = str("title"),
            description = str("description"),
            author = str("author"),
            copyright = str("copyright"),
            keywords = kwList,
            rating = intOrNull("rating"),
            label = str("label"),
            hasXmp = bool("has_xmp"),
            hasIptc = bool("has_iptc"),
            hasSidecarXmp = bool("has_sidecar_xmp"),
            sidecarXmpPath = str("sidecar_xmp_path"),
            hasTakeoutJson = bool("has_takeout_json"),
            c2pa = c2pa,
            video = video,
            computational = ComputationalPhotoFlags(
                isMotionPhoto = bool("is_motion_photo"),
                isUltraHdr = bool("is_ultra_hdr")
            ),
            conflicts = deserializeConflicts(str("conflicts_json"))
        )
    }

    private fun serializeC2pa(c: C2paManifestInfo): String {
        if (!c.present) return ""
        return JSONObject().apply {
            put("present", true)
            put("claimGenerator", c.claimGenerator)
            put("title", c.title)
            put("aiGenerated", c.aiGenerated)
            put("aiTrainingDisallowed", c.aiTrainingDisallowed)
            put("signerName", c.signerName)
            put("status", c.verificationStatus.name)
            put("manifestCount", c.manifestCount)
        }.toString()
    }

    private fun deserializeC2pa(raw: String): C2paManifestInfo = runCatching {
        val j = JSONObject(raw)
        C2paManifestInfo(
            present = j.optBoolean("present", false),
            claimGenerator = j.optString("claimGenerator"),
            title = j.optString("title"),
            aiGenerated = j.optBoolean("aiGenerated", false),
            aiTrainingDisallowed = j.optBoolean("aiTrainingDisallowed", false),
            signerName = j.optString("signerName"),
            manifestCount = j.optInt("manifestCount", 1),
            verificationStatus = runCatching {
                C2paVerificationStatus.valueOf(j.optString("status"))
            }.getOrDefault(C2paVerificationStatus.PRESENT_UNVERIFIED)
        )
    }.getOrDefault(C2paManifestInfo())

    private fun serializeVideo(v: VideoStreamMetadata): String = JSONObject().apply {
        put("videoCodec", v.videoCodec)
        put("videoProfile", v.videoProfile)
        put("width", v.width)
        put("height", v.height)
        v.frameRate?.let { put("frameRate", it) }
        v.captureFrameRate?.let { put("captureFrameRate", it) }
        v.bitrateBps?.let { put("bitrateBps", it) }
        put("hdrFormat", v.hdrFormat)
        put("colorStandard", v.colorStandard)
        put("colorTransfer", v.colorTransfer)
        v.bitDepth?.let { put("bitDepth", it) }
        v.rotationDegrees?.let { put("rotationDegrees", it) }
        put("audioCodec", v.audioCodec)
        v.audioChannels?.let { put("audioChannels", it) }
        v.audioSampleRateHz?.let { put("audioSampleRateHz", it) }
        v.audioBitrateBps?.let { put("audioBitrateBps", it) }
        put("audioLanguage", v.audioLanguage)
        put("containerFormat", v.containerFormat)
        v.trackCount?.let { put("trackCount", it) }
    }.toString()

    private fun deserializeVideo(raw: String): VideoStreamMetadata? = runCatching {
        val j = JSONObject(raw)
        VideoStreamMetadata(
            videoCodec = j.optString("videoCodec"),
            videoProfile = j.optString("videoProfile"),
            width = j.optInt("width", 0),
            height = j.optInt("height", 0),
            frameRate = if (j.has("frameRate")) j.optDouble("frameRate") else null,
            captureFrameRate = if (j.has("captureFrameRate")) j.optDouble("captureFrameRate") else null,
            bitrateBps = if (j.has("bitrateBps")) j.optLong("bitrateBps") else null,
            hdrFormat = j.optString("hdrFormat"),
            colorStandard = j.optString("colorStandard"),
            colorTransfer = j.optString("colorTransfer"),
            bitDepth = if (j.has("bitDepth")) j.optInt("bitDepth") else null,
            rotationDegrees = if (j.has("rotationDegrees")) j.optInt("rotationDegrees") else null,
            audioCodec = j.optString("audioCodec"),
            audioChannels = if (j.has("audioChannels")) j.optInt("audioChannels") else null,
            audioSampleRateHz = if (j.has("audioSampleRateHz")) j.optInt("audioSampleRateHz") else null,
            audioBitrateBps = if (j.has("audioBitrateBps")) j.optLong("audioBitrateBps") else null,
            audioLanguage = j.optString("audioLanguage"),
            containerFormat = j.optString("containerFormat"),
            trackCount = if (j.has("trackCount")) j.optInt("trackCount") else null
        )
    }.getOrNull()

    private fun serializeConflicts(list: List<MetadataConflict>): String {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("field", c.fieldName)
                    put("pSrc", c.primarySource.name)
                    put("pVal", c.primaryValue)
                    put("cSrc", c.conflictingSource.name)
                    put("cVal", c.conflictingValue)
                }
            )
        }
        return arr.toString()
    }

    private fun deserializeConflicts(raw: String): List<MetadataConflict> = runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            MetadataConflict(
                fieldName = o.optString("field"),
                primarySource = MetadataSource.fromNameOrUnknown(o.optString("pSrc")),
                primaryValue = o.optString("pVal"),
                conflictingSource = MetadataSource.fromNameOrUnknown(o.optString("cSrc")),
                conflictingValue = o.optString("cVal")
            )
        }
    }.getOrDefault(emptyList())

    companion object {
        const val DB_NAME = "emre_metadata.db"
        private const val DB_VERSION = 1
        private const val TABLE_METADATA = "unified_metadata"
        private const val TABLE_FTS = "unified_metadata_fts"
        private val FTS_RESERVED_OPERATORS = setOf("and", "or", "not", "near")

        /**
         * Builds a crash-safe SQLite FTS4 MATCH expression for free-text EXIF/Gear/C2PA search.
         * Strips punctuation, filters FTS4 boolean operator keywords, and applies prefix matching.
         */
        fun buildFtsMatchQuery(query: String): String? {
            val clean = query.trim().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").trim()
            if (clean.isBlank()) return null
            val tokens = clean.split(Regex("\\s+"))
                .asSequence()
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { tok ->
                    tok.isNotEmpty() &&
                        tok !in FTS_RESERVED_OPERATORS &&
                        (tok.length >= 2 || tok.all { it.isDigit() })
                }
                .distinct()
                .take(8)
                .toList()
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" ") { "$it*" }
        }

        /**
         * Builds the searchable FTS4 `camera` column covering camera body, lens, software,
         * focal length, aperture, ISO, and computational photo flags.
         */
        fun buildCameraFtsText(m: UnifiedMediaMetadata): String {
            val parts = ArrayList<String>(10)
            if (m.cameraDisplayName.isNotBlank()) parts.add(m.cameraDisplayName)
            if (m.lens.isNotBlank()) parts.add(m.lens)
            if (m.software.isNotBlank()) parts.add(m.software)
            m.focalLength35mm?.takeIf { it > 0 }?.let { parts.add("${it}mm") }
                ?: m.focalLengthMm?.takeIf { it > 0.0 && it.isFinite() }?.let { parts.add("${it.roundToInt()}mm") }
            m.aperture?.takeIf { it > 0.0 && it.isFinite() }?.let {
                val formatted = String.format(Locale.US, "%.1f", it).removeSuffix(".0")
                parts.add("f$formatted")
            }
            m.iso?.takeIf { it > 0 }?.let { parts.add("iso $it iso$it") }
            if (m.computational.isUltraHdr) parts.add("ultra hdr ultrahdr")
            if (m.computational.isMotionPhoto) parts.add("motion photo")
            return parts.joinToString(" ").trim()
        }

        /**
         * Builds the searchable FTS4 `c2pa_text` column covering C2PA presence, claim generator,
         * signer, software agents, and AI-generated credentials.
         */
        fun buildC2paFtsText(c2pa: C2paManifestInfo): String {
            if (!c2pa.present && c2pa.claimGenerator.isBlank() && c2pa.signerName.isBlank()) return ""
            val parts = LinkedHashSet<String>()
            if (c2pa.present) parts.add("c2pa content credentials")
            if (c2pa.claimGenerator.isNotBlank()) parts.add(c2pa.claimGenerator)
            if (c2pa.signerName.isNotBlank()) parts.add(c2pa.signerName)
            c2pa.actions.forEach { act ->
                if (act.softwareAgent.isNotBlank()) parts.add(act.softwareAgent)
            }
            if (c2pa.aiGenerated) parts.add("ai generated")
            return parts.joinToString(" ").trim()
        }

        /**
         * Returns a compact single-line metadata summary explaining why [meta] matched [query]
         * (e.g. `C2PA · Adobe Photoshop · AI` or `EXIF · Sony ILCE-7M4 · FE 35mm f/1.4 GM`).
         */
        fun buildMetadataMatchSnippet(meta: UnifiedMediaMetadata, query: String): String? {
            val tokens = query.trim()
                .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .trim()
                .split(Regex("\\s+"))
                .map { it.lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() && it !in FTS_RESERVED_OPERATORS && (it.length >= 2 || it.all(Char::isDigit)) }
                .distinct()
            if (tokens.isEmpty()) return null

            fun matchesAny(vararg fields: String): Boolean {
                val hay = fields.joinToString(" ").lowercase(Locale.ROOT)
                return hay.isNotBlank() && tokens.any { hay.contains(it) }
            }

            val c2paHay = buildC2paFtsText(meta.c2pa)
            if (c2paHay.isNotBlank() && matchesAny(c2paHay)) {
                val summary = listOfNotNull(
                    "C2PA",
                    meta.c2pa.claimGenerator.takeIf { it.isNotBlank() } ?: meta.c2pa.signerName.takeIf { it.isNotBlank() },
                    "AI".takeIf { meta.c2pa.aiGenerated }
                ).joinToString(" · ")
                return summary.take(88)
            }

            val cameraHay = buildCameraFtsText(meta)
            if (cameraHay.isNotBlank() && matchesAny(cameraHay)) {
                val details = ArrayList<String>(4)
                if (meta.cameraDisplayName.isNotBlank()) details.add(meta.cameraDisplayName)
                if (meta.lens.isNotBlank()) details.add(meta.lens)
                if (meta.software.isNotBlank() && matchesAny(meta.software)) details.add(meta.software)
                if (details.isEmpty()) {
                    meta.focalLength35mm?.takeIf { it > 0 }?.let { details.add("${it}mm") }
                        ?: meta.focalLengthMm?.takeIf { it > 0.0 && it.isFinite() }?.let { details.add("${it.roundToInt()}mm") }
                    meta.aperture?.takeIf { it > 0.0 && it.isFinite() }?.let {
                        details.add("f/${String.format(Locale.US, "%.1f", it).removeSuffix(".0")}")
                    }
                    meta.iso?.takeIf { it > 0 }?.let { details.add("ISO $it") }
                    if (meta.computational.isUltraHdr && matchesAny("ultra hdr ultrahdr")) details.add("Ultra HDR")
                    if (meta.computational.isMotionPhoto && matchesAny("motion photo")) details.add("Motion Photo")
                }
                if (details.isNotEmpty()) {
                    return ("EXIF · " + details.distinct().take(3).joinToString(" · ")).take(88)
                }
            }

            val video = meta.video
            if (video != null && matchesAny(video.videoCodec, video.hdrFormat, video.audioCodec)) {
                val vParts = listOfNotNull(
                    video.videoCodec.takeIf { it.isNotBlank() },
                    video.hdrFormat.takeIf { it.isNotBlank() },
                    video.audioCodec.takeIf { it.isNotBlank() }
                ).distinct()
                if (vParts.isNotEmpty()) {
                    return ("Video · " + vParts.take(3).joinToString(" · ")).take(88)
                }
            }

            if (matchesAny(meta.author, meta.copyright)) {
                val value = meta.author.ifBlank { meta.copyright }
                val prefix = if (meta.author.isNotBlank()) "Author" else "Copyright"
                return "$prefix · $value".take(88)
            }

            if (matchesAny(meta.title, meta.description, meta.keywords.joinToString(" "), meta.label)) {
                val value = when {
                    meta.title.isNotBlank() && matchesAny(meta.title) -> meta.title
                    meta.keywords.isNotEmpty() && matchesAny(meta.keywords.joinToString(" ")) ->
                        meta.keywords.filter { kw -> tokens.any { kw.lowercase(Locale.ROOT).contains(it) } }
                            .ifEmpty { meta.keywords }
                            .take(4)
                            .joinToString(", ")
                    meta.label.isNotBlank() && matchesAny(meta.label) -> meta.label
                    else -> meta.description
                }
                if (value.isNotBlank()) return "Meta · $value".take(88)
            }

            if (matchesAny(meta.city, meta.country)) {
                val loc = listOf(meta.city, meta.country).filter { it.isNotBlank() }.joinToString(", ")
                if (loc.isNotBlank()) return "Location · $loc".take(88)
            }

            return null
        }

        @Volatile
        private var instance: UnifiedMetadataStore? = null

        fun getInstance(context: Context): UnifiedMetadataStore =
            instance ?: synchronized(this) {
                instance ?: UnifiedMetadataStore(context.applicationContext).also { instance = it }
            }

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
                instance?.let { runCatching { it.close() } }
                instance = null
            }
        }
    }
}
