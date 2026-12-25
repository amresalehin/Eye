package com.amresalehin.emregallery.studio.backup

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/**
 * Resolves archived media URIs onto the current device's MediaStore library using a 4-tier
 * portable fingerprint matcher so intelligence databases and albums survive phone migrations
 * and clean reinstalls where MediaStore numeric IDs change.
 */
object BackupUriRemapper {

    private const val DATE_TAKEN_TOLERANCE_MS = 2_000L

    fun normalizeRelativePath(path: String): String =
        path.trim()
            .replace('\\', '/')
            .trim('/')
            .lowercase(Locale.ROOT)

    private fun normalizeName(name: String): String =
        name.trim().lowercase(Locale.ROOT)

    fun buildRemap(
        archivedFingerprints: Map<String, MediaFingerprint>,
        currentMedia: List<MediaItem>
    ): UriRemapResult {
        if (archivedFingerprints.isEmpty()) {
            return UriRemapResult(emptyMap(), 0, 0, 0)
        }

        val byUri = HashMap<String, MediaItem>(currentMedia.size)
        val byPathNameSize = HashMap<Triple<String, String, Long>, MutableList<MediaItem>>(currentMedia.size)
        val byNameSize = HashMap<Pair<String, Long>, MutableList<MediaItem>>(currentMedia.size)
        val byPathName = HashMap<Pair<String, String>, MutableList<MediaItem>>(currentMedia.size)

        for (item in currentMedia) {
            byUri[item.uri] = item
            val normPath = normalizeRelativePath(item.relativePath)
            val normName = normalizeName(item.name)
            if (item.sizeBytes > 0L) {
                byPathNameSize.getOrPut(Triple(normPath, normName, item.sizeBytes)) { mutableListOf() }.add(item)
                byNameSize.getOrPut(Pair(normName, item.sizeBytes)) { mutableListOf() }.add(item)
            }
            if (normPath.isNotEmpty() && normName.isNotEmpty()) {
                byPathName.getOrPut(Pair(normPath, normName)) { mutableListOf() }.add(item)
            }
        }

        val uriMap = LinkedHashMap<String, String>()
        var exactCount = 0
        var remappedCount = 0
        var unmatchedCount = 0

        for ((oldUri, fp) in archivedFingerprints) {
            val normName = normalizeName(fp.name)
            val normPath = normalizeRelativePath(fp.relativePath)

            // Tier 1: Exact URI already exists on this device with matching filename.
            val exactItem = byUri[oldUri]
            if (exactItem != null && (normName.isEmpty() || normalizeName(exactItem.name) == normName)) {
                exactCount++
                continue
            }

            // Tier 2: Normalized relativePath + filename + exact byte size.
            var matched: MediaItem? = if (fp.sizeBytes > 0L) {
                pickBestCandidate(
                    byPathNameSize[Triple(normPath, normName, fp.sizeBytes)],
                    fp.dateTakenMillis
                )
            } else null

            // Tier 3: Filename + exact byte size + dateTaken within tolerance (handles folder moves).
            if (matched == null && fp.sizeBytes > 0L && fp.dateTakenMillis > 0L) {
                val candidates = byNameSize[Pair(normName, fp.sizeBytes)]
                matched = candidates
                    ?.filter { it.dateTakenMillis > 0L && abs(it.dateTakenMillis - fp.dateTakenMillis) <= DATE_TAKEN_TOLERANCE_MS }
                    ?.minByOrNull { abs(it.dateTakenMillis - fp.dateTakenMillis) }
            }

            // Tier 4: Unique filename + exact byte size, or unique relativePath + filename if size unknown.
            if (matched == null && fp.sizeBytes > 0L) {
                val candidates = byNameSize[Pair(normName, fp.sizeBytes)]
                if (candidates != null && candidates.size == 1) {
                    matched = candidates.first()
                }
            }
            if (matched == null && normPath.isNotEmpty() && normName.isNotEmpty()) {
                val candidates = byPathName[Pair(normPath, normName)]
                if (candidates != null && candidates.size == 1) {
                    matched = candidates.first()
                }
            }

            if (matched != null) {
                if (matched.uri == oldUri) {
                    exactCount++
                } else {
                    uriMap[oldUri] = matched.uri
                    remappedCount++
                }
            } else {
                unmatchedCount++
            }
        }

        return UriRemapResult(
            uriMap = uriMap,
            exactCount = exactCount,
            remappedCount = remappedCount,
            unmatchedCount = unmatchedCount
        )
    }

    private fun pickBestCandidate(candidates: List<MediaItem>?, targetDateTakenMillis: Long): MediaItem? {
        if (candidates.isNullOrEmpty()) return null
        if (candidates.size == 1) return candidates.first()
        if (targetDateTakenMillis <= 0L) return candidates.first()
        return candidates.minByOrNull { abs(it.dateTakenMillis - targetDateTakenMillis) }
    }

    /**
     * Rewrites FaceClusterStore composite face IDs of the form `<engineId>#<mediaUri>#<faceIndex>`.
     */
    fun rewriteFaceId(faceId: String?, uriMap: Map<String, String>): String? {
        if (faceId.isNullOrBlank() || uriMap.isEmpty()) return faceId
        val pipeIdx = faceId.indexOf('|')
        if (pipeIdx > 0) {
            val hashAfterPipe = faceId.lastIndexOf('#')
            if (hashAfterPipe > pipeIdx + 1) {
                val enginePrefix = faceId.substring(0, pipeIdx)
                val embeddedUri = faceId.substring(pipeIdx + 1, hashAfterPipe)
                val newUri = uriMap[embeddedUri] ?: return faceId
                val indexSuffix = faceId.substring(hashAfterPipe + 1)
                return "$enginePrefix|$newUri#$indexSuffix"
            }
        }
        val firstHash = faceId.indexOf('#')
        val lastHash = faceId.lastIndexOf('#')
        if (firstHash <= 0 || lastHash <= 0) return faceId
        if (firstHash == lastHash) {
            // 2-part format: <mediaUri>#<faceIndex>
            val embeddedUri = faceId.substring(0, firstHash)
            val newUri = uriMap[embeddedUri] ?: return faceId
            val indexSuffix = faceId.substring(firstHash + 1)
            return "$newUri#$indexSuffix"
        }
        val middle = faceId.substring(firstHash + 1, lastHash)
        val enginePrefix = faceId.substring(0, firstHash)
        val indexSuffix = faceId.substring(lastHash + 1)
        if (middle.startsWith("pet#")) {
            // 4-part format: <engineId>#pet#<mediaUri>#<petIndex>
            val petUri = middle.removePrefix("pet#")
            val newUri = uriMap[petUri] ?: return faceId
            return "$enginePrefix#pet#$newUri#$indexSuffix"
        }
        val newUri = uriMap[middle] ?: return faceId
        return "$enginePrefix#$newUri#$indexSuffix"
    }
}

/**
 * JSON serialization & URI remapping for portable backup manifests, media fingerprints,
 * and user collections.
 */
object BackupJsonCodec {

    fun encodeManifest(manifest: BackupManifest): String {
        val obj = JSONObject()
        obj.put("formatVersion", manifest.formatVersion)
        obj.put("createdAtMillis", manifest.createdAtMillis)
        obj.put("appVersionName", manifest.appVersionName)
        obj.put("deviceModel", manifest.deviceModel)
        obj.put("encrypted", manifest.encrypted)
        obj.put("categories", JSONArray(manifest.categories))
        obj.put("databaseFiles", JSONArray(manifest.databaseFiles))
        obj.put("mediaFingerprintCount", manifest.mediaFingerprintCount)
        val countsObj = JSONObject()
        manifest.summaryCounts.forEach { (k, v) -> countsObj.put(k, v) }
        obj.put("summaryCounts", countsObj)
        return obj.toString(2)
    }

    fun decodeManifest(raw: String): BackupManifest {
        val obj = JSONObject(raw)
        val categories = mutableListOf<String>()
        val catArr = obj.optJSONArray("categories")
        if (catArr != null) {
            for (i in 0 until catArr.length()) categories.add(catArr.getString(i))
        }
        val dbFiles = mutableListOf<String>()
        val dbArr = obj.optJSONArray("databaseFiles")
        if (dbArr != null) {
            for (i in 0 until dbArr.length()) dbFiles.add(dbArr.getString(i))
        }
        val counts = mutableMapOf<String, Int>()
        val countsObj = obj.optJSONObject("summaryCounts")
        if (countsObj != null) {
            for (key in countsObj.keys()) {
                counts[key] = countsObj.optInt(key, 0)
            }
        }
        return BackupManifest(
            formatVersion = obj.optInt("formatVersion", 1),
            createdAtMillis = obj.optLong("createdAtMillis", 0L),
            appVersionName = obj.optString("appVersionName", ""),
            deviceModel = obj.optString("deviceModel", "Unknown"),
            encrypted = obj.optBoolean("encrypted", false),
            categories = categories,
            databaseFiles = dbFiles,
            mediaFingerprintCount = obj.optInt("mediaFingerprintCount", 0),
            summaryCounts = counts
        )
    }

    fun encodeMediaFingerprints(entries: Map<String, MediaFingerprint>): String {
        val root = JSONObject()
        root.put("version", 1)
        val entriesObj = JSONObject()
        for ((uri, fp) in entries) {
            val itemObj = JSONObject()
            itemObj.put("name", fp.name)
            itemObj.put("relativePath", fp.relativePath)
            itemObj.put("sizeBytes", fp.sizeBytes)
            itemObj.put("dateTakenMillis", fp.dateTakenMillis)
            itemObj.put("dateModifiedSeconds", fp.dateModifiedSeconds)
            if (fp.mimeType != null) itemObj.put("mimeType", fp.mimeType)
            entriesObj.put(uri, itemObj)
        }
        root.put("entries", entriesObj)
        return root.toString()
    }

    fun decodeMediaFingerprints(raw: String): Map<String, MediaFingerprint> {
        val root = JSONObject(raw)
        val entriesObj = root.optJSONObject("entries") ?: return emptyMap()
        val result = LinkedHashMap<String, MediaFingerprint>(entriesObj.length())
        for (uri in entriesObj.keys()) {
            val obj = entriesObj.optJSONObject(uri) ?: continue
            result[uri] = MediaFingerprint(
                uri = uri,
                name = obj.optString("name", ""),
                relativePath = obj.optString("relativePath", ""),
                sizeBytes = obj.optLong("sizeBytes", 0L),
                dateTakenMillis = obj.optLong("dateTakenMillis", 0L),
                dateModifiedSeconds = obj.optLong("dateModifiedSeconds", 0L),
                mimeType = obj.optString("mimeType", "").takeIf { it.isNotEmpty() }
            )
        }
        return result
    }

    fun encodeCollections(snapshot: BackupCollectionsSnapshot): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("favourites", JSONArray(snapshot.favourites.toList()))
        root.put("archive", JSONArray(snapshot.archive.toList()))
        root.put("recentSearches", JSONArray(snapshot.recentSearches))

        val albumsArr = JSONArray()
        for (album in snapshot.customAlbums) {
            val albumObj = JSONObject()
            albumObj.put("id", album.id)
            albumObj.put("name", album.name)
            albumObj.put("parentPath", album.parentPath)
            albumObj.put("mediaUris", JSONArray(album.mediaUris.toList()))
            albumsArr.put(albumObj)
        }
        root.put("customAlbums", albumsArr)

        val tagsObj = JSONObject()
        for ((uri, tags) in snapshot.customTagsMap) {
            tagsObj.put(uri, JSONArray(tags.toList()))
        }
        root.put("customTagsMap", tagsObj)

        val peopleObj = JSONObject()
        for ((uri, people) in snapshot.customPeopleMap) {
            peopleObj.put(uri, JSONArray(people.toList()))
        }
        root.put("customPeopleMap", peopleObj)

        return root.toString()
    }

    fun decodeCollections(raw: String): BackupCollectionsSnapshot {
        val root = JSONObject(raw)
        fun readStringSet(key: String): Set<String> {
            val arr = root.optJSONArray(key) ?: return emptySet()
            return buildSet {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "")
                    if (v.isNotEmpty()) add(v)
                }
            }
        }
        fun readStringList(key: String): List<String> {
            val arr = root.optJSONArray(key) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "")
                    if (v.isNotEmpty()) add(v)
                }
            }
        }
        fun readUriMap(key: String): Map<String, Set<String>> {
            val obj = root.optJSONObject(key) ?: return emptyMap()
            val map = LinkedHashMap<String, Set<String>>()
            for (uri in obj.keys()) {
                val arr = obj.optJSONArray(uri) ?: continue
                val set = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "")
                    if (v.isNotEmpty()) set.add(v)
                }
                if (set.isNotEmpty()) map[uri] = set
            }
            return map
        }

        val albums = mutableListOf<CustomAlbum>()
        val albumsArr = root.optJSONArray("customAlbums")
        if (albumsArr != null) {
            for (i in 0 until albumsArr.length()) {
                val obj = albumsArr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "")
                val name = obj.optString("name", "")
                val parentPath = obj.optString("parentPath", "")
                val urisArr = obj.optJSONArray("mediaUris")
                val uris = LinkedHashSet<String>()
                if (urisArr != null) {
                    for (j in 0 until urisArr.length()) {
                        val u = urisArr.optString(j, "")
                        if (u.isNotEmpty()) uris.add(u)
                    }
                }
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    albums.add(CustomAlbum(id = id, name = name, parentPath = parentPath, mediaUris = uris))
                }
            }
        }

        return BackupCollectionsSnapshot(
            favourites = readStringSet("favourites"),
            archive = readStringSet("archive"),
            customAlbums = albums,
            customTagsMap = readUriMap("customTagsMap"),
            customPeopleMap = readUriMap("customPeopleMap"),
            recentSearches = readStringList("recentSearches")
        )
    }

    fun remapCollections(
        snapshot: BackupCollectionsSnapshot,
        uriMap: Map<String, String>
    ): BackupCollectionsSnapshot {
        if (uriMap.isEmpty()) return snapshot
        fun mapUri(uri: String): String = uriMap[uri] ?: uri
        fun remapUriMap(source: Map<String, Set<String>>): Map<String, Set<String>> {
            val merged = LinkedHashMap<String, MutableSet<String>>()
            for ((uri, values) in source) {
                val target = mapUri(uri)
                merged.getOrPut(target) { LinkedHashSet() }.addAll(values)
            }
            return merged
        }
        return BackupCollectionsSnapshot(
            favourites = snapshot.favourites.map(::mapUri).toSet(),
            archive = snapshot.archive.map(::mapUri).toSet(),
            customAlbums = snapshot.customAlbums.map { album ->
                album.copy(mediaUris = album.mediaUris.map(::mapUri).toSet())
            },
            customTagsMap = remapUriMap(snapshot.customTagsMap),
            customPeopleMap = remapUriMap(snapshot.customPeopleMap),
            recentSearches = snapshot.recentSearches
        )
    }
}
