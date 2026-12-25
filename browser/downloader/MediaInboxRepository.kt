package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.amresalehin.emregallery.core.media.DeliveryProtocol
import com.amresalehin.emregallery.core.media.LiveStatus
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.media.MediaKind
import com.amresalehin.emregallery.search.FuzzySearchMatcher

data class MediaInboxItem(
    val id: String,
    val title: String,
    val localUri: String,
    val sourceUrl: String,
    val isVideo: Boolean,
    val isAudio: Boolean = false,
    val isStream: Boolean = false,
    val format: String = "",
    val sizeBytes: Long = 0L,
    val dateAddedMillis: Long = System.currentTimeMillis(),
    val thumbnailUri: String? = null,
    val durationMillis: Long? = null,
    val mediaKind: MediaKind = MediaKind.infer(localUri, null, isVideo, isAudio, isStream),
    val deliveryProtocol: DeliveryProtocol = DeliveryProtocol.infer(sourceUrl, null, isStream),
    val liveStatus: LiveStatus = LiveStatus.UNKNOWN
)

data class MediaInboxStack(
    val id: String,
    val title: String,
    val sourceDomain: String,
    val sourceUrl: String,
    val items: List<MediaInboxItem>,
    val timestampMillis: Long = System.currentTimeMillis(),
    val description: String = ""
)

/**
 * Returns actual still-image sources for a saved media item.
 *
 * A downloaded video path is never treated as a thumbnail. YouTube videos get
 * a stable i.ytimg.com fallback when no captured/generated poster is available.
 */
fun resolveMediaInboxThumbnailCandidates(item: MediaInboxItem): List<String> {
    val videoAndAudioExtensions = setOf(
        "mp4", "m4v", "webm", "mkv", "mov", "avi", "flv", "3gp", "ts",
        "m3u8", "mpd", "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac"
    )

    fun isStillImageCandidate(value: String): Boolean {
        val clean = value.substringBefore('?').substringBefore('#')
        val extension = clean.substringAfterLast('.', "").lowercase()
        return value.isNotBlank() &&
            !MediaClassifier.isStreamManifestUrl(value) &&
            extension !in videoAndAudioExtensions
    }

    val candidates = mutableListOf<String>()
    item.thumbnailUri?.trim()?.takeIf { thumbnail ->
        isStillImageCandidate(thumbnail) &&
            !(item.mediaKind == MediaKind.VIDEO && thumbnail == item.localUri)
    }?.let(candidates::add)

    if (item.mediaKind == MediaKind.VIDEO) {
        val youtubeId = MediaClassifier.extractYouTubeVideoId(item.sourceUrl)
        if (youtubeId != null) {
            candidates += "https://i.ytimg.com/vi/$youtubeId/hqdefault.jpg"
        }
    } else if (item.mediaKind == MediaKind.IMAGE) {
        item.localUri.trim().takeIf(::isStillImageCandidate)?.let(candidates::add)
        item.sourceUrl.trim().takeIf(::isStillImageCandidate)?.let(candidates::add)
    }

    return candidates.distinct()
}

/**
 * Searches only media that has a local URI in the saved library.
 *
 * Collection metadata remains searchable, while individual downloads can also be
 * found by title, format, source URL, or the local file name.
 */
fun filterSavedMediaStacks(
    stacks: List<MediaInboxStack>,
    query: String
): List<MediaInboxStack> {
    val savedStacks = stacks.filter { stack ->
        stack.items.any { item -> item.localUri.isNotBlank() }
    }
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return savedStacks

    return savedStacks.filter { stack ->
        val stackMatches = FuzzySearchMatcher.matchesAny(
            normalizedQuery,
            stack.title,
            stack.sourceDomain,
            stack.sourceUrl,
            stack.description
        )

        val downloadedItemMatches = if (stackMatches) {
            true
        } else {
            stack.items
                .asSequence()
                .filter { item -> item.localUri.isNotBlank() }
                .any { item ->
                    val localFileName = item.localUri
                        .substringBefore('?')
                        .substringBefore('#')
                        .substringAfterLast('/')
                    FuzzySearchMatcher.matchesAny(
                        normalizedQuery,
                        item.title,
                        item.format,
                        item.sourceUrl,
                        item.localUri,
                        localFileName
                    )
                }
        }

        stackMatches || downloadedItemMatches
    }
}

class MediaInboxRepository(private val context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("media_inbox_prefs", Context.MODE_PRIVATE)

    private val _stacks = MutableStateFlow<List<MediaInboxStack>>(emptyList())
    val stacks: StateFlow<List<MediaInboxStack>> = _stacks.asStateFlow()

    init {
        loadStacks()
    }

    private fun loadStacks() {
        val rawJson = prefs.getString(KEY_STACKS_JSON, null)
        if (rawJson.isNullOrBlank()) {
            _stacks.value = emptyList()
            return
        }

        try {
            val jsonArray = JSONArray(rawJson)
            val list = mutableListOf<MediaInboxStack>()
            for (i in 0 until jsonArray.length()) {
                val stackObj = jsonArray.getJSONObject(i)
                val id = stackObj.getString("id")
                val title = stackObj.optString("title", "Untitled Stack")
                val sourceDomain = stackObj.optString("sourceDomain", "")
                val sourceUrl = stackObj.optString("sourceUrl", "")
                val timestamp = stackObj.optLong("timestampMillis", System.currentTimeMillis())
                val description = stackObj.optString("description", "")

                val itemsArray = stackObj.optJSONArray("items") ?: JSONArray()
                val itemsList = mutableListOf<MediaInboxItem>()
                for (j in 0 until itemsArray.length()) {
                    val itmObj = itemsArray.getJSONObject(j)
                    itemsList.add(
                        MediaInboxItem(
                            id = itmObj.getString("id"),
                            title = itmObj.optString("title", "Media"),
                            localUri = itmObj.getString("localUri"),
                            sourceUrl = itmObj.optString("sourceUrl", ""),
                            thumbnailUri = itmObj.optString("thumbnailUri").takeIf { it.isNotBlank() },
                            durationMillis = itmObj.optLong("durationMillis", -1L).takeIf { it > 0L },
                            isVideo = itmObj.optBoolean("isVideo", false),
                            isAudio = itmObj.optBoolean("isAudio", false),
                            isStream = itmObj.optBoolean("isStream", false),
                            format = itmObj.optString("format", ""),
                            mediaKind = MediaKind.fromStorage(itmObj.optString("mediaKind"), MediaKind.infer(
                                itmObj.optString("localUri"), null,
                                itmObj.optBoolean("isVideo", false), itmObj.optBoolean("isAudio", false),
                                itmObj.optBoolean("isStream", false)
                            )),
                            deliveryProtocol = DeliveryProtocol.fromStorage(
                                itmObj.optString("deliveryProtocol"),
                                DeliveryProtocol.infer(itmObj.optString("sourceUrl"), null, itmObj.optBoolean("isStream", false))
                            ),
                            liveStatus = LiveStatus.fromStorage(itmObj.optString("liveStatus")),
                            sizeBytes = itmObj.optLong("sizeBytes", 0L),
                            dateAddedMillis = itmObj.optLong("dateAddedMillis", timestamp)
                        )
                    )
                }

                list.add(
                    MediaInboxStack(
                        id = id,
                        title = title,
                        sourceDomain = sourceDomain,
                        sourceUrl = sourceUrl,
                        items = itemsList,
                        timestampMillis = timestamp,
                        description = description
                    )
                )
            }
            val consolidated = consolidateStacks(list)
            _stacks.value = consolidated
            if (consolidated.size != list.size) {
                persist()
            }
        } catch (e: Exception) {
            _stacks.value = emptyList()
        }
    }

    private fun consolidateStacks(rawList: List<MediaInboxStack>): List<MediaInboxStack> {
        if (rawList.size <= 1) return rawList
        val merged = mutableListOf<MediaInboxStack>()
        for (stack in rawList) {
            val existingIndex = merged.indexOfFirst { existing ->
                when {
                    existing.id == stack.id -> true
                    existing.sourceUrl.isNotBlank() && stack.sourceUrl.isNotBlank() && existing.sourceUrl == stack.sourceUrl -> true
                    else -> false
                }
            }
            if (existingIndex >= 0) {
                val existing = merged[existingIndex]
                val existingKeys = existing.items.map { it.id to it.localUri }.toSet()
                val newItems = stack.items.filter { (it.id to it.localUri) !in existingKeys }
                merged[existingIndex] = existing.copy(
                    items = existing.items + newItems,
                    timestampMillis = maxOf(existing.timestampMillis, stack.timestampMillis),
                    sourceUrl = if (existing.sourceUrl.isNotBlank()) existing.sourceUrl else stack.sourceUrl,
                    sourceDomain = if (existing.sourceDomain.isNotBlank()) existing.sourceDomain else stack.sourceDomain
                )
            } else {
                merged.add(stack)
            }
        }
        return merged
    }

    private fun persist() {
        try {
            val jsonArray = JSONArray()
            _stacks.value.forEach { stack ->
                val stackObj = JSONObject().apply {
                    put("id", stack.id)
                    put("title", stack.title)
                    put("sourceDomain", stack.sourceDomain)
                    put("sourceUrl", stack.sourceUrl)
                    put("timestampMillis", stack.timestampMillis)
                    put("description", stack.description)

                    val itemsArr = JSONArray()
                    stack.items.forEach { itm ->
                        val itmObj = JSONObject().apply {
                            put("id", itm.id)
                            put("title", itm.title)
                            put("localUri", itm.localUri)
                            put("sourceUrl", itm.sourceUrl)
                            put("thumbnailUri", itm.thumbnailUri ?: "")
                            put("durationMillis", itm.durationMillis ?: -1L)
                            put("isVideo", itm.isVideo)
                            put("isAudio", itm.isAudio)
                            put("isStream", itm.isStream)
                            put("format", itm.format)
                            put("mediaKind", itm.mediaKind.name)
                            put("deliveryProtocol", itm.deliveryProtocol.name)
                            put("liveStatus", itm.liveStatus.name)
                            put("sizeBytes", itm.sizeBytes)
                            put("dateAddedMillis", itm.dateAddedMillis)
                        }
                        itemsArr.put(itmObj)
                    }
                    put("items", itemsArr)
                }
                jsonArray.put(stackObj)
            }
            prefs.edit().putString(KEY_STACKS_JSON, jsonArray.toString()).apply()
        } catch (e: Exception) {
            // Log or ignore
        }
    }

    fun addStack(stack: MediaInboxStack) {
        val updated = listOf(stack) + _stacks.value.filter { it.id != stack.id }
        _stacks.value = consolidateStacks(updated)
        persist()
    }

    @Synchronized
    fun addItemToStack(
        stackId: String,
        item: MediaInboxItem,
        stackTitle: String,
        sourceDomain: String,
        sourceUrl: String
    ) {
        val current = _stacks.value.toMutableList()
        // 1. Try to find existing stack by stackId
        var existingIndex = current.indexOfFirst { it.id == stackId }
        // 2. If not found by stackId, match strictly by sourceUrl if non-blank
        if (existingIndex < 0 && sourceUrl.isNotBlank()) {
            existingIndex = current.indexOfFirst { it.sourceUrl == sourceUrl }
        }

        if (existingIndex >= 0) {
            val existing = current[existingIndex]
            // When replacing an item with the same sourceUrl or id, delete old file on disk if path changed
            val replacedItems = existing.items.filter {
                (it.id == item.id || (it.sourceUrl.isNotBlank() && it.sourceUrl == item.sourceUrl)) && it.localUri != item.localUri
            }
            for (oldItem in replacedItems) {
                runCatching {
                    val path = oldItem.localUri.removePrefix("file://")
                    val file = File(path)
                    if (file.exists()) file.delete()
                    val thumbnail = oldItem.thumbnailUri
                    if (!thumbnail.isNullOrBlank() && (thumbnail.startsWith("/") || thumbnail.startsWith("file://"))) {
                        val thumbnailFile = File(thumbnail.removePrefix("file://"))
                        if (thumbnailFile.exists()) thumbnailFile.delete()
                    }
                }
            }

            val updatedItems = existing.items.filter {
                it.id != item.id && (it.sourceUrl.isBlank() || it.sourceUrl != item.sourceUrl) && it.localUri != item.localUri
            } + item
            current[existingIndex] = existing.copy(
                items = updatedItems,
                timestampMillis = System.currentTimeMillis()
            )
        } else {
            val newStack = MediaInboxStack(
                id = stackId.ifBlank { "stack_${System.currentTimeMillis()}" },
                title = stackTitle.ifBlank { sourceDomain.ifBlank { "Discovered Media" } },
                sourceDomain = sourceDomain,
                sourceUrl = sourceUrl,
                items = listOf(item),
                timestampMillis = System.currentTimeMillis()
            )
            current.add(0, newStack)
        }
        _stacks.value = consolidateStacks(current)
        persist()
    }

    fun deleteStack(stackId: String) {
        // Also cleanup local files
        val stack = _stacks.value.firstOrNull { it.id == stackId }
        stack?.items?.forEach { item ->
            try {
                if (item.localUri.startsWith("file://") || item.localUri.startsWith("/")) {
                    val path = item.localUri.removePrefix("file://")
                    val file = File(path)
                    if (file.exists()) file.delete()
                }
                val thumbnail = item.thumbnailUri
                if (!thumbnail.isNullOrBlank() && (thumbnail.startsWith("/") || thumbnail.startsWith("file://"))) {
                    val thumbnailFile = File(thumbnail.removePrefix("file://"))
                    if (thumbnailFile.exists()) thumbnailFile.delete()
                }
            } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; runCatching { android.util.Log.w("MediaInboxRepository", "Suppressed exception: ${e.message}", e) } }
        }
        _stacks.value = _stacks.value.filter { it.id != stackId }
        persist()
    }

    fun clearAll() {
        _stacks.value.forEach { stack ->
            stack.items.forEach { item ->
                try {
                    val path = item.localUri.removePrefix("file://")
                    val file = File(path)
                    if (file.exists()) file.delete()
                    val thumbnail = item.thumbnailUri
                    if (!thumbnail.isNullOrBlank() && (thumbnail.startsWith("/") || thumbnail.startsWith("file://"))) {
                        val thumbnailFile = File(thumbnail.removePrefix("file://"))
                        if (thumbnailFile.exists()) thumbnailFile.delete()
                    }
                } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; runCatching { android.util.Log.w("MediaInboxRepository", "Suppressed exception: ${e.message}", e) } }
            }
        }
        _stacks.value = emptyList()
        prefs.edit().remove(KEY_STACKS_JSON).apply()
    }

    companion object {
        private const val KEY_STACKS_JSON = "inbox_stacks_json"

        @Volatile
        private var INSTANCE: MediaInboxRepository? = null

        fun getInstance(context: Context): MediaInboxRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: MediaInboxRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
