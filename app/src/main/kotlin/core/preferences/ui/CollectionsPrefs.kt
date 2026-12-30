package com.amresalehin.emre.core.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.amresalehin.emre.backup.BackupCollectionsSnapshot
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MetadataNameNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun normalizeAlbumPath(parentPath: String, name: String): String {
    val cleanParent = parentPath.trim()
    val cleanName = name.trim()
    return if (cleanParent.isBlank()) cleanName else "$cleanParent / $cleanName"
}

internal fun hasDuplicateCustomAlbumPath(
    albums: List<CustomAlbum>,
    name: String,
    parentPath: String,
    excludingAlbumId: String? = null
): Boolean {
    val targetPath = normalizeAlbumPath(parentPath, name)
    if (name.trim().isEmpty()) return false
    return albums.any { album ->
        album.id != excludingAlbumId && album.fullPath.equals(targetPath, ignoreCase = true)
    }
}

internal fun renameCustomAlbumInList(
    albums: List<CustomAlbum>,
    albumId: String,
    newName: String
): List<CustomAlbum> {
    val trimmedName = newName.trim()
    if (trimmedName.isEmpty()) return albums
    val target = albums.firstOrNull { it.id == albumId } ?: return albums
    if (target.name == trimmedName) return albums
    if (hasDuplicateCustomAlbumPath(albums, trimmedName, target.parentPath, excludingAlbumId = albumId)) {
        return albums
    }
    val oldFullPath = target.fullPath
    val newFullPath = normalizeAlbumPath(target.parentPath, trimmedName)
    val oldPrefix = "$oldFullPath / "
    return albums.map { album ->
        when {
            album.id == albumId -> album.copy(name = trimmedName)
            album.parentPath.equals(oldFullPath, ignoreCase = true) ->
                album.copy(parentPath = newFullPath)
            album.parentPath.startsWith(oldPrefix, ignoreCase = true) ->
                album.copy(parentPath = newFullPath + " / " + album.parentPath.substring(oldPrefix.length))
            else -> album
        }
    }
}

internal fun deleteCustomAlbumFromList(
    albums: List<CustomAlbum>,
    albumId: String
): List<CustomAlbum> {
    val target = albums.firstOrNull { it.id == albumId } ?: return albums
    val deletedFullPath = target.fullPath
    val replacementParent = target.parentPath.trim()
    val deletedPrefix = "$deletedFullPath / "
    return albums.mapNotNull { album ->
        when {
            album.id == albumId -> null
            album.parentPath.equals(deletedFullPath, ignoreCase = true) ->
                album.copy(parentPath = replacementParent)
            album.parentPath.startsWith(deletedPrefix, ignoreCase = true) -> {
                val remainder = album.parentPath.substring(deletedPrefix.length)
                val updatedParent = if (replacementParent.isBlank()) remainder else "$replacementParent / $remainder"
                album.copy(parentPath = updatedParent)
            }
            else -> album
        }
    }
}

internal fun addMediaBatchToCustomAlbumInList(
    albums: List<CustomAlbum>,
    albumId: String,
    uris: Collection<String>
): List<CustomAlbum> {
    val cleanUris = uris.filter { it.isNotBlank() }
    if (cleanUris.isEmpty()) return albums
    return albums.map { album ->
        if (album.id == albumId) album.copy(mediaUris = album.mediaUris + cleanUris) else album
    }
}

internal fun removeMediaBatchFromCustomAlbumInList(
    albums: List<CustomAlbum>,
    albumId: String,
    uris: Collection<String>
): List<CustomAlbum> {
    val uriSet = uris.filter { it.isNotBlank() }.toSet()
    if (uriSet.isEmpty()) return albums
    return albums.map { album ->
        if (album.id == albumId) album.copy(mediaUris = album.mediaUris - uriSet) else album
    }
}

/**
 * Manages media tags, people assignments, albums, favorites, bin, archive, and recent search history.
 */
class MediaCollectionsPreferencesManager(private val context: Context) {

    private val favouritesKey = stringSetPreferencesKey("favourites")
    private val hiddenKey = stringSetPreferencesKey("hidden")
    private val binKey = stringSetPreferencesKey("bin")
    private val archiveKey = stringSetPreferencesKey("archive")
    private val pinnedFoldersKey = stringSetPreferencesKey("pinned_folders")
    private val pinnedAlbumsKey = stringSetPreferencesKey("pinned_albums")
    private val legacySearchesKey = stringSetPreferencesKey("recent_searches")
    private val searchesKey = stringPreferencesKey("recent_searches_v2")
    private val customAlbumsKey = stringPreferencesKey("custom_albums")
    private val mediaTagsKey = stringPreferencesKey("media_custom_tags")
    private val mediaPeopleKey = stringPreferencesKey("media_custom_people")

    val favourites: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[favouritesKey] ?: emptySet()
    }.distinctUntilChanged()

    val hidden: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[hiddenKey] ?: emptySet()
    }.distinctUntilChanged()

    val bin: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[binKey] ?: emptySet()
    }.distinctUntilChanged()

    val archive: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[archiveKey] ?: emptySet()
    }.distinctUntilChanged()

    val pinnedFolders: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[pinnedFoldersKey] ?: emptySet()
    }.distinctUntilChanged()

    val pinnedAlbums: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[pinnedAlbumsKey] ?: emptySet()
    }.distinctUntilChanged()

    suspend fun togglePinnedFolder(folderPath: String) {
        val normalized = folderPath.trim()
        if (normalized.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val current = prefs[pinnedFoldersKey] ?: emptySet()
            prefs[pinnedFoldersKey] = if (normalized in current) current - normalized else current + normalized
        }
    }

    suspend fun togglePinnedAlbum(albumId: String) {
        val normalized = albumId.trim()
        if (normalized.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val current = prefs[pinnedAlbumsKey] ?: emptySet()
            prefs[pinnedAlbumsKey] = if (normalized in current) current - normalized else current + normalized
        }
    }

    val recentSearches: Flow<List<String>> = context.galleryDataStore.data.map { prefs ->
        val rawV2 = prefs[searchesKey]
        if (rawV2 != null) {
            try {
                val array = JSONArray(rawV2)
                val list = mutableListOf<String>()
                for (i in 0 until array.length()) {
                    list.add(array.getString(i))
                }
                list
            } catch (e: Exception) {
                emptyList()
            }
        } else {
            prefs[legacySearchesKey]?.toList()?.sorted() ?: emptyList()
        }
    }.distinctUntilChanged()

    private fun parseCustomAlbums(raw: String?): List<CustomAlbum> {
        val source = raw ?: "[]"
        return try {
            val jsonArray = JSONArray(source)
            val list = mutableListOf<CustomAlbum>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val id = obj.optString("id", "")
                val name = obj.optString("name", "")
                val parentPath = obj.optString("parentPath", "")
                val urisArray = obj.optJSONArray("mediaUris")
                val uris = mutableSetOf<String>()
                if (urisArray != null) {
                    for (j in 0 until urisArray.length()) {
                        uris.add(urisArray.getString(j))
                    }
                }
                val aiDescription = obj.optString("aiDescription", "")
                val autoSync = obj.optBoolean("autoSync", false)
                val excludedArr = obj.optJSONArray("excludedUris")
                val excludedUris = LinkedHashSet<String>()
                if (excludedArr != null) {
                    for (j in 0 until excludedArr.length()) {
                        val u = excludedArr.optString(j)
                        if (u.isNotEmpty()) excludedUris.add(u)
                    }
                }
                val matchStrictness = obj.optString("matchStrictness", "balanced").ifBlank { "balanced" }
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    list.add(CustomAlbum(id, name, parentPath, uris, aiDescription, autoSync, excludedUris, matchStrictness))
                }
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun encodeCustomAlbums(albums: List<CustomAlbum>): String {
        val array = JSONArray()
        for (album in albums) {
            val obj = JSONObject()
            obj.put("id", album.id)
            obj.put("name", album.name)
            obj.put("parentPath", album.parentPath)
            val urisArr = JSONArray()
            for (uri in album.mediaUris) {
                urisArr.put(uri)
            }
            obj.put("mediaUris", urisArr)
            if (album.aiDescription.isNotBlank()) {
                obj.put("aiDescription", album.aiDescription)
            }
            if (album.autoSync) {
                obj.put("autoSync", true)
            }
            if (album.excludedUris.isNotEmpty()) {
                val exArr = JSONArray()
                album.excludedUris.forEach { exArr.put(it) }
                obj.put("excludedUris", exArr)
            }
            if (album.matchStrictness.isNotBlank() && album.matchStrictness != "balanced") {
                obj.put("matchStrictness", album.matchStrictness)
            }
            array.put(obj)
        }
        return array.toString()
    }

    val customAlbums: Flow<List<CustomAlbum>> = context.galleryDataStore.data
        .map { prefs -> prefs[customAlbumsKey] }
        .distinctUntilChanged()
        .map { raw -> parseCustomAlbums(raw) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val customTagsMap: Flow<Map<String, Set<String>>> = context.galleryDataStore.data
        .map { prefs -> prefs[mediaTagsKey] ?: "{}" }
        .distinctUntilChanged()
        .map { raw ->
            try {
                val obj = JSONObject(raw)
                val map = HashMap<String, Set<String>>(obj.length())
                for (key in obj.keys()) {
                    val arr = obj.getJSONArray(key)
                    val tags = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        tags.add(arr.optString(i, ""))
                    }
                    map[key] = MetadataNameNormalizer.normalizeTags(tags).toSet()
                }
                map
            } catch (e: Exception) {
                emptyMap()
            }
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    val customPeopleMap: Flow<Map<String, Set<String>>> = context.galleryDataStore.data
        .map { prefs -> prefs[mediaPeopleKey] ?: "{}" }
        .distinctUntilChanged()
        .map { raw ->
            try {
                val obj = JSONObject(raw)
                val map = HashMap<String, Set<String>>(obj.length())
                for (key in obj.keys()) {
                    val arr = obj.getJSONArray(key)
                    val set = HashSet<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        set.add(arr.getString(i))
                    }
                    map[key] = set
                }
                map
            } catch (e: Exception) {
                emptyMap()
            }
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    suspend fun saveCustomAlbums(albums: List<CustomAlbum>) {
        val encoded = encodeCustomAlbums(albums)
        context.galleryDataStore.edit { prefs ->
            prefs[customAlbumsKey] = encoded
        }
    }

    suspend fun createCustomAlbum(
        name: String,
        parentPath: String = "",
        aiDescription: String = "",
        autoSync: Boolean = false,
        excludedUris: Set<String> = emptySet(),
        matchStrictness: String = "balanced"
    ): CustomAlbum {
        val trimmedName = name.trim()
        val trimmedParent = parentPath.trim()
        val trimmedDesc = aiDescription.trim()
        val cleanStrictness = matchStrictness.trim().ifBlank { "balanced" }
        if (trimmedName.isEmpty()) {
            return CustomAlbum(
                id = "",
                name = "",
                parentPath = trimmedParent,
                mediaUris = emptySet(),
                aiDescription = trimmedDesc,
                autoSync = autoSync,
                excludedUris = excludedUris,
                matchStrictness = cleanStrictness
            )
        }
        var resultAlbum = CustomAlbum(
            id = UUID.randomUUID().toString(),
            name = trimmedName,
            parentPath = trimmedParent,
            mediaUris = emptySet(),
            aiDescription = trimmedDesc,
            autoSync = autoSync,
            excludedUris = excludedUris,
            matchStrictness = cleanStrictness
        )
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            val targetPath = normalizeAlbumPath(trimmedParent, trimmedName)
            val existing = current.firstOrNull { it.fullPath.equals(targetPath, ignoreCase = true) }
            if (existing != null) {
                resultAlbum = existing
            } else {
                prefs[customAlbumsKey] = encodeCustomAlbums(current + resultAlbum)
            }
        }
        return resultAlbum
    }

    suspend fun updateCustomAlbumSmartRule(
        albumId: String,
        aiDescription: String,
        autoSync: Boolean,
        excludedUris: Set<String> = emptySet(),
        matchStrictness: String = "balanced"
    ) {
        val trimmedDesc = aiDescription.trim()
        val cleanStrictness = matchStrictness.trim().ifBlank { "balanced" }
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            val updated = current.map { album ->
                if (album.id == albumId) {
                    album.copy(
                        aiDescription = trimmedDesc,
                        autoSync = autoSync,
                        excludedUris = (album.excludedUris + excludedUris) - album.mediaUris,
                        matchStrictness = cleanStrictness
                    )
                } else {
                    album
                }
            }
            if (updated != current) {
                prefs[customAlbumsKey] = encodeCustomAlbums(updated)
            }
        }
    }

    suspend fun deleteCustomAlbum(albumId: String) {
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            val updated = deleteCustomAlbumFromList(current, albumId)
            if (updated != current) {
                prefs[customAlbumsKey] = encodeCustomAlbums(updated)
            }
        }
    }

    suspend fun renameCustomAlbum(albumId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            val updated = renameCustomAlbumInList(current, albumId, trimmed)
            if (updated != current) {
                prefs[customAlbumsKey] = encodeCustomAlbums(updated)
            }
        }
    }

    suspend fun addMediaToCustomAlbum(albumId: String, uri: String) {
        addMediaBatchToCustomAlbum(albumId, listOf(uri))
    }

    suspend fun addMediaBatchToCustomAlbum(albumId: String, uris: Collection<String>) {
        if (uris.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            val updated = addMediaBatchToCustomAlbumInList(current, albumId, uris)
            if (updated != current) {
                prefs[customAlbumsKey] = encodeCustomAlbums(updated)
            }
        }
    }

    suspend fun removeMediaFromCustomAlbum(albumId: String, uri: String) {
        removeMediaBatchFromCustomAlbum(albumId, listOf(uri))
    }

    suspend fun removeMediaBatchFromCustomAlbum(albumId: String, uris: Collection<String>) {
        if (uris.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            val updated = removeMediaBatchFromCustomAlbumInList(current, albumId, uris)
            if (updated != current) {
                prefs[customAlbumsKey] = encodeCustomAlbums(updated)
            }
        }
    }

    suspend fun toggleFavourite(uri: String) {
        context.galleryDataStore.edit { prefs ->
            val set = (prefs[favouritesKey] ?: emptySet()).toMutableSet()
            if (!set.add(uri)) {
                set.remove(uri)
            }
            prefs[favouritesKey] = set
        }
    }

    suspend fun setHidden(uri: String, hiddenVal: Boolean) {
        context.galleryDataStore.edit { prefs ->
            val set = (prefs[hiddenKey] ?: emptySet()).toMutableSet()
            if (hiddenVal) set.add(uri) else set.remove(uri)
            prefs[hiddenKey] = set
        }
    }

    suspend fun setHiddenBatch(uris: Collection<String>, hiddenVal: Boolean) {
        if (uris.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val set = (prefs[hiddenKey] ?: emptySet()).toMutableSet()
            if (hiddenVal) set.addAll(uris) else set.removeAll(uris.toSet())
            prefs[hiddenKey] = set
        }
    }

    suspend fun setInBin(uri: String, inBin: Boolean) {
        context.galleryDataStore.edit { prefs ->
            val set = (prefs[binKey] ?: emptySet()).toMutableSet()
            if (inBin) set.add(uri) else set.remove(uri)
            prefs[binKey] = set
        }
    }

    suspend fun setInBinBatch(uris: Collection<String>, inBin: Boolean) {
        if (uris.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val set = (prefs[binKey] ?: emptySet()).toMutableSet()
            if (inBin) set.addAll(uris) else set.removeAll(uris.toSet())
            prefs[binKey] = set
        }
    }

    suspend fun removePermanently(uris: Collection<String>) {
        if (uris.isEmpty()) return
        val uriSet = uris.toSet()
        context.galleryDataStore.edit { prefs ->
            val binSet = (prefs[binKey] ?: emptySet()).toMutableSet()
            binSet.removeAll(uriSet)
            prefs[binKey] = binSet

            val hiddenSet = (prefs[hiddenKey] ?: emptySet()).toMutableSet()
            hiddenSet.removeAll(uriSet)
            prefs[hiddenKey] = hiddenSet

            val favSet = (prefs[favouritesKey] ?: emptySet()).toMutableSet()
            favSet.removeAll(uriSet)
            prefs[favouritesKey] = favSet

            val archSet = (prefs[archiveKey] ?: emptySet()).toMutableSet()
            archSet.removeAll(uriSet)
            prefs[archiveKey] = archSet

            val currentAlbums = parseCustomAlbums(prefs[customAlbumsKey])
            if (currentAlbums.any { it.mediaUris.any { uri -> uri in uriSet } }) {
                prefs[customAlbumsKey] = encodeCustomAlbums(currentAlbums.map { album ->
                    album.copy(mediaUris = album.mediaUris - uriSet)
                })
            }
        }
    }

    suspend fun setArchived(uri: String, archivedVal: Boolean) {
        context.galleryDataStore.edit { prefs ->
            val set = (prefs[archiveKey] ?: emptySet()).toMutableSet()
            if (archivedVal) set.add(uri) else set.remove(uri)
            prefs[archiveKey] = set
        }
    }

    suspend fun setArchivedBatch(uris: Collection<String>, archivedVal: Boolean) {
        if (uris.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val set = (prefs[archiveKey] ?: emptySet()).toMutableSet()
            if (archivedVal) set.addAll(uris) else set.removeAll(uris.toSet())
            prefs[archiveKey] = set
        }
    }

    suspend fun addRecentSearch(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val list = try {
                val raw = prefs[searchesKey]
                if (raw != null) {
                    val arr = JSONArray(raw)
                    val result = mutableListOf<String>()
                    for (i in 0 until arr.length()) result.add(arr.getString(i))
                    result
                } else {
                    prefs[legacySearchesKey]?.toMutableList() ?: mutableListOf()
                }
            } catch (e: Exception) {
                mutableListOf()
            }.toMutableList()

            list.remove(normalized)
            list.add(0, normalized)
            val trimmed = list
            prefs[searchesKey] = JSONArray(trimmed).toString()
        }
    }

    suspend fun clearRecentSearches() {
        context.galleryDataStore.edit { prefs ->
            prefs.remove(searchesKey)
            prefs.remove(legacySearchesKey)
        }
    }

    suspend fun addTagForMedia(uri: String, tag: String) {
        addTagsForMedia(uri, listOf(tag))
    }

    suspend fun addTagsForMedia(uri: String, tags: Collection<String>) {
        val cleaned = MetadataNameNormalizer.normalizeTags(tags)
        if (uri.isBlank() || cleaned.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val raw = prefs[mediaTagsKey] ?: "{}"
            val obj = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
            val arr = obj.optJSONArray(uri) ?: JSONArray()
            val rawExisting = (0 until arr.length()).map { arr.optString(it, "") }
            val existing = LinkedHashSet(MetadataNameNormalizer.normalizeTags(rawExisting))
            existing.addAll(cleaned)
            val updated = existing.toList()
            if (updated != rawExisting) {
                obj.put(uri, JSONArray(updated))
                prefs[mediaTagsKey] = obj.toString()
            }
        }
    }

    suspend fun addTagForMediaBatch(uris: Collection<String>, tag: String) {
        val cleanedTag = MetadataNameNormalizer.normalizeTagPath(tag)
        val cleanedUris = uris.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanedTag.isEmpty() || cleanedUris.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val raw = prefs[mediaTagsKey] ?: "{}"
            val obj = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
            var changed = false
            cleanedUris.forEach { uri ->
                val arr = obj.optJSONArray(uri) ?: JSONArray()
                val rawExisting = (0 until arr.length()).map { arr.optString(it, "") }
                val existing = LinkedHashSet(MetadataNameNormalizer.normalizeTags(rawExisting))
                if (existing.add(cleanedTag)) {
                    obj.put(uri, JSONArray(existing.toList()))
                    changed = true
                }
            }
            if (changed) {
                prefs[mediaTagsKey] = obj.toString()
            }
        }
    }

    suspend fun renameTagPath(oldPath: String, newPath: String) {
        val normOld = MetadataNameNormalizer.normalizeTagPath(oldPath)
        val normNew = MetadataNameNormalizer.normalizeTagPath(newPath)
        if (normOld.isEmpty() || normNew.isEmpty()) return
        if (normOld == normNew) return
        context.galleryDataStore.edit { prefs ->
            val raw = prefs[mediaTagsKey] ?: "{}"
            val obj = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
            var changed = false
            val keys = obj.keys().asSequence().toList()
            keys.forEach { uri ->
                val arr = obj.optJSONArray(uri) ?: return@forEach
                val rawExisting = (0 until arr.length()).map { arr.optString(it, "") }
                val remapped = LinkedHashSet<String>()
                var uriChanged = false
                rawExisting.forEach { rawTag ->
                    val renamed = MetadataNameNormalizer.remapTagPathForRename(rawTag, normOld, normNew)
                    if (renamed != null) {
                        if (renamed.isNotBlank()) remapped.add(renamed)
                        if (renamed != rawTag) uriChanged = true
                    } else {
                        val normalized = MetadataNameNormalizer.normalizeTagPath(rawTag)
                        if (normalized.isNotBlank()) remapped.add(normalized)
                    }
                }
                if (uriChanged) {
                    val updatedList = remapped.toList()
                    if (updatedList.isEmpty()) {
                        obj.remove(uri)
                    } else {
                        obj.put(uri, JSONArray(updatedList))
                    }
                    changed = true
                }
            }
            if (changed) {
                prefs[mediaTagsKey] = obj.toString()
            }
        }
    }

    suspend fun deleteTagPath(path: String, includeDescendants: Boolean = true) {
        val normTarget = MetadataNameNormalizer.normalizeTagPath(path)
        if (normTarget.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val raw = prefs[mediaTagsKey] ?: "{}"
            val obj = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
            var changed = false
            val keys = obj.keys().asSequence().toList()
            keys.forEach { uri ->
                val arr = obj.optJSONArray(uri) ?: return@forEach
                val rawExisting = (0 until arr.length()).map { arr.optString(it, "") }
                val remaining = rawExisting.filterNot { rawTag ->
                    MetadataNameNormalizer.tagPathMatches(rawTag, normTarget, includeDescendants)
                }
                if (remaining.size != rawExisting.size) {
                    if (remaining.isEmpty()) {
                        obj.remove(uri)
                    } else {
                        obj.put(uri, JSONArray(remaining))
                    }
                    changed = true
                }
            }
            if (changed) {
                prefs[mediaTagsKey] = obj.toString()
            }
        }
    }

    suspend fun ensureAlbumAndAddMedia(albumName: String, uri: String) {
        ensureAlbumsAndAddMedia(listOf(albumName), uri)
    }

    /**
     * Commits batched AI auto-tag and auto-album updates in a single DataStore transaction
     * so background cloud/local AI indexing does not trigger per-photo DataStore write and
     * whole-app recomposition storms.
     */
    suspend fun applyAiMetadataBatch(
        tagsByUri: Map<String, Collection<String>>,
        albumsByUri: Map<String, Collection<String>>
    ) {
        if (tagsByUri.isEmpty() && albumsByUri.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            if (tagsByUri.isNotEmpty()) {
                val raw = prefs[mediaTagsKey] ?: "{}"
                val obj = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
                var tagsChanged = false
                tagsByUri.forEach { (uri, tags) ->
                    if (uri.isBlank()) return@forEach
                    val cleaned = MetadataNameNormalizer.normalizeTags(tags)
                    if (cleaned.isEmpty()) return@forEach
                    val arr = obj.optJSONArray(uri) ?: JSONArray()
                    val rawExisting = (0 until arr.length()).map { arr.optString(it, "") }
                    val existing = LinkedHashSet(MetadataNameNormalizer.normalizeTags(rawExisting))
                    existing.addAll(cleaned)
                    val updated = existing.toList()
                    if (updated != rawExisting) {
                        obj.put(uri, JSONArray(updated))
                        tagsChanged = true
                    }
                }
                if (tagsChanged) {
                    prefs[mediaTagsKey] = obj.toString()
                }
            }
            if (albumsByUri.isNotEmpty()) {
                val updated = parseCustomAlbums(prefs[customAlbumsKey]).toMutableList()
                val indexByLowerName = HashMap<String, Int>(updated.size)
                updated.forEachIndexed { idx, album ->
                    indexByLowerName.putIfAbsent(album.name.lowercase(), idx)
                }
                var albumsChanged = false
                albumsByUri.forEach { (uri, albumNames) ->
                    if (uri.isBlank()) return@forEach
                    val names = MetadataNameNormalizer.normalizeCollectionNames(albumNames)
                    if (names.isEmpty()) return@forEach
                    names.forEach { name ->
                        val key = name.lowercase()
                        val existingIndex = indexByLowerName[key]
                        if (existingIndex != null) {
                            val existing = updated[existingIndex]
                            if (uri !in existing.mediaUris) {
                                updated[existingIndex] = existing.copy(mediaUris = existing.mediaUris + uri)
                                albumsChanged = true
                            }
                        } else {
                            val newIndex = updated.size
                            updated += CustomAlbum(
                                id = UUID.randomUUID().toString(),
                                name = name,
                                parentPath = "",
                                mediaUris = setOf(uri)
                            )
                            indexByLowerName[key] = newIndex
                            albumsChanged = true
                        }
                    }
                }
                if (albumsChanged) {
                    prefs[customAlbumsKey] = encodeCustomAlbums(updated)
                }
            }
        }
    }

        suspend fun ensureAlbumsAndAddMedia(albumNames: Collection<String>, uri: String) {
        if (uri.isBlank()) return
        val names = MetadataNameNormalizer.normalizeCollectionNames(albumNames)
        if (names.isEmpty()) return

        context.galleryDataStore.edit { prefs ->
            val updated = parseCustomAlbums(prefs[customAlbumsKey]).toMutableList()
            var changed = false
            names.forEach { name ->
                val existingIndex = updated.indexOfFirst { it.name.equals(name, ignoreCase = true) }
                if (existingIndex >= 0) {
                    val existing = updated[existingIndex]
                    if (uri !in existing.mediaUris) {
                        updated[existingIndex] = existing.copy(mediaUris = existing.mediaUris + uri)
                        changed = true
                    }
                } else {
                    updated += CustomAlbum(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        parentPath = "",
                        mediaUris = setOf(uri)
                    )
                    changed = true
                }
            }
            if (changed) {
                prefs[customAlbumsKey] = encodeCustomAlbums(updated)
            }
        }
    }

    suspend fun addPersonForMedia(uri: String, person: String) {
        val trimmed = person.trim()
        if (trimmed.isEmpty()) return
        context.galleryDataStore.edit { prefs ->
            val raw = prefs[mediaPeopleKey] ?: "{}"
            val obj = try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
            val arr = obj.optJSONArray(uri) ?: JSONArray()
            val existing = mutableSetOf<String>()
            for (i in 0 until arr.length()) existing.add(arr.getString(i))
            if (existing.add(trimmed)) {
                val newArr = JSONArray(existing)
                obj.put(uri, newArr)
                prefs[mediaPeopleKey] = obj.toString()
            }
        }
    }

    suspend fun restoreSnapshot(
        snapshot: BackupCollectionsSnapshot,
        replaceExisting: Boolean
    ) {
        context.galleryDataStore.edit { prefs ->
            val finalAlbums = if (replaceExisting) {
                snapshot.customAlbums
            } else {
                val merged = LinkedHashMap<String, CustomAlbum>()
                parseCustomAlbums(prefs[customAlbumsKey]).forEach { album ->
                    merged[album.fullPath.lowercase()] = album
                }
                snapshot.customAlbums.forEach { incoming ->
                    val key = incoming.fullPath.lowercase()
                    val existing = merged[key]
                    merged[key] = if (existing != null) {
                        existing.copy(mediaUris = existing.mediaUris + incoming.mediaUris)
                    } else {
                        incoming
                    }
                }
                merged.values.toList()
            }
            prefs[customAlbumsKey] = encodeCustomAlbums(finalAlbums)
            val targetFavourites = if (replaceExisting) {
                snapshot.favourites
            } else {
                (prefs[favouritesKey] ?: emptySet()) + snapshot.favourites
            }
            prefs[favouritesKey] = targetFavourites

            val targetArchive = if (replaceExisting) {
                snapshot.archive
            } else {
                (prefs[archiveKey] ?: emptySet()) + snapshot.archive
            }
            prefs[archiveKey] = targetArchive

            val mergedTags = LinkedHashMap<String, MutableSet<String>>()
            if (!replaceExisting) {
                val rawExisting = prefs[mediaTagsKey] ?: "{}"
                runCatching {
                    val obj = JSONObject(rawExisting)
                    for (key in obj.keys()) {
                        val arr = obj.optJSONArray(key) ?: continue
                        val set = LinkedHashSet<String>()
                        for (i in 0 until arr.length()) set.add(arr.optString(i, ""))
                        mergedTags[key] = MetadataNameNormalizer.normalizeTags(set).toMutableSet()
                    }
                }
            }
            snapshot.customTagsMap.forEach { (uri, tags) ->
                val clean = MetadataNameNormalizer.normalizeTags(tags)
                if (clean.isNotEmpty()) {
                    mergedTags.getOrPut(uri) { LinkedHashSet() }.addAll(clean)
                }
            }
            val tagsJson = JSONObject()
            mergedTags.forEach { (uri, tags) -> tagsJson.put(uri, JSONArray(tags.toList())) }
            prefs[mediaTagsKey] = tagsJson.toString()

            val mergedPeople = LinkedHashMap<String, MutableSet<String>>()
            if (!replaceExisting) {
                val rawExisting = prefs[mediaPeopleKey] ?: "{}"
                runCatching {
                    val obj = JSONObject(rawExisting)
                    for (key in obj.keys()) {
                        val arr = obj.optJSONArray(key) ?: continue
                        val set = LinkedHashSet<String>()
                        for (i in 0 until arr.length()) {
                            val v = arr.optString(i, "").trim()
                            if (v.isNotEmpty()) set.add(v)
                        }
                        if (set.isNotEmpty()) mergedPeople[key] = set
                    }
                }
            }
            snapshot.customPeopleMap.forEach { (uri, people) ->
                val clean = people.map { it.trim() }.filter { it.isNotEmpty() }
                if (clean.isNotEmpty()) {
                    mergedPeople.getOrPut(uri) { LinkedHashSet() }.addAll(clean)
                }
            }
            val peopleJson = JSONObject()
            mergedPeople.forEach { (uri, people) -> peopleJson.put(uri, JSONArray(people.toList())) }
            prefs[mediaPeopleKey] = peopleJson.toString()

            val targetSearches = if (replaceExisting) {
                snapshot.recentSearches
            } else {
                val existing = runCatching {
                    val raw = prefs[searchesKey]
                    if (raw != null) {
                        val arr = JSONArray(raw)
                        (0 until arr.length()).map { arr.optString(it, "") }.filter { it.isNotEmpty() }
                    } else emptyList()
                }.getOrDefault(emptyList())
                (existing + snapshot.recentSearches).distinct()
            }
            prefs[searchesKey] = JSONArray(targetSearches).toString()
        }
    }
}
