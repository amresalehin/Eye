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
import com.amresalehin.emre.people.data.StoredFace
import com.amresalehin.emre.people.data.faceKey
import com.amresalehin.emre.people.data.getFaceMeta
import com.amresalehin.emre.people.data.metaKey
import com.amresalehin.emre.people.data.setFaceMeta

/**
 * SQLite persistence, cache warming, and dismissal handling for precomputed Merge and Review
 * face suggestions. Stores and serves all results without artificial caps while loading
 * per-person review suggestions lazily from indexed SQLite to keep RAM usage minimal.
 */
internal class FaceSuggestionsPersistence(
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao
) {
    private fun mergeMetaToken(minFaces: Int, maxDistBits: Long): String =
        "v2|complete|$minFaces|$maxDistBits"

    fun hasPersistedMergeSuggestions(
        engineId: String,
        minFaces: Int,
        maxDistBits: Long
    ): Boolean {
        val expected = mergeMetaToken(minFaces, maxDistBits)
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

    /**
     * Warms engine-wide merge suggestions and only the top recently visible people's review
     * suggestions into the bounded LRU cache. All remaining people stay on disk in indexed
     * SQLite (`idx_precomputed_review_person_dist`) and load lazily in <2ms on tap.
     */
    fun warmPersistedSuggestionsIntoMemory(
        engineId: String,
        minFaces: Int,
        mergeDistBits: Long,
        reviewDistBits: Long
    ) {
        val v = FaceStoreEvents.currentFaceMembershipVersion()
        val visible = runCatching { queryDao.loadVisiblePeopleCached(engineId) }.getOrDefault(emptyList())
        runCatching {
            val expectedMerge = mergeMetaToken(minFaces, mergeDistBits)
            val existingMerge = cache.mergeSuggestionsCacheByEngine[engineId]
            if ((existingMerge == null || !existingMerge.isComplete || existingMerge.version != v) &&
                getFaceMeta(readableDb(), metaKey(engineId, META_MERGE_SUGGESTIONS)) == expectedMerge
            ) {
                val byId = visible.associateBy { it.id }
                val persistedMerges = readPersistedMergeSuggestions(engineId, minFaces, mergeDistBits, byId)
                if (persistedMerges != null && FaceStoreEvents.currentFaceMembershipVersion() == v) {
                    cache.mergeSuggestionsCacheByEngine[engineId] =
                        MergeSuggestionsCacheEntry(v, minFaces, mergeDistBits, persistedMerges, isComplete = true)
                }
            }
        }
        runCatching {
            val topHumanIds = visible
                .asSequence()
                .filter { it.entityType != "pet" }
                .take(WARM_TOP_REVIEW_PEOPLE)
                .map { it.id }
                .toList()
            for (pid in topHumanIds) {
                if (FaceStoreEvents.currentFaceMembershipVersion() != v) break
                val key = "$engineId|$pid"
                val existing = cache.reviewSuggestionsCacheByPerson[key]
                if (existing != null && existing.version == v && existing.maxDistanceBits == reviewDistBits) continue
                val persisted = readPersistedReviewSuggestions(engineId, pid, reviewDistBits) ?: continue
                if (FaceStoreEvents.currentFaceMembershipVersion() == v) {
                    cache.reviewSuggestionsCacheByPerson[key] =
                        com.amresalehin.emre.people.data.ReviewSuggestionsCacheEntry(v, engineId, reviewDistBits, persisted)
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
        val expectedMeta = mergeMetaToken(minFaces, maxDistBits)
        if (getFaceMeta(db, metaKey(engineId, META_MERGE_SUGGESTIONS)) != expectedMeta) {
            return null
        }
        val out = ArrayList<MergeSuggestion>()
        val seenKeys = HashSet<String>()
        var hasStaleReference = false
        db.rawQuery(
            """
            SELECT source_person_id, target_person_id, distance
            FROM precomputed_merge_suggestions
            WHERE engine_id = ? AND min_faces = ? AND max_distance_bits = ?
            ORDER BY distance ASC
            """.trimIndent(),
            arrayOf(engineId, minFaces.toString(), maxDistBits.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val srcId = c.getString(0) ?: continue
                val tgtId = c.getString(1) ?: continue
                if (srcId == tgtId) continue
                val src = byId[srcId]
                val tgt = byId[tgtId]
                if (src == null || tgt == null) {
                    hasStaleReference = true
                    break
                }
                val dist = c.getFloat(2).coerceAtLeast(0f)
                val key = "${tgt.id}\u0000${src.id}"
                if (seenKeys.add(key)) {
                    out.add(MergeSuggestion(source = src, target = tgt, distance = dist))
                }
            }
        }
        return if (hasStaleReference) null else out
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
                val insertStmt = db.compileStatement(
                    """
                    INSERT OR REPLACE INTO precomputed_merge_suggestions (
                        engine_id, source_person_id, target_person_id, distance, min_faces, max_distance_bits, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent()
                )
                try {
                    for (s in suggestions) {
                        insertStmt.clearBindings()
                        insertStmt.bindString(1, engineId)
                        insertStmt.bindString(2, s.source.id)
                        insertStmt.bindString(3, s.target.id)
                        insertStmt.bindDouble(4, s.distance.toDouble())
                        insertStmt.bindLong(5, minFaces.toLong())
                        insertStmt.bindLong(6, maxDistBits)
                        insertStmt.bindLong(7, now)
                        insertStmt.executeInsert()
                    }
                } finally {
                    insertStmt.close()
                }
                setFaceMeta(db, metaKey(engineId, META_MERGE_SUGGESTIONS), mergeMetaToken(minFaces, maxDistBits))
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
        persistReviewSuggestionsBatch(
            engineId = engineId,
            maxDistBits = maxDistBits,
            suggestionsByPerson = mapOf(personId to suggestions)
        )
    }

    fun persistReviewSuggestionsBatch(
        engineId: String,
        maxDistBits: Long,
        suggestionsByPerson: Map<String, List<PersonReviewSuggestion>>
    ) {
        if (suggestionsByPerson.isEmpty()) return
        runCatching {
            val db = writableDb()
            val now = System.currentTimeMillis()
            val entries = suggestionsByPerson.entries.toList()
            for (batch in entries.chunked(PERSIST_BATCH_PEOPLE)) {
                db.beginTransaction()
                try {
                    val insertSuggestion = db.compileStatement(
                        """
                        INSERT OR REPLACE INTO precomputed_review_suggestions (
                            engine_id, person_id, face_id, media_uri, face_index, cluster_id,
                            source_person_id, source_person_name, source_person_face_count,
                            box_left, box_top, box_right, box_bottom,
                            score, blur, is_sideways, model_version, distance, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent()
                    )
                    val insertMeta = db.compileStatement(
                        """
                        INSERT OR REPLACE INTO precomputed_review_meta (
                            engine_id, person_id, max_distance_bits, updated_at
                        ) VALUES (?, ?, ?, ?)
                        """.trimIndent()
                    )
                    try {
                        for ((personId, suggestions) in batch) {
                            db.delete(
                                "precomputed_review_suggestions",
                                "engine_id = ? AND person_id = ?",
                                arrayOf(engineId, personId)
                            )
                            for (s in suggestions) {
                                val f = s.face
                                val fid = faceKey(engineId, f.mediaUri, f.faceIndex)
                                insertSuggestion.clearBindings()
                                insertSuggestion.bindString(1, engineId)
                                insertSuggestion.bindString(2, personId)
                                insertSuggestion.bindString(3, fid)
                                insertSuggestion.bindString(4, f.mediaUri)
                                insertSuggestion.bindLong(5, f.faceIndex.toLong())
                                insertSuggestion.bindString(6, f.clusterId)
                                if (s.sourcePersonId != null) {
                                    insertSuggestion.bindString(7, s.sourcePersonId)
                                } else {
                                    insertSuggestion.bindNull(7)
                                }
                                insertSuggestion.bindString(8, s.sourcePersonName)
                                insertSuggestion.bindLong(9, s.sourcePersonFaceCount.toLong())
                                insertSuggestion.bindDouble(10, f.boxLeft.toDouble())
                                insertSuggestion.bindDouble(11, f.boxTop.toDouble())
                                insertSuggestion.bindDouble(12, f.boxRight.toDouble())
                                insertSuggestion.bindDouble(13, f.boxBottom.toDouble())
                                insertSuggestion.bindDouble(14, f.confidence.toDouble())
                                insertSuggestion.bindDouble(15, f.blurValue.toDouble())
                                insertSuggestion.bindLong(16, if (f.isSideways) 1L else 0L)
                                insertSuggestion.bindString(17, f.modelVersion)
                                insertSuggestion.bindDouble(18, s.distance.toDouble())
                                insertSuggestion.bindLong(19, now)
                                insertSuggestion.executeInsert()
                            }
                            insertMeta.clearBindings()
                            insertMeta.bindString(1, engineId)
                            insertMeta.bindString(2, personId)
                            insertMeta.bindLong(3, maxDistBits)
                            insertMeta.bindLong(4, now)
                            insertMeta.executeInsert()
                        }
                    } finally {
                        insertSuggestion.close()
                        insertMeta.close()
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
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
        private const val PERSIST_BATCH_PEOPLE = 50
        private const val WARM_TOP_REVIEW_PEOPLE = 8
        val EMPTY_EMBEDDING = FloatArray(0)
    }
}
