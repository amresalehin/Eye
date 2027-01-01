package com.amresalehin.emre.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import com.amresalehin.emre.people.data.suggestions.FaceCentroidCalculator
import com.amresalehin.emre.people.engine.FaceClustering
import com.amresalehin.emre.people.engine.YoloFaceConstants
import java.util.UUID
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Handles person & face mutations: rename, hide, pin, cover selection, merge, remove,
 * reassign, manual face tags, bounding box edits, split, and dismiss.
 */
internal class FacePersonMutationDao(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao,
    private val correctionsDao: FaceCorrectionHistoryDao
) {
    fun renamePerson(personId: String, newName: String) {
        val clean = newName.trim()
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        val oldName = querySingleString(db, "SELECT display_name FROM people WHERE person_id = ?", arrayOf(personId)).orEmpty()
        val cv = ContentValues().apply {
            put("display_name", clean)
            put("updated_at", System.currentTimeMillis())
        }
        db.beginTransaction()
        try {
            db.update("people", cv, "person_id = ?", arrayOf(personId))
            db.execSQL(
                "UPDATE precomputed_review_suggestions SET source_person_name = ? WHERE engine_id = ? AND source_person_id = ?",
                arrayOf(clean, engineId, personId)
            )
            if (oldName != clean) {
                val payload = JSONObject()
                    .put("personId", personId)
                    .put("oldName", oldName)
                    .toString()
                correctionsDao.recordCorrection(db, engineId, "rename", "Renamed to ${clean.ifBlank { "Unnamed" }}", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyPersonRenamedInPlace(engineId, personId, clean, nextVersion)
        FaceStoreEvents.publishPeopleUpdated(nextVersion)
    }

    fun setPersonHidden(personId: String, hidden: Boolean) {
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        val cv = ContentValues().apply {
            put("is_hidden", if (hidden) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", cv, "person_id = ?", arrayOf(personId))
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyPeopleHiddenInPlace(engineId, listOf(personId), hidden, nextVersion)
        if (hidden) {
            FaceStoreEvents.publishPeopleUpdated(nextVersion)
        } else {
            FaceStoreEvents.publishAllUpdated(nextVersion)
        }
    }

    fun setPersonPinned(personId: String, pinned: Boolean) {
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        val cv = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", cv, "person_id = ?", arrayOf(personId))
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyPeoplePinnedInPlace(engineId, listOf(personId), pinned, nextVersion)
        FaceStoreEvents.publishPeopleUpdated(nextVersion)
    }

    fun setPeopleHiddenBatch(personIds: Collection<String>, hidden: Boolean) {
        if (personIds.isEmpty()) return
        val db = writableDb()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("is_hidden", if (hidden) 1 else 0)
            put("updated_at", now)
        }
        val byEngine = HashMap<String, MutableList<String>>()
        db.beginTransaction()
        try {
            for (pid in personIds) {
                val eng = queryDao.resolvePersonEngineId(db, pid)
                byEngine.getOrPut(eng) { ArrayList() }.add(pid)
                db.update("people", cv, "person_id = ?", arrayOf(pid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        for ((eng, ids) in byEngine) {
            cache.applyPeopleHiddenInPlace(eng, ids, hidden, nextVersion)
        }
        if (hidden) {
            FaceStoreEvents.publishPeopleUpdated(nextVersion)
        } else {
            FaceStoreEvents.publishAllUpdated(nextVersion)
        }
    }

    fun setPeoplePinnedBatch(personIds: Collection<String>, pinned: Boolean) {
        if (personIds.isEmpty()) return
        val db = writableDb()
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", now)
        }
        val byEngine = HashMap<String, MutableList<String>>()
        db.beginTransaction()
        try {
            for (pid in personIds) {
                val eng = queryDao.resolvePersonEngineId(db, pid)
                byEngine.getOrPut(eng) { ArrayList() }.add(pid)
                db.update("people", cv, "person_id = ?", arrayOf(pid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        for ((eng, ids) in byEngine) {
            cache.applyPeoplePinnedInPlace(eng, ids, pinned, nextVersion)
        }
        FaceStoreEvents.publishPeopleUpdated(nextVersion)
    }

    fun setPersonCoverFace(personId: String, mediaUri: String, faceIndex: Int) {
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        val fid = faceKey(engineId, mediaUri, faceIndex)
        var bounds: RectF? = null
        db.rawQuery(
            "SELECT box_left, box_top, box_right, box_bottom FROM faces WHERE face_id = ? LIMIT 1",
            arrayOf(fid)
        ).use { c ->
            if (c.moveToFirst()) {
                bounds = RectF(c.getFloat(0), c.getFloat(1), c.getFloat(2), c.getFloat(3))
            }
        }
        val cv = ContentValues().apply {
            put("cover_face_id", fid)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", cv, "person_id = ?", arrayOf(personId))
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyPersonCoverUpdatedInPlace(engineId, personId, mediaUri, faceIndex, bounds, nextVersion)
        FaceStoreEvents.publishPeopleUpdated(nextVersion)
    }

    /**
     * O(1) person merge: reassign all cluster_person, pet_detections, facts, relations, and
     * dismissal rows from sourcePersonId -> targetPersonId in a single transaction.
     */
    fun mergePeople(sourcePersonId: String, targetPersonId: String) {
        if (sourcePersonId == targetPersonId) return
        mergePeopleBatch(listOf(sourcePersonId), targetPersonId)
    }

    /**
     * Single-transaction multi-person merge: guards against missing targets, migrates
     * clusters/pets/facts/relations/dismissals cleanly, and avoids N UI reload storms.
     */
    fun mergePeopleBatch(sourcePersonIds: List<String>, targetPersonId: String) {
        val sources = sourcePersonIds.distinct().filter { it != targetPersonId }
        if (sources.isEmpty()) return
        val db = writableDb()
        val targetExists = querySingleString(
            db,
            "SELECT engine_id FROM people WHERE person_id = ? LIMIT 1",
            arrayOf(targetPersonId)
        ) ?: return
        val engineId = targetExists.ifBlank { queryDao.resolvePersonEngineId(db, targetPersonId) }
        val actuallyMerged = ArrayList<String>(sources.size)
        db.beginTransaction()
        try {
            var anySrcMe = false
            for (sourcePersonId in sources) {
                val merged = mergeSingleSourceInTx(db, engineId, sourcePersonId, targetPersonId)
                if (merged != null) {
                    actuallyMerged.add(sourcePersonId)
                    if (merged) anySrcMe = true
                }
            }
            if (actuallyMerged.isNotEmpty()) {
                db.delete(
                    "precomputed_review_meta",
                    "engine_id = ? AND person_id = ?",
                    arrayOf(engineId, targetPersonId)
                )
                val targetUpdate = ContentValues().apply {
                    put("updated_at", System.currentTimeMillis())
                    if (anySrcMe) put("is_me", 1)
                }
                db.update("people", targetUpdate, "person_id = ?", arrayOf(targetPersonId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (actuallyMerged.isEmpty()) return
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyMergedPeopleInPlace(engineId, actuallyMerged, targetPersonId, nextVersion)
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    /**
     * Atomically merges an arbitrary list of `(sourcePersonId, targetPersonId)` pairs (such as
     * multi-selected Merge Suggestions). Resolves transitive chains (e.g. A->B and B->C both
     * resolve to C) via union-find so a source is never merged into an already-deleted target.
     */
    fun mergePeoplePairsBatch(pairs: List<Pair<String, String>>) {
        val validPairs = pairs.filter { (src, tgt) -> src.isNotBlank() && tgt.isNotBlank() && src != tgt }
        if (validPairs.isEmpty()) return

        // Resolve transitive chains: parent[src] = tgt, then path-compress to canonical root target.
        val parent = LinkedHashMap<String, String>()
        fun findRoot(id: String): String {
            var cur = id
            val visited = HashSet<String>()
            while (true) {
                val next = parent[cur] ?: return cur
                if (!visited.add(cur)) return cur
                cur = next
            }
        }
        for ((src, tgt) in validPairs) {
            val rSrc = findRoot(src)
            val rTgt = findRoot(tgt)
            if (rSrc != rTgt) {
                parent[rSrc] = rTgt
            }
        }

        val sourcesByTarget = LinkedHashMap<String, MutableList<String>>()
        for (src in parent.keys) {
            val root = findRoot(src)
            if (src != root) {
                sourcesByTarget.getOrPut(root) { ArrayList() }.add(src)
            }
        }
        if (sourcesByTarget.isEmpty()) return

        val db = writableDb()
        val mergedByEngineAndTarget = ArrayList<Triple<String, List<String>, String>>()
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            for ((targetId, sources) in sourcesByTarget) {
                val targetEngine = querySingleString(
                    db,
                    "SELECT engine_id FROM people WHERE person_id = ? LIMIT 1",
                    arrayOf(targetId)
                ) ?: continue
                val engineId = targetEngine.ifBlank { queryDao.resolvePersonEngineId(db, targetId) }
                val mergedHere = ArrayList<String>(sources.size)
                var anySrcMe = false
                for (sourceId in sources) {
                    val srcMe = mergeSingleSourceInTx(db, engineId, sourceId, targetId)
                    if (srcMe != null) {
                        mergedHere.add(sourceId)
                        if (srcMe) anySrcMe = true
                    }
                }
                if (mergedHere.isNotEmpty()) {
                    db.delete(
                        "precomputed_review_meta",
                        "engine_id = ? AND person_id = ?",
                        arrayOf(engineId, targetId)
                    )
                    val targetUpdate = ContentValues().apply {
                        put("updated_at", now)
                        if (anySrcMe) put("is_me", 1)
                    }
                    db.update("people", targetUpdate, "person_id = ?", arrayOf(targetId))
                    mergedByEngineAndTarget.add(Triple(engineId, mergedHere, targetId))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (mergedByEngineAndTarget.isEmpty()) return
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        for ((engineId, mergedSources, targetId) in mergedByEngineAndTarget) {
            cache.applyMergedPeopleInPlace(engineId, mergedSources, targetId, nextVersion)
        }
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    /**
     * Merges [sourcePersonId] into [targetPersonId] inside an open transaction.
     * Returns `true` if source was `is_me`, `false` if not, or `null` if source no longer existed.
     */
    private fun mergeSingleSourceInTx(
        db: SQLiteDatabase,
        engineId: String,
        sourcePersonId: String,
        targetPersonId: String
    ): Boolean? {
        var srcName = ""
        var srcHidden = 0
        var srcPinned = 0
        var srcMe = 0
        var srcCover: String? = null
        db.rawQuery(
            "SELECT display_name, is_hidden, is_pinned, is_me, cover_face_id FROM people WHERE person_id = ?",
            arrayOf(sourcePersonId)
        ).use { c ->
            if (c.moveToFirst()) {
                srcName = c.getString(0).orEmpty()
                srcHidden = c.getInt(1)
                srcPinned = c.getInt(2)
                srcMe = c.getInt(3)
                srcCover = c.getString(4)
            } else {
                return null
            }
        }
        val movedClusters = JSONArray()
        db.rawQuery(
            "SELECT cluster_id FROM cluster_person WHERE person_id = ?",
            arrayOf(sourcePersonId)
        ).use { c ->
            while (c.moveToNext()) movedClusters.put(c.getString(0))
        }

        val cvTarget = ContentValues().apply { put("person_id", targetPersonId) }
        db.update("cluster_person", cvTarget, "person_id = ?", arrayOf(sourcePersonId))
        runCatching { db.update("pet_detections", cvTarget, "person_id = ?", arrayOf(sourcePersonId)) }
        db.update("person_facts", cvTarget, "person_id = ?", arrayOf(sourcePersonId))

        // Migrate person_relations cleanly without self-loops or duplicates
        db.execSQL(
            "DELETE FROM person_relations WHERE (from_person_id = ? AND to_person_id = ?) OR (from_person_id = ? AND to_person_id = ?)",
            arrayOf(sourcePersonId, targetPersonId, targetPersonId, sourcePersonId)
        )
        db.execSQL(
            "UPDATE OR IGNORE person_relations SET from_person_id = ? WHERE from_person_id = ?",
            arrayOf(targetPersonId, sourcePersonId)
        )
        db.execSQL(
            "UPDATE OR IGNORE person_relations SET to_person_id = ? WHERE to_person_id = ?",
            arrayOf(targetPersonId, sourcePersonId)
        )
        db.delete("person_relations", "from_person_id = ? OR to_person_id = ?", arrayOf(sourcePersonId, sourcePersonId))

        // Clean up dismissal tables referencing the deleted source person
        db.delete(
            "dismissed_merge_pairs",
            "engine_id = ? AND (person_a = ? OR person_b = ?)",
            arrayOf(engineId, sourcePersonId, sourcePersonId)
        )
        db.execSQL(
            "UPDATE OR IGNORE dismissed_person_review_faces SET person_id = ? WHERE engine_id = ? AND person_id = ?",
            arrayOf(targetPersonId, engineId, sourcePersonId)
        )
        db.delete(
            "dismissed_person_review_faces",
            "engine_id = ? AND person_id = ?",
            arrayOf(engineId, sourcePersonId)
        )

        db.delete("people", "person_id = ?", arrayOf(sourcePersonId))

        db.delete(
            "precomputed_merge_suggestions",
            "engine_id = ? AND (source_person_id = ? OR target_person_id = ?)",
            arrayOf(engineId, sourcePersonId, sourcePersonId)
        )
        db.delete(
            "precomputed_review_suggestions",
            "engine_id = ? AND (person_id = ? OR source_person_id = ?)",
            arrayOf(engineId, sourcePersonId, sourcePersonId)
        )
        db.delete(
            "precomputed_review_meta",
            "engine_id = ? AND person_id = ?",
            arrayOf(engineId, sourcePersonId)
        )

        val payload = JSONObject()
            .put("sourcePersonId", sourcePersonId)
            .put("targetPersonId", targetPersonId)
            .put("sourceName", srcName)
            .put("sourceHidden", srcHidden)
            .put("sourcePinned", srcPinned)
            .put("sourceMe", srcMe)
            .put("sourceCover", srcCover ?: JSONObject.NULL)
            .put("movedClusters", movedClusters)
            .toString()
        correctionsDao.recordCorrection(db, engineId, "merge", "Merged people", payload)
        return srcMe != 0
    }

    /**
     * Recomputes `cluster_summary` (L2-normalized centroid + face count) for only the specified
     * [clusterIds] inside an open transaction so user face moves/splits/removals never leave
     * stale centroids for suggestions or incremental clustering.
     */
    private fun recomputeClusterSummariesInTx(
        db: SQLiteDatabase,
        engineId: String,
        clusterIds: Collection<String>
    ) {
        for (cid in clusterIds) {
            if (cid.isBlank()) continue
            var coreSum: FloatArray? = null
            var fallbackSum: FloatArray? = null
            var coreCount = 0
            var count = 0
            db.rawQuery(
                """
                SELECT f.embedding, f.score, f.blur, f.is_sideways
                FROM face_clusters fc
                JOIN faces f ON fc.face_id = f.face_id AND f.engine_id = fc.engine_id
                WHERE fc.engine_id = ? AND fc.cluster_id = ?
                """.trimIndent(),
                arrayOf(engineId, cid)
            ).use { c ->
                while (c.moveToNext()) {
                    val raw = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(0)) }.getOrNull() ?: continue
                    if (raw.isEmpty()) continue
                    val score = c.getFloat(1)
                    val blur = c.getDouble(2)
                    val isSideways = c.getInt(3) != 0
                    val isCore = !isSideways &&
                        blur >= YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD &&
                        score >= YoloFaceConstants.MIN_QUALITY_FACE_SCORE
                    val weight = FaceCentroidCalculator.computeFaceQualityWeight(score, blur, isSideways)
                    val norm = FaceClusterStore.normalize(raw)
                    count++
                    if (isCore) {
                        coreCount++
                        val acc = coreSum
                        if (acc == null) {
                            coreSum = FloatArray(norm.size) { i -> norm[i] * weight }
                        } else if (acc.size == norm.size) {
                            for (i in acc.indices) acc[i] += norm[i] * weight
                        }
                    } else {
                        val acc = fallbackSum
                        if (acc == null) {
                            fallbackSum = FloatArray(norm.size) { i -> norm[i] * weight }
                        } else if (acc.size == norm.size) {
                            for (i in acc.indices) acc[i] += norm[i] * weight
                        }
                    }
                }
            }
            val finalSum = if (coreCount > 0) coreSum else fallbackSum
            if (finalSum == null || count <= 0) {
                db.delete("cluster_summary", "cluster_id = ? AND engine_id = ?", arrayOf(cid, engineId))
            } else {
                var normSq = 0.0
                for (v in finalSum) normSq += v.toDouble() * v.toDouble()
                val n = sqrt(normSq).toFloat()
                if (n > 1e-6f) {
                    for (i in finalSum.indices) finalSum[i] /= n
                }
                db.insertWithOnConflict(
                    "cluster_summary",
                    null,
                    ContentValues().apply {
                        put("cluster_id", cid)
                        put("engine_id", engineId)
                        put("avg", FaceClusterStore.encodeFloatArray(finalSum))
                        put("count", count)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
        }
    }

    /**
     * Removes a face from its current person, records `not_person_feedback` for its old cluster,
     * and moves it into a fresh standalone cluster.
     */
    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        val db = writableDb()
        var oldPersonId: String? = null
        val touchedClusters = HashSet<String>()
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
            if (oldCluster != null) {
                touchedClusters.add(oldCluster)
                oldPersonId = querySingleString(
                    db,
                    "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                    arrayOf(oldCluster, engineId)
                )
                db.insertWithOnConflict(
                    "not_person_feedback",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", oldCluster)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(faceId))
            val newCluster = FaceClustering.newClusterId()
            touchedClusters.add(newCluster)
            val newPersonId = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            db.insertWithOnConflict(
                "face_clusters",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", newCluster)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", newPersonId)
                    put("engine_id", engineId)
                    put("display_name", "")
                    put("updated_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_IGNORE
            )
            db.insertWithOnConflict(
                "cluster_person",
                null,
                ContentValues().apply {
                    put("cluster_id", newCluster)
                    put("person_id", newPersonId)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            recomputeClusterSummariesInTx(db, engineId, touchedClusters)
            if (oldCluster != null) {
                val payload = JSONObject()
                    .put("faceId", faceId)
                    .put("oldCluster", oldCluster)
                    .put("newCluster", newCluster)
                    .put("newPersonId", newPersonId)
                    .toString()
                correctionsDao.recordCorrection(db, engineId, "remove_face", "Removed face from person", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = engineId,
            movedFaces = listOf(mediaUri to faceIndex),
            sourcePersonIds = listOfNotNull(oldPersonId),
            targetPersonId = null,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    fun assignFaceToPerson(mediaUri: String, faceIndex: Int, targetPersonId: String, engineId: String? = null) {
        val db = writableDb()
        val resolvedEngine = engineId ?: queryDao.resolvePersonEngineId(db, targetPersonId)
        val faceId = faceKey(resolvedEngine, mediaUri, faceIndex)
        var oldPersonId: String? = null
        val touchedClusters = HashSet<String>()
        db.beginTransaction()
        try {
            val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
            if (oldCluster != null) {
                touchedClusters.add(oldCluster)
                oldPersonId = querySingleString(
                    db,
                    "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                    arrayOf(oldCluster, resolvedEngine)
                )
            }
            val targetCluster = querySingleString(
                db,
                "SELECT cluster_id FROM cluster_person WHERE person_id = ? LIMIT 1",
                arrayOf(targetPersonId)
            ) ?: FaceClustering.newClusterId().also { cid ->
                db.insertWithOnConflict(
                    "cluster_person",
                    null,
                    ContentValues().apply {
                        put("cluster_id", cid)
                        put("person_id", targetPersonId)
                        put("engine_id", resolvedEngine)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            touchedClusters.add(targetCluster)
            db.execSQL(
                "UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ? AND person_id != ?",
                arrayOf(faceId, targetPersonId)
            )
            db.insertWithOnConflict(
                "face_clusters",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("cluster_id", targetCluster)
                    put("engine_id", resolvedEngine)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.delete(
                "precomputed_review_suggestions",
                "engine_id = ? AND face_id = ?",
                arrayOf(resolvedEngine, faceId)
            )
            recomputeClusterSummariesInTx(db, resolvedEngine, touchedClusters)
            if (oldCluster != null && oldCluster != targetCluster) {
                val payload = JSONObject()
                    .put("faceId", faceId)
                    .put("oldCluster", oldCluster)
                    .put("newCluster", targetCluster)
                    .toString()
                correctionsDao.recordCorrection(db, resolvedEngine, "assign_face", "Moved face to person", payload)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFaceAssignedInPlace(
            engineId = resolvedEngine,
            mediaUri = mediaUri,
            faceIndex = faceIndex,
            targetPersonId = targetPersonId,
            sourcePersonId = oldPersonId,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    fun createPersonWithName(name: String, engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String {
        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val cid = FaceClustering.newClusterId()
        val db = writableDb()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", pid)
                    put("engine_id", engineId)
                    put("display_name", name.trim())
                    put("updated_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.insertWithOnConflict(
                "cluster_person",
                null,
                ContentValues().apply {
                    put("cluster_id", cid)
                    put("person_id", pid)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.invalidateVisiblePeopleOnly(engineId)
        FaceStoreEvents.notifyPeopleUpdated()
        return pid
    }

    fun ensurePersonForFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        val db = writableDb()
        val existing = querySingleString(
            db,
            """
            SELECT cp.person_id FROM face_clusters fc
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE fc.face_id = ?
            """.trimIndent(),
            arrayOf(faceId)
        )
        if (existing != null) return existing
        val pid = createPersonWithName("", engineId)
        assignFaceToPerson(mediaUri, faceIndex, pid, engineId)
        return pid
    }

    fun addManualFaceTag(
        mediaUri: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        targetPersonId: String? = null,
        newPersonName: String? = null,
        rawEmbedding: FloatArray? = null,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val pid = targetPersonId ?: createPersonWithName(newPersonName.orEmpty(), engineId)
        val resolvedEngine = if (targetPersonId != null) queryDao.resolvePersonEngineId(writableDb(), targetPersonId) else engineId
        val nextIdx = (querySingleInt(
            readableDb(),
            "SELECT MAX(face_index) FROM faces WHERE media_uri = ? AND engine_id = ?",
            arrayOf(mediaUri, resolvedEngine)
        ) ?: -1) + 1
        val faceId = faceKey(resolvedEngine, mediaUri, nextIdx)
        val db = writableDb()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "faces",
                null,
                ContentValues().apply {
                    put("face_id", faceId)
                    put("engine_id", resolvedEngine)
                    put("media_uri", mediaUri)
                    put("face_index", nextIdx)
                    put("box_left", left)
                    put("box_top", top)
                    put("box_right", right)
                    put("box_bottom", bottom)
                    put("embedding", FaceClusterStore.encodeFloatArray(rawEmbedding ?: FloatArray(0)))
                    put("score", 1.0f)
                    put("blur", 10_000f)
                    put("is_sideways", 0)
                    put("creation_time", System.currentTimeMillis())
                    put("model_version", resolvedEngine)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        assignFaceToPerson(mediaUri, nextIdx, pid, resolvedEngine)
        return pid
    }

    fun dismissFaces(
        faces: List<Pair<String, Int>>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        if (faces.isEmpty()) return
        val db = writableDb()
        val sourcePersonIds = HashSet<String>()
        val touchedClusters = HashSet<String>()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for ((uri, idx) in faces) {
                val faceId = faceKey(engineId, uri, idx)
                val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
                if (oldCluster != null) {
                    touchedClusters.add(oldCluster)
                    querySingleString(
                        db,
                        "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                        arrayOf(oldCluster, engineId)
                    )?.let { sourcePersonIds.add(it) }
                    db.insertWithOnConflict(
                        "not_person_feedback",
                        null,
                        ContentValues().apply {
                            put("face_id", faceId)
                            put("cluster_id", oldCluster)
                        },
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                }
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(faceId))
                val newCluster = FaceClustering.newClusterId()
                touchedClusters.add(newCluster)
                val newPersonId = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", newCluster)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.insertWithOnConflict(
                    "people",
                    null,
                    ContentValues().apply {
                        put("person_id", newPersonId)
                        put("engine_id", engineId)
                        put("display_name", "")
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
                db.insertWithOnConflict(
                    "cluster_person",
                    null,
                    ContentValues().apply {
                        put("cluster_id", newCluster)
                        put("person_id", newPersonId)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            recomputeClusterSummariesInTx(db, engineId, touchedClusters)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = engineId,
            movedFaces = faces,
            sourcePersonIds = sourcePersonIds,
            targetPersonId = null,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    /**
     * Single-transaction batch face reassignment: avoids N transactions and N UI reload storms.
     */
    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) {
        if (faces.isEmpty()) return
        val db = writableDb()
        val resolvedEngine = engineId
        val sourcePersonIds = HashSet<String>()
        val touchedClusters = HashSet<String>()
        db.beginTransaction()
        try {
            val targetCluster = querySingleString(
                db,
                "SELECT cluster_id FROM cluster_person WHERE person_id = ? LIMIT 1",
                arrayOf(targetPersonId)
            ) ?: FaceClustering.newClusterId().also { cid ->
                db.insertWithOnConflict(
                    "cluster_person",
                    null,
                    ContentValues().apply {
                        put("cluster_id", cid)
                        put("person_id", targetPersonId)
                        put("engine_id", resolvedEngine)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            touchedClusters.add(targetCluster)
            for ((uri, idx) in faces) {
                val faceId = faceKey(resolvedEngine, uri, idx)
                val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
                if (oldCluster != null) {
                    touchedClusters.add(oldCluster)
                    querySingleString(
                        db,
                        "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                        arrayOf(oldCluster, resolvedEngine)
                    )?.let { if (it != targetPersonId) sourcePersonIds.add(it) }
                }
                db.execSQL(
                    "UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ? AND person_id != ?",
                    arrayOf(faceId, targetPersonId)
                )
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", targetCluster)
                        put("engine_id", resolvedEngine)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.delete(
                    "precomputed_review_suggestions",
                    "engine_id = ? AND face_id = ?",
                    arrayOf(resolvedEngine, faceId)
                )
            }
            recomputeClusterSummariesInTx(db, resolvedEngine, touchedClusters)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = resolvedEngine,
            movedFaces = faces,
            sourcePersonIds = sourcePersonIds,
            targetPersonId = targetPersonId,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
    }

    /**
     * Single-transaction split of selected faces into a brand-new person: avoids N+1 transactions
     * and N+1 cache invalidations/UI reload storms.
     */
    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String {
        val pid = "person_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val cid = FaceClustering.newClusterId()
        val db = writableDb()
        val sourcePersonIds = HashSet<String>()
        val touchedClusters = HashSet<String>()
        touchedClusters.add(cid)
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "people",
                null,
                ContentValues().apply {
                    put("person_id", pid)
                    put("engine_id", engineId)
                    put("display_name", newPersonName.trim())
                    put("updated_at", now)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.insertWithOnConflict(
                "cluster_person",
                null,
                ContentValues().apply {
                    put("cluster_id", cid)
                    put("person_id", pid)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            for ((uri, idx) in faces) {
                val faceId = faceKey(engineId, uri, idx)
                val oldCluster = querySingleString(db, "SELECT cluster_id FROM face_clusters WHERE face_id = ?", arrayOf(faceId))
                if (oldCluster != null) {
                    touchedClusters.add(oldCluster)
                    querySingleString(
                        db,
                        "SELECT person_id FROM cluster_person WHERE cluster_id = ? AND engine_id = ? LIMIT 1",
                        arrayOf(oldCluster, engineId)
                    )?.let { sourcePersonIds.add(it) }
                    db.insertWithOnConflict(
                        "not_person_feedback",
                        null,
                        ContentValues().apply {
                            put("face_id", faceId)
                            put("cluster_id", oldCluster)
                        },
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                }
                db.execSQL("UPDATE people SET cover_face_id = NULL WHERE cover_face_id = ?", arrayOf(faceId))
                db.insertWithOnConflict(
                    "face_clusters",
                    null,
                    ContentValues().apply {
                        put("face_id", faceId)
                        put("cluster_id", cid)
                        put("engine_id", engineId)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.delete(
                    "precomputed_review_suggestions",
                    "engine_id = ? AND face_id = ?",
                    arrayOf(engineId, faceId)
                )
            }
            recomputeClusterSummariesInTx(db, engineId, touchedClusters)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyFacesMovedOrSplitInPlace(
            engineId = engineId,
            movedFaces = faces,
            sourcePersonIds = sourcePersonIds,
            targetPersonId = pid,
            newVersion = nextVersion
        )
        FaceStoreEvents.publishAllUpdated(nextVersion)
        return pid
    }
}
