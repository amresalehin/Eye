package com.amresalehin.emregallery.face

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.RectF

/**
 * Facade over the SQLite face index database (`face_index.db`).
 *
 * Manages SQLiteOpenHelper lifecycle and shared in-memory caching while delegating
 * domain operations to focused collaborator stores:
 * - [FaceStoreCache]: versioned in-memory caches
 * - [FaceStoreDbHelpers]: shared centroid, cover, feedback, and reconciliation helpers
 * - [FaceIndexingStatusStore]: per-engine indexing status and counts
 * - [FaceIngestionStore]: face ingestion, incremental clustering, and quality metrics
 * - [FaceIdentityStore]: people renaming, merging, splitting, assignment, and profile flags
 * - [FaceManualEditStore]: face dismissal, manual tagging, and bounding-box editing
 * - [FaceQueryStore]: cached summaries, media indices, unknown faces, and named prototypes
 * - [FaceMaintenanceAndComparisonStore]: pruning, deletion, cross-engine comparison, review queue
 * - [FaceReclusteringStore]: safe non-destructive reclustering and duplicate person suggestions
 * - [FacePrivacyStore]: per-person recognition, memories, and search privacy controls
 * - [FacePetAndVideoStore]: pet recognition, video face tracks, and contextual intelligence
 * - [FaceCorrectionHistoryStore]: persistent undoable correction history across app restarts
 */
class FaceClusterStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    internal val appContext: Context = context.applicationContext

    internal val cache = FaceStoreCache()
    internal val dbHelpers = FaceStoreDbHelpers(this)
    internal val indexingStatusStore = FaceIndexingStatusStore(this)
    internal val ingestionStore = FaceIngestionStore(this)
    internal val identityStore = FaceIdentityStore(this)
    internal val manualEditStore = FaceManualEditStore(this)
    internal val queryStore = FaceQueryStore(this)
    internal val maintenanceStore = FaceMaintenanceAndComparisonStore(this)
    internal val reclusteringStore = FaceReclusteringStore(this)
    internal val privacyStore = FacePrivacyStore(this)
    internal val petAndVideoStore = FacePetAndVideoStore(this)
    internal val correctionHistoryStore = FaceCorrectionHistoryStore(this)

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

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 15000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
            db.execSQL("PRAGMA temp_store = MEMORY")
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        FaceDbSchema.ensureIndexes(db)
    }

    override fun onCreate(db: SQLiteDatabase) {
        FaceDbSchema.createAll(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        FaceDbSchema.upgrade(db, oldVersion, newVersion)
    }

    fun clearPeopleMemoryCache() =
        cache.clearPeopleMemoryCache()

    fun getCachedVisiblePeople(engineId: String): List<PersonSummary>? =
        cache.getCachedVisiblePeople(engineId)

    fun isVisiblePeopleCacheFresh(engineId: String): Boolean =
        cache.isVisiblePeopleCacheFresh(engineId)

    fun loadVisiblePeopleCached(engineId: String): List<PersonSummary> =
        queryStore.loadVisiblePeopleCached(engineId)

    fun loadAllPeopleCached(engineId: String): List<PersonSummary> =
        queryStore.loadAllPeopleCached(engineId)

    fun getCachedPeopleScreenSnapshot(engineId: String): CachedPeopleScreenSnapshot? =
        cache.getCachedPeopleScreenSnapshot(engineId)

    fun isPeopleScreenSnapshotFresh(engineId: String, mediaSignature: Int): Boolean =
        cache.isPeopleScreenSnapshotFresh(engineId, mediaSignature)

    fun loadPeopleScreenSnapshotCached(
        engineId: String,
        availableUris: Collection<String>,
        mediaSignature: Int
    ): CachedPeopleScreenSnapshot =
        queryStore.loadPeopleScreenSnapshotCached(engineId, availableUris, mediaSignature)

    fun prewarmActivePeopleCache(context: Context) =
        queryStore.prewarmActivePeopleCache(context)

    fun getFaceBounds(mediaUri: String, faceIndex: Int, engineId: String = BuffaloLFaceEngine.ENGINE_ID): RectF? =
        indexingStatusStore.getFaceBounds(mediaUri, faceIndex, engineId)

    fun getEngineIndexingSnapshot(
        mediaUris: List<String>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): EngineIndexingSnapshot =
        indexingStatusStore.getEngineIndexingSnapshot(mediaUris, engineId)

    fun indexedMediaUriSet(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> =
        indexingStatusStore.indexedMediaUriSet(engineId)

    fun isMediaIndexed(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Boolean =
        indexingStatusStore.isMediaIndexed(uri, engineId)

    fun getMediaIndexedInfo(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): MediaIndexedInfo? =
        indexingStatusStore.getMediaIndexedInfo(uri, engineId)

    fun clearMediaFaces(mediaUri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID) =
        indexingStatusStore.clearMediaFaces(mediaUri, engineId)

    fun getFailedMedia(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<Pair<String, String?>> =
        indexingStatusStore.getFailedMedia(engineId)

    fun getFailedMedia(
        mediaUris: List<String>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<Pair<String, String?>> =
        indexingStatusStore.getFailedMedia(mediaUris, engineId)

    fun markMediaFailed(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID, errorMessage: String? = null) =
        indexingStatusStore.markMediaFailed(uri, engineId, errorMessage)

    fun markMediaIndexed(
        uri: String,
        detectedFaces: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        captureTimeMillis: Long = 0L,
        latitude: Double? = null,
        longitude: Double? = null,
        isVideo: Boolean = false
    ) =
        indexingStatusStore.markMediaIndexed(uri, detectedFaces, engineId, captureTimeMillis, latitude, longitude, isVideo)

    fun indexedMediaCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.indexedMediaCount(engineId)

    fun indexedMediaCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.indexedMediaCount(mediaUris, engineId)

    fun mediaWithFacesCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.mediaWithFacesCount(engineId)

    fun mediaWithFacesCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.mediaWithFacesCount(mediaUris, engineId)

    fun indexedFaceCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.indexedFaceCount(engineId)

    fun getMediaUrisWithFaces(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> =
        indexingStatusStore.getMediaUrisWithFaces(engineId)

    fun getFaceCountsByMediaUri(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Map<String, Int> =
        indexingStatusStore.getFaceCountsByMediaUri(engineId)

    fun failedMediaCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.failedMediaCount(engineId)

    fun failedMediaCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.failedMediaCount(mediaUris, engineId)

    fun clusterCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.clusterCount(engineId)

    fun personCount(includeHidden: Boolean = false, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        indexingStatusStore.personCount(includeHidden, engineId)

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
    ): String =
        ingestionStore.addFace(mediaUri, faceIndex, rawEmbedding, maxDistance, bounds, confidence, quality, provenance, qualityMetrics, mediaContext, replaceExisting)

    fun addRawFaceObservation(
        mediaUri: String,
        faceIndex: Int,
        rawEmbedding: FloatArray,
        bounds: RectF? = null,
        confidence: Float = 1.0f,
        quality: Float = 1.0f,
        provenance: EmbeddingProvenance = EnteFaceConstants.PROVENANCE,
        qualityMetrics: FaceQualityMetrics? = null
    ) =
        ingestionStore.addRawFaceObservation(mediaUri, faceIndex, rawEmbedding, bounds, confidence, quality, provenance, qualityMetrics)

    fun saveFaceMetrics(
        mediaUri: String,
        faceIndex: Int,
        engineId: String,
        metrics: FaceQualityMetrics
    ) =
        ingestionStore.saveFaceMetrics(mediaUri, faceIndex, engineId, metrics)

    fun getFaceMetrics(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): FaceQualityMetrics? =
        ingestionStore.getFaceMetrics(mediaUri, faceIndex, engineId)

    fun renamePerson(personId: String, name: String) =
        identityStore.renamePerson(personId, name)

    fun renameCluster(clusterId: String, name: String) =
        identityStore.renameCluster(clusterId, name)

    fun mergePeople(sourcePersonId: String, targetPersonId: String): Boolean =
        identityStore.mergePeople(sourcePersonId, targetPersonId)

    fun splitCluster(clusterId: String, newPersonName: String = ""): String =
        identityStore.splitCluster(clusterId, newPersonName)

    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean =
        identityStore.removeFaceFromPerson(mediaUri, faceIndex, engineId)

    fun mergeMultiplePeople(
        sourcePersonIds: Collection<String>,
        targetPersonId: String
    ): Int =
        identityStore.mergeMultiplePeople(sourcePersonIds, targetPersonId)

    fun assignFaceToPerson(
        mediaUri: String,
        faceIndex: Int,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean =
        identityStore.assignFaceToPerson(mediaUri, faceIndex, targetPersonId, engineId)

    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int =
        identityStore.assignFacesToPerson(faces, targetPersonId, engineId)

    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): String? =
        identityStore.splitFacesIntoNewPerson(faces, newPersonName, engineId)

    fun removeFacesFromPerson(
        faces: List<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int =
        identityStore.removeFacesFromPerson(faces, engineId)

    fun clustersForPerson(
        personId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<FaceClusterSummary> =
        identityStore.clustersForPerson(personId, engineId)

    fun countUnknownFaces(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        availableUris: Set<String>? = null
    ): Int =
        queryStore.countUnknownFaces(engineId, availableUris)

    fun getUnknownFaces(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        availableUris: Set<String>? = null,
        includeEmbeddings: Boolean = true
    ): List<StoredFace> =
        queryStore.getUnknownFaces(engineId, availableUris, includeEmbeddings)

    fun getFaceEmbeddings(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Map<Pair<String, Int>, FloatArray> =
        queryStore.getFaceEmbeddings(faces, engineId)

    fun setPersonHidden(personId: String, isHidden: Boolean) =
        identityStore.setPersonHidden(personId, isHidden)

    fun setPersonCover(personId: String, mediaUri: String) =
        identityStore.setPersonCover(personId, mediaUri)

    fun unassignedFaceCount(engineId: String, modelVersion: String): Int =
        identityStore.unassignedFaceCount(engineId, modelVersion)

    fun faceEmbeddingCount(engineId: String, modelVersion: String): Int =
        identityStore.faceEmbeddingCount(engineId, modelVersion)

    fun isGroupingRequired(engineId: String, modelVersion: String, strategyVersion: Int): Boolean =
        identityStore.isGroupingRequired(engineId, modelVersion, strategyVersion)

    fun groupingFailure(engineId: String, modelVersion: String, strategyVersion: Int): String? =
        identityStore.groupingFailure(engineId, modelVersion, strategyVersion)

    fun markGroupingPending(engineId: String, modelVersion: String, strategyVersion: Int,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) =
        identityStore.markGroupingPending(engineId, modelVersion, strategyVersion, faceCount)

    fun markGroupingCompleted(engineId: String, modelVersion: String, strategyVersion: Int, groupedPeople: Int,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) =
        identityStore.markGroupingCompleted(engineId, modelVersion, strategyVersion, groupedPeople, faceCount)

    fun markGroupingFailed(engineId: String, modelVersion: String, strategyVersion: Int, errorMessage: String,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) =
        identityStore.markGroupingFailed(engineId, modelVersion, strategyVersion, errorMessage, faceCount)

    internal fun pruneEmptyAutoPeople(db: SQLiteDatabase, engineId: String): Int =
        dbHelpers.pruneEmptyAutoPeople(db, engineId)

    fun ensurePersonCovers(engineId: String) =
        dbHelpers.ensurePersonCovers(engineId)

    fun personSummaries(
        includeHidden: Boolean = false,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<PersonSummary> =
        queryStore.personSummaries(includeHidden, engineId)

    fun summaries(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<FaceClusterSummary> =
        queryStore.summaries(engineId)

    fun personMediaIndex(engineId: String, mediaUris: Collection<String>): Map<String, PersonMediaIndex> =
        queryStore.personMediaIndex(engineId, mediaUris)

    fun facesForCluster(
        clusterOrPersonId: String,
        engineId: String? = null,
        includeEmbeddings: Boolean = true
    ): List<StoredFace> =
        queryStore.facesForCluster(clusterOrPersonId, engineId, includeEmbeddings)

    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<String> =
        queryStore.namedPeopleForMedia(mediaUri, engineId)

    fun facesForMedia(mediaUri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<DetectedMediaFace> =
        queryStore.facesForMedia(mediaUri, engineId)

    fun findCommonIndexedMediaUri(
        engineA: String = BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = EnteFaceConstants.ENGINE_ID
    ): String? =
        maintenanceStore.findCommonIndexedMediaUri(engineA, engineB)

    fun pruneStaleFacesForMedia(mediaUri: String, engineId: String, currentFaceCount: Int) =
        maintenanceStore.pruneStaleFacesForMedia(mediaUri, engineId, currentFaceCount)

    fun pruneStaleFacesForMedia(mediaUri: String, engineId: String, keptIndices: Collection<Int>) =
        maintenanceStore.pruneStaleFacesForMedia(mediaUri, engineId, keptIndices)

    fun deleteMediaCompletely(mediaUris: Collection<String>) =
        maintenanceStore.deleteMediaCompletely(mediaUris)

    fun compareEnginesOnMedia(
        mediaUri: String,
        engineA: String = BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = EnteFaceConstants.ENGINE_ID,
        iouThreshold: Float = 0.40f,
        context: Context? = null
    ): EngineComparisonResult =
        maintenanceStore.compareEnginesOnMedia(mediaUri, engineA, engineB, iouThreshold, context)

    fun getPendingSuggestions(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<ReviewSuggestion> =
        maintenanceStore.getPendingSuggestions(engineId)

    fun acceptSuggestion(suggestionId: String): Boolean =
        maintenanceStore.acceptSuggestion(suggestionId)

    fun acceptSuggestions(suggestionIds: Collection<String>): Int =
        maintenanceStore.acceptSuggestions(suggestionIds)

    fun rejectSuggestion(suggestionId: String): Boolean =
        maintenanceStore.rejectSuggestion(suggestionId)

    fun rejectSuggestions(suggestionIds: Collection<String>): Int =
        maintenanceStore.rejectSuggestions(suggestionIds)

    fun rejectUnknownFaceIdentityMatch(
        faces: Collection<Pair<String, Int>>,
        personId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int =
        maintenanceStore.rejectUnknownFaceIdentityMatch(faces, personId, engineId)

    fun getRejectedUnknownFaceIdentityMatches(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Map<Pair<String, Int>, Set<String>> =
        maintenanceStore.getRejectedUnknownFaceIdentityMatches(faces, engineId)

    fun reclusterAllSafely(
        maxDistance: Float = 0.60f,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        modelVersion: String = BuffaloLFaceEngine.MODEL_VERSION
    ): Int =
        reclusteringStore.reclusterAllSafely(maxDistance, engineId, modelVersion)

    fun reclusterAll(maxDistance: Float = 0.60f): Int =
        reclusteringStore.reclusterAll(maxDistance)

    fun resetClustersOnly(engineId: String = BuffaloLFaceEngine.ENGINE_ID) =
        reclusteringStore.resetClustersOnly(engineId)

    fun clearAllFaceData() =
        reclusteringStore.clearAllFaceData()

    fun getPersonName(personId: String): String =
        dbHelpers.getPersonName(personId)

    fun ensurePersonForFace(mediaUri: String, faceIndex: Int, engineId: String): String =
        manualEditStore.ensurePersonForFace(mediaUri, faceIndex, engineId)

    fun dismissFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean =
        manualEditStore.dismissFace(mediaUri, faceIndex, engineId)

    fun dismissFaces(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int =
        manualEditStore.dismissFaces(faces, engineId)

    fun dismissFacesWithSnapshot(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<StoredFace> =
        manualEditStore.dismissFacesWithSnapshot(faces, engineId)

    fun dismissFacesWithHistoryId(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Pair<List<StoredFace>, String?> =
        manualEditStore.dismissFacesWithHistoryId(faces, engineId)

    fun restoreDismissedFaces(
        faces: List<StoredFace>,
        engineId: String? = null,
        removedPeople: List<RestorablePersonRecord> = emptyList()
    ): Int =
        manualEditStore.restoreDismissedFaces(faces, engineId, removedPeople)

    fun isFaceBoxDismissed(
        mediaUri: String,
        bounds: RectF?,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        iouThreshold: Float = 0.45f
    ): Boolean =
        manualEditStore.isFaceBoxDismissed(mediaUri, bounds, engineId, iouThreshold)

    fun updateFaceBoundingBox(
        mediaUri: String,
        faceIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        newEmbedding: FloatArray? = null
    ): Boolean =
        manualEditStore.updateFaceBoundingBox(mediaUri, faceIndex, left, top, right, bottom, engineId, newEmbedding)

    fun addManualFaceTag(
        mediaUri: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        targetPersonId: String? = null,
        newPersonName: String = "",
        rawEmbedding: FloatArray? = null,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Pair<Int, String> =
        manualEditStore.addManualFaceTag(mediaUri, left, top, right, bottom, targetPersonId, newPersonName, rawEmbedding, engineId)

    fun setPersonPinned(personId: String, pinned: Boolean) =
        identityStore.setPersonPinned(personId, pinned)

    fun setPersonIsMe(personId: String, isMe: Boolean, engineId: String = BuffaloLFaceEngine.ENGINE_ID) =
        identityStore.setPersonIsMe(personId, isMe, engineId)

    fun setPersonIsPet(personId: String, isPet: Boolean) =
        identityStore.setPersonIsPet(personId, isPet)

    fun setPersonShowLess(personId: String, showLess: Boolean) =
        identityStore.setPersonShowLess(personId, showLess)

    fun updatePersonProfile(
        personId: String,
        name: String? = null,
        relationship: String = "",
        aliases: String = "",
        birthday: String = ""
    ) =
        identityStore.updatePersonProfile(personId, name, relationship, aliases, birthday)

    fun setPersonCoverFace(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) =
        identityStore.setPersonCoverFace(personId, mediaUri, faceIndex, engineId)

    fun clearPersonCover(personId: String) =
        identityStore.clearPersonCover(personId)

    fun mergePeopleWithUndoSnapshot(
        sourcePersonIds: List<String>,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): MergeUndoSnapshot? =
        identityStore.mergePeopleWithUndoSnapshot(sourcePersonIds, targetPersonId, engineId)

    fun undoMerge(snapshot: MergeUndoSnapshot): Boolean =
        identityStore.undoMerge(snapshot)

    fun findDuplicatePersonSuggestions(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxCosineDistance: Float = 0.36f,
        limit: Int = 10
    ): List<DuplicatePersonSuggestion> =
        reclusteringStore.findDuplicatePersonSuggestions(engineId, maxCosineDistance, limit)

    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) =
        reclusteringStore.dismissMergeSuggestion(personAId, personBId, engineId)

    fun getNamedPersonCentroids(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<NamedPersonPrototype> =
        queryStore.getNamedPersonCentroids(engineId)

    fun setPersonPrivacy(
        personId: String,
        allowRecognition: Boolean,
        allowMemories: Boolean,
        allowSearch: Boolean,
        recordHistory: Boolean = true
    ) =
        privacyStore.setPersonPrivacy(personId, allowRecognition, allowMemories, allowSearch, recordHistory)

    fun setPersonAllowRecognition(personId: String, allow: Boolean) =
        privacyStore.setPersonAllowRecognition(personId, allow)

    fun setPersonAllowMemories(personId: String, allow: Boolean) =
        privacyStore.setPersonAllowMemories(personId, allow)

    fun setPersonAllowSearch(personId: String, allow: Boolean) =
        privacyStore.setPersonAllowSearch(personId, allow)

    fun getPersonPrivacy(personId: String): PersonPrivacySettings =
        privacyStore.getPersonPrivacy(personId)

    fun getRecognitionDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> =
        privacyStore.getRecognitionDisabledPersonIds(engineId)

    fun getMemoriesDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> =
        privacyStore.getMemoriesDisabledPersonIds(engineId)

    fun getMemoriesDisabledPersonNames(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> =
        privacyStore.getMemoriesDisabledPersonNames(engineId)

    fun getSearchDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> =
        privacyStore.getSearchDisabledPersonIds(engineId)

    fun getMemoryExcludedMediaUris(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> =
        privacyStore.getMemoryExcludedMediaUris(engineId)

    fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxDistance: Float = PetRecognitionEngine.DEFAULT_PET_CLUSTER_DISTANCE
    ): String? =
        petAndVideoStore.addOrClusterPetDetection(detection, engineId, maxDistance)

    fun getPetDetectionsForPerson(
        personId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<PetDetection> =
        petAndVideoStore.getPetDetectionsForPerson(personId, engineId)

    fun getPetDetectionsForMedia(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<PetDetection> =
        petAndVideoStore.getPetDetectionsForMedia(mediaUri, engineId)

    fun saveVideoFaceTracks(
        mediaUri: String,
        engineId: String,
        tracks: List<VideoFaceTrack>
    ) =
        petAndVideoStore.saveVideoFaceTracks(mediaUri, engineId, tracks)

    fun getVideoFaceTracks(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<VideoFaceTrack> =
        petAndVideoStore.getVideoFaceTracks(mediaUri, engineId)

    internal fun loadMediaRecognitionContexts(
        db: SQLiteDatabase,
        engineId: String
    ): Map<String, MediaRecognitionContext> =
        petAndVideoStore.loadMediaRecognitionContexts(db, engineId)

    internal fun loadCandidateClusterContexts(
        db: SQLiteDatabase,
        engineId: String
    ): Map<String, CandidateClusterContext> =
        petAndVideoStore.loadCandidateClusterContexts(db, engineId)

    internal fun recordCorrectionHistory(
        db: SQLiteDatabase,
        engineId: String,
        actionType: CorrectionActionType,
        summary: String,
        payloadJson: String
    ): String =
        correctionHistoryStore.recordCorrectionHistory(db, engineId, actionType, summary, payloadJson)

    fun getCorrectionHistory(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        includeReverted: Boolean = false,
        limit: Int = 50
    ): List<CorrectionHistoryEntry> =
        correctionHistoryStore.getCorrectionHistory(engineId, includeReverted, limit)

    fun getLatestRecoverableCorrection(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): CorrectionHistoryEntry? =
        correctionHistoryStore.getLatestRecoverableCorrection(engineId)

    fun undoCorrectionById(correctionId: String): Boolean =
        correctionHistoryStore.undoCorrectionById(correctionId)

    fun undoLastCorrection(engineId: String = BuffaloLFaceEngine.ENGINE_ID): CorrectionHistoryEntry? =
        correctionHistoryStore.undoLastCorrection(engineId)

    fun clearCorrectionHistory(engineId: String = BuffaloLFaceEngine.ENGINE_ID) =
        correctionHistoryStore.clearCorrectionHistory(engineId)

    fun normalize(values: FloatArray): FloatArray = FaceVectorMath.normalize(values)
    fun cosineDistance(a: FloatArray, b: FloatArray): Float = FaceVectorMath.cosineDistance(a, b)
    fun floatsToBytes(values: FloatArray): ByteArray = FaceVectorMath.floatsToBytes(values)
    fun bytesToFloats(bytes: ByteArray): FloatArray = FaceVectorMath.bytesToFloats(bytes)

    companion object {
        const val DATABASE_NAME = FaceDbSchema.DATABASE_NAME
        const val DATABASE_VERSION = FaceDbSchema.DATABASE_VERSION

        @Volatile
        private var sharedInstance: FaceClusterStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): FaceClusterStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    FaceClusterStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                sharedInstance?.let {
                    runCatching { it.clearPeopleMemoryCache() }
                    runCatching { it.close() }
                }
                sharedInstance = null
                sharedAppContext = null
            }
        }

        fun normalize(values: FloatArray): FloatArray = FaceVectorMath.normalize(values)
        fun cosineDistance(a: FloatArray, b: FloatArray): Float = FaceVectorMath.cosineDistance(a, b)
        fun floatsToBytes(values: FloatArray): ByteArray = FaceVectorMath.floatsToBytes(values)
        fun bytesToFloats(bytes: ByteArray): FloatArray = FaceVectorMath.bytesToFloats(bytes)
    }
}
