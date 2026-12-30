package com.amresalehin.emre.core.preferences

import kotlinx.coroutines.flow.Flow
import com.amresalehin.emre.core.catalog.CustomAlbum

/** Albums, tags, people, favorites, trash bin, archive, and search history preferences contract. */
interface MediaCollectionsPreferencesContract {
    val favourites: Flow<Set<String>>
    val hidden: Flow<Set<String>>
    val bin: Flow<Set<String>>
    val archive: Flow<Set<String>>
    val recentSearches: Flow<List<String>>
    val customAlbums: Flow<List<CustomAlbum>>
    val customTagsMap: Flow<Map<String, Set<String>>>
    val customPeopleMap: Flow<Map<String, Set<String>>>
    suspend fun saveCustomAlbums(albums: List<CustomAlbum>)
    suspend fun createCustomAlbum(
        name: String,
        parentPath: String = "",
        aiDescription: String = "",
        autoSync: Boolean = false,
        excludedUris: Set<String> = emptySet(),
        matchStrictness: String = "balanced"
    ) : CustomAlbum
    suspend fun updateCustomAlbumSmartRule(
        albumId: String,
        aiDescription: String,
        autoSync: Boolean,
        excludedUris: Set<String> = emptySet(),
        matchStrictness: String = "balanced"
    )
    suspend fun deleteCustomAlbum(albumId: String)
    suspend fun renameCustomAlbum(albumId: String, newName: String)
    suspend fun addMediaToCustomAlbum(albumId: String, uri: String)
    suspend fun addMediaBatchToCustomAlbum(albumId: String, uris: Collection<String>)
    suspend fun removeMediaFromCustomAlbum(albumId: String, uri: String)
    suspend fun removeMediaBatchFromCustomAlbum(albumId: String, uris: Collection<String>)
    val pinnedFolders: Flow<Set<String>>
    val pinnedAlbums: Flow<Set<String>>
    suspend fun togglePinnedFolder(folderKey: String)
    suspend fun togglePinnedAlbum(albumId: String)
    suspend fun toggleFavourite(uri: String)
    suspend fun setHidden(uri: String, hiddenVal: Boolean)
    suspend fun setHiddenBatch(uris: Collection<String>, hiddenVal: Boolean)
    suspend fun setInBin(uri: String, inBin: Boolean)
    suspend fun setInBinBatch(uris: Collection<String>, inBin: Boolean)
    suspend fun removePermanently(uris: Collection<String>)
    suspend fun setArchived(uri: String, archivedVal: Boolean)
    suspend fun setArchivedBatch(uris: Collection<String>, archivedVal: Boolean)
    suspend fun addRecentSearch(query: String)
    suspend fun clearRecentSearches()
    suspend fun addTagForMedia(uri: String, tag: String)
    suspend fun addTagsForMedia(uri: String, tags: Collection<String>)
    suspend fun addTagForMediaBatch(uris: Collection<String>, tag: String)
    suspend fun renameTagPath(oldPath: String, newPath: String)
    suspend fun deleteTagPath(path: String, includeDescendants: Boolean = true)
    suspend fun ensureAlbumAndAddMedia(albumName: String, uri: String)
    suspend fun ensureAlbumsAndAddMedia(albumNames: Collection<String>, uri: String)
    suspend fun applyAiMetadataBatch(tagsByUri: Map<String, Collection<String>>, albumsByUri: Map<String, Collection<String>>)
    suspend fun addPersonForMedia(uri: String, person: String)
}

internal class MediaCollectionsPreferencesAdapter(
    private val mediaPrefs: MediaCollectionsPreferencesManager
) : MediaCollectionsPreferencesContract {
    override val favourites: Flow<Set<String>> get() = mediaPrefs.favourites
    override val hidden: Flow<Set<String>> get() = mediaPrefs.hidden
    override val bin: Flow<Set<String>> get() = mediaPrefs.bin
    override val archive: Flow<Set<String>> get() = mediaPrefs.archive
    override val recentSearches: Flow<List<String>> get() = mediaPrefs.recentSearches
    override val customAlbums: Flow<List<CustomAlbum>> get() = mediaPrefs.customAlbums
    override val customTagsMap: Flow<Map<String, Set<String>>> get() = mediaPrefs.customTagsMap
    override val customPeopleMap: Flow<Map<String, Set<String>>> get() = mediaPrefs.customPeopleMap
    override suspend fun saveCustomAlbums(albums: List<CustomAlbum>) = mediaPrefs.saveCustomAlbums(albums)
    override suspend fun createCustomAlbum(
        name: String,
        parentPath: String,
        aiDescription: String,
        autoSync: Boolean,
        excludedUris: Set<String>,
        matchStrictness: String
    ) : CustomAlbum = mediaPrefs.createCustomAlbum(name, parentPath, aiDescription, autoSync, excludedUris, matchStrictness)
    override suspend fun updateCustomAlbumSmartRule(
        albumId: String,
        aiDescription: String,
        autoSync: Boolean,
        excludedUris: Set<String>,
        matchStrictness: String
    ) = mediaPrefs.updateCustomAlbumSmartRule(albumId, aiDescription, autoSync, excludedUris, matchStrictness)
    override suspend fun deleteCustomAlbum(albumId: String) = mediaPrefs.deleteCustomAlbum(albumId)
    override suspend fun renameCustomAlbum(albumId: String, newName: String) = mediaPrefs.renameCustomAlbum(albumId, newName)
    override suspend fun addMediaToCustomAlbum(albumId: String, uri: String) = mediaPrefs.addMediaToCustomAlbum(albumId, uri)
    override suspend fun addMediaBatchToCustomAlbum(albumId: String, uris: Collection<String>) = mediaPrefs.addMediaBatchToCustomAlbum(albumId, uris)
    override suspend fun removeMediaFromCustomAlbum(albumId: String, uri: String) = mediaPrefs.removeMediaFromCustomAlbum(albumId, uri)
    override suspend fun removeMediaBatchFromCustomAlbum(albumId: String, uris: Collection<String>) = mediaPrefs.removeMediaBatchFromCustomAlbum(albumId, uris)
    override val pinnedFolders: Flow<Set<String>> get() = mediaPrefs.pinnedFolders
    override val pinnedAlbums: Flow<Set<String>> get() = mediaPrefs.pinnedAlbums
    override suspend fun togglePinnedFolder(folderKey: String) = mediaPrefs.togglePinnedFolder(folderKey)
    override suspend fun togglePinnedAlbum(albumId: String) = mediaPrefs.togglePinnedAlbum(albumId)
    override suspend fun toggleFavourite(uri: String) = mediaPrefs.toggleFavourite(uri)
    override suspend fun setHidden(uri: String, hiddenVal: Boolean) = mediaPrefs.setHidden(uri, hiddenVal)
    override suspend fun setHiddenBatch(uris: Collection<String>, hiddenVal: Boolean) = mediaPrefs.setHiddenBatch(uris, hiddenVal)
    override suspend fun setInBin(uri: String, inBin: Boolean) = mediaPrefs.setInBin(uri, inBin)
    override suspend fun setInBinBatch(uris: Collection<String>, inBin: Boolean) = mediaPrefs.setInBinBatch(uris, inBin)
    override suspend fun removePermanently(uris: Collection<String>) = mediaPrefs.removePermanently(uris)
    override suspend fun setArchived(uri: String, archivedVal: Boolean) = mediaPrefs.setArchived(uri, archivedVal)
    override suspend fun setArchivedBatch(uris: Collection<String>, archivedVal: Boolean) = mediaPrefs.setArchivedBatch(uris, archivedVal)
    override suspend fun addRecentSearch(query: String) = mediaPrefs.addRecentSearch(query)
    override suspend fun clearRecentSearches() = mediaPrefs.clearRecentSearches()
    override suspend fun addTagForMedia(uri: String, tag: String) = mediaPrefs.addTagForMedia(uri, tag)
    override suspend fun addTagsForMedia(uri: String, tags: Collection<String>) = mediaPrefs.addTagsForMedia(uri, tags)
    override suspend fun addTagForMediaBatch(uris: Collection<String>, tag: String) = mediaPrefs.addTagForMediaBatch(uris, tag)
    override suspend fun renameTagPath(oldPath: String, newPath: String) = mediaPrefs.renameTagPath(oldPath, newPath)
    override suspend fun deleteTagPath(path: String, includeDescendants: Boolean) = mediaPrefs.deleteTagPath(path, includeDescendants)
    override suspend fun ensureAlbumAndAddMedia(albumName: String, uri: String) = mediaPrefs.ensureAlbumAndAddMedia(albumName, uri)
    override suspend fun ensureAlbumsAndAddMedia(albumNames: Collection<String>, uri: String) = mediaPrefs.ensureAlbumsAndAddMedia(albumNames, uri)
    override suspend fun applyAiMetadataBatch(tagsByUri: Map<String, Collection<String>>, albumsByUri: Map<String, Collection<String>>) = mediaPrefs.applyAiMetadataBatch(tagsByUri, albumsByUri)
    override suspend fun addPersonForMedia(uri: String, person: String) = mediaPrefs.addPersonForMedia(uri, person)
}
