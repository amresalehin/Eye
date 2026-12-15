package com.amresalehin.emregallery.asr

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class TranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val confidence: Float = 1f
)

data class MediaTranscript(
    val mediaUri: String,
    val fullText: String,
    val segments: List<TranscriptSegment>,
    val language: String = "en",
    val modelId: String = "whisper-tiny",
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun toSrt(): String {
        if (segments.isEmpty()) {
            return if (fullText.isBlank()) "" else "1\n00:00:00,000 --> 00:00:10,000\n$fullText\n"
        }
        return buildString {
            segments.forEachIndexed { idx, seg ->
                append(idx + 1).append('\n')
                append(formatSrtTime(seg.startMs)).append(" --> ").append(formatSrtTime(seg.endMs)).append('\n')
                append(seg.text.trim()).append("\n\n")
            }
        }
    }

    fun toWebVtt(): String {
        return buildString {
            append("WEBVTT\n\n")
            if (segments.isEmpty() && fullText.isNotBlank()) {
                append("00:00:00.000 --> 00:00:10.000\n").append(fullText.trim()).append("\n\n")
            } else {
                segments.forEach { seg ->
                    append(formatVttTime(seg.startMs)).append(" --> ").append(formatVttTime(seg.endMs)).append('\n')
                    append(seg.text.trim()).append("\n\n")
                }
            }
        }
    }

    companion object {
        fun formatSrtTime(ms: Long): String {
            val safe = ms.coerceAtLeast(0L)
            val hours = safe / 3_600_000L
            val minutes = (safe % 3_600_000L) / 60_000L
            val seconds = (safe % 60_000L) / 1_000L
            val millis = safe % 1_000L
            return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
        }

        fun formatVttTime(ms: Long): String {
            val safe = ms.coerceAtLeast(0L)
            val hours = safe / 3_600_000L
            val minutes = (safe % 3_600_000L) / 60_000L
            val seconds = (safe % 60_000L) / 1_000L
            val millis = safe % 1_000L
            return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
        }

        fun formatTimestampShort(ms: Long): String {
            val safe = ms.coerceAtLeast(0L)
            val totalSec = safe / 1_000L
            val hours = totalSec / 3600L
            val minutes = (totalSec % 3600L) / 60L
            val seconds = totalSec % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
    }
}

data class TranscriptSearchHit(
    val mediaUri: String,
    val snippet: String,
    val matchedSegmentStartMs: Long?
)

object TranscriptEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1L
    }
}

class TranscriptStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS transcripts (
                media_uri TEXT PRIMARY KEY NOT NULL,
                full_text TEXT NOT NULL,
                segments_json TEXT NOT NULL,
                language TEXT NOT NULL,
                model_id TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        runCatching {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS transcripts_fts USING fts5(
                    media_uri UNINDEXED,
                    full_text,
                    tokenize = 'unicode61'
                )
                """.trimIndent()
            )
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun saveTranscript(transcript: MediaTranscript) = synchronized(DB_LOCK) {
        val db = writableDatabase
        val segmentsJson = encodeSegments(transcript.segments)
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("media_uri", transcript.mediaUri)
                put("full_text", transcript.fullText)
                put("segments_json", segmentsJson)
                put("language", transcript.language)
                put("model_id", transcript.modelId)
                put("updated_at", transcript.updatedAtMillis)
            }
            db.insertWithOnConflict("transcripts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            runCatching {
                db.delete("transcripts_fts", "media_uri = ?", arrayOf(transcript.mediaUri))
                val fts = ContentValues().apply {
                    put("media_uri", transcript.mediaUri)
                    put("full_text", transcript.fullText)
                }
                db.insert("transcripts_fts", null, fts)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        TranscriptEvents.notifyChanged()
    }

    fun getTranscript(mediaUri: String): MediaTranscript? = synchronized(DB_LOCK) {
        readableDatabase.query(
            "transcripts",
            arrayOf("media_uri", "full_text", "segments_json", "language", "model_id", "updated_at"),
            "media_uri = ?",
            arrayOf(mediaUri),
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@synchronized null
            MediaTranscript(
                mediaUri = cursor.getString(0),
                fullText = cursor.getString(1),
                segments = decodeSegments(cursor.getString(2)),
                language = cursor.getString(3),
                modelId = cursor.getString(4),
                updatedAtMillis = cursor.getLong(5)
            )
        }
    }

    fun searchUris(query: String, limit: Int = 200): Set<String> {
        return searchHits(query, limit).map { it.mediaUri }.toSet()
    }

    fun searchHits(query: String, limit: Int = 100): List<TranscriptSearchHit> = synchronized(DB_LOCK) {
        val clean = query.trim()
        if (clean.isEmpty()) return@synchronized emptyList()
        val results = mutableListOf<TranscriptSearchHit>()
        val ftsQuery = buildFtsQuery(clean)
        val matchedUris = LinkedHashSet<String>()

        if (ftsQuery != null) {
            runCatching {
                readableDatabase.rawQuery(
                    "SELECT media_uri FROM transcripts_fts WHERE transcripts_fts MATCH ? LIMIT ?",
                    arrayOf(ftsQuery, limit.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        matchedUris.add(cursor.getString(0))
                    }
                }
            }
        }
        if (matchedUris.isEmpty()) {
            val like = "%${clean.replace("%", "\\%").replace("_", "\\_")}%"
            readableDatabase.rawQuery(
                "SELECT media_uri FROM transcripts WHERE full_text LIKE ? ESCAPE '\\' LIMIT ?",
                arrayOf(like, limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    matchedUris.add(cursor.getString(0))
                }
            }
        }

        val lowerTerms = clean.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        for (uri in matchedUris) {
            val tr = getTranscript(uri) ?: continue
            val matchedSeg = tr.segments.firstOrNull { seg ->
                val lower = seg.text.lowercase(Locale.ROOT)
                lowerTerms.any { lower.contains(it) }
            }
            val snippet = matchedSeg?.text?.trim()?.take(180)
                ?: tr.fullText.trim().take(180)
            results.add(
                TranscriptSearchHit(
                    mediaUri = uri,
                    snippet = snippet,
                    matchedSegmentStartMs = matchedSeg?.startMs
                )
            )
        }
        results
    }

    fun indexedCount(): Int = synchronized(DB_LOCK) {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM transcripts", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getAllTranscripts(): List<MediaTranscript> = synchronized(DB_LOCK) {
        val list = mutableListOf<MediaTranscript>()
        readableDatabase.query(
            "transcripts",
            arrayOf("media_uri", "full_text", "segments_json", "language", "model_id", "updated_at"),
            null,
            null,
            null,
            null,
            "updated_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    MediaTranscript(
                        mediaUri = cursor.getString(0),
                        fullText = cursor.getString(1),
                        segments = decodeSegments(cursor.getString(2)),
                        language = cursor.getString(3),
                        modelId = cursor.getString(4),
                        updatedAtMillis = cursor.getLong(5)
                    )
                )
            }
        }
        list
    }

    fun deleteBatch(uris: Collection<String>) = synchronized(DB_LOCK) {
        if (uris.isEmpty()) return@synchronized
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uri in uris) {
                db.delete("transcripts", "media_uri = ?", arrayOf(uri))
                runCatching { db.delete("transcripts_fts", "media_uri = ?", arrayOf(uri)) }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        TranscriptEvents.notifyChanged()
    }

    private fun buildFtsQuery(raw: String): String? {
        val tokens = raw.split(Regex("[^\\p{L}\\p{N}]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { "\"$it\"*" }
    }

    private fun encodeSegments(segments: List<TranscriptSegment>): String {
        val arr = JSONArray()
        for (seg in segments) {
            arr.put(
                JSONObject().apply {
                    put("s", seg.startMs)
                    put("e", seg.endMs)
                    put("t", seg.text)
                    put("c", seg.confidence.toDouble())
                }
            )
        }
        return arr.toString()
    }

    private fun decodeSegments(raw: String): List<TranscriptSegment> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val text = obj.optString("t", "").trim()
                    if (text.isEmpty()) continue
                    add(
                        TranscriptSegment(
                            startMs = obj.optLong("s", 0L),
                            endMs = obj.optLong("e", 0L),
                            text = text,
                            confidence = obj.optDouble("c", 1.0).toFloat()
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val DB_NAME = "eye_transcripts.db"
        private const val DB_VERSION = 1
        private val DB_LOCK = Any()

        @Volatile
        private var instance: TranscriptStore? = null

        fun getInstance(context: Context): TranscriptStore {
            return instance ?: synchronized(DB_LOCK) {
                instance ?: TranscriptStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
