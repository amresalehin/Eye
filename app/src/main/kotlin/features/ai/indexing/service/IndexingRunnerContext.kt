package com.amresalehin.emregallery.ai.indexing.service

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaRepository
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Execution contract passed from [com.amresalehin.emregallery.ai.indexing.service.IndexingForegroundService]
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
        delayMs: Long = 10_000L,
        maxChecks: Int = Int.MAX_VALUE,
        onCooldownStart: () -> Unit = { updateState(task = task, currentItemStatus = "Cooling down…") },
        onCooldownEnd: () -> Unit = { updateState(task = task, currentItemStatus = "") }
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        var thermalStatus = runCatching { pm.currentThermalStatus }.getOrDefault(0)
        if (thermalStatus < PowerManager.THERMAL_STATUS_SEVERE) return

        var checks = 0
        var notifiedStart = false
        while (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && checks < maxChecks) {
            currentCoroutineContext().ensureActive()
            awaitResume(task)
            if (!notifiedStart) {
                onCooldownStart()
                notifiedStart = true
            }
            delay(delayMs)
            checks++
            thermalStatus = runCatching { pm.currentThermalStatus }.getOrDefault(0)
        }
        if (notifiedStart) {
            onCooldownEnd()
        }
    }
}
