package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.util.UUID
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.CandidateClusterContext
import com.amresalehin.emregallery.people.engine.FaceVectorMath
import com.amresalehin.emregallery.people.engine.MediaRecognitionContext
import com.amresalehin.emregallery.people.engine.PetDetection
import com.amresalehin.emregallery.people.engine.PetRecognitionEngine
import com.amresalehin.emregallery.people.engine.RecognitionContextScorer
import com.amresalehin.emregallery.people.engine.VideoFaceTrack

internal class FacePetAndVideoStore(private val store: FaceClusterStore) {

    /**
     * Stores an automatically detected pet observation and clusters it within the same species
     * against existing `entity_type = 'pet'` identities (never mixing species or human clusters).
     */
    @Synchronized
    fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxDistance: Float = PetRecognitionEngine.DEFAULT_PET_CLUSTER_DISTANCE
    ): String? {
        if (detection.mediaUri.isBlank() || detection.visualEmbedding.isEmpty()) return null
        if (!detection.visualEmbedding.all { it.isFinite() }) return null
        val normEmb = FaceVectorMath.normalize(detection.visualEmbedding)
        if (normEmb.all { it == 0f }) return null
        val db = store.writableDatabase
        val now = System.currentTimeMillis()

        // Check if this exact media/pet_index was already persisted.
        val existingPersonId = db.rawQuery(
            "SELECT person_id FROM pet_detections WHERE media_uri=? AND pet_index=? AND engine_id=?",
            arrayOf(detection.mediaUri, detection.petIndex.toString(), engineId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

        var matchedPersonId: String? = existingPersonId
        if (matchedPersonId == null) {
            var bestDist = Float.POSITIVE_INFINITY
            db.rawQuery(
                """SELECT pd.person_id, pd.embedding, pd.breed_hint
                   FROM pet_detections pd
                   INNER JOIN people p ON pd.person_id = p.id
                   WHERE pd.engine_id=?
                     AND pd.species=?
                     AND COALESCE(p.entity_type, 'human') = 'pet'
                     AND COALESCE(p.allow_recognition, 1) = 1
                     AND pd.embedding IS NOT NULL""".trimIndent(),
                arrayOf(engineId, detection.species.label)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val pId = cursor.getString(0) ?: continue
                    val emb = FaceVectorMath.bytesToFloats(cursor.getBlob(1))
                    if (emb.size != normEmb.size) continue
                    val breed = cursor.getString(2).orEmpty()
                    var dist = FaceVectorMath.cosineDistance(normEmb, FaceVectorMath.normalize(emb))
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
                val pVals = ContentValues().apply {
                    put("id", resolvedPersonId)
                    put("name", "")
                    put("cover_media_uri", detection.mediaUri)
                    put("is_hidden", 0)
                    put("is_pet", 1)
                    put("entity_type", "pet")
                    put("pet_species", detection.species.label)
                    put("auto_detected_pet", 1)
                    put("pet_confidence", detection.confidence)
                    put("allow_recognition", 1)
                    put("allow_memories", 1)
                    put("allow_search", 1)
                    put("engine_id", engineId)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
            } else {
                val updVals = ContentValues().apply {
                    put("is_pet", 1)
                    put("entity_type", "pet")
                    put("pet_species", detection.species.label)
                    put("auto_detected_pet", 1)
                    put("updated_at", now)
                }
                db.update("people", updVals, "id=?", arrayOf(resolvedPersonId))
            }

            val detVals = ContentValues().apply {
                put("id", "${engineId}#pet#${detection.mediaUri}#${detection.petIndex}")
                put("media_uri", detection.mediaUri)
                put("pet_index", detection.petIndex)
                put("person_id", resolvedPersonId)
                put("species", detection.species.label)
                put("breed_hint", detection.breedHint)
                put("confidence", detection.confidence)
                put("detection_source", detection.detectionSource)
                put("embedding", FaceVectorMath.floatsToBytes(normEmb))
                put("embedding_dim", normEmb.size)
                put("box_left", detection.bounds.left)
                put("box_top", detection.bounds.top)
                put("box_right", detection.bounds.right)
                put("box_bottom", detection.bounds.bottom)
                put("engine_id", engineId)
                put("created_at", now)
            }
            db.insertWithOnConflict("pet_detections", null, detVals, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
            return resolvedPersonId
        } finally {
            db.endTransaction()
            store.cache.clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    @Synchronized
    fun saveVideoFaceTracks(
        mediaUri: String,
        engineId: String,
        tracks: List<VideoFaceTrack>
    ) {
        val db = store.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("video_face_tracks", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            for (track in tracks) {
                val vals = ContentValues().apply {
                    put("id", track.trackId)
                    put("media_uri", mediaUri)
                    put("engine_id", engineId)
                    put("track_index", track.trackIndex)
                    if (track.associatedPersonId != null) put("person_id", track.associatedPersonId) else putNull("person_id")
                    if (track.associatedClusterId != null) put("cluster_id", track.associatedClusterId) else putNull("cluster_id")
                    put("start_time_ms", track.startTimeMs)
                    put("end_time_ms", track.endTimeMs)
                    put("best_frame_time_ms", track.bestFrameTimeMs)
                    put("frame_count", track.frameCount)
                    put("confidence", track.bestConfidence)
                    put("quality_score", track.bestQuality)
                    put("box_left", track.bestBounds.left)
                    put("box_top", track.bestBounds.top)
                    put("box_right", track.bestBounds.right)
                    put("box_bottom", track.bestBounds.bottom)
                    put("created_at", now)
                }
                db.insertWithOnConflict("video_face_tracks", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getVideoFaceTracks(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<VideoFaceTrack> {
        val out = mutableListOf<VideoFaceTrack>()
        store.readableDatabase.rawQuery(
            """SELECT id, track_index, person_id, cluster_id, start_time_ms, end_time_ms,
                      best_frame_time_ms, frame_count, confidence, quality_score,
                      box_left, box_top, box_right, box_bottom
               FROM video_face_tracks WHERE media_uri=? AND engine_id=?
               ORDER BY track_index ASC""".trimIndent(),
            arrayOf(mediaUri, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                out += VideoFaceTrack(
                    trackId = c.getString(0),
                    trackIndex = c.getInt(1),
                    mediaUri = mediaUri,
                    startTimeMs = c.getLong(4),
                    endTimeMs = c.getLong(5),
                    bestFrameTimeMs = c.getLong(6),
                    frameCount = c.getInt(7),
                    bestBounds = RectF(c.getFloat(10), c.getFloat(11), c.getFloat(12), c.getFloat(13)),
                    bestConfidence = c.getFloat(8),
                    bestQuality = c.getFloat(9),
                    bestQualityMetrics = null,
                    consensusEmbedding = FloatArray(0),
                    associatedPersonId = if (c.isNull(2)) null else c.getString(2),
                    associatedClusterId = if (c.isNull(3)) null else c.getString(3)
                )
            }
        }
        return out
    }

    internal fun loadMediaRecognitionContexts(
        db: SQLiteDatabase,
        engineId: String
    ): Map<String, MediaRecognitionContext> {
        val out = HashMap<String, MediaRecognitionContext>()
        db.rawQuery(
            """SELECT media_uri, COALESCE(capture_time_ms, 0), latitude, longitude, COALESCE(is_video, 0)
               FROM indexed_media WHERE engine_id=?""".trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0) ?: continue
                val timeMs = c.getLong(1)
                val lat = if (c.isNull(2)) null else c.getDouble(2)
                val lon = if (c.isNull(3)) null else c.getDouble(3)
                val isVid = c.getInt(4) == 1
                if (timeMs > 0L || (lat != null && lon != null)) {
                    out[uri] = MediaRecognitionContext(uri, timeMs, lat, lon, isVid)
                }
            }
        }
        return out
    }

    internal fun faceReferencesForPerson(
        db: SQLiteDatabase,
        personOrClusterId: String,
        engineId: String
    ): List<StoredFace> {
        val result = mutableListOf<StoredFace>()
        db.rawQuery(
            """SELECT media_uri, face_index, cluster_id, person_id,
                      box_left, box_top, box_right, box_bottom, detection_confidence,
                      quality_score, engine_id, model_version
               FROM faces
               WHERE (person_id=? OR cluster_id=?) AND engine_id=?""",
            arrayOf(personOrClusterId, personOrClusterId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += StoredFace(
                    mediaUri = cursor.getString(0),
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    embedding = FloatArray(0),
                    personId = if (cursor.isNull(3)) null else cursor.getString(3),
                    boxLeft = cursor.getFloat(4),
                    boxTop = cursor.getFloat(5),
                    boxRight = cursor.getFloat(6),
                    boxBottom = cursor.getFloat(7),
                    confidence = cursor.getFloat(8),
                    quality = cursor.getFloat(9),
                    engineId = cursor.getString(10).orEmpty(),
                    modelVersion = cursor.getString(11).orEmpty()
                )
            }
        }
        return result
    }

    internal fun loadCandidateClusterContextForPerson(
        db: SQLiteDatabase,
        engineId: String,
        personId: String
    ): CandidateClusterContext? {
        val times = mutableListOf<Long>()
        val locs = mutableListOf<Pair<Double, Double>>()
        val uris = HashSet<String>()
        db.rawQuery(
            """SELECT f.media_uri, COALESCE(m.capture_time_ms, 0), m.latitude, m.longitude
               FROM faces f
               LEFT JOIN indexed_media m ON f.media_uri = m.media_uri AND m.engine_id = f.engine_id
               WHERE f.engine_id=? AND f.person_id=?""".trimIndent(),
            arrayOf(engineId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0) ?: continue
                val ts = c.getLong(1)
                val lat = if (c.isNull(2)) null else c.getDouble(2)
                val lon = if (c.isNull(3)) null else c.getDouble(3)
                uris.add(uri)
                if (ts > 0L) times.add(ts)
                if (lat != null && lon != null && RecognitionContextScorer.isValidCoordinate(lat, lon)) {
                    locs.add(lat to lon)
                }
            }
        }
        if (uris.isEmpty()) return null
        return CandidateClusterContext(
            personId = personId,
            captureTimesMillis = times,
            locations = locs,
            mediaUris = uris
        )
    }

}
