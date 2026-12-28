package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import com.amresalehin.emregallery.core.media.MediaClassifier

/**
 * Manages persistent media downloads through Android Jetpack WorkManager.
 * Schedules, tracks, and cancels background downloads with network constraints.
 * Keys unique work by deduped URL and avoids blocking the Main thread on WorkManager futures.
 */
object DownloadQueueManager {

    fun buildNetworkConstraints(context: Context, requiresNetwork: Boolean = true): Constraints {
        val wifiOnly = com.amresalehin.emregallery.core.preferences.DownloaderPreferencesManager.isWifiOnlySync(context)
        val requiredNetwork = when {
            !requiresNetwork -> NetworkType.NOT_REQUIRED
            wifiOnly -> NetworkType.UNMETERED
            else -> NetworkType.CONNECTED
        }
        return Constraints.Builder()
            .setRequiredNetworkType(requiredNetwork)
            .build()
    }

    private val _inMemoryDownloading = kotlinx.coroutines.flow.MutableStateFlow(false)
    val inMemoryDownloading: kotlinx.coroutines.flow.StateFlow<Boolean> = _inMemoryDownloading

    private val activeDownloadCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val activeItemIds = ConcurrentHashMap.newKeySet<String>()
    private val activeWorkIdsByUniqueName = ConcurrentHashMap<String, UUID>()
    private val uniqueNameByItemId = ConcurrentHashMap<String, String>()

    fun isDownloading(itemId: String): Boolean {
        if (activeItemIds.contains(itemId)) return true
        val activity = DownloadActivityManager.activities.value.firstOrNull { it.id == itemId }
        return activity?.status == DownloadActivityStatus.DOWNLOADING || activity?.status == DownloadActivityStatus.RETRYING
    }

    fun markDownloadStarted(count: Int = 1, itemId: String? = null) {
        val added = itemId == null || activeItemIds.add(itemId)
        if (added) {
            activeDownloadCount.addAndGet(count)
        }
        _inMemoryDownloading.value = activeItemIds.isNotEmpty() || activeDownloadCount.get() > 0
    }

    fun markDownloadCompleted(itemId: String? = null, workId: UUID? = null) {
        val shouldDecrement = if (itemId != null) {
            if (workId != null) {
                val uniqueName = uniqueNameByItemId[itemId] ?: return
                if (!activeWorkIdsByUniqueName.remove(uniqueName, workId)) {
                    return
                }
                uniqueNameByItemId.remove(itemId, uniqueName)
                activeItemIds.remove(itemId)
            } else {
                val removed = activeItemIds.remove(itemId)
                uniqueNameByItemId.remove(itemId)?.let { uniqueName ->
                    activeWorkIdsByUniqueName.remove(uniqueName)
                }
                removed
            }
        } else {
            true
        }
        if (!shouldDecrement) return
        val remaining = activeDownloadCount.decrementAndGet()
        if (remaining <= 0) {
            activeDownloadCount.set(0)
            _inMemoryDownloading.value = false
        }
    }

    private val ESSENTIAL_HEADER_NAMES = setOf("cookie", "authorization", "referer", "user-agent", "origin")
    private const val MAX_COOKIE_HEADER_LENGTH = 6144
    private const val MAX_OTHER_HEADER_LENGTH = 4096
    private const val MAX_TOTAL_HEADERS_JSON_LENGTH = 8192

    private fun serializeHeaders(headers: Map<String, String>): String? {
        if (headers.isEmpty()) return null
        return runCatching {
            val kept = LinkedHashMap<String, String>()
            headers.forEach { (k, v) ->
                val cap = if (k.equals("Cookie", ignoreCase = true)) MAX_COOKIE_HEADER_LENGTH else MAX_OTHER_HEADER_LENGTH
                if (v.length <= cap) {
                    kept[k] = v
                }
            }
            if (kept.isEmpty()) return@runCatching null

            fun toJsonString(map: Map<String, String>): String {
                val json = JSONObject()
                map.forEach { (k, v) -> json.put(k, v) }
                return json.toString()
            }

            var serialized = toJsonString(kept)
            while (serialized.length > MAX_TOTAL_HEADERS_JSON_LENGTH && kept.isNotEmpty()) {
                val dropKey = kept.entries
                    .filter { it.key.lowercase(Locale.ROOT) !in ESSENTIAL_HEADER_NAMES }
                    .maxByOrNull { it.key.length + it.value.length }
                    ?.key
                    ?: kept.entries.maxByOrNull { it.key.length + it.value.length }?.key
                    ?: break
                kept.remove(dropKey)
                if (kept.isEmpty()) return@runCatching null
                serialized = toJsonString(kept)
            }
            serialized.takeIf { kept.isNotEmpty() && it.length <= MAX_TOTAL_HEADERS_JSON_LENGTH }
        }.getOrNull()
    }

    fun enqueueDownload(
        context: Context,
        item: ScrapedMediaItem,
        referer: String? = null,
        stackId: String? = null,
        stackTitle: String? = null,
        sourceDomain: String? = null,
        sourceUrl: String? = null,
        isRetry: Boolean = false
    ): UUID {
        val sId = stackId ?: "stack_${System.currentTimeMillis()}"
        val sTitle = stackTitle ?: sourceDomain ?: "Discovered Media"
        val domain = sourceDomain ?: ""
        val url = sourceUrl ?: item.url
        val headersJson = serializeHeaders(item.downloadHeaders)

        val inputData = Data.Builder()
            .putString(MediaDownloadWorker.KEY_MEDIA_URL, item.url)
            .putString(MediaDownloadWorker.KEY_FILE_NAME, item.title)
            .putString(MediaDownloadWorker.KEY_REFERER, referer)
            .putString(MediaDownloadWorker.KEY_ITEM_ID, item.id)
            .putString(MediaDownloadWorker.KEY_TITLE, item.title)
            .putBoolean(MediaDownloadWorker.KEY_IS_VIDEO, item.isVideo)
            .putBoolean(MediaDownloadWorker.KEY_IS_AUDIO, item.isAudio)
            .putBoolean(MediaDownloadWorker.KEY_IS_STREAM, item.isStream)
            .putString(MediaDownloadWorker.KEY_FORMAT, item.format)
            .putString(MediaDownloadWorker.KEY_MEDIA_KIND, item.mediaKind.name)
            .putString(MediaDownloadWorker.KEY_DELIVERY_PROTOCOL, item.deliveryProtocol.name)
            .putString(MediaDownloadWorker.KEY_LIVE_STATUS, item.liveStatus.name)
            .putString(MediaDownloadWorker.KEY_THUMBNAIL_URL, item.thumbnailUrl ?: "")
            .putLong(MediaDownloadWorker.KEY_DURATION_MILLIS, item.durationMillis ?: -1L)
            .putString(MediaDownloadWorker.KEY_STACK_ID, sId)
            .putString(MediaDownloadWorker.KEY_STACK_TITLE, sTitle)
            .putString(MediaDownloadWorker.KEY_SOURCE_DOMAIN, domain)
            .putString(MediaDownloadWorker.KEY_SOURCE_URL, url)
            .putString(MediaDownloadWorker.KEY_SOURCE_ENGINE, item.provenance.extractorEngine)
            .apply {
                if (!headersJson.isNullOrBlank()) {
                    putString(MediaDownloadWorker.KEY_HEADERS_JSON, headersJson)
                }
            }
            .build()

        val request = OneTimeWorkRequestBuilder<MediaDownloadWorker>()
            .setConstraints(buildNetworkConstraints(context, requiresNetwork = !item.url.startsWith("file:", ignoreCase = true)))
            .setInputData(inputData)
            .addTag(MediaDownloadWorker.WORK_TAG_DOWNLOAD)
            .addTag("item_${item.id}")
            .build()

        val dedupKey = MediaClassifier.deduplicationKey(item.url)
        val uniqueWorkName = "download_${dedupKey.hashCode() and 0x7fffffff}"

        val workManager = WorkManager.getInstance(context)
        val existingWorkId = activeWorkIdsByUniqueName[uniqueWorkName]
        val isAlreadyActiveInMemory = existingWorkId != null && !isRetry

        if (isAlreadyActiveInMemory && existingWorkId != null) {
            return existingWorkId
        }

        activeWorkIdsByUniqueName[uniqueWorkName] = request.id
        uniqueNameByItemId[item.id] = uniqueWorkName
        workManager.enqueueUniqueWork(
            uniqueWorkName,
            if (isRetry) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
        markDownloadStarted(count = 1, itemId = item.id)
        val finalWorkId: UUID = request.id

        DownloadActivityManager.initialize(context)
        DownloadActivityManager.recordQueued(
            id = item.id,
            title = item.title,
            mediaUrl = item.url,
            thumbnailUrl = item.thumbnailUrl?.takeIf { it.isNotBlank() }
                ?: if (!item.isVideo && !item.isStream) item.url else null,
            isVideo = item.isVideo,
            isAudio = item.isAudio,
            isStream = item.isStream,
            format = item.format,
            workId = finalWorkId.toString(),
            isRetry = isRetry,
            stackId = sId,
            stackTitle = sTitle,
            sourceDomain = domain,
            sourceUrl = url,
            downloadHeaders = item.downloadHeaders,
            durationMillis = item.durationMillis,
            mediaKind = item.mediaKind,
            deliveryProtocol = item.deliveryProtocol,
            liveStatus = item.liveStatus
        )

        return finalWorkId
    }

    fun enqueueBatch(
        context: Context,
        items: List<ScrapedMediaItem>,
        referer: String? = null,
        stackId: String? = null,
        stackTitle: String? = null,
        sourceDomain: String? = null,
        sourceUrl: String? = null
    ): List<UUID> {
        val sId = stackId ?: "stack_${System.currentTimeMillis()}"
        val sTitle = stackTitle ?: sourceDomain ?: "Discovered Media"
        val domain = sourceDomain ?: ""
        val url = sourceUrl ?: referer ?: ""

        val workManager = WorkManager.getInstance(context)
        val distinctItems = MediaClassifier.deduplicateScrapedItems(items)

        val workIds = distinctItems.map { item ->
            val headersJson = serializeHeaders(item.downloadHeaders)
            val inputData = Data.Builder()
                .putString(MediaDownloadWorker.KEY_MEDIA_URL, item.url)
                .putString(MediaDownloadWorker.KEY_FILE_NAME, item.title)
                .putString(MediaDownloadWorker.KEY_REFERER, referer)
                .putString(MediaDownloadWorker.KEY_ITEM_ID, item.id)
                .putString(MediaDownloadWorker.KEY_TITLE, item.title)
                .putBoolean(MediaDownloadWorker.KEY_IS_VIDEO, item.isVideo)
                .putBoolean(MediaDownloadWorker.KEY_IS_AUDIO, item.isAudio)
                .putBoolean(MediaDownloadWorker.KEY_IS_STREAM, item.isStream)
                .putString(MediaDownloadWorker.KEY_FORMAT, item.format)
                .putString(MediaDownloadWorker.KEY_MEDIA_KIND, item.mediaKind.name)
                .putString(MediaDownloadWorker.KEY_DELIVERY_PROTOCOL, item.deliveryProtocol.name)
                .putString(MediaDownloadWorker.KEY_LIVE_STATUS, item.liveStatus.name)
                .putString(MediaDownloadWorker.KEY_THUMBNAIL_URL, item.thumbnailUrl ?: "")
                .putLong(MediaDownloadWorker.KEY_DURATION_MILLIS, item.durationMillis ?: -1L)
                .putString(MediaDownloadWorker.KEY_STACK_ID, sId)
                .putString(MediaDownloadWorker.KEY_STACK_TITLE, sTitle)
                .putString(MediaDownloadWorker.KEY_SOURCE_DOMAIN, domain)
                .putString(MediaDownloadWorker.KEY_SOURCE_URL, url)
                .putString(MediaDownloadWorker.KEY_SOURCE_ENGINE, item.provenance.extractorEngine)
                .apply {
                    if (!headersJson.isNullOrBlank()) {
                        putString(MediaDownloadWorker.KEY_HEADERS_JSON, headersJson)
                    }
                }
                .build()

            val request = OneTimeWorkRequestBuilder<MediaDownloadWorker>()
                .setConstraints(buildNetworkConstraints(context, requiresNetwork = !item.url.startsWith("file:", ignoreCase = true)))
                .setInputData(inputData)
                .addTag(MediaDownloadWorker.WORK_TAG_DOWNLOAD)
                .addTag("item_${item.id}")
                .build()

            val dedupKey = MediaClassifier.deduplicationKey(item.url)
            val uniqueWorkName = "download_${dedupKey.hashCode() and 0x7fffffff}"

            val existingWorkId = activeWorkIdsByUniqueName[uniqueWorkName]
            if (existingWorkId != null) {
                existingWorkId
            } else {
                activeWorkIdsByUniqueName[uniqueWorkName] = request.id
                uniqueNameByItemId[item.id] = uniqueWorkName
                workManager.enqueueUniqueWork(
                    uniqueWorkName,
                    ExistingWorkPolicy.KEEP,
                    request
                )
                markDownloadStarted(count = 1, itemId = item.id)
                request.id
            }
        }

        DownloadActivityManager.initialize(context)
        DownloadActivityManager.recordBatchQueued(
            items = distinctItems,
            workIds = workIds,
            stackId = sId,
            stackTitle = sTitle,
            sourceDomain = domain,
            sourceUrl = url
        )

        return workIds
    }

    fun getActiveDownloadsFlow(context: Context): Flow<List<WorkInfo>> {
        return WorkManager.getInstance(context)
            .getWorkInfosByTagFlow(MediaDownloadWorker.WORK_TAG_DOWNLOAD)
    }

    fun cancelDownload(context: Context, workId: UUID) {
        runCatching {
            WorkManager.getInstance(context).cancelWorkById(workId)
        }
        val matchedUniqueNames = activeWorkIdsByUniqueName.entries
            .filter { it.value == workId }
            .map { it.key }
        for (uniqueName in matchedUniqueNames) {
            activeWorkIdsByUniqueName.remove(uniqueName, workId)
            val matchingItemIds = uniqueNameByItemId.entries
                .filter { it.value == uniqueName }
                .map { it.key }
            for (itemId in matchingItemIds) {
                uniqueNameByItemId.remove(itemId, uniqueName)
                if (activeItemIds.remove(itemId)) {
                    val remaining = activeDownloadCount.decrementAndGet()
                    if (remaining <= 0) {
                        activeDownloadCount.set(0)
                        _inMemoryDownloading.value = false
                    }
                }
            }
        }
    }

    fun cancelAll(context: Context) {
        runCatching {
            WorkManager.getInstance(context).cancelAllWorkByTag(MediaDownloadWorker.WORK_TAG_DOWNLOAD)
        }
        activeItemIds.clear()
        activeWorkIdsByUniqueName.clear()
        uniqueNameByItemId.clear()
        activeDownloadCount.set(0)
        _inMemoryDownloading.value = false
    }
}
