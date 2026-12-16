package com.amresalehin.emregallery.face

import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe in-memory cache for [FaceClusterStore] query results, versioned by
 * [FaceStoreEvents.currentVersion] so mutations automatically invalidate stale snapshots.
 */
internal class FaceStoreCache {

    internal data class CachedSummariesEntry(
        val visiblePeople: List<PersonSummary>,
        val hiddenPeople: List<PersonSummary>,
        val allPeople: List<PersonSummary>,
        val version: Long
    )

    internal data class CachedRawMediaIndexEntry(
        val byPersonUriCount: Map<String, Map<String, Int>>,
        val version: Long
    )

    internal data class CachedMediaFacesEntry(
        val faces: List<DetectedMediaFace>,
        val version: Long
    )

    internal data class CachedNamedPrototypesEntry(
        val prototypes: List<NamedPersonPrototype>,
        val version: Long
    )

    internal data class CachedDuplicateSuggestionsEntry(
        val suggestions: List<DuplicatePersonSuggestion>,
        val version: Long
    )

    internal val summaryCacheByEngine = ConcurrentHashMap<String, CachedSummariesEntry>()
    internal val peopleScreenCacheByEngine = ConcurrentHashMap<String, CachedPeopleScreenSnapshot>()
    internal val rawMediaIndexCacheByEngine = ConcurrentHashMap<String, CachedRawMediaIndexEntry>()
    internal val mediaFacesCache = ConcurrentHashMap<String, CachedMediaFacesEntry>()
    internal val namedPrototypesCacheByEngine = ConcurrentHashMap<String, CachedNamedPrototypesEntry>()
    internal val duplicateSuggestionsCache = ConcurrentHashMap<String, CachedDuplicateSuggestionsEntry>()
    internal val coversEnsuredVersionByEngine = ConcurrentHashMap<String, Long>()

    fun clearPeopleMemoryCache() {
        summaryCacheByEngine.clear()
        peopleScreenCacheByEngine.clear()
        rawMediaIndexCacheByEngine.clear()
        mediaFacesCache.clear()
        namedPrototypesCacheByEngine.clear()
        duplicateSuggestionsCache.clear()
        coversEnsuredVersionByEngine.clear()
    }

    /** Drop only engine-scoped people/list caches; media face entries are version-checked on read. */
    fun invalidateEngine(engineId: String) {
        summaryCacheByEngine.remove(engineId)
        peopleScreenCacheByEngine.remove(engineId)
        rawMediaIndexCacheByEngine.remove(engineId)
        namedPrototypesCacheByEngine.remove(engineId)
        coversEnsuredVersionByEngine.remove(engineId)
        // Duplicate suggestions are global; clear so merge/assign results cannot look stale.
        duplicateSuggestionsCache.clear()
    }

    fun getCachedVisiblePeople(engineId: String): List<PersonSummary>? {
        val entry = summaryCacheByEngine[engineId] ?: return null
        return if (entry.version == FaceStoreEvents.currentVersion()) entry.visiblePeople else null
    }

    fun isVisiblePeopleCacheFresh(engineId: String): Boolean {
        val entry = summaryCacheByEngine[engineId] ?: return false
        return entry.version == FaceStoreEvents.currentVersion()
    }

    fun getCachedPeopleScreenSnapshot(engineId: String): CachedPeopleScreenSnapshot? {
        val entry = peopleScreenCacheByEngine[engineId] ?: return null
        return if (entry.version == FaceStoreEvents.currentVersion()) entry else null
    }

    fun isPeopleScreenSnapshotFresh(engineId: String, mediaSignature: Int): Boolean {
        val entry = peopleScreenCacheByEngine[engineId] ?: return false
        return entry.version == FaceStoreEvents.currentVersion() && entry.mediaSignature == mediaSignature
    }
}
