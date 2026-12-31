package com.amresalehin.emre.people.data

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
    val recentCorrectionsCacheByEngine = ConcurrentHashMap<String, Pair<Long, List<CorrectionEntry>>>()
    val groupingRequiredCacheByEngine = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    val mediaFacesCache = ConcurrentHashMap<String, Pair<Long, List<DetectedMediaFace>>>()
    val mediaIndexedInfoCache = ConcurrentHashMap<String, Pair<Long, FaceClusterStore.MediaIndexedInfo?>>()

    fun trimMediaCachesIfNeeded() {
        if (mediaFacesCache.size > 256) mediaFacesCache.clear()
        if (mediaIndexedInfoCache.size > 256) mediaIndexedInfoCache.clear()
    }

    fun invalidateCaches(engineId: String? = null) {
        if (engineId == null) {
            visibleCacheByEngine.clear()
            mergeSuggestionsCacheByEngine.clear()
            reviewSuggestionsCacheByPerson.clear()
            recentCorrectionsCacheByEngine.clear()
            groupingRequiredCacheByEngine.clear()
            mediaFacesCache.clear()
            mediaIndexedInfoCache.clear()
            runCatching {
                val db = writableDb()
                db.delete("people_summary_snapshot", null, null)
                db.delete("precomputed_merge_suggestions", null, null)
                db.delete("precomputed_review_suggestions", null, null)
                db.delete("precomputed_review_meta", null, null)
                db.delete("ml_meta", "key LIKE ?", arrayOf("%:merge_suggestions_meta"))
            }
        } else {
            visibleCacheByEngine.remove(engineId)
            mergeSuggestionsCacheByEngine.remove(engineId)
            reviewSuggestionsCacheByPerson.entries.removeIf { it.value.engineId == engineId }
            recentCorrectionsCacheByEngine.remove(engineId)
            groupingRequiredCacheByEngine.remove(engineId)
            mediaFacesCache.keys.removeIf { it.startsWith("$engineId|") }
            mediaIndexedInfoCache.keys.removeIf { it.startsWith("$engineId|") }
            runCatching {
                val db = writableDb()
                db.delete("people_summary_snapshot", "engine_id = ?", arrayOf(engineId))
                db.delete("precomputed_merge_suggestions", "engine_id = ?", arrayOf(engineId))
                db.delete("precomputed_review_suggestions", "engine_id = ?", arrayOf(engineId))
                db.delete("precomputed_review_meta", "engine_id = ?", arrayOf(engineId))
                db.delete("ml_meta", "key = ?", arrayOf(metaKey(engineId, "merge_suggestions_meta")))
            }
        }
        personFacesCache.clear()
    }

    /**
     * Updates RAM caches and the lightweight visible-people snapshot in-place after a person merge
     * so merging is O(1) instant with zero full-DB reload storm and zero O(N^2) suggestion recompute.
     */
    fun applyMergedPeopleInPlace(
        engineId: String,
        sourcePersonIds: Collection<String>,
        targetPersonId: String,
        newVersion: Long
    ) {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)
        val sourceSet = sourcePersonIds.toHashSet()
        if (sourceSet.isEmpty()) return

        // 1. Update visiblePeople cache in-place
        val visEntry = visibleCacheByEngine[engine]
        var updatedTarget: PersonSummary? = null
        if (visEntry != null) {
            val currentList = visEntry.third
            val sourcesInList = currentList.filter { it.id in sourceSet }
            val existingTarget = currentList.firstOrNull { it.id == targetPersonId }
            if (existingTarget != null) {
                val addedFaces = sourcesInList.sumOf { it.faceCount }
                val addedClusters = sourcesInList.sumOf { it.clusterCount }
                val anySourceMe = sourcesInList.any { it.isMe }
                updatedTarget = existingTarget.copy(
                    faceCount = existingTarget.faceCount + addedFaces,
                    clusterCount = existingTarget.clusterCount + addedClusters,
                    isMe = existingTarget.isMe || anySourceMe,
                    updatedAt = System.currentTimeMillis()
                )
                val updatedList = currentList
                    .filterNot { it.id in sourceSet }
                    .map { if (it.id == targetPersonId) updatedTarget else it }
                    .sortedWith(
                        compareByDescending<PersonSummary> { it.isMe }
                            .thenByDescending { it.isPinned }
                            .thenBy { if (it.isNamed) 0 else 1 }
                            .thenByDescending { it.faceCount }
                    )
                visibleCacheByEngine[engine] = Triple(newVersion, visEntry.second, updatedList)
                writeVisiblePeopleSnapshot(engine, visEntry.second, updatedList)
            } else {
                // Target wasn't in visible cache (e.g. hidden or below minFaces); let next IO refresh it
                visibleCacheByEngine.remove(engine)
                runCatching { writableDb().delete("people_summary_snapshot", "engine_id = ?", arrayOf(engine)) }
            }
        } else {
            runCatching { writableDb().delete("people_summary_snapshot", "engine_id = ?", arrayOf(engine)) }
        }

        // 2. Prune merged sources from cached merge suggestions in-place (keeps cache fresh at newVersion)
        val mergeEntry = mergeSuggestionsCacheByEngine[engine]
        if (mergeEntry != null) {
            val filtered = mergeEntry.items
                .filterNot { it.source.id in sourceSet || it.target.id in sourceSet }
                .map { s ->
                    val ut = updatedTarget
                    when {
                        ut != null && s.target.id == targetPersonId -> s.copy(target = ut)
                        ut != null && s.source.id == targetPersonId -> s.copy(source = ut)
                        else -> s
                    }
                }
            mergeSuggestionsCacheByEngine[engine] = mergeEntry.copy(version = newVersion, items = filtered)
        }

        // 3. Prune merged sources from per-person review suggestion caches
        for (srcId in sourceSet) {
            reviewSuggestionsCacheByPerson.remove("$engine|$srcId")
        }
        reviewSuggestionsCacheByPerson.remove("$engine|$targetPersonId")
        val reviewKeys = reviewSuggestionsCacheByPerson.keys.toList()
        for (key in reviewKeys) {
            val entry = reviewSuggestionsCacheByPerson[key] ?: continue
            if (entry.engineId != engine) continue
            val pruned = entry.items.filterNot { it.sourcePersonId in sourceSet }
            reviewSuggestionsCacheByPerson[key] = entry.copy(version = newVersion, items = pruned)
        }

        // 4. Evict only affected persons from personFacesCache
        for (srcId in sourceSet) personFacesCache.remove(srcId)
        personFacesCache.remove(targetPersonId)
    }

    /**
     * Updates RAM caches in-place after confirming/assigning a single face to a person so
     * review confirmation is instant without nuking the entire People cache.
     */
    fun applyFaceAssignedInPlace(
        engineId: String,
        mediaUri: String,
        faceIndex: Int,
        targetPersonId: String,
        sourcePersonId: String?,
        newVersion: Long
    ) {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)

        // 1. Prune confirmed face from cached review suggestions
        val reviewKeys = reviewSuggestionsCacheByPerson.keys.toList()
        for (key in reviewKeys) {
            val entry = reviewSuggestionsCacheByPerson[key] ?: continue
            if (entry.engineId != engine) continue
            val filtered = entry.items.filterNot {
                it.face.mediaUri == mediaUri && it.face.faceIndex == faceIndex
            }
            reviewSuggestionsCacheByPerson[key] = entry.copy(version = newVersion, items = filtered)
        }

        // 2. Keep merge suggestions cache valid at newVersion (1 face move doesn't require O(N^2) rebuild)
        val mergeEntry = mergeSuggestionsCacheByEngine[engine]
        if (mergeEntry != null) {
            mergeSuggestionsCacheByEngine[engine] = mergeEntry.copy(version = newVersion)
        }

        // 3. Update visiblePeople face counts in-place if present
        val visEntry = visibleCacheByEngine[engine]
        if (visEntry != null) {
            val currentList = visEntry.third
            val hasTarget = currentList.any { it.id == targetPersonId }
            if (hasTarget) {
                val updatedList = currentList.mapNotNull { p ->
                    when (p.id) {
                        targetPersonId -> p.copy(faceCount = p.faceCount + 1, updatedAt = System.currentTimeMillis())
                        sourcePersonId -> {
                            val nextCount = (p.faceCount - 1).coerceAtLeast(0)
                            if (nextCount <= 0 || (!p.isNamed && nextCount < visEntry.second)) null
                            else p.copy(faceCount = nextCount, updatedAt = System.currentTimeMillis())
                        }
                        else -> p
                    }
                }
                visibleCacheByEngine[engine] = Triple(newVersion, visEntry.second, updatedList)
                writeVisiblePeopleSnapshot(engine, visEntry.second, updatedList)
            } else {
                visibleCacheByEngine.remove(engine)
                runCatching { writableDb().delete("people_summary_snapshot", "engine_id = ?", arrayOf(engine)) }
            }
        }

        // 4. Evict only affected persons from personFacesCache
        personFacesCache.remove(targetPersonId)
        if (sourcePersonId != null) personFacesCache.remove(sourcePersonId)
    }

    /**
     * Updates RAM caches and visible-people snapshot in-place after renaming a person so
     * naming is O(1) instant without wiping precomputed merge/review suggestions.
     */
    fun applyPersonRenamedInPlace(
        engineId: String,
        personId: String,
        newName: String,
        newVersion: Long
    ) {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)
        val clean = newName.trim()
        val isNamed = clean.isNotEmpty()
        val now = System.currentTimeMillis()
        var updatedSummary: PersonSummary? = null

        val visEntry = visibleCacheByEngine[engine]
        if (visEntry != null) {
            val found = visEntry.third.any { it.id == personId }
            if (found) {
                val updatedList = visEntry.third.map { p ->
                    if (p.id == personId) {
                        p.copy(displayName = clean, isNamed = isNamed, updatedAt = now).also { updatedSummary = it }
                    } else p
                }.sortedWith(
                    compareByDescending<PersonSummary> { it.isMe }
                        .thenByDescending { it.isPinned }
                        .thenBy { if (it.isNamed) 0 else 1 }
                        .thenByDescending { it.faceCount }
                )
                visibleCacheByEngine[engine] = Triple(newVersion, visEntry.second, updatedList)
                writeVisiblePeopleSnapshot(engine, visEntry.second, updatedList)
            } else {
                // Person might have crossed the unnamed->named visibility threshold; let next IO load include it
                visibleCacheByEngine.remove(engine)
                runCatching { writableDb().delete("people_summary_snapshot", "engine_id = ?", arrayOf(engine)) }
            }
        }

        val mergeEntry = mergeSuggestionsCacheByEngine[engine]
        if (mergeEntry != null) {
            val updated = mergeEntry.items.map { s ->
                val us = updatedSummary
                when {
                    s.target.id == personId -> s.copy(target = us ?: s.target.copy(displayName = clean, isNamed = isNamed))
                    s.source.id == personId -> s.copy(source = us ?: s.source.copy(displayName = clean, isNamed = isNamed))
                    else -> s
                }
            }
            mergeSuggestionsCacheByEngine[engine] = mergeEntry.copy(version = newVersion, items = updated)
        }

        val reviewKeys = reviewSuggestionsCacheByPerson.keys.toList()
        for (key in reviewKeys) {
            val entry = reviewSuggestionsCacheByPerson[key] ?: continue
            if (entry.engineId != engine) continue
            val updated = entry.items.map { item ->
                if (item.sourcePersonId == personId) item.copy(sourcePersonName = clean) else item
            }
            reviewSuggestionsCacheByPerson[key] = entry.copy(version = newVersion, items = updated)
        }
    }

    /**
     * Updates RAM caches in-place after splitting, removing, or bulk-moving faces so UI reflects
     * the change immediately without triggering a full People reload storm.
     */
    fun applyFacesMovedOrSplitInPlace(
        engineId: String,
        movedFaces: Collection<Pair<String, Int>>,
        sourcePersonIds: Collection<String>,
        targetPersonId: String?,
        newVersion: Long
    ) {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)
        if (movedFaces.isEmpty()) return
        val movedSet = movedFaces.toHashSet()
        val sourceSet = sourcePersonIds.toHashSet()
        val countMoved = movedFaces.size

        // 1. Update personFacesCache in-place for sources; evict target so it loads fresh if opened
        for (srcId in sourceSet) {
            val existing = personFacesCache[srcId]
            if (existing != null) {
                personFacesCache[srcId] = existing.filterNot { (it.mediaUri to it.faceIndex) in movedSet }
            }
        }
        if (targetPersonId != null) {
            personFacesCache.remove(targetPersonId)
        }

        // 2. Update visiblePeople cache in-place when target is either null or already in list
        val visEntry = visibleCacheByEngine[engine]
        if (visEntry != null) {
            val targetPresent = targetPersonId == null || visEntry.third.any { it.id == targetPersonId }
            if (targetPresent) {
                val now = System.currentTimeMillis()
                val updatedList = visEntry.third.mapNotNull { p ->
                    when {
                        p.id in sourceSet -> {
                            val nextCount = (p.faceCount - countMoved).coerceAtLeast(0)
                            if (nextCount <= 0 || (!p.isNamed && nextCount < visEntry.second)) null
                            else p.copy(faceCount = nextCount, updatedAt = now)
                        }
                        p.id == targetPersonId -> p.copy(faceCount = p.faceCount + countMoved, updatedAt = now)
                        else -> p
                    }
                }
                visibleCacheByEngine[engine] = Triple(newVersion, visEntry.second, updatedList)
                writeVisiblePeopleSnapshot(engine, visEntry.second, updatedList)
            } else {
                // Newly split person may now be visible (e.g. named or >= minFaces); refresh visible list cleanly
                visibleCacheByEngine.remove(engine)
                runCatching { writableDb().delete("people_summary_snapshot", "engine_id = ?", arrayOf(engine)) }
            }
        }

        // 3. Keep merge & review suggestion caches fresh at newVersion and prune moved faces
        val mergeEntry = mergeSuggestionsCacheByEngine[engine]
        if (mergeEntry != null) {
            mergeSuggestionsCacheByEngine[engine] = mergeEntry.copy(version = newVersion)
        }
        val reviewKeys = reviewSuggestionsCacheByPerson.keys.toList()
        for (key in reviewKeys) {
            val entry = reviewSuggestionsCacheByPerson[key] ?: continue
            if (entry.engineId != engine) continue
            val pruned = entry.items.filterNot { (it.face.mediaUri to it.face.faceIndex) in movedSet }
            reviewSuggestionsCacheByPerson[key] = entry.copy(version = newVersion, items = pruned)
        }
    }

    // ---- Ingestion & Indexing ----

    /**
     * Strictly RAM-only lookup safe to call on the main/UI thread without blocking on SQLite.
     */
    fun getCachedVisiblePeople(engineId: String): List<PersonSummary>? {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engine)
        val cached = visibleCacheByEngine[engine]
        if (cached != null && cached.second == minFaces) return cached.third
        return null
    }

    fun isVisiblePeopleCacheFresh(engineId: String): Boolean {
        val engine = FaceRecognitionSettings.normalizeEngineId(engineId)
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engine)
        val cached = visibleCacheByEngine[engine] ?: return false
        return cached.first == FaceStoreEvents.currentVersion() && cached.second == minFaces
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
