package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.util.UUID
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.CandidateClusterContext
import com.amresalehin.emregallery.people.engine.EnteFaceConstants
import com.amresalehin.emregallery.people.engine.FaceQualityMetrics
import com.amresalehin.emregallery.people.engine.FaceVectorMath
import com.amresalehin.emregallery.people.engine.MediaRecognitionContext
import com.amresalehin.emregallery.people.engine.RecognitionContextScorer

internal class FaceIngestionStore(private val store: FaceClusterStore) {

    @Synchronized
    fun addFace(
        mediaUri: String,
        faceIndex: Int,
        rawEmbedding: FloatArray,
        maxDistance: Float = 0.60f,
        bounds: RectF? = null,
        confidence: Float = 1.0f,
        quality: Float = 1.0f,
        provenance: EmbeddingProvenance = EmbeddingProvenance.BUFFALO_L,
        qualityMetrics: FaceQualityMetrics? = null,
        mediaContext: MediaRecognitionContext? = null,
        replaceExisting: Boolean = false
    ): String {
        require(rawEmbedding.isNotEmpty()) { "Face embedding cannot be empty." }
        require(rawEmbedding.size == provenance.dimension) {
            "Embedding dimension mismatch: expected ${provenance.dimension}, got ${rawEmbedding.size}"
        }
        val embedding = FaceVectorMath.normalize(rawEmbedding)
        val faceId = "${provenance.engineId}#${mediaUri}#${faceIndex}"
        val db = store.writableDatabase

        // 1. Check if observation already processed for this engine with current model version.
        // On forced same-model rescans (replaceExisting = true), overwrite the stored face with
        // fresh detection/embedding data and recompute its cluster centroid cleanly.
        var priorClusterId: String? = null
        var priorPersonId: String? = null
        var priorModelVersion: String? = null
        val existingRow = db.rawQuery(
            "SELECT cluster_id, person_id, model_version FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), provenance.engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val cId = if (cursor.isNull(0)) null else cursor.getString(0)
                val pId = if (cursor.isNull(1)) null else cursor.getString(1)
                val mVer = if (cursor.isNull(2)) null else cursor.getString(2)
                Triple(cId, pId, mVer)
            } else null
        }
        val isReplacingExisting = existingRow != null
        if (existingRow != null) {
            val existingClusterId = existingRow.first
            priorClusterId = existingClusterId
            priorPersonId = existingRow.second
            priorModelVersion = existingRow.third
            if (!replaceExisting && priorModelVersion == provenance.modelVersion && !existingClusterId.isNullOrBlank()) {
                return existingClusterId
            }
            if (!existingClusterId.isNullOrBlank()) {
                var clusterValid = false
                var clusterPersonId: String? = null
                db.rawQuery(
                    """SELECT c.person_id FROM clusters c
                       INNER JOIN people p ON c.person_id = p.id
                       WHERE c.id=? AND c.person_id IS NOT NULL LIMIT 1""".trimIndent(),
                    arrayOf(existingClusterId)
                ).use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) {
                        clusterValid = true
                        clusterPersonId = c.getString(0)
                    }
                }
                if (!clusterValid) {
                    priorClusterId = null
                } else if (priorPersonId.isNullOrBlank()) {
                    priorPersonId = clusterPersonId
                }
            }
            if (!priorPersonId.isNullOrBlank()) {
                val personStillExists = db.rawQuery(
                    "SELECT 1 FROM people WHERE id=? LIMIT 1",
                    arrayOf(priorPersonId)
                ).use { it.moveToFirst() }
                if (!personStillExists) {
                    priorPersonId = null
                    priorClusterId = null
                }
            } else {
                priorClusterId = null
            }
        }

        // 2. Check user feedback exclusions for this face in this engine
        val excludedPersonIds = mutableSetOf<String>()
        db.rawQuery(
            """SELECT target_id FROM face_feedback
               WHERE source_id=? AND engine_id=? AND feedback_type IN ('REJECTED_MATCH', 'REMOVE_FACE_FROM_PERSON')""",
            arrayOf(faceId, provenance.engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                excludedPersonIds.add(cursor.getString(0))
            }
        }

        // 3. Search best candidate among compatible human clusters with recognition enabled.
        // Check same-media conflicts via a fast indexed lookup and lazily load per-person
        // temporal/location context ONLY for candidates inside the visual gate, avoiding
        // an O(N^2) full-table scan of faces on every addFace() call.
        val sameMediaPersonIds = if (mediaContext != null && !mediaContext.isVideo && mediaContext.mediaUri.isNotBlank()) {
            val ids = HashSet<String>()
            db.rawQuery(
                "SELECT DISTINCT person_id FROM faces WHERE media_uri=? AND engine_id=? AND person_id IS NOT NULL",
                arrayOf(mediaContext.mediaUri, provenance.engineId)
            ).use { c -> while (c.moveToNext()) c.getString(0)?.let { ids.add(it) } }
            ids
        } else {
            emptySet()
        }
        val visualCeiling = maxDistance + RecognitionContextScorer.MAX_VISUAL_SLACK
        val lazyCandidateContexts = HashMap<String, CandidateClusterContext?>()

        var bestClusterId: String? = null
        var bestPersonId: String? = null
        var bestDistance = Float.POSITIVE_INFINITY
        var secondBestDistance = Float.POSITIVE_INFINITY

        db.rawQuery(
            """SELECT c.id, c.centroid, c.person_id
               FROM clusters c
               INNER JOIN people p ON c.person_id = p.id
               WHERE c.engine_id=? AND c.model_version=? AND c.embedding_dim=?
                 AND c.person_id IS NOT NULL
                 AND COALESCE(p.allow_recognition, 1) = 1
                 AND COALESCE(p.entity_type, 'human') != 'pet'""",
            arrayOf(provenance.engineId, provenance.modelVersion, provenance.dimension.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val clusterId = cursor.getString(0)
                val centroid = FaceVectorMath.bytesToFloats(cursor.getBlob(1))
                val personId = if (cursor.isNull(2)) null else cursor.getString(2)

                if (personId != null && personId in excludedPersonIds) continue

                val rawDistance = FaceVectorMath.cosineDistance(embedding, centroid)
                // Same still-image: allow a second detection of the same person only when the
                // embedding is a strong match (profile/front). Weak matches stay excluded so
                // we do not double-tag unrelated faces as the same person on one photo.
                if (personId != null && personId in sameMediaPersonIds && rawDistance > maxDistance * 0.55f) {
                    continue
                }
                val eval = if (mediaContext != null && personId != null && rawDistance <= visualCeiling) {
                    val candCtx = lazyCandidateContexts.getOrPut(personId) {
                        store.petAndVideoStore.loadCandidateClusterContextForPerson(db, provenance.engineId, personId)
                    }
                    RecognitionContextScorer.evaluate(
                        rawEmbeddingDistance = rawDistance,
                        maxDistance = maxDistance,
                        observationContext = mediaContext,
                        candidateContext = candCtx
                    )
                } else null

                if (eval != null && eval.sameMediaConflict) continue
                val distance = eval?.adjustedDistance ?: rawDistance

                if (distance < bestDistance) {
                    secondBestDistance = bestDistance
                    bestDistance = distance
                    bestClusterId = clusterId
                    bestPersonId = personId
                } else if (distance < secondBestDistance) {
                    secondBestDistance = distance
                }
            }
        }

        val effectiveThreshold = if (quality < 0.40f) maxDistance * 0.85f else maxDistance
        val isConfidentMatch = bestClusterId != null && bestDistance <= effectiveThreshold
        val isAmbiguous = isConfidentMatch && (secondBestDistance - bestDistance < 0.05f) && bestDistance > (effectiveThreshold * 0.8f)

        var committedClusterId: String? = null
        db.beginTransaction()
        try {
            val assignedClusterId: String
            val assignedPersonId: String

            if (priorClusterId != null && priorPersonId != null) {
                assignedClusterId = priorClusterId
                assignedPersonId = priorPersonId
            } else if (isConfidentMatch && !isAmbiguous && bestClusterId != null && bestPersonId != null) {
                assignedClusterId = bestClusterId
                assignedPersonId = bestPersonId
            } else {
                val newId = UUID.randomUUID().toString()
                assignedClusterId = newId
                assignedPersonId = newId

                val personValues = ContentValues().apply {
                    put("id", newId)
                    put("name", "")
                    put("cover_media_uri", mediaUri)
                    put("is_hidden", 0)
                    put("engine_id", provenance.engineId)
                    put("created_at", System.currentTimeMillis())
                    put("updated_at", System.currentTimeMillis())
                }
                db.insertOrThrow("people", null, personValues)

                val clusterValues = ContentValues().apply {
                    put("id", newId)
                    put("person_id", newId)
                    put("display_name", "")
                    put("centroid", FaceVectorMath.floatsToBytes(embedding))
                    put("embedding_dim", provenance.dimension)
                    put("engine_id", provenance.engineId)
                    put("model_version", provenance.modelVersion)
                    put("face_count", 0)
                    put("representative_face_id", faceId)
                    put("created_at", System.currentTimeMillis())
                    put("updated_at", System.currentTimeMillis())
                }
                db.insertOrThrow("clusters", null, clusterValues)

                if (bestPersonId != null && bestDistance <= maxDistance * 1.15f) {
                    val suggestionValues = ContentValues().apply {
                        put("id", UUID.randomUUID().toString())
                        put("face_id", faceId)
                        put("media_uri", mediaUri)
                        put("face_index", faceIndex)
                        put("engine_id", provenance.engineId)
                        put("suggested_person_id", bestPersonId)
                        put("distance", bestDistance)
                        put("status", "pending")
                        put("created_at", System.currentTimeMillis())
                    }
                    db.insertWithOnConflict("review_suggestions", null, suggestionValues, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }

            val faceValues = ContentValues().apply {
                put("media_uri", mediaUri)
                put("face_index", faceIndex)
                put("engine_id", provenance.engineId)
                put("face_id", faceId)
                put("cluster_id", assignedClusterId)
                put("person_id", assignedPersonId)
                put("embedding", FaceVectorMath.floatsToBytes(embedding))
                put("model_version", provenance.modelVersion)
                put("embedding_dim", provenance.dimension)
                put("format_version", provenance.formatVersion)
                put("box_left", bounds?.left ?: 0f)
                put("box_top", bounds?.top ?: 0f)
                put("box_right", bounds?.right ?: 0f)
                put("box_bottom", bounds?.bottom ?: 0f)
                put("detection_confidence", confidence)
                put("quality_score", quality)
                put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("faces", null, faceValues, SQLiteDatabase.CONFLICT_REPLACE)

            val metrics = qualityMetrics ?: FaceQualityMetrics(
                blurScore = quality,
                poseScore = quality,
                sizeRatio = if (bounds != null) (bounds.width() * bounds.height()) / 1_000_000f else 0.05f,
                aspectRatio = if (bounds != null && bounds.height() > 0) bounds.width() / bounds.height() else 0.85f,
                overallQuality = quality
            )
            saveFaceMetrics(db, mediaUri, faceIndex, provenance.engineId, metrics)

            if (isReplacingExisting) {
                // Replacement overwrites an existing face row; recompute the exact mean centroid
                // and face_count rather than double-counting with updateCentroidIncremental.
                store.dbHelpers.recomputeCentroid(db, assignedClusterId, provenance.engineId, provenance.modelVersion)
                val prevClusterId = priorClusterId
                if (!prevClusterId.isNullOrBlank() && prevClusterId != assignedClusterId) {
                    store.dbHelpers.recomputeCentroid(
                        db,
                        prevClusterId,
                        provenance.engineId,
                        priorModelVersion?.takeIf { it.isNotBlank() } ?: provenance.modelVersion
                    )
                }
            } else {
                store.dbHelpers.updateCentroidIncremental(db, assignedClusterId, embedding, provenance.engineId, provenance.modelVersion)
            }
            db.setTransactionSuccessful()
            committedClusterId = assignedClusterId
        } finally {
            db.endTransaction()
        }
        committedClusterId?.let {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
            return it
        }
        error("addFace failed without assigning a cluster")
    }

    /**
     * Stores a raw detected face observation without immediately assigning a final cluster.
     * Used by modern incremental clustering pipelines.
     */
    @Synchronized
    fun addRawFaceObservation(
        mediaUri: String,
        faceIndex: Int,
        rawEmbedding: FloatArray,
        bounds: RectF? = null,
        confidence: Float = 1.0f,
        quality: Float = 1.0f,
        provenance: EmbeddingProvenance = EnteFaceConstants.PROVENANCE,
        qualityMetrics: FaceQualityMetrics? = null
    ) {
        require(rawEmbedding.isNotEmpty()) { "Face embedding cannot be empty." }
        require(rawEmbedding.size == provenance.dimension) {
            "Embedding dimension mismatch: expected ${provenance.dimension}, got ${rawEmbedding.size}"
        }
        val embedding = FaceVectorMath.normalize(rawEmbedding)
        val faceId = "${provenance.engineId}#${mediaUri}#${faceIndex}"
        val db = store.writableDatabase

        var rawCommitted = false
        db.beginTransaction()
        try {
            var existingClusterId: String? = null
            var existingPersonId: String? = null
            // Check if there was an existing face record with the same mediaUri and faceIndex
            db.rawQuery(
                "SELECT cluster_id, person_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), provenance.engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    existingClusterId = if (cursor.isNull(0)) null else cursor.getString(0)
                    existingPersonId = if (cursor.isNull(1)) null else cursor.getString(1)
                }
            }

            // If not found at same index, check if an existing face in this photo overlaps spatially (IoU >= 0.40)
            if (existingPersonId == null && bounds != null) {
                db.rawQuery(
                    "SELECT cluster_id, person_id, box_left, box_top, box_right, box_bottom FROM faces WHERE media_uri=? AND engine_id=? AND person_id IS NOT NULL",
                    arrayOf(mediaUri, provenance.engineId)
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val prevBounds = RectF(cursor.getFloat(2), cursor.getFloat(3), cursor.getFloat(4), cursor.getFloat(5))
                        if (store.dbHelpers.calculateIoU(bounds, prevBounds) >= 0.40f) {
                            existingClusterId = cursor.getString(0)
                            existingPersonId = cursor.getString(1)
                            break
                        }
                    }
                }
            }

            val faceValues = ContentValues().apply {
                put("media_uri", mediaUri)
                put("face_index", faceIndex)
                put("engine_id", provenance.engineId)
                put("face_id", faceId)
                if (existingClusterId != null) put("cluster_id", existingClusterId) else putNull("cluster_id")
                if (existingPersonId != null) put("person_id", existingPersonId) else putNull("person_id")
                put("embedding", FaceVectorMath.floatsToBytes(embedding))
                put("model_version", provenance.modelVersion)
                put("embedding_dim", provenance.dimension)
                put("format_version", provenance.formatVersion)
                put("box_left", bounds?.left ?: 0f)
                put("box_top", bounds?.top ?: 0f)
                put("box_right", bounds?.right ?: 0f)
                put("box_bottom", bounds?.bottom ?: 0f)
                put("detection_confidence", confidence)
                put("quality_score", quality)
                put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("faces", null, faceValues, SQLiteDatabase.CONFLICT_REPLACE)

            val metrics = qualityMetrics ?: FaceQualityMetrics(
                blurScore = quality,
                poseScore = quality,
                sizeRatio = if (bounds != null) (bounds.width() * bounds.height()) / 1_000_000f else 0.05f,
                aspectRatio = if (bounds != null && bounds.height() > 0) bounds.width() / bounds.height() else 0.85f,
                overallQuality = quality
            )
            saveFaceMetrics(db, mediaUri, faceIndex, provenance.engineId, metrics)
            val groupingPending = ContentValues().apply {
                put("engine_id", provenance.engineId)
                put("model_version", provenance.modelVersion)
                put("strategy_version", -1)
                put("status", "pending")
                put("grouped_people", 0)
                put("face_count", -1)
                putNull("error_message")
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("grouping_state", null, groupingPending, SQLiteDatabase.CONFLICT_REPLACE)

            db.setTransactionSuccessful()
            rawCommitted = true
        } finally {
            db.endTransaction()
        }
        if (rawCommitted) {
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.scheduleNotifyAllUpdated()
        }
    }

    @Synchronized
    fun saveFaceMetrics(
        mediaUri: String,
        faceIndex: Int,
        engineId: String,
        metrics: FaceQualityMetrics
    ) {
        saveFaceMetrics(store.writableDatabase, mediaUri, faceIndex, engineId, metrics)
    }

    private fun saveFaceMetrics(
        db: SQLiteDatabase,
        mediaUri: String,
        faceIndex: Int,
        engineId: String,
        metrics: FaceQualityMetrics
    ) {
        val vals = ContentValues().apply {
            put("media_uri", mediaUri)
            put("face_index", faceIndex)
            put("engine_id", engineId)
            put("blur_score", metrics.blurScore)
            put("pose_score", metrics.poseScore)
            put("size_ratio", metrics.sizeRatio)
            put("aspect_ratio", metrics.aspectRatio)
            put("overall_quality", metrics.overallQuality)
            put("version", metrics.version)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("face_metrics_v2", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getFaceMetrics(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): FaceQualityMetrics? {
        return store.readableDatabase.rawQuery(
            """SELECT blur_score, pose_score, size_ratio, aspect_ratio, overall_quality, version
               FROM face_metrics_v2
               WHERE media_uri=? AND face_index=? AND engine_id=? LIMIT 1""",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                FaceQualityMetrics(
                    blurScore = cursor.getFloat(0),
                    poseScore = cursor.getFloat(1),
                    sizeRatio = cursor.getFloat(2),
                    aspectRatio = cursor.getFloat(3),
                    overallQuality = cursor.getFloat(4),
                    version = cursor.getInt(5)
                )
            } else null
        }
    }

}
