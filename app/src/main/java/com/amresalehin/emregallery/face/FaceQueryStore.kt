package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal class FaceQueryStore(private val store: FaceClusterStore) {

    private fun loadSummariesEntryCached(engineId: String): FaceStoreCache.CachedSummariesEntry {
        val currentVersion = FaceStoreEvents.currentVersion()
        store.cache.summaryCacheByEngine[engineId]?.takeIf { it.version == currentVersion }?.let { return it }
        val versionBefore = FaceStoreEvents.currentVersion()
        val all = personSummaries(includeHidden = true, engineId = engineId)
        val visible = all.filterNot { it.isHidden }
        val hidden = all.filter { it.isHidden }
        val entry = FaceStoreCache.CachedSummariesEntry(
            visiblePeople = visible,
            hiddenPeople = hidden,
            allPeople = all,
            version = versionBefore
        )
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            store.cache.summaryCacheByEngine[engineId] = entry
        }
        return entry
    }

    fun loadVisiblePeopleCached(engineId: String): List<PersonSummary> =
        loadSummariesEntryCached(engineId).visiblePeople

    fun loadAllPeopleCached(engineId: String): List<PersonSummary> =
        loadSummariesEntryCached(engineId).allPeople

    fun loadPeopleScreenSnapshotCached(
        engineId: String,
        availableUris: Collection<String>,
        mediaSignature: Int
    ): CachedPeopleScreenSnapshot {
        val currentVersion = FaceStoreEvents.currentVersion()
        store.cache.peopleScreenCacheByEngine[engineId]?.takeIf {
            it.version == currentVersion && it.mediaSignature == mediaSignature
        }?.let { return it }

        val versionBefore = FaceStoreEvents.currentVersion()
        val summaries = loadSummariesEntryCached(engineId)
        val snapshot = CachedPeopleScreenSnapshot(
            people = summaries.visiblePeople,
            hiddenPeople = summaries.hiddenPeople,
            suggestions = store.getPendingSuggestions(engineId = engineId),
            mediaIndex = personMediaIndex(engineId, availableUris),
            mediaSignature = mediaSignature,
            version = versionBefore
        )
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            store.cache.peopleScreenCacheByEngine[engineId] = snapshot
        }
        return snapshot
    }

    fun prewarmActivePeopleCache(context: Context) {
        runCatching {
            val activeEngine = FaceRecognitionSettings.getActiveEngine(context)
            if (activeEngine == FaceRecognitionSettings.ENGINE_DISABLED) return
            if (!store.cache.isVisiblePeopleCacheFresh(activeEngine)) {
                loadVisiblePeopleCached(activeEngine)
            }
        }
    }

    /**
     * Lightweight count of unidentified faces (unassigned or belonging to unnamed, non-hidden groups).
     * Never reads or deserializes embedding BLOBs.
     */
    fun countUnknownFaces(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        availableUris: Set<String>? = null
    ): Int {
        if (availableUris == null) {
            return store.readableDatabase.rawQuery(
                """SELECT COUNT(*)
                   FROM faces f
                   LEFT JOIN people p ON f.person_id = p.id
                   WHERE f.engine_id = ?
                     AND (
                         f.person_id IS NULL
                         OR (
                             COALESCE(p.is_hidden, 0) = 0
                             AND (COALESCE(TRIM(p.name), '') = '' OR LOWER(TRIM(p.name)) = 'unknown')
                         )
                     )""".trimIndent(),
                arrayOf(engineId)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
        if (availableUris.isEmpty()) return 0
        var count = 0
        store.readableDatabase.rawQuery(
            """SELECT f.media_uri
               FROM faces f
               LEFT JOIN people p ON f.person_id = p.id
               WHERE f.engine_id = ?
                 AND (
                     f.person_id IS NULL
                     OR (
                         COALESCE(p.is_hidden, 0) = 0
                         AND (COALESCE(TRIM(p.name), '') = '' OR LOWER(TRIM(p.name)) = 'unknown')
                     )
                 )""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0) ?: continue
                if (uri in availableUris) count++
            }
        }
        return count
    }

    /**
     * Returns all unidentified faces (unassigned or belonging to unnamed, non-hidden groups)
     * for the dedicated Unknown Faces collection.
     */
    fun getUnknownFaces(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        availableUris: Set<String>? = null,
        includeEmbeddings: Boolean = true
    ): List<StoredFace> {
        val result = mutableListOf<StoredFace>()
        val embeddingColumn = if (includeEmbeddings) "f.embedding" else "NULL"
        store.readableDatabase.rawQuery(
            """SELECT f.media_uri, f.face_index, f.cluster_id, $embeddingColumn, f.person_id,
                      f.box_left, f.box_top, f.box_right, f.box_bottom, f.detection_confidence,
                      f.quality_score, f.engine_id, f.model_version
               FROM faces f
               LEFT JOIN people p ON f.person_id = p.id
               WHERE f.engine_id = ?
                 AND (
                     f.person_id IS NULL
                     OR (
                         COALESCE(p.is_hidden, 0) = 0
                         AND (COALESCE(TRIM(p.name), '') = '' OR LOWER(TRIM(p.name)) = 'unknown')
                     )
                 )
               ORDER BY f.created_at DESC, f.media_uri DESC, f.face_index ASC""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                if (availableUris != null && uri !in availableUris) continue
                val emb = if (includeEmbeddings && !cursor.isNull(3)) FaceVectorMath.bytesToFloats(cursor.getBlob(3)) else FloatArray(0)
                result += StoredFace(
                    mediaUri = uri,
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    embedding = emb,
                    personId = if (cursor.isNull(4)) null else cursor.getString(4),
                    boxLeft = cursor.getFloat(5),
                    boxTop = cursor.getFloat(6),
                    boxRight = cursor.getFloat(7),
                    boxBottom = cursor.getFloat(8),
                    confidence = cursor.getFloat(9),
                    quality = cursor.getFloat(10),
                    engineId = cursor.getString(11).orEmpty(),
                    modelVersion = cursor.getString(12).orEmpty()
                )
            }
        }
        return result
    }

    /**
     * Loads face embedding vectors only for the requested `(mediaUri, faceIndex)` keys.
     * Used by the Unknown tab to keep initial load instantaneous (metadata-only) and score
     * visible faces or on-demand actions without deserializing the entire faces table.
     */
    fun getFaceEmbeddings(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Map<Pair<String, Int>, FloatArray> {
        if (faces.isEmpty() || engineId.isBlank()) return emptyMap()
        val uniqueUris = faces.map { it.first }.distinct()
        val requestedKeys = faces as? Set<Pair<String, Int>> ?: faces.toHashSet()
        val result = HashMap<Pair<String, Int>, FloatArray>(requestedKeys.size)
        val db = store.readableDatabase
        for (batch in uniqueUris.chunked(250)) {
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId) + batch.toTypedArray()
            db.rawQuery(
                """SELECT media_uri, face_index, embedding
                   FROM faces
                   WHERE engine_id = ?
                     AND embedding IS NOT NULL
                     AND media_uri IN ($placeholders)""".trimIndent(),
                args
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0) ?: continue
                    val idx = cursor.getInt(1)
                    val key = uri to idx
                    if (key !in requestedKeys) continue
                    val blob = cursor.getBlob(2) ?: continue
                    val vec = FaceVectorMath.bytesToFloats(blob)
                    if (vec.isNotEmpty()) {
                        result[key] = vec
                    }
                }
            }
        }
        return result
    }

    fun personSummaries(
        includeHidden: Boolean = false,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<PersonSummary> {
        store.dbHelpers.scheduleMissingCoversBackfillIfNeeded(engineId)
        val result = mutableListOf<PersonSummary>()
        val hiddenClause = if (includeHidden) "WHERE p.engine_id = ?" else "WHERE p.engine_id = ? AND p.is_hidden = 0"
        store.readableDatabase.rawQuery(
            """SELECT p.id, p.name,
                      (COALESCE(fc.cnt, 0) + COALESCE(pc.cnt, 0)) AS face_count,
                      COALESCE(NULLIF(p.cover_media_uri, ''), explicit_portrait.media_uri, fallback_portrait.media_uri, pc.sample_uri) AS sample_uri,
                      COALESCE(explicit_portrait.media_uri, fallback_portrait.media_uri) AS portrait_uri,
                      COALESCE(explicit_portrait.face_index, fallback_portrait.face_index) AS portrait_face_index,
                      p.is_hidden,
                      COALESCE(cc.cnt, 0) AS cluster_count,
                      p.updated_at,
                      p.engine_id,
                      COALESCE(explicit_portrait.box_left, fallback_portrait.box_left),
                      COALESCE(explicit_portrait.box_top, fallback_portrait.box_top),
                      COALESCE(explicit_portrait.box_right, fallback_portrait.box_right),
                      COALESCE(explicit_portrait.box_bottom, fallback_portrait.box_bottom),
                      COALESCE(p.is_pinned, 0),
                      COALESCE(p.is_me, 0),
                      COALESCE(p.is_pet, 0),
                      COALESCE(p.show_less, 0),
                      COALESCE(p.relationship, ''),
                      COALESCE(p.aliases, ''),
                      COALESCE(p.birthday, ''),
                      COALESCE(p.entity_type, 'human'),
                      COALESCE(p.pet_species, ''),
                      COALESCE(p.auto_detected_pet, 0),
                      COALESCE(p.pet_confidence, 0.0),
                      COALESCE(p.allow_recognition, 1),
                      COALESCE(p.allow_memories, 1),
                      COALESCE(p.allow_search, 1)
               FROM people p
               LEFT JOIN (
                   SELECT person_id, COUNT(*) AS cnt
                   FROM faces
                   WHERE engine_id = ? AND person_id IS NOT NULL
                   GROUP BY person_id
               ) fc ON fc.person_id = p.id
               LEFT JOIN (
                   SELECT person_id, COUNT(*) AS cnt
                   FROM clusters
                   WHERE engine_id = ? AND person_id IS NOT NULL
                   GROUP BY person_id
               ) cc ON cc.person_id = p.id
               LEFT JOIN (
                   SELECT person_id, COUNT(*) AS cnt, MIN(media_uri) AS sample_uri
                   FROM pet_detections
                   WHERE engine_id = ? AND person_id IS NOT NULL
                   GROUP BY person_id
               ) pc ON pc.person_id = p.id
               LEFT JOIN faces explicit_portrait
                 ON explicit_portrait.face_id = p.cover_face_id
                 AND explicit_portrait.person_id = p.id
                 AND explicit_portrait.engine_id = p.engine_id
               LEFT JOIN faces fallback_portrait
                 ON explicit_portrait.rowid IS NULL
                 AND fallback_portrait.rowid = (
                     SELECT best_face.rowid
                     FROM faces best_face
                     WHERE best_face.person_id = p.id
                       AND best_face.engine_id = p.engine_id
                     ORDER BY best_face.quality_score DESC,
                              best_face.detection_confidence DESC,
                              ((best_face.box_right - best_face.box_left) *
                               (best_face.box_bottom - best_face.box_top)) DESC,
                              best_face.media_uri ASC, best_face.face_index ASC
                     LIMIT 1
                 )
               $hiddenClause
                 AND (COALESCE(fc.cnt, 0) + COALESCE(pc.cnt, 0)) > 0
               ORDER BY COALESCE(p.is_pinned, 0) DESC, face_count DESC, p.updated_at DESC""".trimIndent(),
            arrayOf(engineId, engineId, engineId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val rawName = cursor.getString(1).orEmpty()
                val faceCount = cursor.getInt(2)
                val sampleUri = if (cursor.isNull(3)) null else cursor.getString(3)
                val portraitUri = if (cursor.isNull(4)) null else cursor.getString(4)
                val portraitFaceIndex = if (cursor.isNull(5)) null else cursor.getInt(5)
                val isHidden = cursor.getInt(6) == 1
                val clusterCount = cursor.getInt(7)
                val updatedAt = cursor.getLong(8)
                val engId = cursor.getString(9).orEmpty()
                val bounds = if (
                    cursor.isNull(10) || cursor.isNull(11) ||
                    cursor.isNull(12) || cursor.isNull(13)
                ) {
                    null
                } else {
                    val left = cursor.getFloat(10)
                    val top = cursor.getFloat(11)
                    val right = cursor.getFloat(12)
                    val bottom = cursor.getFloat(13)
                    if (right > left && bottom > top) RectF(left, top, right, bottom) else null
                }
                val isNamed = rawName.isNotBlank() && !rawName.equals("Unknown", ignoreCase = true)
                val isPinned = cursor.getInt(14) == 1
                val isMe = cursor.getInt(15) == 1
                val isPet = cursor.getInt(16) == 1
                val showLess = cursor.getInt(17) == 1
                val relationship = cursor.getString(18).orEmpty()
                val aliases = cursor.getString(19).orEmpty()
                val birthday = cursor.getString(20).orEmpty()
                val entityType = cursor.getString(21).orEmpty().ifBlank { "human" }
                val petSpecies = cursor.getString(22).orEmpty()
                val isAutoDetectedPet = cursor.getInt(23) == 1
                val petConfidence = cursor.getFloat(24)
                val allowRecognition = cursor.getInt(25) == 1
                val allowMemories = cursor.getInt(26) == 1
                val allowSearch = cursor.getInt(27) == 1
                result += PersonSummary(
                    id = id,
                    displayName = rawName,
                    faceCount = faceCount,
                    sampleUri = sampleUri,
                    isHidden = isHidden,
                    isNamed = isNamed,
                    clusterCount = clusterCount,
                    updatedAt = updatedAt,
                    engineId = engId,
                    portraitUri = portraitUri,
                    portraitFaceIndex = portraitFaceIndex,
                    portraitBounds = bounds,
                    isPinned = isPinned,
                    isMe = isMe,
                    isPet = isPet || entityType == "pet",
                    entityType = entityType,
                    petSpecies = petSpecies,
                    isAutoDetectedPet = isAutoDetectedPet,
                    petConfidence = petConfidence,
                    showLess = showLess,
                    allowRecognition = allowRecognition,
                    allowMemories = allowMemories,
                    allowSearch = allowSearch,
                    relationship = relationship,
                    aliases = aliases,
                    birthday = birthday
                )
            }
        }
        return result
    }

    fun summaries(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<FaceClusterSummary> {
        val people = personSummaries(includeHidden = false, engineId = engineId)
        return people.map { p ->
            FaceClusterSummary(
                id = p.id,
                displayName = p.displayName,
                faceCount = p.faceCount,
                sampleUri = p.sampleUri
            )
        }
    }

    /** Lightweight per-person photo counts/URIs; never reads embedding BLOBs. */
    private fun loadRawPersonMediaIndexCached(engineId: String): Map<String, Map<String, Int>> {
        val currentVersion = FaceStoreEvents.currentVersion()
        store.cache.rawMediaIndexCacheByEngine[engineId]?.takeIf { it.version == currentVersion }?.let {
            return it.byPersonUriCount
        }
        val versionBefore = FaceStoreEvents.currentVersion()
        val raw = linkedMapOf<String, MutableMap<String, Int>>()
        store.readableDatabase.rawQuery(
            """SELECT person_id, media_uri, COUNT(*) FROM faces
               WHERE engine_id=? AND person_id IS NOT NULL
               GROUP BY person_id, media_uri""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                val uri = cursor.getString(1) ?: continue
                val count = cursor.getInt(2)
                val uriMap = raw.getOrPut(personId) { linkedMapOf() }
                uriMap[uri] = (uriMap[uri] ?: 0) + count
            }
        }
        store.readableDatabase.rawQuery(
            """SELECT person_id, media_uri, COUNT(*) FROM pet_detections
               WHERE engine_id=? AND person_id IS NOT NULL
               GROUP BY person_id, media_uri""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                val uri = cursor.getString(1) ?: continue
                val count = cursor.getInt(2)
                val uriMap = raw.getOrPut(personId) { linkedMapOf() }
                uriMap[uri] = (uriMap[uri] ?: 0) + count
            }
        }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            store.cache.rawMediaIndexCacheByEngine[engineId] = FaceStoreCache.CachedRawMediaIndexEntry(
                byPersonUriCount = raw,
                version = versionBefore
            )
        }
        return raw
    }

    fun personMediaIndex(engineId: String, mediaUris: Collection<String>): Map<String, PersonMediaIndex> {
        if (mediaUris.isEmpty()) return emptyMap()
        val allowedUris = mediaUris as? Set<String> ?: mediaUris.toHashSet()
        val raw = loadRawPersonMediaIndexCached(engineId)
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, PersonMediaIndex>(raw.size)
        for ((personId, uriCounts) in raw) {
            var total = 0
            var matched: LinkedHashSet<String>? = null
            for ((uri, count) in uriCounts) {
                if (uri in allowedUris) {
                    total += count
                    val set = matched ?: LinkedHashSet<String>().also { matched = it }
                    set.add(uri)
                }
            }
            if (total > 0 && matched != null) {
                out[personId] = PersonMediaIndex(total, matched!!)
            }
        }
        return out
    }

    fun facesForCluster(
        clusterOrPersonId: String,
        engineId: String? = null,
        includeEmbeddings: Boolean = true
    ): List<StoredFace> {
        val result = mutableListOf<StoredFace>()
        val engineClause = if (engineId != null) "AND engine_id=?" else ""
        val args = if (engineId != null) arrayOf(clusterOrPersonId, clusterOrPersonId, engineId)
            else arrayOf(clusterOrPersonId, clusterOrPersonId)
        val embeddingColumn = if (includeEmbeddings) "embedding" else "NULL"

        store.readableDatabase.rawQuery(
            """SELECT media_uri, face_index, cluster_id, $embeddingColumn, person_id,
                      box_left, box_top, box_right, box_bottom, detection_confidence,
                      quality_score, engine_id, model_version
               FROM faces
               WHERE (person_id=? OR cluster_id=?) $engineClause""",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val emb = if (includeEmbeddings && !cursor.isNull(3)) FaceVectorMath.bytesToFloats(cursor.getBlob(3)) else FloatArray(0)
                result += StoredFace(
                    mediaUri = cursor.getString(0),
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    embedding = emb,
                    personId = if (cursor.isNull(4)) null else cursor.getString(4),
                    boxLeft = cursor.getFloat(5),
                    boxTop = cursor.getFloat(6),
                    boxRight = cursor.getFloat(7),
                    boxBottom = cursor.getFloat(8),
                    confidence = cursor.getFloat(9),
                    quality = cursor.getFloat(10),
                    engineId = cursor.getString(11).orEmpty(),
                    modelVersion = cursor.getString(12).orEmpty()
                )
            }
        }
        return result
    }

    /**
     * Returns only user-named people already assigned to faces in this media item.
     * This lookup is read-only and avoids loading face embeddings during AI analysis.
     */
    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<String> {
        val names = linkedSetOf<String>()
        store.readableDatabase.rawQuery(
            """SELECT DISTINCT TRIM(p.name)
               FROM faces f
               LEFT JOIN clusters c ON f.cluster_id = c.id AND f.engine_id = c.engine_id
               INNER JOIN people p
                   ON COALESCE(f.person_id, c.person_id, NULLIF(f.cluster_id, '')) = p.id
                  AND f.engine_id = p.engine_id
               WHERE f.media_uri = ? AND f.engine_id = ?
                 AND p.name IS NOT NULL AND TRIM(p.name) <> ''
               ORDER BY TRIM(p.name) COLLATE NOCASE""".trimIndent(),
            arrayOf(mediaUri, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)?.trim().orEmpty()
                if (name.isNotBlank() && !name.equals("Unknown", ignoreCase = true)) {
                    names.add(name)
                }
            }
        }
        return names.toList()
    }

    fun facesForMedia(mediaUri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<DetectedMediaFace> {
        val cacheKey = "$engineId|$mediaUri"
        val currentVersion = FaceStoreEvents.currentVersion()
        store.cache.mediaFacesCache[cacheKey]?.takeIf { it.version == currentVersion }?.let { return it.faces }

        val versionBefore = FaceStoreEvents.currentVersion()
        store.ensurePersonCovers(engineId)
        val result = mutableListOf<DetectedMediaFace>()
        store.readableDatabase.rawQuery(
            """SELECT f.media_uri, f.face_index, f.cluster_id, COALESCE(NULLIF(TRIM(p.name), ''), ''),
                      COALESCE(f.person_id, c.person_id, NULLIF(f.cluster_id, '')), f.box_left, f.box_top, f.box_right, f.box_bottom, f.engine_id,
                      portrait.media_uri, portrait.face_index
               FROM faces f
               LEFT JOIN clusters c ON f.cluster_id = c.id AND f.engine_id = c.engine_id
               LEFT JOIN people p ON COALESCE(f.person_id, c.person_id, NULLIF(f.cluster_id, '')) = p.id AND f.engine_id = p.engine_id
               LEFT JOIN faces portrait ON portrait.face_id = p.cover_face_id
                    AND portrait.person_id = p.id AND portrait.engine_id = p.engine_id
               WHERE f.media_uri = ? AND f.engine_id = ?
               ORDER BY f.face_index""".trimIndent(),
            arrayOf(mediaUri, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val boxLeft = cursor.getFloat(5)
                val boxTop = cursor.getFloat(6)
                val boxRight = cursor.getFloat(7)
                val boxBottom = cursor.getFloat(8)
                if (boxRight <= boxLeft || boxBottom <= boxTop) continue
                result += DetectedMediaFace(
                    mediaUri = cursor.getString(0),
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    displayName = cursor.getString(3).orEmpty().trim(),
                    personId = if (cursor.isNull(4)) null else cursor.getString(4),
                    boxLeft = boxLeft,
                    boxTop = boxTop,
                    boxRight = boxRight,
                    boxBottom = boxBottom,
                    engineId = cursor.getString(9).orEmpty(),
                    portraitMediaUri = if (cursor.isNull(10)) null else cursor.getString(10),
                    portraitFaceIndex = if (cursor.isNull(11)) null else cursor.getInt(11)
                )
            }
        }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            if (store.cache.mediaFacesCache.size >= 256) {
                store.cache.mediaFacesCache.clear()
            }
            store.cache.mediaFacesCache[cacheKey] = FaceStoreCache.CachedMediaFacesEntry(result, versionBefore)
        }
        return result
    }

    /**
     * Returns normalized cluster centroids for all named, non-hidden people under [engineId].
     */
    fun getNamedPersonCentroids(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<NamedPersonPrototype> {
        val currentVersion = FaceStoreEvents.currentVersion()
        store.cache.namedPrototypesCacheByEngine[engineId]?.takeIf { it.version == currentVersion }?.let {
            return it.prototypes
        }
        val versionBefore = FaceStoreEvents.currentVersion()

        val db = store.readableDatabase
        val namesByPersonId = LinkedHashMap<String, String>()
        val centroidsByPersonId = LinkedHashMap<String, MutableList<FloatArray>>()

        db.rawQuery(
            """
            SELECT p.id, p.name, c.centroid
            FROM people p
            INNER JOIN clusters c ON c.person_id = p.id
            WHERE p.engine_id = ?
              AND c.engine_id = ?
              AND COALESCE(p.is_hidden, 0) = 0
              AND TRIM(COALESCE(p.name, '')) != ''
              AND LOWER(TRIM(p.name)) != 'unknown'
              AND c.centroid IS NOT NULL
            """.trimIndent(),
            arrayOf(engineId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                val displayName = cursor.getString(1)?.trim().orEmpty()
                if (displayName.isEmpty()) continue
                val blob = cursor.getBlob(2) ?: continue
                val vector = FaceVectorMath.normalize(FaceVectorMath.bytesToFloats(blob))
                if (vector.isEmpty()) continue
                namesByPersonId[personId] = displayName
                centroidsByPersonId.getOrPut(personId) { mutableListOf() }.add(vector)
            }
        }

        // Only read face embedding BLOBs for named people who have no cluster centroid row.
        db.rawQuery(
            """
            SELECT p.id, p.name, f.embedding
            FROM people p
            INNER JOIN faces f ON f.person_id = p.id
            WHERE p.engine_id = ?
              AND f.engine_id = ?
              AND COALESCE(p.is_hidden, 0) = 0
              AND TRIM(COALESCE(p.name, '')) != ''
              AND LOWER(TRIM(p.name)) != 'unknown'
              AND f.embedding IS NOT NULL
              AND NOT EXISTS (
                  SELECT 1 FROM clusters c
                  WHERE c.person_id = p.id AND c.engine_id = p.engine_id AND c.centroid IS NOT NULL
              )
            """.trimIndent(),
            arrayOf(engineId, engineId)
        ).use { cursor ->
            val fallbackVectors = LinkedHashMap<String, MutableList<FloatArray>>()
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                if (personId in centroidsByPersonId) continue
                val displayName = cursor.getString(1)?.trim().orEmpty()
                if (displayName.isEmpty()) continue
                val blob = cursor.getBlob(2) ?: continue
                val vector = FaceVectorMath.bytesToFloats(blob)
                if (vector.isEmpty()) continue
                namesByPersonId[personId] = displayName
                fallbackVectors.getOrPut(personId) { mutableListOf() }.add(vector)
            }
            fallbackVectors.forEach { (personId, vectors) ->
                val dim = vectors.first().size
                val mean = FloatArray(dim)
                vectors.forEach { vec ->
                    if (vec.size == dim) {
                        for (i in 0 until dim) mean[i] += vec[i]
                    }
                }
                centroidsByPersonId[personId] = mutableListOf(FaceVectorMath.normalize(mean))
            }
        }

        val prototypes = namesByPersonId.mapNotNull { (personId, displayName) ->
            val centroids = centroidsByPersonId[personId].orEmpty()
            if (centroids.isEmpty()) null
            else NamedPersonPrototype(
                personId = personId,
                displayName = displayName,
                centroids = centroids
            )
        }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            store.cache.namedPrototypesCacheByEngine[engineId] = FaceStoreCache.CachedNamedPrototypesEntry(prototypes, versionBefore)
        }
        return prototypes
    }

}
