package com.amresalehin.emre.people.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import com.amresalehin.emre.people.engine.YoloFaceConstants

/**
 * Read-only queries for People lists, per-person/per-media face rows, portrait selection,
 * and person-to-media indexes.
 */
internal class FacePeopleQueryDao(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache
) {
    fun prewarmActivePeopleCache(context: Context) {
        runCatching {
            val engineId = FaceRecognitionSettings.getActiveEngine(context)
            loadVisiblePeopleCached(engineId)
        }
    }

    fun loadAllPeopleCached(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadAllPeople(engineId)

    fun loadVisiblePeopleCached(engineId: String = YoloFaceConstants.ENGINE_ID): List<PersonSummary> {
        val cacheKey = FaceRecognitionSettings.normalizeEngineId(engineId)
        val v = FaceStoreEvents.currentPeopleVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, cacheKey)
        val cached = cache.visibleCacheByEngine[cacheKey]
        if (cached != null && cached.first == v && cached.second == minFaces) return cached.third
        val snapshot = cache.readVisiblePeopleSnapshot(cacheKey, minFaces)
        if (snapshot != null) {
            cache.visibleCacheByEngine[cacheKey] = Triple(v, minFaces, snapshot)
            return snapshot
        }
        val loaded = loadPeople(engineId = engineId, includeHidden = false, minFacesForUnnamed = minFaces)
        cache.visibleCacheByEngine[cacheKey] = Triple(v, minFaces, loaded)
        cache.writeVisiblePeopleSnapshot(cacheKey, minFaces, loaded)
        return loaded
    }

    fun loadHiddenPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadPeople(engineId = engineId, includeHidden = true, minFacesForUnnamed = 1, onlyHidden = true)

    fun loadAllPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        loadPeople(engineId = engineId, includeHidden = true, minFacesForUnnamed = 1)

    fun loadPeopleByIds(personIds: Collection<String>, engineId: String): List<PersonSummary> {
        val ids = personIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return emptyList()
        data class RawRow(
            val pid: String,
            val name: String,
            val isHidden: Boolean,
            val isPinned: Boolean,
            val isMe: Boolean,
            val isPet: Boolean,
            val entityType: String,
            val petSpecies: String,
            val autoDetectedPet: Boolean,
            val petConfidence: Float,
            val updatedAt: Long,
            val coverFaceId: String?,
            val faceCount: Int,
            val clusterCount: Int
        )
        val rawRows = ArrayList<RawRow>(ids.size)
        val neededIds = HashSet<String>(ids.size * 2)
        val db = readableDb()
        for (chunk in ids.chunked(200)) {
            val ph = chunk.joinToString(",") { "?" }
            val args = ArrayList<String>(chunk.size + 1)
            args.add(engineId)
            args.addAll(chunk)
            val sql = """
                SELECT p.person_id, p.display_name, p.is_hidden, p.is_pinned, p.is_me,
                       COALESCE(p.is_pet, 0), COALESCE(p.entity_type, 'human'),
                       COALESCE(p.pet_species, ''), COALESCE(p.auto_detected_pet, 0),
                       COALESCE(p.pet_confidence, 0.0), p.updated_at, p.cover_face_id,
                       COALESCE(cnt.face_count, 0), COALESCE(cnt.cluster_count, 0)
                FROM people p
                LEFT JOIN (
                    SELECT cp.person_id AS person_id,
                           COUNT(DISTINCT fc.face_id) AS face_count,
                           COUNT(DISTINCT cp.cluster_id) AS cluster_count
                    FROM cluster_person cp
                    LEFT JOIN face_clusters fc ON fc.cluster_id = cp.cluster_id
                    WHERE cp.engine_id = ?
                    GROUP BY cp.person_id
                ) cnt ON cnt.person_id = p.person_id
                WHERE p.person_id IN ($ph)
            """.trimIndent()
            db.rawQuery(sql, args.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0) ?: continue
                    val isPet = c.getInt(5) != 0
                    val entityType = c.getString(6).orEmpty().ifBlank { if (isPet) "pet" else "human" }
                    neededIds.add(pid)
                    rawRows.add(
                        RawRow(
                            pid = pid,
                            name = c.getString(1).orEmpty(),
                            isHidden = c.getInt(2) != 0,
                            isPinned = c.getInt(3) != 0,
                            isMe = c.getInt(4) != 0,
                            isPet = isPet || entityType == "pet",
                            entityType = entityType,
                            petSpecies = c.getString(7).orEmpty(),
                            autoDetectedPet = c.getInt(8) != 0,
                            petConfidence = c.getFloat(9),
                            updatedAt = c.getLong(10),
                            coverFaceId = c.getString(11),
                            faceCount = c.getInt(12),
                            clusterCount = c.getInt(13)
                        )
                    )
                }
            }
        }
        val portraitsByPerson = if (neededIds.isEmpty()) emptyMap() else batchPickPortraitFaces(engineId, neededIds)
        val out = ArrayList<PersonSummary>(rawRows.size)
        for (r in rawRows) {
            val portrait = portraitsByPerson[r.pid] ?: pickPortraitFace(r.pid, r.coverFaceId, engineId)
            out.add(
                PersonSummary(
                    id = r.pid,
                    displayName = r.name,
                    faceCount = r.faceCount,
                    sampleUri = portrait?.mediaUri,
                    isHidden = r.isHidden,
                    isNamed = r.name.isNotBlank(),
                    clusterCount = r.clusterCount,
                    updatedAt = r.updatedAt,
                    engineId = engineId,
                    portraitUri = portrait?.mediaUri,
                    portraitFaceIndex = portrait?.faceIndex,
                    portraitBounds = portrait?.let { RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom) },
                    isPinned = r.isPinned,
                    isMe = r.isMe,
                    isPet = r.isPet,
                    entityType = r.entityType,
                    petSpecies = r.petSpecies,
                    autoDetectedPet = r.autoDetectedPet,
                    petConfidence = r.petConfidence
                )
            )
        }
        return out
    }

    private fun loadPeople(
        engineId: String,
        includeHidden: Boolean,
        minFacesForUnnamed: Int,
        onlyHidden: Boolean = false
    ): List<PersonSummary> {
        val whereClause = when {
            onlyHidden -> "WHERE p.engine_id = ? AND p.is_hidden = 1"
            includeHidden -> "WHERE p.engine_id = ?"
            else -> "WHERE p.engine_id = ? AND p.is_hidden = 0"
        }
        val sql = """
            SELECT
                p.person_id,
                p.display_name,
                p.is_hidden,
                p.is_pinned,
                p.is_me,
                COALESCE(p.is_pet, 0),
                COALESCE(p.entity_type, 'human'),
                COALESCE(p.pet_species, ''),
                COALESCE(p.auto_detected_pet, 0),
                COALESCE(p.pet_confidence, 0.0),
                p.cover_face_id,
                p.updated_at,
                COUNT(DISTINCT fc.face_id) AS face_count,
                COUNT(DISTINCT cp.cluster_id) AS cluster_count
            FROM people p
            JOIN cluster_person cp ON p.person_id = cp.person_id
            JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
            $whereClause
            GROUP BY p.person_id
            ORDER BY p.is_me DESC, p.is_pinned DESC, (CASE WHEN LENGTH(TRIM(p.display_name)) > 0 THEN 0 ELSE 1 END) ASC, face_count DESC
        """.trimIndent()

        class RawPersonRow(
            val pid: String,
            val name: String,
            val hidden: Boolean,
            val pinned: Boolean,
            val isMe: Boolean,
            val isPetFlag: Boolean,
            val entityType: String,
            val petSpecies: String,
            val autoDetectedPet: Boolean,
            val petConfidence: Float,
            val coverFaceId: String?,
            val updatedAt: Long,
            val count: Int,
            val clusterCount: Int,
            val isNamed: Boolean
        )

        val rows = ArrayList<RawPersonRow>()
        val neededIds = HashSet<String>()
        val seenIds = HashSet<String>()
        readableDb().rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                val name = c.getString(1).orEmpty()
                val hidden = c.getInt(2) != 0
                val pinned = c.getInt(3) != 0
                val isMe = c.getInt(4) != 0
                val isPetFlag = c.getInt(5) != 0
                val entityType = c.getString(6).orEmpty().ifBlank { "human" }
                val petSpecies = c.getString(7).orEmpty()
                val autoDetectedPet = c.getInt(8) != 0
                val petConfidence = c.getFloat(9)
                val coverFaceId = c.getString(10)
                val updatedAt = c.getLong(11)
                val count = c.getInt(12)
                val clusterCount = c.getInt(13)
                val isNamed = name.isNotBlank()
                if (!isNamed && !hidden && !isMe && count < minFacesForUnnamed) continue
                neededIds.add(pid)
                seenIds.add(pid)
                rows.add(
                    RawPersonRow(
                        pid, name, hidden, pinned, isMe, isPetFlag, entityType,
                        petSpecies, autoDetectedPet, petConfidence, coverFaceId,
                        updatedAt, count, clusterCount, isNamed
                    )
                )
            }
        }

        val portraitsByPerson = if (neededIds.isEmpty()) {
            emptyMap()
        } else {
            batchPickPortraitFaces(engineId, neededIds)
        }

        val result = ArrayList<PersonSummary>(rows.size)
        for (r in rows) {
            val portrait = portraitsByPerson[r.pid] ?: pickPortraitFace(r.pid, r.coverFaceId, engineId)
            result.add(
                PersonSummary(
                    id = r.pid,
                    displayName = r.name,
                    faceCount = r.count,
                    sampleUri = portrait?.mediaUri,
                    isHidden = r.hidden,
                    isNamed = r.isNamed,
                    clusterCount = r.clusterCount,
                    updatedAt = r.updatedAt,
                    engineId = engineId,
                    portraitUri = portrait?.mediaUri,
                    portraitFaceIndex = portrait?.faceIndex,
                    portraitBounds = portrait?.let { RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom) },
                    isPinned = r.pinned,
                    isMe = r.isMe,
                    isPet = r.isPetFlag || r.entityType == "pet",
                    entityType = r.entityType,
                    petSpecies = r.petSpecies,
                    autoDetectedPet = r.autoDetectedPet,
                    petConfidence = r.petConfidence
                )
            )
        }

        // Also include automatic pet identities backed by `pet_detections`.
        val petSql = """
            SELECT
                p.person_id,
                p.display_name,
                p.is_hidden,
                p.is_pinned,
                COALESCE(p.pet_species, ''),
                COALESCE(p.auto_detected_pet, 1),
                COALESCE(p.pet_confidence, 0.0),
                p.updated_at,
                COUNT(DISTINCT pd.id) AS det_count,
                MIN(pd.media_uri) AS sample_uri
            FROM people p
            JOIN pet_detections pd ON p.person_id = pd.person_id AND pd.engine_id = p.engine_id
            $whereClause
            GROUP BY p.person_id
            ORDER BY p.is_pinned DESC, (CASE WHEN LENGTH(TRIM(p.display_name)) > 0 THEN 0 ELSE 1 END) ASC, det_count DESC
        """.trimIndent()
        readableDb().rawQuery(petSql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (pid in seenIds) continue
                val name = c.getString(1).orEmpty()
                val hidden = c.getInt(2) != 0
                val pinned = c.getInt(3) != 0
                val petSpecies = c.getString(4).orEmpty()
                val autoDetectedPet = c.getInt(5) != 0
                val petConfidence = c.getFloat(6)
                val updatedAt = c.getLong(7)
                val count = c.getInt(8)
                val sampleUri = c.getString(9)
                result.add(
                    PersonSummary(
                        id = pid,
                        displayName = name,
                        faceCount = count,
                        sampleUri = sampleUri,
                        isHidden = hidden,
                        isNamed = name.isNotBlank(),
                        clusterCount = 1,
                        updatedAt = updatedAt,
                        engineId = engineId,
                        portraitUri = sampleUri,
                        portraitFaceIndex = null,
                        portraitBounds = null,
                        isPinned = pinned,
                        isMe = false,
                        isPet = true,
                        entityType = "pet",
                        petSpecies = petSpecies,
                        autoDetectedPet = autoDetectedPet,
                        petConfidence = petConfidence
                    )
                )
            }
        }
        return result
    }

    internal fun looksLikeVideoUriString(uri: String): Boolean {
        if (uri.contains("/video/", ignoreCase = true)) return true
        val lower = uri.lowercase()
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".mov") ||
            lower.endsWith(".webm") || lower.endsWith(".3gp") || lower.endsWith(".avi")
    }

    private fun isBetterPortraitCandidate(
        candValidBox: Boolean,
        candIsVideo: Boolean,
        candSideways: Boolean,
        candScore: Float,
        candBlur: Float,
        candUri: String,
        candIndex: Int,
        cur: StoredFace
    ): Boolean {
        val curValidBox = cur.boxRight > cur.boxLeft && cur.boxBottom > cur.boxTop
        if (candValidBox != curValidBox) return candValidBox
        val curIsVideo = looksLikeVideoUriString(cur.mediaUri)
        if (candIsVideo != curIsVideo) return !candIsVideo
        if (candSideways != cur.isSideways) return !candSideways
        if (candScore != cur.confidence) return candScore > cur.confidence
        if (candBlur != cur.blurValue) return candBlur > cur.blurValue
        val uriCmp = candUri.compareTo(cur.mediaUri)
        if (uriCmp != 0) return uriCmp < 0
        return candIndex < cur.faceIndex
    }

    /**
     * Fast cover-first portrait resolution:
     * 1. Reads persisted `people.cover_face_id` via PK join AND verifies the cover face still
     *    belongs to that person with a valid bounding box.
     * 2. Only if any needed person lacks a valid persisted cover, does a single unordered linear
     *    scan in Kotlin (avoiding SQLite's expensive 6-column temp B-tree sort) and persists the
     *    chosen `cover_face_id` so subsequent loads stay instant.
     */
    private fun batchPickPortraitFaces(
        engineId: String,
        neededPersonIds: Set<String>? = null
    ): Map<String, StoredFace> {
        val db = readableDb()
        val out = HashMap<String, StoredFace>()
        // 1. Persisted / user-selected cover faces verified to belong to this person
        val coverSql = """
            SELECT p.person_id, f.media_uri, f.face_index, fc.cluster_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways
            FROM people p
            JOIN faces f ON p.cover_face_id = f.face_id
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.person_id = p.person_id
            WHERE p.engine_id = ?
              AND p.cover_face_id IS NOT NULL AND p.cover_face_id != ''
              AND f.box_right > f.box_left AND f.box_bottom > f.box_top
        """.trimIndent()
        db.rawQuery(coverSql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (neededPersonIds != null && pid !in neededPersonIds) continue
                out[pid] = StoredFace(
                    mediaUri = c.getString(1),
                    faceIndex = c.getInt(2),
                    clusterId = c.getString(3),
                    embedding = FloatArray(0),
                    personId = pid,
                    boxLeft = c.getFloat(4),
                    boxTop = c.getFloat(5),
                    boxRight = c.getFloat(6),
                    boxBottom = c.getFloat(7),
                    confidence = c.getFloat(8),
                    blurValue = c.getFloat(9),
                    isSideways = c.getInt(10) != 0,
                    engineId = engineId
                )
            }
        }

        // Fast exit when every requested person already has a valid persisted cover face
        if (neededPersonIds != null && out.size >= neededPersonIds.size) {
            return out
        }

        val missingIds = neededPersonIds?.filterTo(HashSet()) { it !in out }
        // 2. Single unordered linear pass (no SQLite temp B-tree sort) for people missing/stale covers
        val fallbackSql = """
            SELECT cp.person_id, f.face_id, f.media_uri, f.face_index, fc.cluster_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
        """.trimIndent()
        val chosenFaceIds = HashMap<String, String>()
        db.rawQuery(fallbackSql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (missingIds != null && pid !in missingIds) continue
                if (missingIds == null && pid in out && pid !in chosenFaceIds) continue
                val faceId = c.getString(1)
                val uri = c.getString(2)
                val faceIndex = c.getInt(3)
                val boxL = c.getFloat(5)
                val boxT = c.getFloat(6)
                val boxR = c.getFloat(7)
                val boxB = c.getFloat(8)
                val score = c.getFloat(9)
                val blur = c.getFloat(10)
                val isSideways = c.getInt(11) != 0
                val validBox = boxR > boxL && boxB > boxT
                val isVideo = looksLikeVideoUriString(uri)
                val existing = out[pid]
                if (existing == null || isBetterPortraitCandidate(validBox, isVideo, isSideways, score, blur, uri, faceIndex, existing)) {
                    out[pid] = StoredFace(
                        mediaUri = uri,
                        faceIndex = faceIndex,
                        clusterId = c.getString(4),
                        embedding = FloatArray(0),
                        personId = pid,
                        boxLeft = boxL,
                        boxTop = boxT,
                        boxRight = boxR,
                        boxBottom = boxB,
                        confidence = score,
                        blurValue = blur,
                        isSideways = isSideways,
                        engineId = engineId
                    )
                    chosenFaceIds[pid] = faceId
                }
            }
        }

        // Persist valid auto-picked cover_face_id (also healing any stale/orphaned cover_face_id)
        if (chosenFaceIds.isNotEmpty()) {
            runCatching {
                val wdb = writableDb()
                if (!wdb.inTransaction()) {
                    wdb.beginTransaction()
                    try {
                        val stmt = wdb.compileStatement(
                            "UPDATE people SET cover_face_id = ? WHERE person_id = ?"
                        )
                        for ((pid, fid) in chosenFaceIds) {
                            stmt.clearBindings()
                            stmt.bindString(1, fid)
                            stmt.bindString(2, pid)
                            stmt.executeUpdateDelete()
                        }
                        wdb.setTransactionSuccessful()
                    } finally {
                        wdb.endTransaction()
                    }
                }
            }
        }
        return out
    }

    private fun pickPortraitFace(personId: String, coverFaceId: String?, engineId: String): StoredFace? {
        if (!coverFaceId.isNullOrBlank()) {
            getFaceById(coverFaceId)?.takeIf {
                it.personId == personId && it.boxRight > it.boxLeft && it.boxBottom > it.boxTop
            }?.let { return it }
        }
        val sql = """
            SELECT f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
            ORDER BY f.is_sideways ASC, f.score DESC, f.blur DESC, f.media_uri ASC, f.face_index ASC
            LIMIT 1
        """.trimIndent()
        readableDb().rawQuery(sql, arrayOf(personId)).use { c ->
            if (c.moveToFirst()) {
                return StoredFace(
                    mediaUri = c.getString(0),
                    faceIndex = c.getInt(1),
                    clusterId = c.getString(2),
                    embedding = FloatArray(0),
                    personId = personId,
                    boxLeft = c.getFloat(3),
                    boxTop = c.getFloat(4),
                    boxRight = c.getFloat(5),
                    boxBottom = c.getFloat(6),
                    confidence = c.getFloat(7),
                    blurValue = c.getFloat(8),
                    isSideways = c.getInt(9) != 0,
                    engineId = engineId
                )
            }
        }
        return null
    }

    fun facesForPerson(personId: String): List<StoredFace> {
        cache.personFacesCache[personId]?.let { return it }
        val sql = """
            SELECT f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id, f.creation_time
            FROM cluster_person cp
            CROSS JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
            CROSS JOIN faces f ON fc.face_id = f.face_id
            WHERE cp.person_id = ?
        """.trimIndent()
        val rows = ArrayList<Pair<Long, StoredFace>>()
        readableDb().rawQuery(sql, arrayOf(personId)).use { c ->
            while (c.moveToNext()) {
                rows.add(
                    c.getLong(11) to StoredFace(
                        mediaUri = c.getString(0),
                        faceIndex = c.getInt(1),
                        clusterId = c.getString(2),
                        embedding = FloatArray(0),
                        personId = personId,
                        boxLeft = c.getFloat(3),
                        boxTop = c.getFloat(4),
                        boxRight = c.getFloat(5),
                        boxBottom = c.getFloat(6),
                        confidence = c.getFloat(7),
                        blurValue = c.getFloat(8),
                        isSideways = c.getInt(9) != 0,
                        engineId = c.getString(10)
                    )
                )
            }
        }
        rows.sortByDescending { it.first }
        val list = rows.map { it.second }
        cache.personFacesCache[personId] = list
        return list
    }

    fun prewarmFacesForPeople(personIds: List<String>) {
        val missing = personIds.filter { it.isNotBlank() && !cache.personFacesCache.containsKey(it) }
        if (missing.isEmpty()) return
        val db = readableDb()
        for (chunk in missing.chunked(24)) {
            val ph = chunk.joinToString(",") { "?" }
            val sql = """
                SELECT cp.person_id, f.media_uri, f.face_index, fc.cluster_id, f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id, f.creation_time
                FROM cluster_person cp
                CROSS JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
                CROSS JOIN faces f ON fc.face_id = f.face_id
                WHERE cp.person_id IN ($ph)
            """.trimIndent()
            val grouped = HashMap<String, ArrayList<Pair<Long, StoredFace>>>(chunk.size * 2)
            for (pid in chunk) grouped[pid] = ArrayList()
            db.rawQuery(sql, chunk.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0) ?: continue
                    grouped[pid]?.add(
                        c.getLong(12) to StoredFace(
                            mediaUri = c.getString(1),
                            faceIndex = c.getInt(2),
                            clusterId = c.getString(3),
                            embedding = FloatArray(0),
                            personId = pid,
                            boxLeft = c.getFloat(4),
                            boxTop = c.getFloat(5),
                            boxRight = c.getFloat(6),
                            boxBottom = c.getFloat(7),
                            confidence = c.getFloat(8),
                            blurValue = c.getFloat(9),
                            isSideways = c.getInt(10) != 0,
                            engineId = c.getString(11)
                        )
                    )
                }
            }
            for ((pid, rows) in grouped) {
                if (!cache.personFacesCache.containsKey(pid)) {
                    rows.sortByDescending { it.first }
                    cache.personFacesCache[pid] = rows.map { it.second }
                }
            }
        }
    }

    fun mediaUrisForPerson(personId: String): Set<String> {
        val out = LinkedHashSet<String>()
        val sql = """
            SELECT DISTINCT f.media_uri FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ?
        """.trimIndent()
        readableDb().rawQuery(sql, arrayOf(personId)).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        runCatching {
            readableDb().rawQuery(
                "SELECT DISTINCT media_uri FROM pet_detections WHERE person_id = ?",
                arrayOf(personId)
            ).use { c ->
                while (c.moveToNext()) c.getString(0)?.let { out.add(it) }
            }
        }
        return out
    }

    fun getCachedFacesForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<DetectedMediaFace>? {
        val v = FaceStoreEvents.currentMediaVersion()
        val entry = cache.mediaFacesCache["$engineId|$mediaUri"]
        return if (entry != null && entry.first == v) entry.second else null
    }

    fun facesForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<DetectedMediaFace> {
        val v = FaceStoreEvents.currentMediaVersion()
        val key = "$engineId|$mediaUri"
        cache.mediaFacesCache[key]?.let { if (it.first == v) return it.second }
        val sql = """
            SELECT f.media_uri, f.face_index, COALESCE(fc.cluster_id, ''), COALESCE(p.display_name, ''), p.person_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            LEFT JOIN people p ON cp.person_id = p.person_id
            WHERE f.media_uri = ? AND f.engine_id = ?
            ORDER BY f.face_index ASC
        """.trimIndent()
        val out = ArrayList<DetectedMediaFace>()
        readableDb().rawQuery(sql, arrayOf(mediaUri, engineId)).use { c ->
            while (c.moveToNext()) {
                out.add(
                    DetectedMediaFace(
                        mediaUri = c.getString(0),
                        faceIndex = c.getInt(1),
                        clusterId = c.getString(2),
                        displayName = c.getString(3),
                        personId = c.getString(4),
                        boxLeft = c.getFloat(5),
                        boxTop = c.getFloat(6),
                        boxRight = c.getFloat(7),
                        boxBottom = c.getFloat(8),
                        engineId = engineId,
                        portraitMediaUri = c.getString(0),
                        portraitFaceIndex = c.getInt(1)
                    )
                )
            }
        }
        if (FaceStoreEvents.currentMediaVersion() == v) {
            cache.trimMediaCachesIfNeeded()
            cache.mediaFacesCache[key] = v to out
        }
        return out
    }

    fun getFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): StoredFace? = getFaceById(faceKey(engineId, mediaUri, faceIndex))

    private fun getFaceById(faceId: String): StoredFace? {
        val sql = """
            SELECT f.media_uri, f.face_index, COALESCE(fc.cluster_id, ''), cp.person_id,
                   f.box_left, f.box_top, f.box_right, f.box_bottom, f.score, f.blur, f.is_sideways, f.engine_id
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.face_id = ?
        """.trimIndent()
        readableDb().rawQuery(sql, arrayOf(faceId)).use { c ->
            if (c.moveToFirst()) {
                return StoredFace(
                    mediaUri = c.getString(0),
                    faceIndex = c.getInt(1),
                    clusterId = c.getString(2),
                    embedding = FloatArray(0),
                    personId = c.getString(3),
                    boxLeft = c.getFloat(4),
                    boxTop = c.getFloat(5),
                    boxRight = c.getFloat(6),
                    boxBottom = c.getFloat(7),
                    confidence = c.getFloat(8),
                    blurValue = c.getFloat(9),
                    isSideways = c.getInt(10) != 0,
                    engineId = c.getString(11)
                )
            }
        }
        return null
    }

    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<String> = facesForMedia(mediaUri, engineId).mapNotNull { it.displayName.takeIf(String::isNotBlank) }.distinct()

    fun personMediaIndex(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        allowedUris: Collection<String>? = null
    ): Map<String, PersonMediaIndex> {
        val filter = allowedUris?.toHashSet()
        val byPerson = HashMap<String, MutableSet<String>>()
        val counts = HashMap<String, Int>()
        val sql = """
            SELECT cp.person_id, f.media_uri
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
        """.trimIndent()
        readableDb().rawQuery(sql, arrayOf(engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                val uri = c.getString(1)
                if (filter != null && uri !in filter) continue
                byPerson.getOrPut(pid) { LinkedHashSet() }.add(uri)
                counts[pid] = (counts[pid] ?: 0) + 1
            }
        }
        runCatching {
            readableDb().rawQuery(
                "SELECT person_id, media_uri FROM pet_detections WHERE engine_id = ?",
                arrayOf(engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0) ?: continue
                    val uri = c.getString(1) ?: continue
                    if (filter != null && uri !in filter) continue
                    byPerson.getOrPut(pid) { LinkedHashSet() }.add(uri)
                    counts[pid] = (counts[pid] ?: 0) + 1
                }
            }
        }
        return byPerson.mapValues { (pid, uris) -> PersonMediaIndex(counts[pid] ?: uris.size, uris) }
    }

    fun getMediaUrisWithFaces(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> {
        val set = HashSet<String>()
        readableDb().rawQuery(
            "SELECT DISTINCT media_uri FROM faces WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set
    }

    fun getFaceCountsByMediaUri(engineId: String = YoloFaceConstants.ENGINE_ID): Map<String, Int> {
        val map = HashMap<String, Int>()
        readableDb().rawQuery(
            "SELECT media_uri, COUNT(*) FROM faces WHERE engine_id = ? GROUP BY media_uri",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) map[c.getString(0)] = c.getInt(1)
        }
        return map
    }

    fun ensurePersonCovers(engineId: String = YoloFaceConstants.ENGINE_ID) {
        runCatching { batchPickPortraitFaces(engineId, neededPersonIds = null) }
    }

    // ---- Auto-Merge Suggestion Queue & Per-Person Review Suggestions ----

    fun resolvePersonEngineId(db: SQLiteDatabase, personId: String): String =
        querySingleString(db, "SELECT engine_id FROM people WHERE person_id = ?", arrayOf(personId))
            ?: FaceRecognitionSettings.getActiveEngine(appContext)

}
