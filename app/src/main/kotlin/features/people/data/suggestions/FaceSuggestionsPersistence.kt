package com.amresalehin.emre.people.data.suggestions

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.people.data.FaceClusterCache
import com.amresalehin.emre.people.data.FacePeopleQueryDao
import com.amresalehin.emre.people.data.FaceStoreEvents
import com.amresalehin.emre.people.data.MergeSuggestion
import com.amresalehin.emre.people.data.MergeSuggestionsCacheEntry
import com.amresalehin.emre.people.data.PersonReviewSuggestion
import com.amresalehin.emre.people.data.PersonSummary
import com.amresalehin.emre.people.data.ReviewSuggestionsCacheEntry
import com.amresalehin.emre.people.data.StoredFace
import com.amresalehin.emre.people.data.faceKey
import com.amresalehin.emre.people.data.getFaceMeta
import com.amresalehin.emre.people.data.metaKey
import com.amresalehin.emre.people.data.setFaceMeta

/**
 * SQLite persistence, cache warming, and dismissal handling for precomputed Merge and Review
 * face suggestions.
 */
internal class FaceSuggestionsPersistence(
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao
) {
    fun hasPersistedMergeSuggestions(
        engineId: String,
        minFaces: Int,
        maxDistBits: Long
    ): Boolean {
        val expected = "$minFaces|$maxDistBits"
        return runCatching {
            getFaceMeta(readableDb(), metaKey(engineId, META_MERGE_SUGGESTIONS)) == expected
        }.getOrDefault(false)
    }

    fun hasPersistedReviewSuggestions(
        engineId: String,
        maxDistBits: Long
    ): Boolean {
        return runCatching {
            val visible = queryDao.loadVisiblePeopleCached(engineId)
                .filter { it.entityType != "pet" }
                .take(MAX_BATCH_PRECOMPUTE_PEOPLE)
            if (visible.isEmpty()) return@runCatching true
            val readyIds = HashSet<String>()
            readableDb().rawQuery(
                "SELECT person_id FROM precomputed_review_meta WHERE engine_id = ? AND max_distance_bits = ?",
                arrayOf(engineId, maxDistBits.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let { readyIds.add(it) }
                }
            }
            visible.all { it.id in readyIds }
        }.getOrDefault(false)
    }

    fun warmPersistedSuggestionsIntoMemory(
        engineId: String,
        minFaces: Int,
        mergeDistBits: Long,
        reviewDistBits: Long
    ) {
        val v = FaceStoreEvents.currentVersion()
        runCatching {
            val expectedMerge = "$minFaces|$mergeDistBits"
            if (cache.mergeSuggestionsCacheByEngine[engineId]?.version != v &&
                getFaceMeta(readableDb(), metaKey(engineId, META_MERGE_SUGGESTIONS)) == expectedMerge
            ) {
                val visible = queryDao.loadVisiblePeopleCached(engineId)
                val byId = visible.associateBy { it.id }
                val persistedMerges = readPersistedMergeSuggestions(engineId, minFaces, mergeDistBits, byId)
                if (persistedMerges != null && FaceStoreEvents.currentVersion() == v) {
                    cache.mergeSuggestionsCacheByEngine[engineId] =
                        MergeSuggestionsCacheEntry(v, minFaces, mergeDistBits, persistedMerges)
                }
            }
        }
        runCatching {
            val db = readableDb()
            val readyPeople = HashSet<String>()
            db.rawQuery(
                "SELECT person_id FROM precomputed_review_meta WHERE engine_id = ? AND max_distance_bits = ?",
                arrayOf(engineId, reviewDistBits.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let { readyPeople.add(it) }
                }
            }
            if (readyPeople.isEmpty()) return@runCatching
            val grouped = HashMap<String, ArrayList<PersonReviewSuggestion>>(readyPeople.size)
            for (pid in readyPeople) {
                grouped[pid] = ArrayList()
            }
            val seenKeys = HashSet<String>()
            db.rawQuery(
                """
                SELECT
                    person_id,
                    media_uri,
                    face_index,
                    cluster_id,
                    source_person_id,
                    source_person_name,
                    source_person_face_count,
                    box_left,
                    box_top,
                    box_right,
                    box_bottom,
                    score,
                    blur,
                    is_sideways,
                    model_version,
                    distance
                FROM precomputed_review_suggestions
                WHERE engine_id = ?
                ORDER BY person_id ASC, distance ASC
                """.trimIndent(),
                arrayOf(engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0) ?: continue
                    val list = grouped[pid] ?: continue
                    if (list.size >= MAX_REVIEW_SUGGESTIONS_PER_PERSON) continue
                    val mediaUri = c.getString(1) ?: continue
                    val faceIndex = c.getInt(2)
                    if (!seenKeys.add("$pid|$mediaUri#$faceIndex")) continue
                    val clusterId = c.getString(3).orEmpty()
                    val sourcePid = if (c.isNull(4)) null else c.getString(4)
                    val sourceName = c.getString(5).orEmpty()
                    val sourceFaceCount = c.getInt(6).coerceAtLeast(1)
                    val storedFace = StoredFace(
                        mediaUri = mediaUri,
                        faceIndex = faceIndex,
                        clusterId = clusterId,
                        embedding = EMPTY_EMBEDDING,
                        personId = sourcePid,
                        boxLeft = c.getFloat(7),
                        boxTop = c.getFloat(8),
                        boxRight = c.getFloat(9),
                        boxBottom = c.getFloat(10),
                        confidence = c.getFloat(11),
                        blurValue = c.getFloat(12),
                        isSideways = c.getInt(13) != 0,
                        engineId = engineId,
                        modelVersion = c.getString(14).orEmpty()
                    )
                    list.add(
                        PersonReviewSuggestion(
                            personId = pid,
                            face = storedFace,
                            sourcePersonId = sourcePid,
                            sourcePersonName = sourceName,
                            sourcePersonFaceCount = sourceFaceCount,
                            distance = c.getFloat(15).coerceAtLeast(0f)
                        )
                    )
                }
            }
            if (FaceStoreEvents.currentVersion() == v) {
                for ((pid, items) in grouped) {
                    val key = "$engineId|$pid"
                    cache.reviewSuggestionsCacheByPerson[key] =
                        ReviewSuggestionsCacheEntry(v, engineId, reviewDistBits, items)
                }
            }
        }
    }

    fun readPersistedMergeSuggestions(
        engineId: String,
        minFaces: Int,
        maxDistBits: Long,
        byId: Map<String, PersonSummary>
    ): List<MergeSuggestion>? {
        val db = readableDb()
        val expectedMeta = "$minFaces|$maxDistBits"
        if (getFaceMeta(db, metaKey(engineId, META_MERGE_SUGGESTIONS)) != expectedMeta) {
            return null
        }
        val out = ArrayList<MergeSuggestion>()
        val seenKeys = HashSet<String>()
        db.rawQuery(
            """
            SELECT source_person_id, target_person_id, distance
            FROM precomputed_merge_suggestions
            WHERE engine_id = ? AND min_faces = ? AND max_distance_bits = ?
            ORDER BY distance ASC
            LIMIT $MAX_PERSISTED_MERGE_SUGGESTIONS
            """.trimIndent(),
            arrayOf(engineId, minFaces.toString(), maxDistBits.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val srcId = c.getString(0) ?: continue
                val tgtId = c.getString(1) ?: continue
                if (srcId == tgtId) continue
                val src = byId[srcId] ?: continue
                val tgt = byId[tgtId] ?: continue
                val dist = c.getFloat(2).coerceAtLeast(0f)
                val key = "${tgt.id}\u0000${src.id}"
                if (seenKeys.add(key)) {
                    out.add(MergeSuggestion(source = src, target = tgt, distance = dist))
                }
            }
        }
        return out
    }

    fun persistMergeSuggestions(
        engineId: String,
        minFaces: Int,
        maxDistBits: Long,
        suggestions: List<MergeSuggestion>
    ) {
        runCatching {
            val db = writableDb()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.delete("precomputed_merge_suggestions", "engine_id = ?", arrayOf(engineId))
                val toSave = suggestions.take(MAX_PERSISTED_MERGE_SUGGESTIONS)
                for (s in toSave) {
                    db.insertWithOnConflict(
                        "precomputed_merge_suggestions",
                        null,
                        ContentValues().apply {
                            put("engine_id", engineId)
                            put("source_person_id", s.source.id)
                            put("target_person_id", s.target.id)
                            put("distance", s.distance.toDouble())
                            put("min_faces", minFaces)
                            put("max_distance_bits", maxDistBits)
                            put("updated_at", now)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
                setFaceMeta(db, metaKey(engineId, META_MERGE_SUGGESTIONS), "$minFaces|$maxDistBits")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String
    ) {
        val (a, b) = if (personAId <= personBId) personAId to personBId else personBId to personAId
        val db = writableDb()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "dismissed_merge_pairs",
                null,
                ContentValues().apply {
                    put("person_a", a)
                    put("person_b", b)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.delete(
                "precomputed_merge_suggestions",
                "engine_id = ? AND ((source_person_id = ? AND target_person_id = ?) OR (source_person_id = ? AND target_person_id = ?))",
                arrayOf(engineId, a, b, b, a)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val cached = cache.mergeSuggestionsCacheByEngine[engineId]
        if (cached != null) {
            val filtered = cached.items.filterNot { s ->
                (s.source.id == a && s.target.id == b) || (s.source.id == b && s.target.id == a)
            }
            cache.mergeSuggestionsCacheByEngine[engineId] = cached.copy(items = filtered)
        }
    }

    fun readPersistedReviewSuggestions(
        engineId: String,
        personId: String,
        maxDistBits: Long
    ): List<PersonReviewSuggestion>? {
        val db = readableDb()
        val readyBits = db.rawQuery(
            "SELECT max_distance_bits FROM precomputed_review_meta WHERE engine_id = ? AND person_id = ? LIMIT 1",
            arrayOf(engineId, personId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        if (readyBits != maxDistBits) return null

        val out = ArrayList<PersonReviewSuggestion>()
        val seenKeys = HashSet<String>()
        db.rawQuery(
            """
            SELECT
                media_uri,
                face_index,
                cluster_id,
                source_person_id,
                source_person_name,
                source_person_face_count,
                box_left,
                box_top,
                box_right,
                box_bottom,
                score,
                blur,
                is_sideways,
                model_version,
                distance
            FROM precomputed_review_suggestions
            WHERE engine_id = ? AND person_id = ?
            ORDER BY distance ASC
            LIMIT $MAX_REVIEW_SUGGESTIONS_PER_PERSON
            """.trimIndent(),
            arrayOf(engineId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                val mediaUri = c.getString(0) ?: continue
                val faceIndex = c.getInt(1)
                val key = "$mediaUri#$faceIndex"
                if (!seenKeys.add(key)) continue
                val clusterId = c.getString(2).orEmpty()
                val sourcePid = if (c.isNull(3)) null else c.getString(3)
                val sourceName = c.getString(4).orEmpty()
                val sourceFaceCount = c.getInt(5).coerceAtLeast(1)
                val storedFace = StoredFace(
                    mediaUri = mediaUri,
                    faceIndex = faceIndex,
                    clusterId = clusterId,
                    embedding = EMPTY_EMBEDDING,
                    personId = sourcePid,
                    boxLeft = c.getFloat(6),
                    boxTop = c.getFloat(7),
                    boxRight = c.getFloat(8),
                    boxBottom = c.getFloat(9),
                    confidence = c.getFloat(10),
                    blurValue = c.getFloat(11),
                    isSideways = c.getInt(12) != 0,
                    engineId = engineId,
                    modelVersion = c.getString(13).orEmpty()
                )
                out.add(
                    PersonReviewSuggestion(
                        personId = personId,
                        face = storedFace,
                        sourcePersonId = sourcePid,
                        sourcePersonName = sourceName,
                        sourcePersonFaceCount = sourceFaceCount,
                        distance = c.getFloat(14).coerceAtLeast(0f)
                    )
                )
            }
        }
        return out
    }

    fun persistReviewSuggestions(
        engineId: String,
        personId: String,
        maxDistBits: Long,
        suggestions: List<PersonReviewSuggestion>
    ) {
        runCatching {
            val db = writableDb()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.delete(
                    "precomputed_review_suggestions",
                    "engine_id = ? AND person_id = ?",
                    arrayOf(engineId, personId)
                )
                val toSave = suggestions.take(MAX_REVIEW_SUGGESTIONS_PER_PERSON)
                for (s in toSave) {
                    val f = s.face
                    val fid = faceKey(engineId, f.mediaUri, f.faceIndex)
                    db.insertWithOnConflict(
                        "precomputed_review_suggestions",
                        null,
                        ContentValues().apply {
                            put("engine_id", engineId)
                            put("person_id", personId)
                            put("face_id", fid)
                            put("media_uri", f.mediaUri)
                            put("face_index", f.faceIndex)
                            put("cluster_id", f.clusterId)
                            if (s.sourcePersonId != null) put("source_person_id", s.sourcePersonId) else putNull("source_person_id")
                            put("source_person_name", s.sourcePersonName)
                            put("source_person_face_count", s.sourcePersonFaceCount)
                            put("box_left", f.boxLeft.toDouble())
                            put("box_top", f.boxTop.toDouble())
                            put("box_right", f.boxRight.toDouble())
                            put("box_bottom", f.boxBottom.toDouble())
                            put("score", f.confidence.toDouble())
                            put("blur", f.blurValue.toDouble())
                            put("is_sideways", if (f.isSideways) 1 else 0)
                            put("model_version", f.modelVersion)
                            put("distance", s.distance.toDouble())
                            put("updated_at", now)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
                db.insertWithOnConflict(
                    "precomputed_review_meta",
                    null,
                    ContentValues().apply {
                        put("engine_id", engineId)
                        put("person_id", personId)
                        put("max_distance_bits", maxDistBits)
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun dismissReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String
    ) {
        val db = writableDb()
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "dismissed_person_review_faces",
                null,
                ContentValues().apply {
                    put("person_id", personId)
                    put("face_id", faceId)
                    put("engine_id", engineId)
                    put("created_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.delete(
                "precomputed_review_suggestions",
                "engine_id = ? AND person_id = ? AND face_id = ?",
                arrayOf(engineId, personId, faceId)
            )
            db.rawQuery(
                "SELECT cluster_id FROM cluster_person WHERE person_id = ? AND engine_id = ?",
                arrayOf(personId, engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    db.insertWithOnConflict(
                        "not_person_feedback",
                        null,
                        ContentValues().apply {
                            put("face_id", faceId)
                            put("cluster_id", c.getString(0))
                        },
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val cacheKey = "$engineId|$personId"
        val cached = cache.reviewSuggestionsCacheByPerson[cacheKey]
        if (cached != null) {
            val filtered = cached.items.filterNot {
                it.face.mediaUri == mediaUri && it.face.faceIndex == faceIndex
            }
            cache.reviewSuggestionsCacheByPerson[cacheKey] = cached.copy(items = filtered)
        }
    }

    companion object {
        const val META_MERGE_SUGGESTIONS = "merge_suggestions_meta"
        const val MAX_PERSISTED_MERGE_SUGGESTIONS = 500
        const val MAX_REVIEW_SUGGESTIONS_PER_PERSON = 120
        const val MAX_BATCH_PRECOMPUTE_PEOPLE = 500
        val EMPTY_EMBEDDING = FloatArray(0)
    }
}
