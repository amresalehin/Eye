package com.amresalehin.emre.people.data

import android.content.Context
import com.amresalehin.emre.people.engine.YoloFaceConstants

/** Shared application context contract for default active-engine resolution. */
interface FaceClusterStoreContext {
    val appContext: Context
}

/** Cached and live people, face, and media lookup contract. */
interface FaceClusterPeopleQueryContract : FaceClusterStoreContext {
    fun loadAllPeopleCached(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)) : List<PersonSummary>
    fun prewarmActivePeopleCache(context: Context)
    fun getCachedVisiblePeople(engineId: String = YoloFaceConstants.ENGINE_ID) : List<PersonSummary>?
    fun isVisiblePeopleCacheFresh(engineId: String = YoloFaceConstants.ENGINE_ID) : Boolean
    fun loadVisiblePeopleCached(engineId: String = YoloFaceConstants.ENGINE_ID) : List<PersonSummary>
    fun loadHiddenPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)) : List<PersonSummary>
    fun loadAllPeople(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)) : List<PersonSummary>
    fun getCachedFacesForPerson(personId: String) : List<StoredFace>?
    fun facesForPerson(personId: String) : List<StoredFace>
    fun prewarmFacesForPeople(personIds: List<String>)
    fun getCachedFacesForMedia(mediaUri: String, engineId: String = YoloFaceConstants.ENGINE_ID): List<DetectedMediaFace>?
    fun mediaUrisForPerson(personId: String) : Set<String>
    fun facesForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : List<DetectedMediaFace>
    fun getFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : StoredFace?
    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : List<String>
    fun personMediaIndex(
        engineId: String = YoloFaceConstants.ENGINE_ID,
        allowedUris: Collection<String>? = null
    ) : Map<String, PersonMediaIndex>
    fun getMediaUrisWithFaces(engineId: String = YoloFaceConstants.ENGINE_ID) : Set<String>
    fun getFaceCountsByMediaUri(engineId: String = YoloFaceConstants.ENGINE_ID) : Map<String, Int>
    fun ensurePersonCovers(engineId: String = YoloFaceConstants.ENGINE_ID)
}

internal class FaceClusterPeopleQueryAdapter(
    override val appContext: Context,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao
) : FaceClusterPeopleQueryContract {
    override fun loadAllPeopleCached(engineId: String) : List<PersonSummary> = queryDao.loadAllPeopleCached(engineId)
    override fun prewarmActivePeopleCache(context: Context) = queryDao.prewarmActivePeopleCache(context)
    override fun getCachedVisiblePeople(engineId: String) : List<PersonSummary>? = cache.getCachedVisiblePeople(engineId)
    override fun isVisiblePeopleCacheFresh(engineId: String) : Boolean = cache.isVisiblePeopleCacheFresh(engineId)
    override fun loadVisiblePeopleCached(engineId: String) : List<PersonSummary> = queryDao.loadVisiblePeopleCached(engineId)
    override fun loadHiddenPeople(engineId: String) : List<PersonSummary> = queryDao.loadHiddenPeople(engineId)
    override fun loadAllPeople(engineId: String) : List<PersonSummary> = queryDao.loadAllPeople(engineId)
    override fun getCachedFacesForPerson(personId: String) : List<StoredFace>? = cache.getCachedFacesForPerson(personId)
    override fun facesForPerson(personId: String) : List<StoredFace> = queryDao.facesForPerson(personId)
    override fun prewarmFacesForPeople(personIds: List<String>) = queryDao.prewarmFacesForPeople(personIds)
    override fun getCachedFacesForMedia(mediaUri: String, engineId: String): List<DetectedMediaFace>? = queryDao.getCachedFacesForMedia(mediaUri, engineId)
    override fun mediaUrisForPerson(personId: String) : Set<String> = queryDao.mediaUrisForPerson(personId)
    override fun facesForMedia(
        mediaUri: String,
        engineId: String) : List<DetectedMediaFace> = queryDao.facesForMedia(mediaUri, engineId)
    override fun getFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String) : StoredFace? = queryDao.getFace(mediaUri, faceIndex, engineId)
    override fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String) : List<String> = queryDao.namedPeopleForMedia(mediaUri, engineId)
    override fun personMediaIndex(
        engineId: String,
        allowedUris: Collection<String>?) : Map<String, PersonMediaIndex> = queryDao.personMediaIndex(engineId, allowedUris)
    override fun getMediaUrisWithFaces(engineId: String) : Set<String> = queryDao.getMediaUrisWithFaces(engineId)
    override fun getFaceCountsByMediaUri(engineId: String) : Map<String, Int> = queryDao.getFaceCountsByMediaUri(engineId)
    override fun ensurePersonCovers(engineId: String) = queryDao.ensurePersonCovers(engineId)
}
