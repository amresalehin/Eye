package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import com.amresalehin.emregallery.core.media.DeliveryProtocol
import com.amresalehin.emregallery.core.media.LiveStatus
import com.amresalehin.emregallery.core.media.MediaKind

/** Debounced SharedPreferences JSON persistence and MediaInbox synchronization for [DownloadActivityManager]. */
internal object DownloadActivityPersistence {

    private const val PREFS_NAME = "download_activity_tracker_prefs"

    private const val KEY_ACTIVITIES_JSON = "saved_activities_json"

    private const val PERSIST_DEBOUNCE_MS = 500L

    private val persistLock = Any()

    private var pendingPersistJob: Job? = null

    private fun getPrefs(): SharedPreferences? {
        return DownloadActivityState.appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /**
     * Schedules persistence of non-finished activities off the caller's thread.
     * Rapid bursts (e.g. batch queueing or retrying many items) coalesce into a single
     * JSON serialization + SharedPreferences write, while terminal/destructive transitions
     * pass [immediate] = true to flush right away on [Dispatchers.IO].
     */
    fun persistActivities(immediate: Boolean = false) {
        if (getPrefs() == null) return
        synchronized(persistLock) {
            pendingPersistJob?.cancel()
            pendingPersistJob = DownloadActivityState.scope.launch {
                if (!immediate) {
                    delay(PERSIST_DEBOUNCE_MS)
                }
                persistActivitiesNow()
            }
        }
    }

    private fun persistActivitiesNow() {
        val prefs = getPrefs() ?: return
        try {
            val jsonArray = JSONArray()
            // Only persist active, paused, retrying, or failed items (finished are in repository)
            val toSave = DownloadActivityState.activitiesFlow.value.filter { it.status != DownloadActivityStatus.FINISHED }
            for (item in toSave) {
                val obj = JSONObject().apply {
                    put("id", item.id)
                    put("workId", item.workId ?: "")
                    put("title", item.title)
                    put("mediaUrl", item.mediaUrl)
                    put("thumbnailUrl", item.thumbnailUrl ?: "")
                    put("localUri", item.localUri ?: "")
                    put("isVideo", item.isVideo)
                    put("isAudio", item.isAudio)
                    put("isStream", item.isStream)
                    put("format", item.format)
                    put("mediaKind", item.mediaKind.name)
                    put("deliveryProtocol", item.deliveryProtocol.name)
                    put("liveStatus", item.liveStatus.name)
                    put("status", item.status.name)
                    put("progress", item.progress.toDouble())
                    put("bytesRead", item.bytesRead)
                    put("totalBytes", item.totalBytes)
                    put("speedBytesPerSec", item.speedBytesPerSec)
                    put("errorMessage", item.errorMessage ?: "")
                    put("timestampMillis", item.timestampMillis)
                    put("durationHint", item.durationHint ?: "")
                    put("durationMillis", item.durationMillis ?: -1L)
                    put("retryCount", item.retryCount)
                    put("maxRetries", item.maxRetries)
                    put("nextRetryTimestampMillis", item.nextRetryTimestampMillis ?: -1L)
                    put("retryDelaySeconds", item.retryDelaySeconds ?: -1L)
                    put("stackId", item.stackId ?: "")
                    put("stackTitle", item.stackTitle ?: "")
                    put("sourceDomain", item.sourceDomain ?: "")
                    put("sourceUrl", item.sourceUrl ?: "")
                    put("downloadHeaders", JSONObject().apply {
                        item.downloadHeaders.forEach { (name, value) ->
                            if (name.isNotBlank() && value.isNotBlank() && value.length <= 2048) {
                                put(name, value)
                            }
                        }
                    })
                }
                jsonArray.put(obj)
            }
            prefs.edit().putString(KEY_ACTIVITIES_JSON, jsonArray.toString()).apply()
        } catch (e: Exception) {
            Log.e(DownloadActivityState.TAG, "Error persisting download activities", e)
        }
    }

    fun loadPersistedActivities() {
        val prefs = getPrefs() ?: return
        val rawJson = prefs.getString(KEY_ACTIVITIES_JSON, null) ?: return
        try {
            val jsonArray = JSONArray(rawJson)
            val list = mutableListOf<DownloadActivityItem>()
            for (i in 0 until jsonArray.length()) {
                try {
                    val obj = jsonArray.getJSONObject(i)
                    val statusStr = obj.optString("status", DownloadActivityStatus.FAILED.name)
                    val status = runCatching { DownloadActivityStatus.valueOf(statusStr) }.getOrDefault(DownloadActivityStatus.FAILED)
                    val isVid = obj.optBoolean("isVideo", false)
                    val isAud = obj.optBoolean("isAudio", false)
                    val rawFmt = obj.optString("format", "").trim()
                    val cleanFormat = if (!isVid && rawFmt.contains("4K", ignoreCase = true)) {
                        if (isAud) "MP3" else "JPG"
                    } else if (rawFmt.isNotBlank()) {
                        rawFmt
                    } else {
                        when {
                            isVid -> "MP4"
                            isAud -> "MP3"
                            else -> "JPG"
                        }
                    }
                    val rawProgress = obj.optDouble("progress", 0.0).toFloat()
                    val safeProgress = if (rawProgress.isNaN() || rawProgress.isInfinite() || rawProgress < 0f) 0f else rawProgress.coerceIn(0f, 1f)

                    list.add(
                        DownloadActivityItem(
                            id = obj.optString("id").takeIf { it.isNotBlank() } ?: "persisted_${System.currentTimeMillis()}_$i",
                            workId = obj.optString("workId").takeIf { it.isNotBlank() },
                            title = obj.optString("title", "Media"),
                            mediaUrl = obj.optString("mediaUrl", ""),
                            thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                            localUri = obj.optString("localUri").takeIf { it.isNotBlank() },
                            isVideo = isVid,
                            isAudio = isAud,
                            isStream = obj.optBoolean("isStream", false),
                            format = cleanFormat,
                            mediaKind = MediaKind.fromStorage(obj.optString("mediaKind"), MediaKind.infer(
                                obj.optString("mediaUrl"), null, isVid, isAud, obj.optBoolean("isStream", false)
                            )),
                            deliveryProtocol = DeliveryProtocol.fromStorage(
                                obj.optString("deliveryProtocol"),
                                DeliveryProtocol.infer(obj.optString("mediaUrl"), null, obj.optBoolean("isStream", false))
                            ),
                            liveStatus = LiveStatus.fromStorage(obj.optString("liveStatus")),
                            status = status,
                            progress = safeProgress,
                            bytesRead = obj.optLong("bytesRead", 0L),
                            totalBytes = obj.optLong("totalBytes", 0L),
                            speedBytesPerSec = obj.optLong("speedBytesPerSec", 0L),
                            errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
                            timestampMillis = obj.optLong("timestampMillis", System.currentTimeMillis()),
                            durationHint = obj.optString("durationHint").takeIf { it.isNotBlank() },
                            durationMillis = obj.optLong("durationMillis", -1L).takeIf { it > 0L },
                            retryCount = obj.optInt("retryCount", 0),
                            maxRetries = obj.optInt("maxRetries", 5),
                            nextRetryTimestampMillis = obj.optLong("nextRetryTimestampMillis", -1L).takeIf { it > 0L },
                            retryDelaySeconds = obj.optLong("retryDelaySeconds", -1L).takeIf { it > 0L },
                            stackId = obj.optString("stackId").takeIf { it.isNotBlank() },
                            stackTitle = obj.optString("stackTitle").takeIf { it.isNotBlank() },
                            sourceDomain = obj.optString("sourceDomain").takeIf { it.isNotBlank() },
                            sourceUrl = obj.optString("sourceUrl").takeIf { it.isNotBlank() },
                            downloadHeaders = obj.optJSONObject("downloadHeaders")?.let { headerObject ->
                                buildMap {
                                    val keys = headerObject.keys()
                                    while (keys.hasNext()) {
                                        val name = keys.next()
                                        val value = headerObject.optString(name).takeIf { it.isNotBlank() }
                                        if (name.isNotBlank() && value != null && value.length <= 2048) {
                                            put(name, value)
                                        }
                                    }
                                }
                            }.orEmpty()
                        )
                    )
                } catch (e: Exception) {
                    Log.w(DownloadActivityState.TAG, "Error parsing persisted item index $i", e)
                }
            }
            DownloadActivityState.activitiesFlow.value = list.distinctBy { it.id }
        } catch (e: Exception) {
            Log.e(DownloadActivityState.TAG, "Error loading persisted download activities", e)
        }
    }

    /**
     * Synchronizes and merges finished items from the real MediaInboxRepository.
     */
    fun syncWithInboxRepository() {
        val ctx = DownloadActivityState.appContext ?: return
        val repo = MediaInboxRepository.getInstance(ctx)
        val stacks = repo.stacks.value
        val finishedItems = mutableListOf<DownloadActivityItem>()
        val seenIds = mutableSetOf<String>()

        for (stack in stacks) {
            for (item in stack.items) {
                val candidateId = item.id.ifBlank { "${stack.id}_${item.localUri.hashCode()}" }
                val uniqueId = if (seenIds.add(candidateId)) {
                    candidateId
                } else {
                    val fallback = "${stack.id}_${candidateId}_${item.localUri.hashCode()}"
                    seenIds.add(fallback)
                    fallback
                }

                finishedItems.add(
                    DownloadActivityItem(
                        id = uniqueId,
                        title = item.title,
                        mediaUrl = item.sourceUrl,
                        thumbnailUrl = item.thumbnailUri ?: item.localUri,
                        localUri = item.localUri,
                        isVideo = item.isVideo,
                        isAudio = item.isAudio,
                        isStream = item.isStream,
                        format = item.format.ifBlank { if (item.isVideo) "MP4" else "JPEG" },
                        mediaKind = item.mediaKind,
                        deliveryProtocol = item.deliveryProtocol,
                        liveStatus = item.liveStatus,
                        status = DownloadActivityStatus.FINISHED,
                        progress = 1.0f,
                        bytesRead = item.sizeBytes,
                        totalBytes = item.sizeBytes,
                        timestampMillis = item.dateAddedMillis,
                        durationHint = null,
                        durationMillis = item.durationMillis,
                        stackId = stack.id,
                        stackTitle = stack.title
                    )
                )
            }
        }

        val activeOrFailed = DownloadActivityState.activitiesFlow.value.filter { it.status != DownloadActivityStatus.FINISHED }
        val activeIds = activeOrFailed.map { it.id }.toSet()
        val uniqueFinished = finishedItems.filter { it.id !in activeIds }.distinctBy { it.id }

        // Combined ordered: downloading first, retrying second, paused third, failed fourth, then finished newest first
        DownloadActivityState.activitiesFlow.value = (activeOrFailed + uniqueFinished).distinctBy { it.id }.sortedWith(
            compareBy<DownloadActivityItem> {
                when (it.status) {
                    DownloadActivityStatus.DOWNLOADING -> 0
                    DownloadActivityStatus.RETRYING -> 1
                    DownloadActivityStatus.PAUSED -> 2
                    DownloadActivityStatus.FAILED -> 3
                    DownloadActivityStatus.FINISHED -> 4
                }
            }.thenByDescending { it.timestampMillis }
        )
    }
}
