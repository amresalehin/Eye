package com.amresalehin.emre.people.data

import android.content.Context

/** Merge/review suggestions and user correction undo history contract. */
interface FaceClusterSuggestionsContract : FaceClusterStoreContext {
    fun getCachedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : List<MergeSuggestion>?
    fun findMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double =
            FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.18,
        limit: Int = Int.MAX_VALUE
    ) : List<MergeSuggestion>
    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    )
    fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : List<PersonReviewSuggestion>?
    fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double =
            (FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.32)
                .coerceAtMost(0.78),
        limit: Int = Int.MAX_VALUE
    ) : List<PersonReviewSuggestion>
    fun confirmReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    )
    fun dismissReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    )
    fun hasPersistedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : Boolean
    fun hasPersistedReviewSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : Boolean
    fun warmPersistedSuggestionsIntoMemory(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    )
    fun precomputeReviewSuggestionsOnly(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext))
    fun invalidateMergeSuggestions(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext))
    fun getCachedRecentCorrections(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)): List<CorrectionEntry>?
    fun precomputeAllSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    )
    fun latestCorrectionId(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : Long?
    fun getRecentCorrections(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        limit: Int = Int.MAX_VALUE
    ) : List<CorrectionEntry>
    fun undoLastCorrection(engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)) : String?
    fun undoCorrection(
        correctionId: Long,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) : String?
}

internal class FaceClusterSuggestionsAdapter(
    override val appContext: Context,
    private val suggestionsEngine: FaceSuggestionsEngine,
    private val correctionsDao: FaceCorrectionHistoryDao
) : FaceClusterSuggestionsContract {
    override fun getCachedMergeSuggestions(
        engineId: String) : List<MergeSuggestion>? = suggestionsEngine.getCachedMergeSuggestions(engineId)
    override fun findMergeSuggestions(
        engineId: String,
        maxDistance: Double,
        limit: Int) : List<MergeSuggestion> = suggestionsEngine.findMergeSuggestions(engineId, maxDistance, limit)
    override fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String) = suggestionsEngine.dismissMergeSuggestion(personAId, personBId, engineId)
    override fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String) : List<PersonReviewSuggestion>? = suggestionsEngine.getCachedReviewSuggestionsForPerson(personId, engineId)
    override fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String,
        maxDistance: Double,
        limit: Int) : List<PersonReviewSuggestion> = suggestionsEngine.findReviewSuggestionsForPerson(personId, engineId, maxDistance, limit)
    override fun confirmReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String) = suggestionsEngine.confirmReviewSuggestion(personId, mediaUri, faceIndex, engineId)
    override fun dismissReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String) = suggestionsEngine.dismissReviewSuggestion(personId, mediaUri, faceIndex, engineId)
    override fun hasPersistedMergeSuggestions(
        engineId: String) : Boolean = suggestionsEngine.hasPersistedMergeSuggestions(engineId)
    override fun hasPersistedReviewSuggestions(
        engineId: String) : Boolean = suggestionsEngine.hasPersistedReviewSuggestions(engineId)
    override fun warmPersistedSuggestionsIntoMemory(
        engineId: String) = suggestionsEngine.warmPersistedSuggestionsIntoMemory(engineId)
    override fun precomputeReviewSuggestionsOnly(engineId: String) = suggestionsEngine.precomputeReviewSuggestionsOnly(engineId)
    override fun invalidateMergeSuggestions(engineId: String) = suggestionsEngine.invalidateMergeSuggestions(engineId)
    override fun getCachedRecentCorrections(engineId: String): List<CorrectionEntry>? = correctionsDao.getCachedRecentCorrections(engineId)
    override fun precomputeAllSuggestions(
        engineId: String) = suggestionsEngine.precomputeAllSuggestions(engineId)
    override fun latestCorrectionId(
        engineId: String) : Long? = correctionsDao.latestCorrectionId(engineId)
    override fun getRecentCorrections(
        engineId: String,
        limit: Int) : List<CorrectionEntry> = correctionsDao.getRecentCorrections(engineId, limit)
    override fun undoLastCorrection(engineId: String) : String? = correctionsDao.undoLastCorrection(engineId)
    override fun undoCorrection(
        correctionId: Long,
        engineId: String) : String? = correctionsDao.undoCorrection(correctionId, engineId)
}
