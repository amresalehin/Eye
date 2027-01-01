package com.amresalehin.emre.people.data

import android.content.Context
import com.amresalehin.emre.people.engine.YoloFaceConstants

/** Clustering, person rename/hide/pin/cover, merge/split, and manual face tagging contract. */
interface FaceClusterMutationContract : FaceClusterStoreContext {
    fun renamePerson(personId: String, newName: String)
    fun setPersonHidden(personId: String, hidden: Boolean)
    fun setPersonPinned(personId: String, pinned: Boolean)
    fun setPeopleHiddenBatch(personIds: Collection<String>, hidden: Boolean)
    fun setPeoplePinnedBatch(personIds: Collection<String>, pinned: Boolean)
    fun setPersonCoverFace(personId: String, mediaUri: String, faceIndex: Int)
    fun mergePeople(sourcePersonId: String, targetPersonId: String)
    fun mergePeopleBatch(sourcePersonIds: List<String>, targetPersonId: String)
    fun mergePeoplePairsBatch(pairs: List<Pair<String, String>>)
    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    )
    fun createPersonWithName(name: String, engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)) : String
    fun ensurePersonForFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : String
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
    ) : String
    fun dismissFaces(
        faces: List<Pair<String, Int>>,
        engineId: String = YoloFaceConstants.ENGINE_ID
    )
    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = YoloFaceConstants.ENGINE_ID
    )
    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) : String
}

internal class FaceClusterMutationAdapter(
    override val appContext: Context,
    private val mutationDao: FacePersonMutationDao
) : FaceClusterMutationContract {
    override fun renamePerson(personId: String, newName: String) = mutationDao.renamePerson(personId, newName)
    override fun setPersonHidden(personId: String, hidden: Boolean) = mutationDao.setPersonHidden(personId, hidden)
    override fun setPersonPinned(personId: String, pinned: Boolean) = mutationDao.setPersonPinned(personId, pinned)
    override fun setPeopleHiddenBatch(personIds: Collection<String>, hidden: Boolean) = mutationDao.setPeopleHiddenBatch(personIds, hidden)
    override fun setPeoplePinnedBatch(personIds: Collection<String>, pinned: Boolean) = mutationDao.setPeoplePinnedBatch(personIds, pinned)
    override fun setPersonCoverFace(personId: String, mediaUri: String, faceIndex: Int) = mutationDao.setPersonCoverFace(personId, mediaUri, faceIndex)
    override fun mergePeople(sourcePersonId: String, targetPersonId: String) = mutationDao.mergePeople(sourcePersonId, targetPersonId)
    override fun mergePeopleBatch(sourcePersonIds: List<String>, targetPersonId: String) = mutationDao.mergePeopleBatch(sourcePersonIds, targetPersonId)
    override fun mergePeoplePairsBatch(pairs: List<Pair<String, String>>) = mutationDao.mergePeoplePairsBatch(pairs)
    override fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String) = mutationDao.removeFaceFromPerson(mediaUri, faceIndex, engineId)
    override fun createPersonWithName(name: String, engineId: String) : String = mutationDao.createPersonWithName(name, engineId)
    override fun ensurePersonForFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String) : String = mutationDao.ensurePersonForFace(mediaUri, faceIndex, engineId)
    override fun addManualFaceTag(
        mediaUri: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        targetPersonId: String?,
        newPersonName: String?,
        rawEmbedding: FloatArray?,
        engineId: String) : String = mutationDao.addManualFaceTag(mediaUri, left, top, right, bottom, targetPersonId, newPersonName, rawEmbedding, engineId)
    override fun dismissFaces(
        faces: List<Pair<String, Int>>,
        engineId: String) = mutationDao.dismissFaces(faces, engineId)
    override fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String) = mutationDao.assignFacesToPerson(faces, targetPersonId, engineId)
    override fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String,
        engineId: String) : String = mutationDao.splitFacesIntoNewPerson(faces, newPersonName, engineId)
}
