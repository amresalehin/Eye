package com.amresalehin.emre.ai.indexing.service

import android.app.Notification
import android.content.Context
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.ai.indexing.service.IndexingNotificationController
import com.amresalehin.emre.ai.indexing.service.IndexingRunnerContext
import com.amresalehin.emre.ai.indexing.service.IndexingStateStore
import com.amresalehin.emre.ai.indexing.service.IndexingWakeLockManager
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.amresalehin.emre.*

/**
 * [IndexingRunnerContext] bridge exposing safe non-shadowing `appContext`, pause signals,
 * notification progress updates, WakeLock lease refreshes, and native VLM ref-counting.
 */
internal class IndexingServiceRunnerBridge(
    override val appContext: Context,
    private val pauseSignalProvider: (String) -> StateFlow<Boolean>,
    private val notificationControllerProvider: () -> IndexingNotificationController,
    private val onRefreshWakeLockLease: () -> Unit,
    private val activeNativeVlmUsers: AtomicInteger
) : IndexingRunnerContext {

    override fun pauseSignalFor(task: String): StateFlow<Boolean> =
        pauseSignalProvider(task)

    override suspend fun awaitResume(task: String, waitForUiIdle: Boolean) {
        pauseSignalProvider(task).first { paused -> !paused }
        if (waitForUiIdle) {
            UiResponsivenessCoordinator.awaitUiIdle()
        }
        currentCoroutineContext().ensureActive()
    }

    override fun postProgress(
        taskKey: String,
        title: String,
        message: String,
        progress: Int,
        max: Int,
        force: Boolean
    ) {
        notificationControllerProvider().postProgress(taskKey, title, message, progress, max, force)
    }

    override fun refreshAggregateNotification(force: Boolean) {
        notificationControllerProvider().refreshAggregateNotification(force)
    }

    override fun refreshWakeLockLease() {
        onRefreshWakeLockLease()
    }

    override suspend fun acquireNativeVlmUser() {
        UiResponsivenessCoordinator.nativeVlmMutex.withLock {
            activeNativeVlmUsers.incrementAndGet()
        }
    }

    override suspend fun releaseNativeVlmUser() {
        withContext(NonCancellable) {
            UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                if (activeNativeVlmUsers.decrementAndGet() <= 0) {
                    activeNativeVlmUsers.set(0)
                    runCatching { LlamaCppBridge.release() }
                }
            }
        }
    }
}

/**
 * Shared runtime state, job registry, pause signals, WakeLock coordination, and idle-stop helper
 * for [IndexingServiceLifecycleController].
 */
internal class IndexingServiceRuntimeState(
    val serviceContext: Context,
    val appContext: Context,
    val startForegroundCompat: (Notification) -> Unit,
    val stopForegroundRemove: () -> Unit,
    val stopSelfService: () -> Unit,
    val stopSelfWithStartId: (Int) -> Unit
) {
    companion object {
        const val TAG = "IndexingService"
        const val TIMEOUT_CANCEL_REASON = "Foreground service time limit reached"
    }

    val serviceScope = CoroutineScope(
        SupervisorJob() + UiResponsivenessCoordinator.backgroundIndexingDispatcher
    )
    val taskJobs = ConcurrentHashMap<String, Job>()
    val pauseSignals = ConcurrentHashMap<String, MutableStateFlow<Boolean>>()
    val timedOutTasks = ConcurrentHashMap.newKeySet<String>()
    val jobLock = Any()
    val activeNativeVlmUsers = AtomicInteger(0)

    @Volatile
    var isServiceDestroyed = false

    val wakeLockManager by lazy { IndexingWakeLockManager(appContext) }

    val notificationController by lazy {
        IndexingNotificationController(
            context = serviceContext,
            isTaskJobActive = { task -> taskJobs[task]?.isActive == true },
            hasAnyActiveJob = { taskJobs.values.any { it.isActive } },
            isTaskPaused = { task -> pauseSignalFor(task).value },
            isServiceDestroyed = { isServiceDestroyed }
        )
    }

    val runnerContext: IndexingRunnerContext by lazy {
        IndexingServiceRunnerBridge(
            appContext = appContext,
            pauseSignalProvider = { task -> pauseSignalFor(task) },
            notificationControllerProvider = { notificationController },
            onRefreshWakeLockLease = { refreshWakeLockLease() },
            activeNativeVlmUsers = activeNativeVlmUsers
        )
    }

    val taskExecutor by lazy { IndexingServiceTaskExecutor(runnerContext) }

    fun pauseSignalFor(task: String): MutableStateFlow<Boolean> =
        pauseSignals.getOrPut(task) { MutableStateFlow(false) }

    fun updateWakeLockState() {
        val anyActiveUnpaused = synchronized(jobLock) {
            taskJobs.entries.any { (task, job) -> job.isActive && !pauseSignalFor(task).value }
        }
        wakeLockManager.updateState(anyActiveUnpaused, isServiceDestroyed)
    }

    fun refreshWakeLockLease() {
        val anyActive = synchronized(jobLock) { taskJobs.values.any { it.isActive } }
        wakeLockManager.refreshLease(anyActive, isServiceDestroyed)
    }

    fun releaseIdleNativeSessions() {
        runCatching { com.amresalehin.emre.ai.embeddings.ClipOnnxEngine.closeVisionSession() }
        runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder.close() }
        runCatching { com.amresalehin.emre.ai.ocr.PpOcrV5Engine.close() }
        runCatching { com.amresalehin.emre.ai.ocr.MlKitOcr.close() }
        runCatching { com.amresalehin.emre.ai.speech.NemoOnnxAsrEngine.close() }
        runCatching { com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer.clearFastFingerprintCache() }
        runCatching { com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore.trimCacheIfInitialized() }
        runCatching { com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore.trimCacheIfInitialized() }
    }

    fun stopServiceIfIdle() {
        val shouldStop = synchronized(jobLock) { taskJobs.values.none { it.isActive } }
        if (shouldStop) {
            releaseIdleNativeSessions()
            wakeLockManager.release()
            runCatching { stopForegroundRemove() }
            AppNotifications.safeCancel(serviceContext, AppNotifications.INDEXING_NOTIFICATION_ID)
            stopSelfService()
        } else {
            updateWakeLockState()
            notificationController.refreshAggregateNotification(force = true)
        }
    }

    fun updateState(
        task: String? = null,
        running: Boolean? = null,
        paused: Boolean? = null,
        error: String? = IndexingStateStore.KEEP_ERROR
    ) {
        runnerContext.updateState(task = task, running = running, paused = paused, error = error)
    }
}
