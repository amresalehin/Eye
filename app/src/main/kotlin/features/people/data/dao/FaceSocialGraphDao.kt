package com.amresalehin.emre.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import com.amresalehin.emre.people.engine.YoloFaceConstants

/**
 * Handles "Me" identity, person relations, facts/aliases, co-appearances, solo/group
 * splits, natural-language people queries, and cross-engine face comparison.
 */
internal class FaceSocialGraphDao(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao
) {
    fun setPersonAsMe(personId: String, isMe: Boolean) {
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        db.beginTransaction()
        try {
            if (isMe) {
                db.update(
                    "people",
                    ContentValues().apply { put("is_me", 0) },
                    "engine_id = ?",
                    arrayOf(engineId)
                )
            }
            db.update(
                "people",
                ContentValues().apply {
                    put("is_me", if (isMe) 1 else 0)
                    if (isMe) put("is_pet", 0)
                    put("updated_at", System.currentTimeMillis())
                },
                "person_id = ?",
                arrayOf(personId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val nextVersion = FaceStoreEvents.allocateNextVersion()
        cache.applyPersonMeUpdatedInPlace(engineId, personId, isMe, nextVersion)
        FaceStoreEvents.publishPeopleUpdated(nextVersion)
    }

    fun getMePerson(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): PersonSummary? {
        cache.getCachedVisiblePeople(engineId)?.firstOrNull { it.isMe }?.let { return it }
        val db = readableDb()
        val meId = querySingleString(
            db,
            "SELECT person_id FROM people WHERE engine_id = ? AND is_me = 1 LIMIT 1",
            arrayOf(engineId)
        ) ?: return null
        return queryDao.loadPeopleByIds(listOf(meId), engineId).firstOrNull()
    }

    fun upsertPersonRelation(
        fromPersonId: String,
        toPersonId: String,
        relationType: String,
        label: String = PersonRelationType.fromKey(relationType).defaultLabel,
        createInverse: Boolean = true
    ) {
        if (fromPersonId == toPersonId) return
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, fromPersonId)
        val cleanType = PersonRelationType.fromKey(relationType).key
        val cleanLabel = label.trim().ifBlank { PersonRelationType.fromKey(cleanType).defaultLabel }
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "person_relations",
                null,
                ContentValues().apply {
                    put("engine_id", engineId)
                    put("from_person_id", fromPersonId)
                    put("to_person_id", toPersonId)
                    put("relation_type", cleanType)
                    put("label", cleanLabel)
                    put("updated_at", now)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            if (createInverse && cleanType != PersonRelationType.PET.key && cleanType != PersonRelationType.CUSTOM.key) {
                val inv = PersonRelationType.inverseOf(cleanType)
                db.insertWithOnConflict(
                    "person_relations",
                    null,
                    ContentValues().apply {
                        put("engine_id", engineId)
                        put("from_person_id", toPersonId)
                        put("to_person_id", fromPersonId)
                        put("relation_type", inv.key)
                        put("label", inv.defaultLabel)
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun deletePersonRelation(relationId: Long) {
        writableDb().delete("person_relations", "id = ?", arrayOf(relationId.toString()))
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun relationsForPerson(personId: String): List<PersonRelation> {
        val db = readableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        data class RawRel(val id: Long, val fromId: String, val toId: String, val type: String, val label: String)
        val raw = ArrayList<RawRel>()
        db.rawQuery(
            "SELECT id, from_person_id, to_person_id, relation_type, label FROM person_relations WHERE engine_id = ? AND from_person_id = ? ORDER BY updated_at DESC",
            arrayOf(engineId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                raw.add(RawRel(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)))
            }
        }
        if (raw.isEmpty()) return emptyList()
        val cachedById = cache.getCachedVisiblePeople(engineId)?.associateBy { it.id }.orEmpty()
        val missingIds = raw.map { it.toId }.distinct().filter { it !in cachedById }
        val peopleById = if (missingIds.isEmpty()) {
            cachedById
        } else {
            val loadedMissing = queryDao.loadPeopleByIds(missingIds, engineId).associateBy { it.id }
            cachedById + loadedMissing
        }
        val out = ArrayList<PersonRelation>(raw.size)
        for (r in raw) {
            val other = peopleById[r.toId]
            out.add(
                PersonRelation(
                    id = r.id,
                    fromPersonId = r.fromId,
                    toPersonId = r.toId,
                    relationType = r.type,
                    label = r.label,
                    otherPersonName = other?.displayName?.ifBlank { if (other.isMe) "Me" else "Unnamed" } ?: "Unnamed",
                    otherPortraitUri = other?.portraitUri,
                    otherPortraitFaceIndex = other?.portraitFaceIndex,
                    otherPortraitBounds = other?.portraitBounds,
                    engineId = engineId
                )
            )
        }
        return out
    }

    fun addPersonFact(personId: String, key: String, value: String) {
        val cleanKey = key.trim().ifBlank { "Note" }
        val cleanValue = value.trim()
        if (cleanValue.isEmpty()) return
        val db = writableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        db.insert(
            "person_facts",
            null,
            ContentValues().apply {
                put("person_id", personId)
                put("engine_id", engineId)
                put("fact_key", cleanKey)
                put("fact_value", cleanValue)
                put("updated_at", System.currentTimeMillis())
            }
        )
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun deletePersonFact(factId: Long) {
        writableDb().delete("person_facts", "id = ?", arrayOf(factId.toString()))
        FaceStoreEvents.notifyPeopleUpdated()
    }

    fun factsForPerson(personId: String): List<PersonFact> {
        val list = ArrayList<PersonFact>()
        readableDb().rawQuery(
            "SELECT id, person_id, fact_key, fact_value, updated_at FROM person_facts WHERE person_id = ? ORDER BY updated_at DESC",
            arrayOf(personId)
        ).use { c ->
            while (c.moveToNext()) {
                list.add(PersonFact(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
            }
        }
        return list
    }

    /**
     * Resolves natural-language relationship queries (e.g. "me", "my wife", "sister", "daughter")
     * against the "Me" anchor and the person-relationship graph.
     */
    fun findPeopleByRelationQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonSummary> {
        val normalized = query.trim().lowercase()
            .removePrefix("my ")
            .removePrefix("photos of ")
            .removePrefix("pictures of ")
            .removePrefix("with ")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val allPeople = queryDao.loadVisiblePeopleCached(engineId)
        val byId = allPeople.associateBy { it.id }

        if (normalized in setOf("me", "myself", "self")) {
            return allPeople.filter { it.isMe }
        }

        val synonymToTypes = mapOf(
            "wife" to setOf("spouse", "partner"),
            "husband" to setOf("spouse", "partner"),
            "spouse" to setOf("spouse", "partner"),
            "partner" to setOf("partner", "spouse"),
            "mom" to setOf("parent"),
            "mother" to setOf("parent"),
            "dad" to setOf("parent"),
            "father" to setOf("parent"),
            "parent" to setOf("parent"),
            "parents" to setOf("parent"),
            "daughter" to setOf("child"),
            "son" to setOf("child"),
            "child" to setOf("child"),
            "kid" to setOf("child"),
            "kids" to setOf("child"),
            "sister" to setOf("sibling"),
            "brother" to setOf("sibling"),
            "sibling" to setOf("sibling"),
            "friend" to setOf("friend"),
            "best friend" to setOf("friend"),
            "colleague" to setOf("colleague"),
            "coworker" to setOf("colleague"),
            "relative" to setOf("relative"),
            "family" to setOf("spouse", "partner", "parent", "child", "sibling", "relative"),
            "pet" to setOf("pet")
        )
        val matchedTypes = synonymToTypes[normalized].orEmpty()
        val mePerson = allPeople.firstOrNull { it.isMe }

        val matchedIds = LinkedHashSet<String>()
        readableDb().rawQuery(
            "SELECT from_person_id, to_person_id, relation_type, label FROM person_relations WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val fromId = c.getString(0)
                val toId = c.getString(1)
                val relType = c.getString(2).lowercase()
                val label = c.getString(3).lowercase()
                val labelMatch = label == normalized || label.contains(normalized)
                val typeMatch = relType in matchedTypes || relType == normalized
                if (!labelMatch && !typeMatch) continue

                // If Me is anchored, prefer relations attached to Me; otherwise match any person with that relation label
                if (mePerson != null) {
                    if (toId == mePerson.id) {
                        matchedIds.add(fromId)
                    } else if (fromId == mePerson.id && labelMatch) {
                        matchedIds.add(toId)
                    }
                } else {
                    matchedIds.add(fromId)
                }
            }
        }
        return matchedIds.mapNotNull { byId[it] }
    }

    fun findPeopleByFactOrAlias(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonSummary> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val byId = queryDao.loadVisiblePeopleCached(engineId).associateBy { it.id }
        val matchedIds = LinkedHashSet<String>()
        readableDb().rawQuery(
            "SELECT DISTINCT person_id FROM person_facts WHERE engine_id = ? AND (LOWER(fact_value) LIKE ? OR LOWER(fact_key) LIKE ?)",
            arrayOf(engineId, "%$q%", "%$q%")
        ).use { c ->
            while (c.moveToNext()) matchedIds.add(c.getString(0))
        }
        return matchedIds.mapNotNull { byId[it] }
    }

    // ---- Co-Appearance Graph & Solo/Group Photo Filters ----

    fun coAppearancesForPerson(personId: String, limit: Int = 100): List<CoAppearanceSummary> {
        val db = readableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        val visibleById = queryDao.loadVisiblePeopleCached(engineId).associateBy { it.id }
        val sql = """
            SELECT cp2.person_id, COUNT(DISTINCT f1.media_uri) AS shared_count
            FROM cluster_person cp1
            JOIN face_clusters fc1 ON cp1.cluster_id = fc1.cluster_id
            JOIN faces f1 ON fc1.face_id = f1.face_id
            JOIN faces f2 ON f1.media_uri = f2.media_uri AND f1.engine_id = f2.engine_id
            JOIN face_clusters fc2 ON f2.face_id = fc2.face_id
            JOIN cluster_person cp2 ON fc2.cluster_id = cp2.cluster_id
            WHERE cp1.person_id = ? AND cp2.person_id != ? AND f1.engine_id = ?
            GROUP BY cp2.person_id
            ORDER BY shared_count DESC
            LIMIT ?
        """.trimIndent()
        val out = ArrayList<CoAppearanceSummary>()
        db.rawQuery(sql, arrayOf(personId, personId, engineId, limit.toString())).use { c ->
            while (c.moveToNext()) {
                val other = visibleById[c.getString(0)] ?: continue
                out.add(CoAppearanceSummary(other, c.getInt(1)))
            }
        }
        return out
    }

    fun sharedMediaUris(personAId: String, personBId: String): Set<String> {
        val urisA = queryDao.mediaUrisForPerson(personAId)
        if (urisA.isEmpty()) return emptySet()
        val urisB = queryDao.mediaUrisForPerson(personBId)
        return urisA.intersect(urisB)
    }

    /**
     * Computes both solo (1 face) and group (2+ faces) media URI sets for [personId]
     * in a single indexed SQL pass instead of two correlated subqueries.
     */
    fun splitSoloAndGroupMediaUris(personId: String): Pair<Set<String>, Set<String>> {
        val db = readableDb()
        val engineId = queryDao.resolvePersonEngineId(db, personId)
        val sql = """
            SELECT f_all.media_uri, COUNT(*) AS face_cnt
            FROM faces f_all
            WHERE f_all.engine_id = ?
              AND f_all.media_uri IN (
                  SELECT DISTINCT f.media_uri
                  FROM cluster_person cp
                  JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
                  JOIN faces f ON fc.face_id = f.face_id
                  WHERE cp.person_id = ? AND f.engine_id = ?
              )
            GROUP BY f_all.media_uri
        """.trimIndent()
        val solo = LinkedHashSet<String>()
        val group = LinkedHashSet<String>()
        db.rawQuery(sql, arrayOf(engineId, personId, engineId)).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                if (c.getInt(1) == 1) solo.add(uri) else group.add(uri)
            }
        }
        return solo to group
    }

    fun mediaUrisByFaceCount(personId: String, soloOnly: Boolean): Set<String> {
        val (solo, group) = splitSoloAndGroupMediaUris(personId)
        return if (soloOnly) solo else group
    }

    /**
     * PoLang exact-N-people combo ("just these people"): returns media URIs that contain
     * ALL of [personIds] and NO other recognized or unclustered faces outside [personIds].
     * Scoped to the anchor person's media so it runs in O(person_photos) instead of O(all_faces).
     */
    fun exactSharedMediaUris(
        personIds: Collection<String>,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Set<String> {
        val target = personIds.filter { it.isNotBlank() }.toSet()
        if (target.isEmpty()) return emptySet()
        val anchorPersonId = target.first()
        val db = readableDb()
        val peopleByMedia = HashMap<String, MutableSet<String>>()
        val totalFacesByMedia = HashMap<String, Int>()
        val sql = """
            SELECT f.media_uri, cp.person_id
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE f.engine_id = ?
              AND f.media_uri IN (
                  SELECT DISTINCT f0.media_uri
                  FROM cluster_person cp0
                  JOIN face_clusters fc0 ON cp0.cluster_id = fc0.cluster_id
                  JOIN faces f0 ON fc0.face_id = f0.face_id
                  WHERE cp0.person_id = ? AND f0.engine_id = ?
              )
        """.trimIndent()
        db.rawQuery(sql, arrayOf(engineId, anchorPersonId, engineId)).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0)
                totalFacesByMedia[uri] = (totalFacesByMedia[uri] ?: 0) + 1
                if (!c.isNull(1)) {
                    peopleByMedia.getOrPut(uri) { HashSet() }.add(c.getString(1))
                }
            }
        }
        val out = LinkedHashSet<String>()
        for ((uri, peopleSet) in peopleByMedia) {
            if (peopleSet == target && (totalFacesByMedia[uri] ?: target.size) <= target.size) {
                out.add(uri)
            }
        }
        return out
    }

    /**
     * PoLang natural-language people query resolver:
     * Supports names, relationships ("my daughter", "my wife", "me"), facts/aliases,
     * pet species ("dog", "cat", "pets"), multi-person co-appearance ("me and Alice", "Alice & Bob"),
     * exact-group combos ("only Alice and Bob", "just me and Alice"),
     * and solo/selfie/group modifiers ("Alice solo", "Alice group photo").
     */
    fun resolveNaturalLanguagePeopleQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        eligibleMediaUris: Collection<String>? = null
    ): Set<String> {
        val raw = query.trim()
        if (raw.isBlank()) return emptySet()
        val lower = raw.lowercase()
        val eligibleSet = eligibleMediaUris?.toHashSet()

        fun filterEligible(uris: Set<String>): Set<String> =
            if (eligibleSet == null) uris else uris.filterTo(LinkedHashSet()) { it in eligibleSet }

        // Detect exact-group and solo/group modifiers
        val exactOnly = Regex("\\b(only|just)\\b").containsMatchIn(lower)
        val wantsSolo = Regex("\\b(solo|selfie|alone)\\b").containsMatchIn(lower)
        val wantsGroup = Regex("\\b(group|group photo|together|with others)\\b").containsMatchIn(lower)

        val cleaned = lower
            .replace(Regex("\\b(photos?|pictures?|pics?|of|only|just|solo|selfie|alone|group photo|group|together|with others)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val allVisible = queryDao.loadVisiblePeopleCached(engineId)
        if (allVisible.isEmpty()) return emptySet()

        // Helper to resolve a single person/pet clause to matching person IDs
        fun resolveClause(clause: String): Set<String> {
            val q = clause.trim()
            if (q.isBlank()) return emptySet()
            if (q == "me" || q == "myself" || q == "self") {
                val me = getMePerson(engineId)
                if (me != null) return setOf(me.id)
            }
            val ids = LinkedHashSet<String>()
            // 1. Direct name match
            for (p in allVisible) {
                if (p.displayName.isNotBlank() &&
                    (p.displayName.equals(q, ignoreCase = true) || p.displayName.lowercase().contains(q))
                ) {
                    ids.add(p.id)
                }
            }
            // 2. Relation graph ("my daughter", "wife", "me", custom labels)
            for (p in findPeopleByRelationQuery(q, engineId)) {
                ids.add(p.id)
            }
            // 3. Facts & aliases
            for (p in findPeopleByFactOrAlias(q, engineId)) {
                ids.add(p.id)
            }
            // 4. Pet species / generic pet query
            val petToken = q.removePrefix("my ").trim()
            if (petToken == "pet" || petToken == "pets") {
                allVisible.filter { it.isPet }.forEach { ids.add(it.id) }
            } else {
                allVisible.filter {
                    it.isPet && it.petSpecies.isNotBlank() &&
                        (it.petSpecies.equals(petToken, ignoreCase = true) ||
                            "${it.petSpecies}s".equals(petToken, ignoreCase = true))
                }.forEach { ids.add(it.id) }
            }
            return ids
        }

        // Split multi-person conjunctions: "me and Alice", "Alice & Bob", "Alice with Bob"
        val parts = cleaned
            .split(Regex("\\s+(?:and|with|&)\\s+|\\s*,\\s*"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        if (parts.size >= 2) {
            val resolvedGroups = parts.map { resolveClause(it) }
            if (resolvedGroups.all { it.isNotEmpty() }) {
                val index = queryDao.personMediaIndex(engineId, eligibleSet)
                // If each part resolved to a single person and exactOnly is requested, enforce exact N-people combo
                if (exactOnly && resolvedGroups.all { it.size == 1 }) {
                    val exactIds = resolvedGroups.map { it.first() }
                    return filterEligible(exactSharedMediaUris(exactIds, engineId))
                }
                // Otherwise intersect across all person groups (union within each ambiguous group)
                var intersection: MutableSet<String>? = null
                for (group in resolvedGroups) {
                    val groupUris = group.flatMapTo(HashSet()) { pid -> index[pid]?.mediaUris.orEmpty() }
                    if (intersection == null) {
                        intersection = groupUris
                    } else {
                        intersection.retainAll(groupUris)
                    }
                }
                return filterEligible(intersection.orEmpty())
            }
        }

        // Single-clause resolution
        val targetQuery = cleaned.ifBlank { lower }
        val matchedIds = resolveClause(targetQuery)
        if (matchedIds.isEmpty()) return emptySet()

        if (wantsSolo) {
            val soloUris = matchedIds.flatMapTo(LinkedHashSet()) { pid -> mediaUrisByFaceCount(pid, soloOnly = true) }
            return filterEligible(soloUris)
        }
        if (exactOnly && matchedIds.size == 1) {
            return filterEligible(exactSharedMediaUris(matchedIds, engineId))
        }
        if (wantsGroup) {
            val groupUris = matchedIds.flatMapTo(LinkedHashSet()) { pid -> mediaUrisByFaceCount(pid, soloOnly = false) }
            return filterEligible(groupUris)
        }

        val index = queryDao.personMediaIndex(engineId, eligibleSet)
        val uris = matchedIds.flatMapTo(LinkedHashSet()) { pid -> index[pid]?.mediaUris.orEmpty() }
        return filterEligible(uris)
    }

    // ---- Pet Recognition (Manual Categorization & Automatic Species-Partitioned Clustering) ----


    fun findCommonIndexedMediaUri(engineA: String, engineB: String): String? {
        val sql = """
            SELECT a.media_uri
            FROM indexed_media a
            JOIN indexed_media b ON a.media_uri = b.media_uri
            WHERE a.engine_id = ? AND b.engine_id = ? AND a.face_count > 0 AND b.face_count > 0
            ORDER BY a.indexed_at DESC
            LIMIT 1
        """.trimIndent()
        return querySingleString(readableDb(), sql, arrayOf(engineA, engineB))
    }

    fun compareEnginesOnMedia(
        mediaUri: String,
        @Suppress("UNUSED_PARAMETER") context: Context? = null,
        engineA: String = com.amresalehin.emre.people.engine.BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = YoloFaceConstants.ENGINE_ID
    ): EngineComparisonResult {
        val facesA = queryDao.facesForMedia(mediaUri, engineA).map {
            EngineComparisonFace(it.faceIndex, RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom), 1f)
        }
        val facesB = queryDao.facesForMedia(mediaUri, engineB).map {
            EngineComparisonFace(it.faceIndex, RectF(it.boxLeft, it.boxTop, it.boxRight, it.boxBottom), 1f)
        }
        var matches = 0
        val usedB = BooleanArray(facesB.size)
        for (a in facesA) {
            var bestIdx = -1
            var bestIou = 0f
            for (j in facesB.indices) {
                if (usedB[j]) continue
                val b = facesB[j].bounds
                val interL = maxOf(a.bounds.left, b.left)
                val interT = maxOf(a.bounds.top, b.top)
                val interR = minOf(a.bounds.right, b.right)
                val interB = minOf(a.bounds.bottom, b.bottom)
                val interArea = maxOf(0f, interR - interL) * maxOf(0f, interB - interT)
                val areaA = maxOf(0f, a.bounds.width()) * maxOf(0f, a.bounds.height())
                val areaB = maxOf(0f, b.width()) * maxOf(0f, b.height())
                val denom = areaA + areaB - interArea
                val iou = if (denom > 0f) interArea / denom else 0f
                if (iou >= FaceRecognitionSettings.COMPARISON_IOU_THRESHOLD && iou > bestIou) {
                    bestIou = iou
                    bestIdx = j
                }
            }
            if (bestIdx >= 0) {
                usedB[bestIdx] = true
                matches++
            }
        }
        return EngineComparisonResult(mediaUri, engineA, facesA, engineB, facesB, matches)
    }

    // ---- Internal Helpers ----

}
