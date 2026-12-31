package com.amresalehin.emre.people.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.people.data.suggestions.FaceCentroidCalculator
import com.amresalehin.emre.people.data.suggestions.FaceMergeSuggestionsFinder
import com.amresalehin.emre.people.data.suggestions.FaceReviewSuggestionsFinder
import com.amresalehin.emre.people.data.suggestions.FaceSuggestionsPersistence

/**
 * Slim coordinator for Merge Suggestions across people and Review Suggestions for individual
 * people. Delegates centroid math, SQLite persistence/warming, merge matching, and review
 * matching to cohesive modules under [com.amresalehin.emre.people.data.suggestions].
 */
internal class FaceSuggestionsEngine(
    private val appContext: Context,
    readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    queryDao: FacePeopleQueryDao,
    private val mutationDao: FacePersonMutationDao
) {
    private val centroidCalculator = FaceCentroidCalculator(readableDb)
    private val persistence = FaceSuggestionsPersistence(readableDb, writableDb, cache, queryDao)
    private val mergeFinder = FaceMergeSuggestionsFinder(
        appContext = appContext,
        readableDb = readableDb,
        cache = cache,
        queryDao = queryDao,
        centroidCalculator = centroidCalculator,
        persistence = persistence,
        defaultMergeMaxDistance = ::defaultMergeMaxDistance
    )
    private val reviewFinder = FaceReviewSuggestionsFinder(
        readableDb = readableDb,
        cache = cache,
        queryDao = queryDao,
        centroidCalculator = centroidCalculator,
        persistence = persistence,
        defaultReviewMaxDistance = ::defaultReviewMaxDistance
    )

    internal fun defaultMergeMaxDistance(engineId: String): Double =
        FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.18

    internal fun defaultReviewMaxDistance(engineId: String): Double =
        (FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.32).coerceAtMost(0.78)

    fun hasPersistedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Boolean = persistence.hasPersistedMergeSuggestions(
        engineId = engineId,
        minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId),
        maxDistBits = defaultMergeMaxDistance(engineId).toBits()
    )

    fun hasPersistedReviewSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Boolean = persistence.hasPersistedReviewSuggestions(
        engineId = engineId,
        maxDistBits = defaultReviewMaxDistance(engineId).toBits()
    )

    fun warmPersistedSuggestionsIntoMemory(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        persistence.warmPersistedSuggestionsIntoMemory(
            engineId = engineId,
            minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId),
            mergeDistBits = defaultMergeMaxDistance(engineId).toBits(),
            reviewDistBits = defaultReviewMaxDistance(engineId).toBits()
        )
    }

    fun precomputeAllSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        runCatching { findMergeSuggestions(engineId = engineId) }
        runCatching { reviewFinder.precomputeReviewSuggestionsForEngine(engineId = engineId) }
    }

    fun precomputeReviewSuggestionsOnly(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        runCatching { reviewFinder.precomputeReviewSuggestionsForEngine(engineId = engineId) }
    }

    fun invalidateMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        cache.mergeSuggestionsCacheByEngine.remove(engineId)
        runCatching {
            val db = writableDb()
            db.delete("precomputed_merge_suggestions", "engine_id = ?", arrayOf(engineId))
            db.delete("ml_meta", "key = ?", arrayOf(metaKey(engineId, "merge_suggestions_meta")))
        }
    }

    fun getCachedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<MergeSuggestion>? = mergeFinder.getCachedMergeSuggestions(engineId)

    fun findMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultMergeMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
    ): List<MergeSuggestion> = mergeFinder.findMergeSuggestions(engineId, maxDistance, limit)

    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        persistence.dismissMergeSuggestion(personAId, personBId, engineId)
    }

    fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<PersonReviewSuggestion>? = reviewFinder.getCachedReviewSuggestionsForPerson(personId, engineId)

    fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultReviewMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
    ): List<PersonReviewSuggestion> =
        reviewFinder.findReviewSuggestionsForPerson(personId, engineId, maxDistance, limit)

    fun confirmReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        mutationDao.assignFaceToPerson(mediaUri, faceIndex, personId, engineId)
    }

    fun dismissReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        persistence.dismissReviewSuggestion(personId, mediaUri, faceIndex, engineId)
    }
}
