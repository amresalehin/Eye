package com.amresalehin.emregallery.people.data

import android.content.Context
import com.amresalehin.emregallery.people.engine.PetDetection
import com.amresalehin.emregallery.people.engine.PetRecognitionEngine
import com.amresalehin.emregallery.people.engine.YoloFaceConstants

/** Me-person, relations, facts, co-appearances, natural-language people queries, and pet clustering contract. */
interface FaceClusterSocialAndPetContract : FaceClusterStoreContext {
    fun setPersonAsMe(personId: String, isMe: Boolean)
    fun getMePerson(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)) : PersonSummary?
    fun upsertPersonRelation(
        fromPersonId: String,
        toPersonId: String,
        relationType: String,
        label: String = PersonRelationType.fromKey(relationType).defaultLabel,
        createInverse: Boolean = true
    )
    fun deletePersonRelation(relationId: Long)
    fun relationsForPerson(personId: String) : List<PersonRelation>
    fun addPersonFact(personId: String, key: String, value: String)
    fun deletePersonFact(factId: Long)
    fun factsForPerson(personId: String) : List<PersonFact>
    fun findPeopleByRelationQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : List<PersonSummary>
    fun findPeopleByFactOrAlias(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : List<PersonSummary>
    fun coAppearancesForPerson(personId: String, limit: Int = 100) : List<CoAppearanceSummary>
    fun sharedMediaUris(personAId: String, personBId: String) : Set<String>
    fun splitSoloAndGroupMediaUris(personId: String) : Pair<Set<String>, Set<String>>
    fun mediaUrisByFaceCount(personId: String, soloOnly: Boolean) : Set<String>
    fun exactSharedMediaUris(
        personIds: Collection<String>,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : Set<String>
    fun resolveNaturalLanguagePeopleQuery(
        query: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        eligibleMediaUris: Collection<String>? = null
    ) : Set<String>
    fun setPersonIsPet(personId: String, isPet: Boolean)
    fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        maxDistance: Float = PetRecognitionEngine.DEFAULT_PET_CLUSTER_DISTANCE
    ) : String?
    fun findCommonIndexedMediaUri(engineA: String, engineB: String) : String?
    fun compareEnginesOnMedia(
        mediaUri: String,
        @Suppress("UNUSED_PARAMETER") context: Context? = null,
        engineA: String = com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = YoloFaceConstants.ENGINE_ID
    ) : EngineComparisonResult
}

internal class FaceClusterSocialAndPetAdapter(
    override val appContext: Context,
    private val socialGraphDao: FaceSocialGraphDao,
    private val petDao: FacePetClusteringDao
) : FaceClusterSocialAndPetContract {
    override fun setPersonAsMe(personId: String, isMe: Boolean) = socialGraphDao.setPersonAsMe(personId, isMe)
    override fun getMePerson(engineId: String) : PersonSummary? = socialGraphDao.getMePerson(engineId)
    override fun upsertPersonRelation(
        fromPersonId: String,
        toPersonId: String,
        relationType: String,
        label: String,
        createInverse: Boolean) = socialGraphDao.upsertPersonRelation(fromPersonId, toPersonId, relationType, label, createInverse)
    override fun deletePersonRelation(relationId: Long) = socialGraphDao.deletePersonRelation(relationId)
    override fun relationsForPerson(personId: String) : List<PersonRelation> = socialGraphDao.relationsForPerson(personId)
    override fun addPersonFact(personId: String, key: String, value: String) = socialGraphDao.addPersonFact(personId, key, value)
    override fun deletePersonFact(factId: Long) = socialGraphDao.deletePersonFact(factId)
    override fun factsForPerson(personId: String) : List<PersonFact> = socialGraphDao.factsForPerson(personId)
    override fun findPeopleByRelationQuery(
        query: String,
        engineId: String) : List<PersonSummary> = socialGraphDao.findPeopleByRelationQuery(query, engineId)
    override fun findPeopleByFactOrAlias(
        query: String,
        engineId: String) : List<PersonSummary> = socialGraphDao.findPeopleByFactOrAlias(query, engineId)
    override fun coAppearancesForPerson(personId: String, limit: Int) : List<CoAppearanceSummary> = socialGraphDao.coAppearancesForPerson(personId, limit)
    override fun sharedMediaUris(personAId: String, personBId: String) : Set<String> = socialGraphDao.sharedMediaUris(personAId, personBId)
    override fun splitSoloAndGroupMediaUris(personId: String) : Pair<Set<String>, Set<String>> = socialGraphDao.splitSoloAndGroupMediaUris(personId)
    override fun mediaUrisByFaceCount(personId: String, soloOnly: Boolean) : Set<String> = socialGraphDao.mediaUrisByFaceCount(personId, soloOnly)
    override fun exactSharedMediaUris(
        personIds: Collection<String>,
        engineId: String) : Set<String> = socialGraphDao.exactSharedMediaUris(personIds, engineId)
    override fun resolveNaturalLanguagePeopleQuery(
        query: String,
        engineId: String,
        eligibleMediaUris: Collection<String>?) : Set<String> = socialGraphDao.resolveNaturalLanguagePeopleQuery(query, engineId, eligibleMediaUris)
    override fun setPersonIsPet(personId: String, isPet: Boolean) = petDao.setPersonIsPet(personId, isPet)
    override fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String,
        maxDistance: Float) : String? = petDao.addOrClusterPetDetection(detection, engineId, maxDistance)
    override fun findCommonIndexedMediaUri(engineA: String, engineB: String) : String? = socialGraphDao.findCommonIndexedMediaUri(engineA, engineB)
    override fun compareEnginesOnMedia(
        mediaUri: String,
        @Suppress("UNUSED_PARAMETER") context: Context?,
        engineA: String,
        engineB: String) : EngineComparisonResult = socialGraphDao.compareEnginesOnMedia(mediaUri, context, engineA, engineB)
}
