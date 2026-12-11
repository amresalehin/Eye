package com.amresalehin.emregallery.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.amresalehin.emregallery.backup.BackupCollectionsSnapshot
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.MetadataNameNormalizer
import com.amresalehin.emregallery.data.galleryDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Manages media tags, people assignments, albums, favorites, bin, archive, and recent search history.
 */
class MediaCollectionsPreferencesManager(private val context: Context) {

    private val favouritesKey = stringSetPreferencesKey("favourites")
    private val hiddenKey = stringSetPreferencesKey("hidden")
    private val binKey = stringSetPreferencesKey("bin")
    private val archiveKey = stringSetPreferencesKey("archive")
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
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    list.add(CustomAlbum(id, name, parentPath, uris))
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
            array.put(obj)
        }
        return array.toString()
    }

    val customAlbums: Flow<List<CustomAlbum>> = context.galleryDataStore.data.map { prefs ->
        parseCustomAlbums(prefs[customAlbumsKey])
    }.distinctUntilChanged()

    val customTagsMap: Flow<Map<String, Set<String>>> = context.galleryDataStore.data.map { prefs ->
        val raw = prefs[mediaTagsKey] ?: "{}"
        try {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, Set<String>>()
            for (key in obj.keys()) {
                val arr = obj.getJSONArray(key)
                val tags = (0 until arr.length()).map { arr.optString(it, "") }
                map[key] = MetadataNameNormalizer.normalizeTags(tags).toSet()
            }
            map
        } catch (e: Exception) {
            emptyMap()
        }
    }.distinctUntilChanged()

    val customPeopleMap: Flow<Map<String, Set<String>>> = context.galleryDataStore.data.map { prefs ->
        val raw = prefs[mediaPeopleKey] ?: "{}"
        try {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, Set<String>>()
            for (key in obj.keys()) {
                val arr = obj.getJSONArray(key)
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    set.add(arr.getString(i))
                }
                map[key] = set
            }
            map
        } catch (e: Exception) {
            emptyMap()
        }
    }.distinctUntilChanged()

    suspend fun saveCustomAlbums(albums: List<CustomAlbum>) {
        val encoded = encodeCustomAlbums(albums)
        context.galleryDataStore.edit { prefs ->
            prefs[customAlbumsKey] = encoded
        }
    }

    suspend fun createCustomAlbum(name: String, parentPath: String = ""): CustomAlbum {
        val newAlbum = CustomAlbum(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            parentPath = parentPath.trim(),
            mediaUris = emptySet()
        )
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            prefs[customAlbumsKey] = encodeCustomAlbums(current + newAlbum)
        }
        return newAlbum
    }

    suspend fun deleteCustomAlbum(albumId: String) {
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            prefs[customAlbumsKey] = encodeCustomAlbums(current.filterNot { it.id == albumId })
        }
    }

    suspend fun renameCustomAlbum(albumId: String, newName: String) {
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            prefs[customAlbumsKey] = encodeCustomAlbums(current.map {
                if (it.id == albumId) it.copy(name = newName.trim()) else it
            })
        }
    }

    suspend fun addMediaToCustomAlbum(albumId: String, uri: String) {
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            prefs[customAlbumsKey] = encodeCustomAlbums(current.map {
                if (it.id == albumId) it.copy(mediaUris = it.mediaUris + uri) else it
            })
        }
    }

    suspend fun removeMediaFromCustomAlbum(albumId: String, uri: String) {
        context.galleryDataStore.edit { prefs ->
            val current = parseCustomAlbums(prefs[customAlbumsKey])
            prefs[customAlbumsKey] = encodeCustomAlbums(current.map {
                if (it.id == albumId) it.copy(mediaUris = it.mediaUris - uri) else it
            })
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
            val trimmed = list.take(20)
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

    suspend fun ensureAlbumAndAddMedia(albumName: String, uri: String) {
        ensureAlbumsAndAddMedia(listOf(albumName), uri)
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
                        val arr = obj.getJSONArray(key)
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
                        val arr = obj.getJSONArray(key)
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
                snapshot.recentSearches.take(20)
            } else {
                val existing = runCatching {
                    val raw = prefs[searchesKey]
                    if (raw != null) {
                        val arr = JSONArray(raw)
                        (0 until arr.length()).map { arr.optString(it, "") }.filter { it.isNotEmpty() }
                    } else emptyList()
                }.getOrDefault(emptyList())
                (existing + snapshot.recentSearches).distinct().take(20)
            }
            prefs[searchesKey] = JSONArray(targetSearches).toString()
        }
    }
}
