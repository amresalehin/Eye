package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

internal data class MergeSuggestionsCacheEntry(
    val version: Long,
    val minFaces: Int,
    val maxDistanceBits: Long,
    val items: List<MergeSuggestion>
)

internal data class ReviewSuggestionsCacheEntry(
    val version: Long,
    val engineId: String,
    val maxDistanceBits: Long,
    val items: List<PersonReviewSuggestion>
)

/**
 * Thread-safe in-memory and SQLite snapshot cache for visible people, per-person faces,
 * merge suggestions, and individual person review suggestions.
 */
internal class FaceClusterCache(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase
) {
    val visibleCacheByEngine = ConcurrentHashMap<String, Triple<Long, Int, List<PersonSummary>>>()
    val mergeSuggestionsCacheByEngine = ConcurrentHashMap<String, MergeSuggestionsCacheEntry>()
    val reviewSuggestionsCacheByPerson = ConcurrentHashMap<String, ReviewSuggestionsCacheEntry>()
    val personFacesCache = ConcurrentHashMap<String, List<StoredFace>>()
    @Volatile
    var allFacesPreloadedEngine: String? = null

    fun invalidateCaches(engineId: String? = null) {
        if (engineId == null) {
            visibleCacheByEngine.clear()
            mergeSuggestionsCacheByEngine.clear()
            reviewSuggestionsCacheByPerson.clear()
            runCatching { writableDb().delete("people_summary_snapshot", null, null) }
        } else {
            visibleCacheByEngine.remove(engineId)
            mergeSuggestionsCacheByEngine.remove(engineId)
            reviewSuggestionsCacheByPerson.entries.removeIf { it.value.engineId == engineId }
            runCatching { writableDb().delete("people_summary_snapshot", "engine_id = ?", arrayOf(engineId)) }
        }
        personFacesCache.clear()
        allFacesPreloadedEngine = null
    }

    // ---- Ingestion & Indexing ----


    fun getCachedVisiblePeople(engineId: String): List<PersonSummary>? {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engine)
        val cached = visibleCacheByEngine[engine]
        if (cached != null && cached.second == minFaces) return cached.third
        return readVisiblePeopleSnapshot(engine, minFaces)
    }

    fun isVisiblePeopleCacheFresh(engineId: String): Boolean {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engine)
        val cached = visibleCacheByEngine[engine] ?: return false
        return cached.first == FaceStoreEvents.currentPeopleVersion() && cached.second == minFaces
    }

    fun getCachedFacesForPerson(personId: String): List<StoredFace>? = personFacesCache[personId]

    fun readVisiblePeopleSnapshot(engineId: String, minFaces: Int): List<PersonSummary>? {
        return runCatching {
            readableDb().rawQuery(
                "SELECT min_faces, payload FROM people_summary_snapshot WHERE engine_id = ? LIMIT 1",
                arrayOf(engineId)
            ).use { c ->
                if (!c.moveToFirst()) return null
                if (c.getInt(0) != minFaces) return null
                val arr = JSONArray(c.getString(1))
                val out = ArrayList<PersonSummary>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val hasBounds = o.optBoolean("hb", false)
                    val bounds = if (hasBounds) {
                        RectF(
                            o.optDouble("bl", 0.0).toFloat(),
                            o.optDouble("bt", 0.0).toFloat(),
                            o.optDouble("br", 0.0).toFloat(),
                            o.optDouble("bb", 0.0).toFloat()
                        )
                    } else null
                    out.add(
                        PersonSummary(
                            id = o.getString("id"),
                            displayName = o.optString("n", ""),
                            faceCount = o.optInt("fc", 0),
                            sampleUri = o.optString("su", "").takeIf { it.isNotEmpty() },
                            isHidden = o.optBoolean("h", false),
                            isNamed = o.optBoolean("in", false),
                            clusterCount = o.optInt("cc", 0),
                            updatedAt = o.optLong("ua", 0L),
                            engineId = o.optString("e", engineId),
                            portraitUri = o.optString("pu", "").takeIf { it.isNotEmpty() },
                            portraitFaceIndex = if (o.has("pi") && !o.isNull("pi")) o.getInt("pi") else null,
                            portraitBounds = bounds,
                            isPinned = o.optBoolean("ip", false),
                            isMe = o.optBoolean("im", false),
                            isPet = o.optBoolean("pet", false),
                            entityType = o.optString("et", "human"),
                            petSpecies = o.optString("ps", ""),
                            autoDetectedPet = o.optBoolean("adp", false),
                            petConfidence = o.optDouble("pc", 0.0).toFloat()
                        )
                    )
                }
                out
            }
        }.getOrNull()
    }

    fun writeVisiblePeopleSnapshot(engineId: String, minFaces: Int, people: List<PersonSummary>) {
        runCatching {
            val arr = JSONArray()
            for (p in people) {
                val o = JSONObject()
                o.put("id", p.id)
                o.put("n", p.displayName)
                o.put("fc", p.faceCount)
                if (!p.sampleUri.isNullOrEmpty()) o.put("su", p.sampleUri)
                o.put("h", p.isHidden)
                o.put("in", p.isNamed)
                o.put("cc", p.clusterCount)
                o.put("ua", p.updatedAt)
                o.put("e", p.engineId)
                if (!p.portraitUri.isNullOrEmpty()) o.put("pu", p.portraitUri)
                if (p.portraitFaceIndex != null) o.put("pi", p.portraitFaceIndex)
                val b = p.portraitBounds
                if (b != null) {
                    o.put("hb", true)
                    o.put("bl", b.left.toDouble())
                    o.put("bt", b.top.toDouble())
                    o.put("br", b.right.toDouble())
                    o.put("bb", b.bottom.toDouble())
                }
                o.put("ip", p.isPinned)
                o.put("im", p.isMe)
                o.put("pet", p.isPet)
                o.put("et", p.entityType)
                o.put("ps", p.petSpecies)
                o.put("adp", p.autoDetectedPet)
                o.put("pc", p.petConfidence.toDouble())
                arr.put(o)
            }
            val cv = ContentValues().apply {
                put("engine_id", engineId)
                put("min_faces", minFaces)
                put("payload", arr.toString())
                put("updated_at", System.currentTimeMillis())
            }
            writableDb().insertWithOnConflict("people_summary_snapshot", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

}
