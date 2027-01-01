package com.amresalehin.emre.people.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.people.engine.PetDetection
import com.amresalehin.emre.people.engine.PetRecognitionEngine
import com.amresalehin.emre.people.engine.YoloFaceConstants
import java.util.UUID

/**
 * Handles pet person tagging and incremental pet-detection clustering.
 */
internal class FacePetClusteringDao(
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao
) {
    fun setPersonIsPet(personId: String, isPet: Boolean) {
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        db.update(
            "people",
            ContentValues().apply {
                put("is_pet", if (isPet) 1 else 0)
                if (isPet) put("is_me", 0)
                put("updated_at", System.currentTimeMillis())
            },
            "person_id = ?",
            arrayOf(personId)
        )
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyPersonPetUpdatedInPlace(engineId, personId, isPet, nextVersion)
        FaceStoreEvents.publishPeopleUpdated(nextVersion)
    }

    @Synchronized
    fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        maxDistance: Float = PetRecognitionEngine.DEFAULT_PET_CLUSTER_DISTANCE
    ): String? {
        if (detection.mediaUri.isBlank() || detection.visualEmbedding.isEmpty()) return null
        if (!detection.visualEmbedding.all { it.isFinite() }) return null
        val normEmb = FaceClusterStore.normalize(detection.visualEmbedding)
        if (normEmb.all { it == 0f }) return null

        val db = writableDb()
        val now = System.currentTimeMillis()
        val existingPersonId = db.rawQuery(
            "SELECT person_id FROM pet_detections WHERE media_uri = ? AND pet_index = ? AND engine_id = ?",
            arrayOf(detection.mediaUri, detection.petIndex.toString(), engineId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

        var matchedPersonId: String? = existingPersonId
        if (matchedPersonId == null) {
            var bestDist = Float.POSITIVE_INFINITY
            db.rawQuery(
                """SELECT pd.person_id, pd.embedding, pd.breed_hint
                   FROM pet_detections pd
                   INNER JOIN people p ON pd.person_id = p.person_id
                   WHERE pd.engine_id = ?
                     AND pd.species = ?
                     AND COALESCE(p.entity_type, 'human') = 'pet'
                     AND pd.embedding IS NOT NULL""".trimIndent(),
                arrayOf(engineId, detection.species.label)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val pId = cursor.getString(0) ?: continue
                    val emb = FaceClusterStore.decodeFloatArray(cursor.getBlob(1))
                    if (emb.size != normEmb.size) continue
                    val breed = cursor.getString(2).orEmpty()
                    var dist = FaceClusterStore.cosineDistance(normEmb, FaceClusterStore.normalize(emb))
                    if (detection.breedHint.isNotBlank() && breed.isNotBlank() &&
                        !detection.breedHint.equals(breed, ignoreCase = true)
                    ) {
                        dist += 0.12f
                    }
                    if (dist <= maxDistance && dist < bestDist) {
                        bestDist = dist
                        matchedPersonId = pId
                    }
                }
            }
        }

        db.beginTransaction()
        try {
            val resolvedPersonId = matchedPersonId ?: UUID.randomUUID().toString()
            if (matchedPersonId == null) {
                db.insertWithOnConflict(
                    "people",
                    null,
                    ContentValues().apply {
                        put("person_id", resolvedPersonId)
                        put("engine_id", engineId)
                        put("display_name", "")
                        put("is_hidden", 0)
                        put("is_pinned", 0)
                        put("is_me", 0)
                        put("is_pet", 1)
                        put("entity_type", "pet")
                        put("pet_species", detection.species.label)
                        put("auto_detected_pet", 1)
                        put("pet_confidence", detection.confidence)
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            } else {
                db.update(
                    "people",
                    ContentValues().apply {
                        put("is_pet", 1)
                        put("entity_type", "pet")
                        put("pet_species", detection.species.label)
                        put("auto_detected_pet", 1)
                        put("updated_at", now)
                    },
                    "person_id = ?",
                    arrayOf(resolvedPersonId)
                )
            }

            db.insertWithOnConflict(
                "pet_detections",
                null,
                ContentValues().apply {
                    put("id", "${engineId}#pet#${detection.mediaUri}#${detection.petIndex}")
                    put("media_uri", detection.mediaUri)
                    put("pet_index", detection.petIndex)
                    put("person_id", resolvedPersonId)
                    put("species", detection.species.label)
                    put("breed_hint", detection.breedHint)
                    put("confidence", detection.confidence)
                    put("detection_source", detection.detectionSource)
                    put("embedding", FaceClusterStore.encodeFloatArray(normEmb))
                    put("embedding_dim", normEmb.size)
                    put("box_left", detection.bounds.left)
                    put("box_top", detection.bounds.top)
                    put("box_right", detection.bounds.right)
                    put("box_bottom", detection.bounds.bottom)
                    put("engine_id", engineId)
                    put("created_at", now)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
            return resolvedPersonId
        } finally {
            db.endTransaction()
            cache.invalidateCaches(engineId)
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    // ---- Pipeline Comparison (Buffalo L vs YOLO v5) ----

}
