package com.amresalehin.emre.ai.indexing.service

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import coil.Coil
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.MediaRepository
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Execution contract passed from [com.amresalehin.emre.ai.indexing.service.IndexingForegroundService]
 * to each domain indexing runner. Decouples pipeline logic from Android [android.app.Service]
 * lifecycle, WakeLock, and notification internals.
 */
interface IndexingRunnerContext {
    val appContext: Context

    fun pauseSignalFor(task: String): StateFlow<Boolean>

    fun isPaused(task: String): Boolean = pauseSignalFor(task).value

    suspend fun awaitResume(task: String, waitForUiIdle: Boolean = true)

    fun updateState(
        task: String? = null,
        running: Boolean? = null,
        paused: Boolean? = null,
        processed: Int? = null,
        total: Int? = null,
        faces: Int? = null,
        failed: Int? = null,
        stage: String? = null,
        bytes: Long? = null,
        bytesTotal: Long? = null,
        speed: Long? = null,
        eta: Long? = null,
        engineId: String? = null,
        currentItemName: String? = null,
        currentItemStatus: String? = null,
        groupingStatus: String? = null,
        detectionState: String? = null,
        detectionProcessed: Int? = null,
        detectionTotal: Int? = null,
        embeddingState: String? = null,
        embeddingProcessed: Int? = null,
        embeddingTotal: Int? = null,
        clusteringState: String? = null,
        clusteringProcessed: Int? = null,
        clusteringTotal: Int? = null,
        photosWithFaces: Int? = null,
        located: Int? = null,
        error: String? = IndexingStateStore.KEEP_ERROR
    ) {
        val shouldRefreshLease = IndexingStateStore.updateState(
            context = appContext,
            task = task,
            running = running,
            paused = paused,
            processed = processed,
            total = total,
            faces = faces,
            failed = failed,
            stage = stage,
            bytes = bytes,
            bytesTotal = bytesTotal,
            speed = speed,
            eta = eta,
            engineId = engineId,
            currentItemName = currentItemName,
            currentItemStatus = currentItemStatus,
            groupingStatus = groupingStatus,
            detectionState = detectionState,
            detectionProcessed = detectionProcessed,
            detectionTotal = detectionTotal,
            embeddingState = embeddingState,
            embeddingProcessed = embeddingProcessed,
            embeddingTotal = embeddingTotal,
            clusteringState = clusteringState,
            clusteringProcessed = clusteringProcessed,
            clusteringTotal = clusteringTotal,
            photosWithFaces = photosWithFaces,
            located = located,
            error = error
        )
        if (shouldRefreshLease) {
            refreshWakeLockLease()
        }
    }

    fun postProgress(
        taskKey: String,
        title: String,
        message: String,
        progress: Int,
        max: Int,
        force: Boolean = false
    )

    fun refreshAggregateNotification(force: Boolean = false)

    fun refreshWakeLockLease()

    suspend fun acquireNativeVlmUser()

    suspend fun releaseNativeVlmUser()

    suspend fun loadPhotos(): List<MediaItem> {
        val prefsRepo = PreferencesRepository.getInstance(appContext)
        val hiddenUris = runCatching { prefsRepo.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefsRepo.bin.first() }.getOrDefault(emptySet())
        return MediaRepository(appContext.contentResolver).loadMedia().filterNot {
            it.isVideo || it.isTrashed || it.uri in hiddenUris || it.uri in binUris
        }
    }

    suspend fun loadAllVisibleMedia(): List<MediaItem> {
        val prefsRepo = PreferencesRepository.getInstance(appContext)
        val hiddenUris = runCatching { prefsRepo.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefsRepo.bin.first() }.getOrDefault(emptySet())
        return MediaRepository(appContext.contentResolver).loadMedia().filterNot {
            it.isTrashed || it.uri in hiddenUris || it.uri in binUris
        }
    }

    suspend fun awaitUiIdle() {
        UiResponsivenessCoordinator.awaitUiIdle()
    }

    /**
     * Pauses execution while the device reports [PowerManager.THERMAL_STATUS_SEVERE] or worse.
     */
    suspend fun awaitThermalCooldown(
        task: String,
        delayMs: Long = 5_000L,
        maxChecks: Int = 3,
        onCooldownStart: () -> Unit = { updateState(task = task, currentItemStatus = "Cooling down…") },
        onCooldownEnd: () -> Unit = { updateState(task = task, currentItemStatus = "") }
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        var thermalStatus = runCatching { pm.currentThermalStatus }.getOrDefault(0)
        if (thermalStatus < PowerManager.THERMAL_STATUS_SEVERE) return

        val effectiveMaxChecks = if (thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL) {
            maxChecks.coerceAtLeast(6)
        } else {
            maxChecks.coerceAtMost(3)
        }
        val effectiveDelayMs = delayMs.coerceIn(2_000L, 6_000L)
        var checks = 0
        var notifiedStart = false
        while (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && checks < effectiveMaxChecks) {
            currentCoroutineContext().ensureActive()
            awaitResume(task, waitForUiIdle = false)
            if (!notifiedStart) {
                onCooldownStart()
                notifiedStart = true
            }
            refreshWakeLockLease()
            delay(effectiveDelayMs)
            checks++
            thermalStatus = runCatching { pm.currentThermalStatus }.getOrDefault(0)
        }
        if (notifiedStart) {
            onCooldownEnd()
        }
    }

    /**
     * Dynamic memory-pressure relief without artificial item caps:
     * When Android reports lowMemory or JVM heap usage exceeds 85%, trims image/embedding caches
     * and yields briefly so GC can reclaim pixel/tensor buffers before the next heavy allocation.
     */
    suspend fun awaitMemoryHeadroom(task: String) {
        val rt = Runtime.getRuntime()
        val maxMem = rt.maxMemory().coerceAtLeast(1L)
        val usedMem = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val heapRatio = usedMem.toDouble() / maxMem.toDouble()
        val sysLowMemory = runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                info.lowMemory
            } else false
        }.getOrDefault(false)

        if (heapRatio < 0.85 && !sysLowMemory) return
        currentCoroutineContext().ensureActive()
        awaitResume(task, waitForUiIdle = false)
        runCatching { Coil.imageLoader(appContext).memoryCache?.clear() }
        runCatching { com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore.trimCacheIfInitialized() }
        runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore.trimCacheIfInitialized() }
        runCatching { com.amresalehin.emre.people.data.FaceThumbnailFetcher.clearMetadataCache() }
        delay(250L)
        currentCoroutineContext().ensureActive()
    }
}
