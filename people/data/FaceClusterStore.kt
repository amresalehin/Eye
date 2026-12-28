package com.amresalehin.emregallery.people.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emregallery.people.engine.FaceClustering
import com.amresalehin.emregallery.people.engine.PetDetection
import com.amresalehin.emregallery.people.engine.PetRecognitionEngine
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Public facade for Emre's engine-isolated SQLite face & people store (`face_index.db`).
 *
 * Delegates domain responsibilities to focused single-responsibility collaborators:
 * - [FaceClusterSchema] for SQLite DDL, PRAGMAs, and schema migrations
 * - [FaceClusterCache] for in-memory & snapshot caching and cache invalidation
 * - [FacePeopleQueryDao] for people/face reads, portrait selection, and media indexes
 * - [FaceIngestionDao] for face detection persistence, clustering, and indexing snapshots
 * - [FacePersonMutationDao] for rename, hide, pin, merge, assign, split, and manual tags
 * - [FacePetClusteringDao] for pet tagging and pet detection clustering
 * - [FaceSuggestionsEngine] for Merge Suggestions and per-person Review Suggestions
 * - [FaceCorrectionHistoryDao] for correction audit logging and atomic undo
 * - [FaceSocialGraphDao] for "Me", relations, facts/aliases, co-appearances, and NL queries
 */
class FaceClusterStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    data class MediaIndexedInfo(
        val mediaUri: String,
        val engineId: String,
        val status: String,
        val faceCount: Int,
        val errorMessage: String?,
        val indexedAt: Long
    )

    data class EngineIndexingSnapshot(
        val indexedCount: Int,
        val mediaWithFacesCount: Int,
        val totalFacesCount: Int,
        val failedCount: Int,
        val failedMedia: List<Pair<String, String>>
    )

    data class MediaFacesBatchEntry(
        val mediaUri: String,
        val detections: List<RawFaceDetection>,
        val mediaModifiedSec: Long = 0L,
        val status: String = "DONE",
        val errorMessage: String? = null
    )

    private val appContext = context.applicationContext

    private val cache = FaceClusterCache(
        appContext = appContext,
        readableDb = { readableDatabase },
        writableDb = { writableDatabase }
    )

    private val queryDao = FacePeopleQueryDao(
        appContext = appContext,
        readableDb = { readableDatabase },
        cache = cache
    )

    private val ingestionDao = FaceIngestionDao(
        appContext = appContext,
        readableDb = { readableDatabase },
        writableDb = { writableDatabase },
        cache = cache,
        queryDao = queryDao
    )

    private val correctionsDao = FaceCorrectionHistoryDao(
        appContext = appContext,
        readableDb = { readableDatabase },
        writableDb = { writableDatabase },
        cache = cache
    )

    private val mutationDao = FacePersonMutationDao(
        appContext = appContext,
        readableDb = { readableDatabase },
        writableDb = { writableDatabase },
        cache = cache,
        queryDao = queryDao,
        correctionsDao = correctionsDao
    )

    private val petDao = FacePetClusteringDao(
        readableDb = { readableDatabase },
        writableDb = { writableDatabase },
        cache = cache
    )

    private val suggestionsEngine = FaceSuggestionsEngine(
        appContext = appContext,
        readableDb = { readableDatabase },
        writableDb = { writableDatabase },
        cache = cache,
        queryDao = queryDao,
        mutationDao = mutationDao
    )

    private val socialGraphDao = FaceSocialGraphDao(
        appContext = appContext,
        readableDb = { readableDatabase },
        writableDb = { writableDatabase },
        cache = cache,
        queryDao = queryDao
    )

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        FaceClusterSchema.configureDatabase(db)
    }

    override fun onCreate(db: SQLiteDatabase) {
        FaceClusterSchema.onCreate(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        FaceClusterSchema.ensureSchemaAndMigrate(db)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        FaceClusterSchema.ensureSchemaAndMigrate(db)
    }

    fun replaceFacesForMedia(
        mediaUri: String,
        detections: List<RawFaceDetection>,
        creationTimeMs: Long = System.currentTimeMillis(),
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) =
        ingestionDao.replaceFacesForMedia(mediaUri, detections, creationTimeMs, engineId, modelVersion)

    fun replaceFacesForMediaBatch(
        entries: List<MediaFacesBatchEntry>,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ) =
        ingestionDao.replaceFacesForMediaBatch(entries, engineId, modelVersion)

    fun markMediaFailed(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        errorMessage: String
    ) =
        ingestionDao.markMediaFailed(mediaUri, engineId, errorMessage)

    fun clearIndexedMediaForRescan(engineId: String = YoloFaceConstants.ENGINE_ID) =
        ingestionDao.clearIndexedMediaForRescan(engineId)

    fun deleteMediaCompletely(mediaUris: Collection<String>) =
        ingestionDao.deleteMediaCompletely(mediaUris)

    fun runIncrementalClustering(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int =
        ingestionDao.runIncrementalClustering(distanceThreshold, engineId)

    fun reclusterAll(
        distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int =
        ingestionDao.reclusterAll(distanceThreshold, engineId)

    fun resetClustersOnly(engineId: String = YoloFaceConstants.ENGINE_ID) =
        ingestionDao.resetClustersOnly(engineId)

    fun renamePerson(personId: String, newName: String) =
        mutationDao.renamePerson(personId, newName)

    fun setPersonHidden(personId: String, hidden: Boolean) =
        mutationDao.setPersonHidden(personId, hidden)

    fun setPersonPinned(personId: String, pinned: Boolean) =
        mutationDao.setPersonPinned(personId, pinned)

    fun setPeopleHiddenBatch(personIds: Collection<String>, hidden: Boolean) =
        mutationDao.setPeopleHiddenBatch(personIds, hidden)

    fun setPeoplePinnedBatch(personIds: Collection<String>, pinned: Boolean) =
        mutationDao.setPeoplePinnedBatch(personIds, pinned)

    fun setPersonCoverFace(personId: String, mediaUri: String, faceIndex: Int) =
        mutationDao.setPersonCoverFace(personId, mediaUri, faceIndex)

    fun mergePeople(sourcePersonId: String, targetPersonId: String) =
        mutationDao.mergePeople(sourcePersonId, targetPersonId)

    fun mergePeopleBatch(sourcePersonIds: List<String>, targetPersonId: String) =
        mutationDao.mergePeopleBatch(sourcePersonIds, targetPersonId)

    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) =
        mutationDao.removeFaceFromPerson(mediaUri, faceIndex, engineId)

    fun assignFaceToPerson(mediaUri: String, faceIndex: Int, targetPersonId: String, engineId: String? = null) =
        mutationDao.assignFaceToPerson(mediaUri, faceIndex, targetPersonId, engineId)

    fun createPersonWithName(name: String, engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String =
        mutationDao.createPersonWithName(name, engineId)

    fun ensurePersonForFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String =
        mutationDao.ensurePersonForFace(mediaUri, faceIndex, engineId)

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
    ): String =
        mutationDao.addManualFaceTag(mediaUri, left, top, right, bottom, targetPersonId, newPersonName, rawEmbedding, engineId)

    fun updateFaceBoundingBox(
        mediaUri: String,
        faceIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        engineId: String? = null
    ) =
        mutationDao.updateFaceBoundingBox(mediaUri, faceIndex, left, top, right, bottom, engineId)

    fun deleteFace(mediaUri: String, faceIndex: Int, engineId: String? = null) =
        mutationDao.deleteFace(mediaUri, faceIndex, engineId)

    fun loadAllPeopleCached(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        queryDao.loadAllPeopleCached(engineId)

    fun dismissFaces(
        faces: List<Pair<String, Int>>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) =
        mutationDao.dismissFaces(faces, engineId)

    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) =
        mutationDao.assignFacesToPerson(faces, targetPersonId, engineId)

    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): String =
        mutationDao.splitFacesIntoNewPerson(faces, newPersonName, engineId)

    fun getFailedMedia(engineId: String = YoloFaceConstants.ENGINE_ID): List<Pair<String, String>> =
        ingestionDao.getFailedMedia(engineId)

    fun indexedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int =
        ingestionDao.indexedMediaCount(uris, engineId)

    fun failedMediaCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int =
        ingestionDao.failedMediaCount(uris, engineId)

    fun prewarmActivePeopleCache(context: Context) =
        queryDao.prewarmActivePeopleCache(context)

    fun getCachedVisiblePeople(engineId: String = YoloFaceConstants.ENGINE_ID): List<PersonSummary>? =
        cache.getCachedVisiblePeople(engineId)

    fun isVisiblePeopleCacheFresh(engineId: String = YoloFaceConstants.ENGINE_ID): Boolean =
        cache.isVisiblePeopleCacheFresh(engineId)

    fun loadVisiblePeopleCached(engineId: String = YoloFaceConstants.ENGINE_ID): List<PersonSummary> =
        queryDao.loadVisiblePeopleCached(engineId)

    fun loadHiddenPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        queryDao.loadHiddenPeople(engineId)

    fun loadAllPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<PersonSummary> =
        queryDao.loadAllPeople(engineId)

    fun getCachedFacesForPerson(personId: String): List<StoredFace>? =
        cache.getCachedFacesForPerson(personId)

    fun preloadAllPeopleFaces(engineId: String = YoloFaceConstants.ENGINE_ID) =
        queryDao.preloadAllPeopleFaces(engineId)

    fun facesForPerson(personId: String): List<StoredFace> =
        queryDao.facesForPerson(personId)

    fun mediaUrisForPerson(personId: String): Set<String> =
        queryDao.mediaUrisForPerson(personId)

    fun facesForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<DetectedMediaFace> =
        queryDao.facesForMedia(mediaUri, engineId)

    fun getFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): StoredFace? =
        queryDao.getFace(mediaUri, faceIndex, engineId)

    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): List<String> =
        queryDao.namedPeopleForMedia(mediaUri, engineId)

    fun personMediaIndex(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        allowedUris: Collection<String>? = null
    ): Map<String, PersonMediaIndex> =
        queryDao.personMediaIndex(engineId, allowedUris)

    fun getMediaUrisWithFaces(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> =
        queryDao.getMediaUrisWithFaces(engineId)

    fun getFaceCountsByMediaUri(engineId: String = YoloFaceConstants.ENGINE_ID): Map<String, Int> =
        queryDao.getFaceCountsByMediaUri(engineId)

    fun getIndexedMediaUris(engineId: String = YoloFaceConstants.ENGINE_ID): Set<String> =
        ingestionDao.getIndexedMediaUris(engineId)

    fun getMediaIndexedInfo(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): MediaIndexedInfo? =
        ingestionDao.getMediaIndexedInfo(mediaUri, engineId)

    fun getEngineIndexingSnapshot(
        scopedUris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): EngineIndexingSnapshot =
        ingestionDao.getEngineIndexingSnapshot(scopedUris, engineId)

    fun mediaWithFacesCount(
        uris: Collection<String>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ): Int =
        ingestionDao.mediaWithFacesCount(uris, engineId)

    fun indexedFaceCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        ingestionDao.indexedFaceCount(engineId)

    fun faceEmbeddingCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int =
        ingestionDao.faceEmbeddingCount(engineId, modelVersion)

    fun unassignedFaceCount(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION
    ): Int =
        ingestionDao.unassignedFaceCount(engineId, modelVersion)

    fun personCount(engineId: String = YoloFaceConstants.ENGINE_ID): Int =
        ingestionDao.personCount(engineId)

    fun summaries(engineId: String = YoloFaceConstants.ENGINE_ID): List<FaceClusterSummary> =
        ingestionDao.summaries(engineId)

    fun isGroupingRequired(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): Boolean =
        ingestionDao.isGroupingRequired(engineId, modelVersion, strategyVersion)

    fun groupingFailure(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ): String? =
        ingestionDao.groupingFailure(engineId, modelVersion, strategyVersion)

    fun markGroupingPending(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION
    ) =
        ingestionDao.markGroupingPending(engineId, modelVersion, strategyVersion)

    fun markGroupingCompleted(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        @Suppress("UNUSED_PARAMETER") peopleCount: Int = 0,
        @Suppress("UNUSED_PARAMETER") faceCount: Int = 0
    ) =
        ingestionDao.markGroupingCompleted(engineId, modelVersion, strategyVersion, peopleCount, faceCount)

    fun markGroupingFailed(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        @Suppress("UNUSED_PARAMETER") modelVersion: String = YoloFaceConstants.MODEL_VERSION,
        @Suppress("UNUSED_PARAMETER") strategyVersion: String = FaceClustering.STRATEGY_VERSION,
        error: String
    ) =
        ingestionDao.markGroupingFailed(engineId, modelVersion, strategyVersion, error)

    fun ensurePersonCovers(engineId: String = YoloFaceConstants.ENGINE_ID) =
        queryDao.ensurePersonCovers(engineId)

    fun getCachedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<MergeSuggestion>? =
        suggestionsEngine.getCachedMergeSuggestions(engineId)

    fun findMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultMergeMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
    ): List<MergeSuggestion> =
        suggestionsEngine.findMergeSuggestions(engineId, maxDistance, limit)

    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) =
        suggestionsEngine.dismissMergeSuggestion(personAId, personBId, engineId)

    fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonReviewSuggestion>? =
        suggestionsEngine.getCachedReviewSuggestionsForPerson(personId, engineId)

    fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultReviewMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
    ): List<PersonReviewSuggestion> =
        suggestionsEngine.findReviewSuggestionsForPerson(personId, engineId, maxDistance, limit)

    fun confirmReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) =
        suggestionsEngine.confirmReviewSuggestion(personId, mediaUri, faceIndex, engineId)

    fun dismissReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) =
        suggestionsEngine.dismissReviewSuggestion(personId, mediaUri, faceIndex, engineId)

    fun latestCorrectionId(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Long? =
        correctionsDao.latestCorrectionId(engineId)

    fun getRecentCorrections(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        limit: Int = 200
    ): List<CorrectionEntry> =
        correctionsDao.getRecentCorrections(engineId, limit)

    fun undoLastCorrection(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): String? =
        correctionsDao.undoLastCorrection(engineId)

    fun undoCorrection(
        correctionId: Long,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): String? =
        correctionsDao.undoCorrection(correctionId, engineId)

    fun setPersonAsMe(personId: String, isMe: Boolean) =
        socialGraphDao.setPersonAsMe(personId, isMe)

    fun getMePerson(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): PersonSummary? =
        socialGraphDao.getMePerson(engineId)

    fun upsertPersonRelation(
        fromPersonId: String,
        toPersonId: String,
        relationType: String,
        label: String = PersonRelationType.fromKey(relationType).defaultLabel,
        createInverse: Boolean = true
    ) =
        socialGraphDao.upsertPersonRelation(fromPersonId, toPersonId, relationType, label, createInverse)

    fun deletePersonRelation(relationId: Long) =
        socialGraphDao.deletePersonRelation(relationId)

    fun relationsForPerson(personId: String): List<PersonRelation> =
        socialGraphDao.relationsForPerson(personId)

    fun addPersonFact(personId: String, key: String, value: String) =
        socialGraphDao.addPersonFact(personId, key, value)

    fun deletePersonFact(factId: Long) =
        socialGraphDao.deletePersonFact(factId)

    fun factsForPerson(personId: String): List<PersonFact> =
        socialGraphDao.factsForPerson(personId)

    fun findPeopleByRelationQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonSummary> =
        socialGraphDao.findPeopleByRelationQuery(query, engineId)

    fun findPeopleByFactOrAlias(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonSummary> =
        socialGraphDao.findPeopleByFactOrAlias(query, engineId)

    fun coAppearancesForPerson(personId: String, limit: Int = 100): List<CoAppearanceSummary> =
        socialGraphDao.coAppearancesForPerson(personId, limit)

    fun sharedMediaUris(personAId: String, personBId: String): Set<String> =
        socialGraphDao.sharedMediaUris(personAId, personBId)

    fun splitSoloAndGroupMediaUris(personId: String): Pair<Set<String>, Set<String>> =
        socialGraphDao.splitSoloAndGroupMediaUris(personId)

    fun mediaUrisByFaceCount(personId: String, soloOnly: Boolean): Set<String> =
        socialGraphDao.mediaUrisByFaceCount(personId, soloOnly)

    fun exactSharedMediaUris(
        personIds: Collection<String>,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Set<String> =
        socialGraphDao.exactSharedMediaUris(personIds, engineId)

    fun resolveNaturalLanguagePeopleQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        eligibleMediaUris: Collection<String>? = null
    ): Set<String> =
        socialGraphDao.resolveNaturalLanguagePeopleQuery(query, engineId, eligibleMediaUris)

    fun setPersonIsPet(personId: String, isPet: Boolean) =
        petDao.setPersonIsPet(personId, isPet)

    fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        maxDistance: Float = PetRecognitionEngine.DEFAULT_PET_CLUSTER_DISTANCE
    ): String? =
        petDao.addOrClusterPetDetection(detection, engineId, maxDistance)

    fun findCommonIndexedMediaUri(engineA: String, engineB: String): String? =
        socialGraphDao.findCommonIndexedMediaUri(engineA, engineB)

    fun compareEnginesOnMedia(
        mediaUri: String,
        @Suppress("UNUSED_PARAMETER") context: Context? = null,
        engineA: String = com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = YoloFaceConstants.ENGINE_ID
    ): EngineComparisonResult =
        socialGraphDao.compareEnginesOnMedia(mediaUri, context, engineA, engineB)

    companion object {
        const val DB_NAME = "face_index.db"
        const val DATABASE_NAME = DB_NAME
        private const val DB_VERSION = 8

        @Volatile private var instance: FaceClusterStore? = null

        fun getInstance(context: Context): FaceClusterStore {
            return instance ?: synchronized(this) {
                instance ?: FaceClusterStore(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }

        internal fun encodeFloatArray(arr: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in arr) buf.putFloat(v)
            return buf.array()
        }

        internal fun decodeFloatArray(bytes: ByteArray?): FloatArray {
            if (bytes == null || bytes.size < 4) return FloatArray(0)
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bytes.size / 4) { buf.float }
        }

        fun normalize(vec: FloatArray): FloatArray {
            if (vec.isEmpty()) return FloatArray(0)
            var sumSq = 0.0
            for (v in vec) {
                if (!v.isFinite()) return FloatArray(vec.size)
                sumSq += v.toDouble() * v.toDouble()
            }
            val norm = kotlin.math.sqrt(sumSq)
            if (norm <= 1e-12) return FloatArray(vec.size)
            return FloatArray(vec.size) { i -> (vec[i] / norm).toFloat() }
        }

        fun cosineDistance(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return 1f
            var dot = 0.0
            for (i in a.indices) dot += a[i].toDouble() * b[i].toDouble()
            return (1.0 - dot.coerceIn(-1.0, 1.0)).toFloat()
        }
    }
}
