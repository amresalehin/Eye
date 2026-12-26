package com.amresalehin.emregallery

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import com.amresalehin.emregallery.intelligence.ocr.OcrIndexingSettings
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.amresalehin.emregallery.core.catalog.MediaRepository
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFaceEngineFactory
import com.amresalehin.emregallery.people.engine.FaceEngineRegistry
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceIndexingRepository
import com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator
import com.amresalehin.emregallery.people.engine.FaceProcessingOperation
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ask.AiIndexingSettings
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.intelligence.semantic.ClipOnnxEngine
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns long-running indexing jobs. No indexing coroutine is tied to a Compose lifecycle.
 * Completed media are checkpointed to the OCR cache / face-index database, so a later run
 * naturally continues with remaining media.
 */
data class IndexingTaskSnapshot(
    val task: String,
    val running: Boolean = false,
    val paused: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val faces: Int = -1,
    val failed: Int = -1,
    val photosWithFaces: Int = -1,
    val located: Int = -1,
    val stage: String = "",
    val bytes: Long = 0L,
    val bytesTotal: Long = 0L,
    val speed: Long = 0L,
    val eta: Long = 0L,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val currentItemName: String = "",
    val currentItemStatus: String = "",
    val groupingStatus: String = "",
    val detectionState: String = "PENDING",
    val detectionProcessed: Int = 0,
    val detectionTotal: Int = 0,
    val embeddingState: String = "PENDING",
    val embeddingProcessed: Int = 0,
    val embeddingTotal: Int = 0,
    val clusteringState: String = "PENDING",
    val clusteringProcessed: Int = 0,
    val clusteringTotal: Int = 0,
    val error: String? = null
)

class IndexingForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.backgroundIndexingDispatcher)
    private val taskJobs = ConcurrentHashMap<String, Job>()
    private val pauseSignals = ConcurrentHashMap<String, MutableStateFlow<Boolean>>()
    private val timedOutTasks = ConcurrentHashMap.newKeySet<String>()
    private val prefs by lazy { getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE) }
    private val notificationLock = Any()
    @Volatile
    private var isServiceDestroyed = false
    private var lastProgressNotificationMs = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private val activeNativeVlmUsers = AtomicInteger(0)

    private fun updateWakeLockState() {
        synchronized(notificationLock) {
            val anyActiveUnpaused = taskJobs.entries.any { (task, job) ->
                job.isActive && !pauseSignalFor(task).value
            }
            if (anyActiveUnpaused && !isServiceDestroyed) {
                runCatching {
                    val wl = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as? PowerManager)
                        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "emregallery:indexing_wakelock")
                        ?.apply { setReferenceCounted(false) }
                        ?.also { wakeLock = it }
                    if (wl != null && !wl.isHeld) {
                        wl.acquire(30L * 60L * 1000L)
                    }
                }
            } else {
                releaseWakeLockLocked()
            }
        }
    }

    private fun refreshWakeLockLease() {
        synchronized(notificationLock) {
            runCatching {
                val wl = wakeLock
                if (wl != null && !isServiceDestroyed && taskJobs.values.any { it.isActive }) {
                    wl.acquire(30L * 60L * 1000L)
                }
            }
        }
    }

    private fun releaseWakeLockLocked() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }

    private fun pauseSignalFor(task: String): MutableStateFlow<Boolean> =
        pauseSignals.getOrPut(task) { MutableStateFlow(false) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isServiceDestroyed = false
        AppNotifications.ensureChannels(this)
    }

    private fun stopServiceIfIdle() {
        val shouldStop = synchronized(notificationLock) {
            taskJobs.values.none { it.isActive }
        }
        if (shouldStop) {
            synchronized(notificationLock) { releaseWakeLockLocked() }
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            AppNotifications.safeCancel(this, NOTIFICATION_ID)
            stopSelf()
        } else {
            updateWakeLockState()
            refreshAggregateNotification(force = true)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            val pending = getUnfinishedAndPendingTasks(applicationContext)
            if (pending.isNotEmpty()) {
                val initialNotification = buildAggregateNotificationOrNull()
                    ?: buildNotification("Indexing", "Resuming…", 0, 0, paused = false)
                try {
                    startForegroundCompat(initialNotification)
                } catch (e: Exception) {
                    val isFgsStartBlocked = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        e is android.app.ForegroundServiceStartNotAllowedException) ||
                        e is SecurityException ||
                        e is IllegalStateException
                    if (!isFgsStartBlocked) throw e
                    android.util.Log.w("IndexingService", "Cannot start foreground on START_STICKY restart; deferring resume", e)
                    IndexingResumeWorker.enqueue(applicationContext, pending)
                    stopSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    resumePendingTimeoutTasksIfAny(applicationContext)
                }
                return START_STICKY
            }
            stopServiceIfIdle()
            return START_NOT_STICKY
        }
        val action = intent.action ?: ACTION_STATUS
        val requestedTask = intent?.getStringExtra(EXTRA_TASK)

        if (action == ACTION_CANCEL) {
            val targets = if (requestedTask != null) {
                listOf(requestedTask)
            } else {
                val activeSnapshotKeys = _taskStates.value.filterValues { it.running || it.paused }.keys
                (taskJobs.keys + activeSnapshotKeys + getUnfinishedAndPendingTasks(applicationContext)).distinct()
            }
            if (requestedTask == null) {
                RESUMABLE_TASKS.forEach {
                    markAutoTask(applicationContext, it, false)
                    markTaskUnfinished(applicationContext, it, false)
                    removePendingResumeTask(applicationContext, it)
                }
                clearVisualGraphMode(applicationContext)
                IndexingResumeWorker.cancel(applicationContext)
            }
            for (t in targets) {
                synchronized(notificationLock) { taskJobs.remove(t) }?.cancel()
                markAutoTask(applicationContext, t, false)
                markTaskUnfinished(applicationContext, t, false)
                removePendingResumeTask(applicationContext, t)
                if (t == TASK_VISUAL_GRAPH) clearVisualGraphMode(applicationContext)
                pauseSignalFor(t).value = false
                updateState(task = t, running = false, paused = false, error = "Cancelled")
            }
            if (requestedTask != null && getUnfinishedAndPendingTasks(applicationContext).isEmpty()) {
                IndexingResumeWorker.cancel(applicationContext)
            }
            stopServiceIfIdle()
            return START_NOT_STICKY
        }
        if (action == ACTION_PAUSE) {
            val activeTargets = (if (requestedTask != null) listOf(requestedTask) else taskJobs.keys.toList())
                .filter { taskJobs[it]?.isActive == true }
            if (activeTargets.isEmpty()) {
                stopServiceIfIdle()
                return START_NOT_STICKY
            }
            for (t in activeTargets) {
                pauseSignalFor(t).value = true
                updateState(task = t, paused = true)
            }
            updateWakeLockState()
            refreshAggregateNotification(force = true)
            return START_STICKY
        }
        if (action == ACTION_RESUME) {
            val activeTargets = (if (requestedTask != null) listOf(requestedTask) else taskJobs.keys.toList())
                .filter { taskJobs[it]?.isActive == true }
            if (activeTargets.isEmpty()) {
                if (requestedTask != null) {
                    pauseSignalFor(requestedTask).value = false
                    updateState(task = requestedTask, running = false, paused = false)
                    if (requestedTask in RESUMABLE_TASKS) {
                        serviceScope.launch {
                            if (canAutoRunTask(applicationContext, requestedTask)) {
                                startResumableTask(applicationContext, requestedTask)
                            }
                        }
                        return START_STICKY
                    }
                    stopServiceIfIdle()
                    return START_NOT_STICKY
                }
                val restartTargets = getUnfinishedAndPendingTasks(applicationContext)
                if (restartTargets.isNotEmpty()) {
                    savePendingResumeTasks(applicationContext, restartTargets)
                    serviceScope.launch {
                        resumePendingTimeoutTasksIfAny(applicationContext)
                    }
                    return START_STICKY
                }
                stopServiceIfIdle()
                return START_NOT_STICKY
            }
            for (t in activeTargets) {
                pauseSignalFor(t).value = false
                updateState(task = t, paused = false)
            }
            updateWakeLockState()
            refreshAggregateNotification(force = true)
            return START_STICKY
        }
        if (action == ACTION_STATUS) {
            val activeKeys = taskJobs.filterValues { it.isActive }.keys
            if (activeKeys.isEmpty()) {
                _taskStates.value.values.filter { it.running || it.paused }.forEach { snap ->
                    updateState(task = snap.task, running = false, paused = false, error = null)
                }
                stopServiceIfIdle()
            } else {
                _stateVersion.update { it + 1L }
                refreshAggregateNotification(force = true)
            }
            return START_NOT_STICKY
        }

        val taskKey = when (action) {
            ACTION_START_OCR -> TASK_OCR
            ACTION_START_FACE -> TASK_FACE
            ACTION_START_LOCATION -> TASK_LOCATION
            ACTION_DOWNLOAD_MODEL -> TASK_MODEL
            ACTION_START_AI -> TASK_AI
            ACTION_START_SEMANTIC -> TASK_SEMANTIC
            ACTION_DOWNLOAD_SEMANTIC_MODEL -> TASK_SEMANTIC_MODEL
            ACTION_START_KNOWLEDGE -> TASK_KNOWLEDGE
            ACTION_START_SPEECH -> TASK_SPEECH
            ACTION_START_VISUAL_GRAPH -> TASK_VISUAL_GRAPH
            ACTION_START_BOOKMARKS -> TASK_BOOKMARKS
            else -> return START_NOT_STICKY
        }
        val title = taskDisplayName(taskKey)
        val initialNotification = buildAggregateNotificationOrNull()
            ?: buildNotification(title, "Starting…", 0, 0, paused = false)
        try {
            startForegroundCompat(initialNotification)
        } catch (e: Throwable) {
            android.util.Log.w("IndexingService", "startForeground rejected for $action: ${e.message}", e)
        }
        // Allow OCR, AI Vision, Face Scan, and Location to run concurrently;
        // only guard against duplicate launches of the exact same task slot.
        synchronized(notificationLock) {
            if (taskJobs[taskKey]?.isActive == true) {
                refreshAggregateNotification(force = true)
                return START_STICKY
            }
        }

        pauseSignalFor(taskKey).value = false
        updateState(task = taskKey, running = true, paused = false, error = null)
        if (taskKey in RESUMABLE_TASKS) {
            if (taskKey != TASK_SPEECH && taskKey != TASK_VISUAL_GRAPH) markAutoTask(applicationContext, taskKey, true)
            markTaskUnfinished(applicationContext, taskKey, true)
            removePendingResumeTask(applicationContext, taskKey)
        }
        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                var finalError: String? = null
                when (action) {
                    ACTION_START_OCR -> {
                        finalError = runOcr(
                            languages = intent?.getStringArrayListExtra(EXTRA_LANGUAGES)?.ifEmpty { arrayListOf("eng") } ?: arrayListOf("eng"),
                            mlKitLanguages = intent?.getStringArrayListExtra(EXTRA_MLKIT_LANGUAGES)?.ifEmpty { arrayListOf(com.amresalehin.emregallery.intelligence.ocr.MlKitLanguage.LATIN.code) } ?: arrayListOf(com.amresalehin.emregallery.intelligence.ocr.MlKitLanguage.LATIN.code),
                            ppOcrPacks = intent?.getStringArrayListExtra(EXTRA_PPOCR_PACKS)?.ifEmpty { arrayListOf("en") } ?: arrayListOf("en"),
                            rescanAll = intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true,
                            modelId = intent?.getStringExtra(EXTRA_MODEL) ?: "fast",
                            engineId = intent?.getStringExtra(EXTRA_ENGINE_ID) ?: "tesseract"
                        )
                    }
                    ACTION_START_FACE -> runFace(
                        rescanAll = intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true,
                        engineId = intent?.getStringExtra(EXTRA_ENGINE_ID) ?: YoloFaceConstants.ENGINE_ID,
                        retryFailedOnly = intent?.getBooleanExtra(EXTRA_RETRY_FAILED_ONLY, false) == true,
                        folderFilter = intent?.getStringArrayListExtra(EXTRA_FOLDERS)?.toSet()
                    )
                    ACTION_START_LOCATION -> runLocation(
                        intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true
                    )
                    ACTION_DOWNLOAD_MODEL -> downloadModel(
                        intent?.getBooleanExtra(EXTRA_FORCE, false) == true,
                        intent?.getStringExtra(EXTRA_ENGINE_ID) ?: YoloFaceConstants.ENGINE_ID
                    )
                    ACTION_START_AI -> {
                        finalError = runAi(
                            rescanAll = intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true,
                            retryFailedOnly = intent?.getBooleanExtra(EXTRA_RETRY_FAILED_ONLY, false) == true
                        )
                    }
                    ACTION_START_SEMANTIC -> {
                        finalError = runSemantic(
                            rescanAll = intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true
                        )
                    }
                    ACTION_DOWNLOAD_SEMANTIC_MODEL -> downloadSemanticModel(
                        force = intent?.getBooleanExtra(EXTRA_FORCE, false) == true
                    )
                    ACTION_START_KNOWLEDGE -> {
                        finalError = runKnowledge(
                            rescanAll = intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true
                        )
                    }
                    ACTION_START_SPEECH -> {
                        finalError = runSpeechTranscription(
                            rescanAll = intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true,
                            retryFailedOnly = intent?.getBooleanExtra(EXTRA_RETRY_FAILED_ONLY, false) == true
                        )
                    }
                    ACTION_START_VISUAL_GRAPH -> {
                        finalError = runVisualGraph(
                            mode = intent?.getStringExtra(EXTRA_VISUAL_GRAPH_MODE)
                                ?: getVisualGraphMode(applicationContext)
                        )
                    }
                    ACTION_START_BOOKMARKS -> {
                        finalError = runBookmarks(
                            rescanAll = intent?.getBooleanExtra(EXTRA_RESCAN_ALL, false) == true
                        )
                    }
                }
                if (taskKey in RESUMABLE_TASKS && finalError == null) {
                    markTaskUnfinished(applicationContext, taskKey, false)
                }
                if (taskKey == TASK_VISUAL_GRAPH && finalError == null) {
                    clearVisualGraphMode(applicationContext)
                }
                updateState(task = taskKey, running = false, paused = false, error = finalError)
            } catch (cancelled: CancellationException) {
                val wasTimedOut = timedOutTasks.remove(taskKey) || cancelled.message == TIMEOUT_CANCEL_REASON
                if (!wasTimedOut) {
                    updateState(task = taskKey, running = false, paused = false, error = "Cancelled")
                }
                throw cancelled
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                android.util.Log.e("IndexingService", "Task $taskKey failed", e)
                updateState(task = taskKey, running = false, paused = false, error = e.localizedMessage ?: e.javaClass.simpleName)
            } finally {
                val selfJob = coroutineContext[Job]
                synchronized(notificationLock) {
                    if (selfJob != null) {
                        taskJobs.remove(taskKey, selfJob)
                    } else {
                        taskJobs.remove(taskKey)
                    }
                }
                pauseSignalFor(taskKey).value = false
                stopServiceIfIdle()
            }
        }
        synchronized(notificationLock) {
            if (taskJobs[taskKey]?.isActive == true) {
                job.cancel()
                return START_STICKY
            }
            taskJobs[taskKey] = job
        }
        updateWakeLockState()
        refreshAggregateNotification(force = true)
        job.start()
        return START_STICKY
    }

    private fun taskDisplayName(task: String): String = when (task) {
        TASK_OCR -> "OCR"
        TASK_FACE -> "Faces"
        TASK_LOCATION -> "Map"
        TASK_MODEL -> "Face Model"
        TASK_AI -> "AI Vision"
        TASK_SEMANTIC -> "Semantic"
        TASK_SEMANTIC_MODEL -> "CLIP Model"
        TASK_KNOWLEDGE -> "Knowledge"
        TASK_SPEECH -> "Speech"
        TASK_VISUAL_GRAPH -> "Graph"
        TASK_BOOKMARKS -> "Bookmarks"
        else -> "Indexing"
    }

    private suspend fun runOcr(
        languages: List<String>,
        mlKitLanguages: List<String> = listOf(com.amresalehin.emregallery.intelligence.ocr.MlKitLanguage.LATIN.code),
        ppOcrPacks: List<String> = listOf("en"),
        rescanAll: Boolean,
        modelId: String = "fast",
        engineId: String = "tesseract"
    ): String? {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        val isDeepRead = engineId.equals(com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadOcrEngine.ENGINE_ID, ignoreCase = true) ||
            engineId.equals("deep_read", ignoreCase = true) ||
            engineId.equals("deepread", ignoreCase = true)
        val isPpOcr = !isDeepRead && (engineId.equals("pp_ocrv5", ignoreCase = true) || engineId.equals("ppocrv5", ignoreCase = true))
        val isMlKit = !isDeepRead && !isPpOcr && (engineId.equals("google_mlkit", ignoreCase = true) || engineId.equals("mlkit", ignoreCase = true))
        val model = com.amresalehin.emregallery.intelligence.ocr.TesseractModel.fromId(modelId)
        val deepReadModel = com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.getSelectedModel(this)
        if (isDeepRead) {
            if (deepReadModel.supportsGeneralVision) {
                return "${deepReadModel.shortName} is a general LLM. Choose GLM-OCR or PaddleOCR-VL for Deep Read."
            }
            if (!com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager.isModelInstalled(this, deepReadModel)) {
                return "${deepReadModel.title} is not downloaded. Install it in OCR Settings first."
            }
            if (!com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge.isAvailable()) {
                return "On-device llama.cpp runtime is not bundled in this APK."
            }
        }
        val allOcrMedia = if (OcrIndexingSettings.isVideoOcrEnabled(applicationContext)) {
            loadAllVisibleMedia()
        } else {
            loadPhotos()
        }
        val photos = OcrIndexingSettings.filterMediaForOcrIndexing(
            context = applicationContext,
            media = allOcrMedia
        ) { it.relativePath }
        val selectedCodes = when {
            isDeepRead -> listOf(com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadOcrEngine.LANGUAGE_CODE)
            isPpOcr -> ppOcrPacks
            isMlKit -> mlKitLanguages
            else -> languages
        }
        val selectedEngineId = when {
            isDeepRead -> com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadOcrEngine.ENGINE_ID
            isPpOcr -> com.amresalehin.emregallery.intelligence.ocr.PpOcrV5Engine.ENGINE_ID
            isMlKit -> "google_mlkit"
            else -> "tesseract"
        }
        val selectedModelId = when {
            isDeepRead -> deepReadModel.id
            isPpOcr -> com.amresalehin.emregallery.intelligence.ocr.PpOcrV5Engine.MODEL_ID
            isMlKit -> ""
            else -> model.id
        }
        if (rescanAll) {
            withContext(Dispatchers.IO) {
                TesseractOcr.clearCachedResultsForSelection(
                    context = this@IndexingForegroundService,
                    mediaUris = photos.map { it.uri },
                    engine = selectedEngineId,
                    modelId = selectedModelId,
                    languageCodes = selectedCodes
                )
            }
        }
        val doneSet = withContext(Dispatchers.IO) {
            TesseractOcr.cachedUriSetForSelection(this@IndexingForegroundService, selectedEngineId, selectedCodes, selectedModelId)
        }
        val pending = if (doneSet != null) {
            photos.filterNot { it.uri in doneSet }
        } else photos.filterNot { item ->
            TesseractOcr.hasCachedResultsForSelection(
                this, Uri.parse(item.uri), selectedEngineId, selectedCodes, selectedModelId
            )
        }
        val initialPaused = pauseSignalFor(TASK_OCR).value
        updateState(task = TASK_OCR, running = true, paused = initialPaused, processed = photos.size - pending.size, total = photos.size, failed = 0, error = null)
        postProgress(TASK_OCR, "OCR", "${photos.size - pending.size} / ${photos.size}", photos.size - pending.size, photos.size, force = true)
        var completed = photos.size - pending.size
        var attempted = 0
        var failedCount = 0
        var lastFailureMessage: String? = null
        if (isDeepRead) {
            com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                activeNativeVlmUsers.incrementAndGet()
            }
        }
        try {
            for (item in pending) {
                awaitResume(TASK_OCR)
                currentCoroutineContext().ensureActive()
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                    var thermalStatus = runCatching { pm?.currentThermalStatus ?: 0 }.getOrDefault(0)
                    if (thermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE) {
                        updateState(task = TASK_OCR, currentItemStatus = "Cooling down…")
                        while (thermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE) {
                            currentCoroutineContext().ensureActive()
                            awaitResume(TASK_OCR)
                            kotlinx.coroutines.delay(10_000L)
                            thermalStatus = runCatching { pm?.currentThermalStatus ?: 0 }.getOrDefault(0)
                        }
                        updateState(task = TASK_OCR, currentItemStatus = "")
                    }
                }
                attempted++
                var itemSucceeded = false
                try {
                    val mediaUri = Uri.parse(item.uri)
                    val results = if (item.isVideo) {
                        com.amresalehin.emregallery.intelligence.ocr.VideoOcrRecognizer.recognizeVideo(
                            context = this,
                            uri = mediaUri,
                            durationMillis = item.durationMillis,
                            engineId = selectedEngineId,
                            languageCodes = selectedCodes,
                            tesseractModel = model,
                            deepReadModel = deepReadModel
                        )
                    } else {
                        when {
                            isDeepRead -> com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                                listOf(com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadOcrEngine.recognizeDocument(this, mediaUri, deepReadModel))
                            }
                            isPpOcr -> com.amresalehin.emregallery.intelligence.ocr.PpOcrV5Engine.recognizeResults(this, mediaUri, ppOcrPacks)
                            isMlKit -> com.amresalehin.emregallery.intelligence.ocr.MlKitOcr.recognizeResults(this, mediaUri, mlKitLanguages)
                            else -> TesseractOcr.recognizeResults(this, mediaUri, languages, model)
                        }
                    }
                    if (results.isEmpty()) {
                        TesseractOcr.saveCachedResults(
                            this,
                            mediaUri,
                            selectedCodes.map { code ->
                                com.amresalehin.emregallery.intelligence.ocr.OcrLanguageResult(
                                    languageCode = code,
                                    languageName = code,
                                    engine = selectedEngineId,
                                    status = com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus.FAILED,
                                    errorMessage = "OCR engine returned no results.",
                                    modelId = selectedModelId
                                )
                            }
                        )
                    } else {
                        TesseractOcr.saveCachedResults(this, mediaUri, results)
                    }
                    itemSucceeded = results.isNotEmpty() && results.all {
                        it.status == com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus.SUCCESS ||
                            it.status == com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus.EMPTY
                    }
                    if (!itemSucceeded) {
                        failedCount++
                        lastFailureMessage = results.firstOrNull {
                            it.status == com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus.FAILED
                        }?.errorMessage ?: lastFailureMessage
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    failedCount++
                    lastFailureMessage = e.localizedMessage ?: e.message ?: lastFailureMessage
                    runCatching { android.util.Log.w("IndexingForegroundService", "Suppressed exception: ${e.message}", e) }
                    // Record the failure so the UI/worker can tell it apart from "not yet processed".
                    runCatching {
                        TesseractOcr.saveCachedResults(
                            this, Uri.parse(item.uri),
                            selectedCodes.map { code ->
                                com.amresalehin.emregallery.intelligence.ocr.OcrLanguageResult(
                                    languageCode = code, languageName = code, engine = selectedEngineId,
                                    status = com.amresalehin.emregallery.intelligence.ocr.OcrResultStatus.FAILED,
                                    errorMessage = e.message, modelId = selectedModelId
                                )
                            }
                        )
                    }
                }
                if (itemSucceeded) {
                    completed++
                }
                val handled = (photos.size - pending.size) + attempted
                updateState(task = TASK_OCR, processed = completed, total = photos.size, failed = failedCount)
                if (attempted % 4 == 0 || attempted == pending.size) {
                    val label = if (failedCount > 0) "$completed / ${photos.size} ($failedCount failed)" else "$completed / ${photos.size}"
                    postProgress(TASK_OCR, "OCR", label, handled.coerceAtMost(photos.size), photos.size)
                }
                kotlinx.coroutines.yield()
            }
        } finally {
            if (isDeepRead) {
                withContext(NonCancellable) {
                    com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                        if (activeNativeVlmUsers.decrementAndGet() <= 0) {
                            activeNativeVlmUsers.set(0)
                            runCatching { com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge.release() }
                        }
                    }
                }
            }
            if (isMlKit) {
                runCatching { com.amresalehin.emregallery.intelligence.ocr.MlKitOcr.close() }
            }
        }
        return if (failedCount > 0 && failedCount == pending.size && pending.isNotEmpty()) {
            lastFailureMessage ?: "OCR failed for $failedCount images."
        } else {
            null
        }
    }

    private suspend fun runFace(
        rescanAll: Boolean,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        retryFailedOnly: Boolean = false,
        folderFilter: Set<String>? = null
    ) {
        val prevPriority = runCatching { android.os.Process.getThreadPriority(android.os.Process.myTid()) }.getOrNull()
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        val allPhotos = if (FaceRecognitionSettings.isVideoRecognitionEnabled(applicationContext)) loadAllVisibleMedia() else loadPhotos()
        val photos = if (folderFilter != null && folderFilter.isNotEmpty()) {
            allPhotos.filter { FaceRecognitionSettings.normalizeFolderPath(it.relativePath) in folderFilter }
        } else {
            FaceRecognitionSettings.filterMediaForFaceIndexing(applicationContext, allPhotos) { it.relativePath }
        }
        val store = FaceClusterStore.getInstance(applicationContext)
        val factory = FaceEngineRegistry.getFactory(engineId) ?: YoloFaceEngineFactory
        val serviceHandle = FaceProcessingCoordinator.beginOperation(
            operationId = "foreground_service_face_$engineId",
            type = if (rescanAll) FaceProcessingOperation.RESCANNING else FaceProcessingOperation.SCANNING,
            engineId = engineId,
            description = "Service Face Indexing (${factory.displayName})"
        )
        try {
            if (rescanAll) {
                withContext(Dispatchers.IO) {
                    if (FaceRecognitionSettings.isIndexAllFolders(applicationContext) && (folderFilter == null || folderFilter.isEmpty())) {
                        // Reset indexed status for selected engine to reprocess photos without wiping identities
                        store.writableDatabase.delete("indexed_media", "engine_id=?", arrayOf(engineId))
                    } else {
                        // Reset indexed status only for the scoped photos in chunked statements inside a single transaction
                        val db = store.writableDatabase
                        db.beginTransaction()
                        try {
                            for (chunk in photos.map { it.uri }.chunked(900)) {
                                val placeholders = chunk.joinToString(",") { "?" }
                                val args = (chunk + engineId).toTypedArray()
                                db.delete("indexed_media", "media_uri IN ($placeholders) AND engine_id=?", args)
                            }
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    }
                }
            }

            val targetUris = if (retryFailedOnly) {
                val failedUris = store.getFailedMedia(engineId).map { it.first }.toSet()
                photos.map { it.uri }.filter { it in failedUris }.toSet()
            } else null

            val relevantPhotos = if (targetUris != null) photos.filter { it.uri in targetUris } else photos
            val relevantUris = relevantPhotos.map { it.uri }
            val alreadyDone = if (retryFailedOnly) 0 else store.indexedMediaCount(relevantUris, engineId = engineId)
            val initialFaces = store.indexedFaceCount(engineId)
            val initialFailed = if (retryFailedOnly) 0 else store.failedMediaCount(relevantUris, engineId)
            val initialPaused = pauseSignalFor(TASK_FACE).value
            var lastReportedClusteringState = "PENDING"

            updateState(
                task = TASK_FACE,
                running = true,
                paused = initialPaused,
                processed = alreadyDone,
                total = relevantPhotos.size,
                faces = initialFaces,
                failed = initialFailed,
                photosWithFaces = store.mediaWithFacesCount(relevantUris, engineId),
            engineId = engineId,
            currentItemName = "Initializing ${factory.displayName}…",
            currentItemStatus = "",
            groupingStatus = "",
            detectionState = "PENDING",
            detectionProcessed = 0,
            detectionTotal = relevantPhotos.size,
            embeddingState = "PENDING",
            embeddingProcessed = 0,
            embeddingTotal = relevantPhotos.size,
            clusteringState = "PENDING",
            clusteringProcessed = 0,
            clusteringTotal = relevantPhotos.size,
            error = null
        )
        postProgress(TASK_FACE, "Faces", "$alreadyDone / ${relevantPhotos.size}", alreadyDone, relevantPhotos.size, force = true)

        FaceIndexingRepository(applicationContext, factory).indexNewMedia(
            media = relevantPhotos,
            store = store,
            detectionThreshold = FaceRecognitionSettings.detectionConfidence(applicationContext, engineId),
            recognitionDistance = FaceRecognitionSettings.recognitionDistance(applicationContext, engineId),
            forceRescanUris = if (retryFailedOnly) targetUris ?: emptySet() else if (rescanAll) relevantUris.toSet() else emptySet(),
            targetUrisOnly = targetUris,
            awaitIfResumed = { awaitResume(TASK_FACE); currentCoroutineContext().ensureActive() },
            onProgress = { p ->
                val done = p.processed.coerceAtMost(relevantPhotos.size)
                val cluStateName = p.clusteringStage.state.name
                val clusteringChanged = cluStateName != lastReportedClusteringState || cluStateName == "RUNNING"
                if (done == 1 || done % 3 == 0 || done == relevantPhotos.size || clusteringChanged) {
                    lastReportedClusteringState = cluStateName
                    val faceCount = initialFaces + p.facesFound
                    updateState(
                        task = TASK_FACE,
                        processed = done,
                        total = relevantPhotos.size,
                        faces = faceCount,
                        failed = if (retryFailedOnly) p.failed else (initialFailed + p.failed),
                        photosWithFaces = p.photosWithFaces,
                        engineId = engineId,
                        currentItemName = p.currentItemName,
                        currentItemStatus = p.currentItemStatus,
                        groupingStatus = p.groupingStatus,
                        detectionState = p.detectionStage.state.name,
                        detectionProcessed = p.detectionStage.processed,
                        detectionTotal = p.detectionStage.total,
                        embeddingState = p.embeddingStage.state.name,
                        embeddingProcessed = p.embeddingStage.processed,
                        embeddingTotal = p.embeddingStage.total,
                        clusteringState = p.clusteringStage.state.name,
                        clusteringProcessed = p.clusteringStage.processed,
                        clusteringTotal = p.clusteringStage.total
                    )
                    val facePart = if (faceCount > 0) " · $faceCount faces" else ""
                    postProgress(TASK_FACE, "Faces", "$done / ${relevantPhotos.size}$facePart", done, relevantPhotos.size)
                }
            }
        )
        } finally {
            if (prevPriority != null) {
                runCatching { android.os.Process.setThreadPriority(prevPriority) }
            }
            serviceHandle.close()
        }
    }

    private suspend fun downloadModel(force: Boolean, engineId: String = YoloFaceConstants.ENGINE_ID) {
        val factory = FaceEngineRegistry.getFactory(engineId) ?: YoloFaceEngineFactory
        val serviceHandle = FaceProcessingCoordinator.beginOperation(
            operationId = "foreground_service_model_$engineId",
            type = FaceProcessingOperation.MODEL_DOWNLOAD,
            engineId = engineId,
            description = "Service Model Download (${factory.displayName})"
        )
        try {
            updateState(
                task = TASK_MODEL,
                running = true,
                paused = pauseSignalFor(TASK_MODEL).value,
                processed = 0,
                total = 100,
                bytes = 0L,
                bytesTotal = 0L,
                speed = 0L,
                eta = 0L,
                engineId = engineId,
                error = null
            )
            postProgress(TASK_MODEL, "Face Model", "Connecting…", 0, 100, force = true)

            FaceIndexingRepository(applicationContext, factory).downloadModel(
                force = force,
                onProgress = { received, total ->
                    updateState(
                        task = TASK_MODEL,
                        bytes = received,
                        bytesTotal = total,
                        processed = if (total > 0) (received * 100 / total).toInt().coerceIn(0, 100) else 0,
                        total = 100,
                        engineId = engineId
                    )
                    val pct = if (total > 0) (received * 100 / total).toInt().coerceIn(0, 100) else 0
                    val sizeText = if (total > 0) "${AppNotifications.formatCompactBytes(received)} / ${AppNotifications.formatCompactBytes(total)}" else AppNotifications.formatCompactBytes(received)
                    postProgress(TASK_MODEL, "Face Model", sizeText, pct, 100)
                },
                onStage = { stage ->
                    updateState(task = TASK_MODEL, stage = stage, engineId = engineId)
                    postProgress(TASK_MODEL, "Face Model", when (stage) {
                        "connecting" -> "Connecting…"
                        "verifying" -> "Verifying…"
                        "extracting" -> "Extracting…"
                        "installing" -> "Installing…"
                        "ready" -> "Ready"
                        else -> "Preparing…"
                    }, -1, 0, force = true)
                },
                awaitIfResumed = { awaitResume(TASK_MODEL); currentCoroutineContext().ensureActive() },
                onDetailedProgress = { detail ->
                    updateState(
                        task = TASK_MODEL,
                        bytes = detail.bytesReceived,
                        bytesTotal = detail.totalBytes,
                        speed = detail.speedBytesPerSec,
                        eta = detail.etaSeconds,
                        stage = detail.stage,
                        processed = if (detail.totalBytes > 0) (detail.bytesReceived * 100 / detail.totalBytes).toInt().coerceIn(0, 100) else 0,
                        total = 100,
                        engineId = engineId
                    )
                }
            )
        } finally {
            FaceRecognitionSettings.refreshModelStatus(applicationContext)
            serviceHandle.close()
        }
    }

    private suspend fun awaitResume(task: String, waitForUiIdle: Boolean = true) {
        pauseSignalFor(task).first { paused -> !paused }
        if (waitForUiIdle) {
            com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
        }
        currentCoroutineContext().ensureActive()
    }

    private suspend fun loadPhotos(): List<MediaItem> {
        val prefsRepo = PreferencesRepository.getInstance(applicationContext)
        val hiddenUris = runCatching { prefsRepo.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefsRepo.bin.first() }.getOrDefault(emptySet())
        return MediaRepository(contentResolver).loadMedia().filterNot {
            it.isVideo || it.isTrashed || it.uri in hiddenUris || it.uri in binUris
        }
    }

    private suspend fun loadAllVisibleMedia(): List<MediaItem> {
        val prefsRepo = PreferencesRepository.getInstance(applicationContext)
        val hiddenUris = runCatching { prefsRepo.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefsRepo.bin.first() }.getOrDefault(emptySet())
        return MediaRepository(contentResolver).loadMedia().filterNot {
            it.isTrashed || it.uri in hiddenUris || it.uri in binUris
        }
    }

    private fun updateState(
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
        error: String? = KEEP_ERROR
    ) {
        val keepError = error === KEEP_ERROR
        val effectiveTask = task ?: prefs.getString(KEY_TASK, "") ?: ""
        if (effectiveTask.isNotBlank()) {
            _taskStates.update { current ->
                val prev = current[effectiveTask] ?: IndexingTaskSnapshot(task = effectiveTask)
                current + (effectiveTask to prev.copy(
                    running = running ?: prev.running,
                    paused = paused ?: prev.paused,
                    processed = processed ?: prev.processed,
                    total = total ?: prev.total,
                    faces = faces ?: prev.faces,
                    failed = failed ?: prev.failed,
                    photosWithFaces = photosWithFaces ?: prev.photosWithFaces,
                    located = located ?: prev.located,
                    stage = stage ?: prev.stage,
                    bytes = bytes ?: prev.bytes,
                    bytesTotal = bytesTotal ?: prev.bytesTotal,
                    speed = speed ?: prev.speed,
                    eta = eta ?: prev.eta,
                    engineId = engineId ?: prev.engineId,
                    currentItemName = currentItemName ?: prev.currentItemName,
                    currentItemStatus = currentItemStatus ?: prev.currentItemStatus,
                    groupingStatus = groupingStatus ?: prev.groupingStatus,
                    detectionState = detectionState ?: prev.detectionState,
                    detectionProcessed = detectionProcessed ?: prev.detectionProcessed,
                    detectionTotal = detectionTotal ?: prev.detectionTotal,
                    embeddingState = embeddingState ?: prev.embeddingState,
                    embeddingProcessed = embeddingProcessed ?: prev.embeddingProcessed,
                    embeddingTotal = embeddingTotal ?: prev.embeddingTotal,
                    clusteringState = clusteringState ?: prev.clusteringState,
                    clusteringProcessed = clusteringProcessed ?: prev.clusteringProcessed,
                    clusteringTotal = clusteringTotal ?: prev.clusteringTotal,
                    error = if (keepError) prev.error else error
                ))
            }
        }
        val activeSnapshots = _taskStates.value.values.filter { it.running }
        val aggregateRunning = activeSnapshots.isNotEmpty()
        val aggregatePaused = aggregateRunning && activeSnapshots.all { it.paused }
        if (aggregateRunning && !aggregatePaused) refreshWakeLockLease()
        prefs.edit().apply {
            if (task != null) putString(KEY_TASK, task)
            putBoolean(KEY_RUNNING, aggregateRunning)
            putBoolean(KEY_PAUSED, aggregatePaused)
            if (effectiveTask.isNotBlank()) {
                if (running != null) putBoolean("running_$effectiveTask", running)
                if (paused != null) putBoolean("paused_$effectiveTask", paused)
                if (processed != null) putInt("processed_$effectiveTask", processed)
                if (total != null) putInt("total_$effectiveTask", total)
                if (!keepError) putString("error_$effectiveTask", error)
            }
            if (processed != null) putInt(KEY_PROCESSED, processed)
            if (total != null) putInt(KEY_TOTAL, total)
            if (faces != null) putInt(KEY_FACES, faces)
            if (failed != null) putInt(KEY_FAILED, failed)
            if (photosWithFaces != null) putInt(KEY_PHOTOS_WITH_FACES, photosWithFaces)
            if (stage != null) putString(KEY_STAGE, stage)
            if (bytes != null) putLong(KEY_BYTES, bytes)
            if (bytesTotal != null) putLong(KEY_BYTES_TOTAL, bytesTotal)
            if (speed != null) putLong(KEY_SPEED, speed)
            if (eta != null) putLong(KEY_ETA, eta)
            if (engineId != null) putString(KEY_ENGINE_ID, engineId)
            if (currentItemName != null) putString(KEY_CURRENT_ITEM_NAME, currentItemName)
            if (currentItemStatus != null) putString(KEY_CURRENT_ITEM_STATUS, currentItemStatus)
            if (groupingStatus != null) putString(KEY_GROUPING_STATUS, groupingStatus)
            if (detectionState != null) putString(KEY_DETECTION_STATE, detectionState)
            if (detectionProcessed != null) putInt(KEY_DETECTION_PROCESSED, detectionProcessed)
            if (detectionTotal != null) putInt(KEY_DETECTION_TOTAL, detectionTotal)
            if (embeddingState != null) putString(KEY_EMBEDDING_STATE, embeddingState)
            if (embeddingProcessed != null) putInt(KEY_EMBEDDING_PROCESSED, embeddingProcessed)
            if (embeddingTotal != null) putInt(KEY_EMBEDDING_TOTAL, embeddingTotal)
            if (clusteringState != null) putString(KEY_CLUSTERING_STATE, clusteringState)
            if (clusteringProcessed != null) putInt(KEY_CLUSTERING_PROCESSED, clusteringProcessed)
            if (clusteringTotal != null) putInt(KEY_CLUSTERING_TOTAL, clusteringTotal)
            if (!keepError) putString(KEY_ERROR, error)
            apply()
        }
        _stateVersion.update { it + 1L }
        FaceProcessingCoordinator.refreshState()
    }

    private fun formatTaskSnapshotStatus(snap: IndexingTaskSnapshot): String {
        if (snap.paused) return "Paused"
        if (snap.task == TASK_MODEL || snap.task == TASK_SEMANTIC_MODEL) {
            return when {
                snap.bytesTotal > 0L -> "${AppNotifications.formatCompactBytes(snap.bytes)} / ${AppNotifications.formatCompactBytes(snap.bytesTotal)}"
                snap.stage.isNotBlank() && snap.stage != "downloading" -> snap.stage.replaceFirstChar { it.uppercase() }
                else -> "Downloading…"
            }
        }
        return if (snap.total > 0) "${snap.processed} / ${snap.total}" else if (snap.stage.isNotBlank() && snap.stage != "downloading") snap.stage else "Running"
    }

    private fun buildAggregateNotificationOrNull(): Notification? {
        val active = _taskStates.value.values.filter { snap ->
            snap.running && taskJobs[snap.task]?.isActive == true
        }
        if (active.isEmpty()) return null
        val allPaused = active.all { it.paused }
        val title = when {
            active.size == 1 && allPaused -> "${taskDisplayName(active.first().task)} paused"
            active.size == 1 -> taskDisplayName(active.first().task)
            allPaused -> "Indexing paused (${active.size})"
            else -> "Indexing (${active.size})"
        }
        val summary = if (active.size == 1) {
            formatTaskSnapshotStatus(active.first())
        } else {
            active.joinToString(" · ") { snap ->
                "${taskDisplayName(snap.task)} ${formatTaskSnapshotStatus(snap)}"
            }
        }
        val expandedText = if (active.size > 1) {
            active.joinToString("\n") { snap ->
                "${taskDisplayName(snap.task)} · ${formatTaskSnapshotStatus(snap)}"
            }
        } else {
            null
        }
        val determinateTasks = active.filter { it.total > 0 }
        val (progressValue, maxValue) = if (determinateTasks.isEmpty()) {
            0 to 0
        } else if (active.size == 1) {
            determinateTasks.first().processed.coerceAtLeast(0) to determinateTasks.first().total
        } else {
            val avgNormalized = determinateTasks
                .map { (it.processed.toDouble() / it.total.toDouble()).coerceIn(0.0, 1.0) }
                .average()
            (avgNormalized * 1000.0).toInt().coerceIn(0, 1000) to 1000
        }
        return buildNotification(
            title = title,
            message = summary,
            progress = progressValue,
            max = maxValue,
            paused = allPaused,
            bigText = expandedText
        )
    }

    private fun refreshAggregateNotification(force: Boolean = false) {
        if (isServiceDestroyed) return
        val notification = synchronized(notificationLock) {
            if (isServiceDestroyed || taskJobs.values.none { it.isActive }) return
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastProgressNotificationMs < NOTIFICATION_THROTTLE_MS) return
            val built = buildAggregateNotificationOrNull() ?: return
            lastProgressNotificationMs = now
            built
        }
        AppNotifications.safeNotify(this, NOTIFICATION_ID, notification)
    }

    private fun postProgress(
        taskKey: String,
        title: String,
        message: String,
        progress: Int,
        max: Int,
        force: Boolean = false
    ) {
        if (isServiceDestroyed) return
        if (taskJobs[taskKey]?.isActive != true) return
        if (pauseSignalFor(taskKey).value) {
            refreshAggregateNotification(force = false)
            return
        }
        val activeCount = _taskStates.value.values.count { snap ->
            snap.running && taskJobs[snap.task]?.isActive == true
        }
        if (activeCount == 0) return
        if (activeCount > 1) {
            refreshAggregateNotification(force = force)
            return
        }
        val notification = synchronized(notificationLock) {
            if (isServiceDestroyed || taskJobs[taskKey]?.isActive != true) return
            val now = SystemClock.elapsedRealtime()
            val isCompleted = max > 0 && progress >= max
            if (!force && !isCompleted && now - lastProgressNotificationMs < NOTIFICATION_THROTTLE_MS) return
            lastProgressNotificationMs = now
            buildNotification(title, message, progress, max, paused = false)
        }
        AppNotifications.safeNotify(this, NOTIFICATION_ID, notification)
    }

    private suspend fun runLocation(rescanAll: Boolean) {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        val photos = loadPhotos()
        val cache = com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.getInstance(applicationContext)
        if (rescanAll) withContext(Dispatchers.IO) { cache.clearAll() }
        val cached = withContext(Dispatchers.IO) { cache.loadAll() }
        val pending = if (rescanAll) photos else photos.filterNot { cached.containsKey(it.uri) }
        var locatedCount = cached.values.count { it.point != null }
        val doneCount = photos.size - pending.size
        val initialPaused = pauseSignalFor(TASK_LOCATION).value
        updateState(task = TASK_LOCATION, running = true, paused = initialPaused, processed = doneCount, total = photos.size, located = locatedCount, error = null)
        postProgress(TASK_LOCATION, "Map", "$doneCount / ${photos.size}", doneCount, photos.size, force = true)
        var completed = doneCount
        for (item in pending) {
            awaitResume(TASK_LOCATION)
            currentCoroutineContext().ensureActive()
            val point = withContext(Dispatchers.IO) {
                com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.extractLocation(applicationContext, item.uri, isVideo = item.isVideo)
            }
            withContext(Dispatchers.IO) {
                cache.save(item.uri, point)
            }
            if (point != null) locatedCount++
            completed++
            updateState(task = TASK_LOCATION, processed = completed, total = photos.size, located = locatedCount)
            if (completed % 8 == 0 || completed == photos.size) {
                val locPart = if (locatedCount > 0) " · $locatedCount pinned" else ""
                postProgress(TASK_LOCATION, "Map", "$completed / ${photos.size}$locPart", completed, photos.size)
            }
            // Continuous unconstrained operation without artificial thermal cooldown
            kotlinx.coroutines.yield()
        }
    }

    private suspend fun runBookmarks(rescanAll: Boolean): String? {
        if (!com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine.isAiEnrichmentReady(applicationContext)) {
            throw IllegalStateException("No AI provider or local text model configured for Bookmarks.")
        }
        val allClips = runCatching {
            com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine.listClips(applicationContext)
        }.getOrDefault(emptyList())
        val eligibleClips = allClips.filter {
            com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine.isClipEligibleForAiEnrichment(it)
        }
        val targets = if (rescanAll) {
            eligibleClips
        } else {
            eligibleClips.filterNot {
                com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine.isClipAiEnriched(it)
            }
        }
        val totalTargets = targets.size
        val totalClips = eligibleClips.size
        val alreadyEnriched = if (rescanAll) 0 else (totalClips - totalTargets).coerceAtLeast(0)
        if (totalTargets == 0) {
            updateState(
                task = TASK_BOOKMARKS,
                running = false,
                paused = false,
                processed = totalClips,
                total = totalClips,
                failed = 0,
                currentItemName = "",
                currentItemStatus = if (totalClips == 0) "No bookmarks" else "All bookmarks enriched",
                error = null
            )
            return null
        }

        var processed = alreadyEnriched
        var failed = 0
        var lastFailureReason: String? = null
        updateState(
            task = TASK_BOOKMARKS,
            running = true,
            paused = pauseSignalFor(TASK_BOOKMARKS).value,
            processed = processed,
            total = totalClips,
            failed = 0,
            currentItemName = targets.first().title,
            currentItemStatus = "Starting…",
            error = null
        )
        postProgress(TASK_BOOKMARKS, "Bookmarks", "$processed / $totalClips", processed, totalClips, force = true)

        for (clip in targets) {
            awaitResume(TASK_BOOKMARKS)
            currentCoroutineContext().ensureActive()
            updateState(
                task = TASK_BOOKMARKS,
                running = true,
                paused = pauseSignalFor(TASK_BOOKMARKS).value,
                processed = processed,
                total = totalClips,
                failed = failed,
                currentItemName = clip.title,
                currentItemStatus = "Enriching…",
                error = null
            )
            val outcome = com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine.enrichClipWithAiDetailed(
                applicationContext,
                clip
            )
            if (outcome is com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine.AiEnrichmentOutcome.Failure) {
                failed++
                lastFailureReason = outcome.reason
            } else {
                processed++
            }
            val attempted = (processed + failed).coerceAtMost(totalClips)
            updateState(
                task = TASK_BOOKMARKS,
                running = true,
                paused = pauseSignalFor(TASK_BOOKMARKS).value,
                processed = processed,
                total = totalClips,
                failed = failed,
                currentItemName = clip.title,
                currentItemStatus = "$attempted / $totalClips",
                error = null
            )
            postProgress(TASK_BOOKMARKS, "Bookmarks", "$attempted / $totalClips", attempted, totalClips)
        }
        return when {
            failed == 0 -> null
            failed == totalTargets -> lastFailureReason ?: "Bookmark enrichment failed"
            else -> "$failed failed: ${lastFailureReason ?: "AI enrichment failed"}"
        }
    }

    private suspend fun runAi(
        rescanAll: Boolean = false,
        retryFailedOnly: Boolean = false
    ): String? {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        val config = AiPreferencesManager(applicationContext).currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS)
        if (!config.isConfigured) {
            throw IllegalStateException("No AI provider configured. Add an API endpoint and model in AI Settings.")
        }
        val aiStore = AiMetadataStore.getInstance(applicationContext)
        val aiClient = CustomAiClient.shared
        val prefsRepo = PreferencesRepository.getInstance(applicationContext)
        val photos = AiIndexingSettings.filterMediaForAiIndexing(applicationContext, loadPhotos()) { it.relativePath }
        var failedCount = 0
        var lastError: String? = null
        val isOnDeviceAiVlm = com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)
        if (isOnDeviceAiVlm) {
            com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                activeNativeVlmUsers.incrementAndGet()
            }
        }
        try {
            if (rescanAll) {
                withContext(Dispatchers.IO) { aiStore.clearForUris(photos.map { it.uri }) }
            }
            val pending = withContext(Dispatchers.IO) {
                if (retryFailedOnly) {
                    val failedUris = aiStore.getFailedUris()
                    photos.filter { it.uri in failedUris }
                } else {
                    val completedUris = aiStore.getCompletedUris()
                    val failedUris = aiStore.getFailedUris()
                    photos.filterNot { it.uri in completedUris || it.uri in failedUris }
                }
            }
            val alreadyDone = withContext(Dispatchers.IO) {
                aiStore.getCompletedCount(photos.map { it.uri })
            }
            failedCount = withContext(Dispatchers.IO) {
                if (retryFailedOnly) 0 else aiStore.getFailedItems(photos.map { it.uri }).size
            }
            val initialPaused = pauseSignalFor(TASK_AI).value
            updateState(
                task = TASK_AI,
                running = true,
                paused = initialPaused,
                processed = alreadyDone,
                total = photos.size,
                failed = failedCount,
                currentItemName = "",
                error = null
            )
            postProgress(TASK_AI, "AI Vision", "$alreadyDone / ${photos.size}", alreadyDone, photos.size, force = true)

            var completed = alreadyDone
            for ((index, item) in pending.withIndex()) {
                awaitResume(TASK_AI)
                currentCoroutineContext().ensureActive()
                val itemName = item.name.ifBlank { item.uri.substringAfterLast('/') }
                updateState(
                    task = TASK_AI,
                    processed = completed,
                    total = photos.size,
                    failed = failedCount,
                    currentItemName = itemName,
                    error = if (failedCount > 0) lastError else null
                )
                postProgress(
                    TASK_AI,
                    "AI Vision",
                    "$completed / ${photos.size}",
                    completed,
                    photos.size
                )
                try {
                    val result = if (isOnDeviceAiVlm) {
                        com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                            aiClient.analyzeImage(
                                context = applicationContext,
                                mediaUri = item.uri,
                                config = config
                            )
                        }
                    } else {
                        aiClient.analyzeImage(
                            context = applicationContext,
                            mediaUri = item.uri,
                            config = config
                        )
                    }
                    result.onSuccess { parsed ->
                        withContext(Dispatchers.IO) { aiStore.saveAnalysis(parsed) }
                        if (config.autoApplyTags && parsed.tags.isNotEmpty()) {
                            runCatching { prefsRepo.addTagsForMedia(item.uri, parsed.tags) }
                                .onFailure { android.util.Log.w("IndexingService", "Failed to auto-apply AI tags for ${item.uri}", it) }
                        }
                        if (config.autoOrganizeCollections && parsed.suggestedCollections.isNotEmpty()) {
                            runCatching { prefsRepo.ensureAlbumsAndAddMedia(parsed.suggestedCollections, item.uri) }
                                .onFailure { android.util.Log.w("IndexingService", "Failed to auto-organize AI albums for ${item.uri}", it) }
                        }
                        completed++
                        if (failedCount == 0) {
                            lastError = null
                        }
                    }.onFailure { err ->
                        failedCount++
                        val errMsg = err.message ?: "AI analysis failed"
                        lastError = errMsg
                        withContext(Dispatchers.IO) {
                            aiStore.markFailed(item.uri, config.modelId, errMsg)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    failedCount++
                    val errMsg = e.message ?: "AI analysis failed"
                    lastError = errMsg
                    withContext(Dispatchers.IO) {
                        aiStore.markFailed(item.uri, config.modelId, errMsg)
                    }
                }

                updateState(
                    task = TASK_AI,
                    processed = completed,
                    total = photos.size,
                    failed = failedCount,
                    currentItemName = itemName,
                    error = lastError
                )
                val failedSuffix = if (failedCount > 0) " · $failedCount failed" else ""
                postProgress(
                    TASK_AI,
                    "AI Vision",
                    "$completed / ${photos.size}$failedSuffix",
                    completed,
                    photos.size
                )
                val isOnDeviceVlm = com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)
                if (!isOnDeviceVlm && config.batchDelayMs > 0L) {
                    delay(config.batchDelayMs)
                }
                kotlinx.coroutines.yield()
            }
        } finally {
            if (isOnDeviceAiVlm) {
                withContext(NonCancellable) {
                    com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                        if (activeNativeVlmUsers.decrementAndGet() <= 0) {
                            activeNativeVlmUsers.set(0)
                            runCatching { com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge.release() }
                        }
                    }
                }
            }
            // Shared process-wide AiMetadataStore stays open
        }
        return if (failedCount > 0) lastError else null
    }


    private suspend fun runSpeechTranscription(
        rescanAll: Boolean,
        retryFailedOnly: Boolean
    ): String? {
        val appCtx = applicationContext
        val config = com.amresalehin.emregallery.intelligence.speech.SpeechToTextSettings.current(appCtx)
        val fullStorage = com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
            .resolveFullExternalStorageRoot()
        val availableRoots = buildList {
            com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)
                .forEach { (root, _) ->
                    if (fullStorage != null && root.absolutePath == fullStorage.absolutePath) {
                        val children = root.listFiles()
                            ?.filter {
                                it.isDirectory && it.canRead() && !it.name.startsWith(".") &&
                                    !com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
                                        .isIgnoredDirectoryName(it.name)
                            }
                            ?.sortedBy { it.name.lowercase() }
                            .orEmpty()
                        if (children.isEmpty()) add(root) else addAll(children)
                    } else if (root.exists() && root.isDirectory && root.canRead()) {
                        add(root)
                    }
                }
        }.distinctBy { it.absolutePath }
        val configuredFolders = config.audioTranscriptionFolders
            .filter { path -> availableRoots.any { it.absolutePath == path } }
            .toSet()
        val roots = if (configuredFolders.isEmpty()) {
            availableRoots
        } else {
            availableRoots.filter { it.absolutePath in configuredFolders }
        }

        val audioFiles = roots.asSequence()
            .flatMap { root ->
                root.walkTopDown()
                    .onEnter { dir ->
                        !com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
                            .isIgnoredDirectoryName(dir.name)
                    }
                    .filter { file ->
                        file.isFile && file.extension.lowercase() in
                            com.amresalehin.emregallery.intelligence.speech.SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS
                    }
            }
            .distinctBy { it.absolutePath }
            .toList()

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val initiallyFailedUris = if (retryFailedOnly) {
            runCatching { knowledgeStore.getFailedHashes(profile.knowledgeModelId).keys }
                .getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val targetFiles = if (retryFailedOnly) {
            audioFiles.filter { file ->
                com.amresalehin.emregallery.pkm.vault.KnowledgeUri.forFile(file.absolutePath) in initiallyFailedUris
            }
        } else {
            audioFiles
        }

        updateState(
            task = TASK_SPEECH,
            running = true,
            paused = pauseSignalFor(TASK_SPEECH).value,
            processed = 0,
            total = targetFiles.size,
            failed = 0,
            bytes = 0L,
            bytesTotal = 0L,
            stage = "Transcribing",
            currentItemName = "",
            currentItemStatus = "",
            error = null
        )
        postProgress(
            TASK_SPEECH,
            "Speech",
            if (targetFiles.isEmpty()) "No audio files" else "0 / ${targetFiles.size}",
            0,
            targetFiles.size,
            force = true
        )

        if (targetFiles.isEmpty()) {
            val message = if (retryFailedOnly) {
                "No failed audio files to retry"
            } else {
                "No audio files in selected folders"
            }
            updateState(
                task = TASK_SPEECH,
                running = true,
                processed = 0,
                total = 0,
                failed = 0,
                stage = "Complete",
                currentItemStatus = message
            )
            return null
        }

        val vaultRoot = com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager.resolveVaultRoot(appCtx)
        var indexed = 0
        var skipped = 0
        var failedCount = 0
        val failedPaths = mutableSetOf<String>()

        targetFiles.forEachIndexed { index, file ->
            awaitResume(TASK_SPEECH)
            currentCoroutineContext().ensureActive()
            try {
                val inVault = com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.isPathInsideRoot(
                    file.absolutePath,
                    vaultRoot.absolutePath
                )
                val outcome = com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.indexSingleFileOutcome(
                    context = appCtx,
                    file = file,
                    isVaultRoot = inVault,
                    forceAudioTranscription = true,
                    rescanAll = rescanAll || retryFailedOnly
                )
                when (outcome) {
                    com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.FileIndexOutcome.INDEXED -> indexed++
                    com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.FileIndexOutcome.SKIPPED_UNCHANGED -> skipped++
                    com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED -> {
                        failedCount++
                        failedPaths += file.absolutePath
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failedCount++
                failedPaths += file.absolutePath
                android.util.Log.w(
                    "IndexingService",
                    "Speech transcription failed for ${file.name}: ${error.message}",
                    error
                )
            }

            val processed = index + 1
            updateState(
                task = TASK_SPEECH,
                running = true,
                paused = pauseSignalFor(TASK_SPEECH).value,
                processed = processed,
                total = targetFiles.size,
                failed = failedCount,
                stage = "Transcribing",
                currentItemName = file.name
            )
            refreshWakeLockLease()
            postProgress(
                TASK_SPEECH,
                "Speech",
                "$processed / ${targetFiles.size}",
                processed,
                targetFiles.size,
                force = processed == targetFiles.size
            )
            kotlinx.coroutines.yield()
        }

        if (indexed > 0) {
            com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents.notifyChanged()
        }
        val failedUris = runCatching {
            knowledgeStore.getFailedHashes(profile.knowledgeModelId).keys
        }.getOrDefault(emptySet())
        val failedFiles = targetFiles.filter { file ->
            com.amresalehin.emregallery.pkm.vault.KnowledgeUri.forFile(file.absolutePath) in failedUris ||
                file.absolutePath in failedPaths
        }
        val reportedFailed = maxOf(failedCount, failedFiles.size)
        val summary = if (retryFailedOnly) {
            "Retried ${targetFiles.size} failed files · indexed $indexed" +
                (if (reportedFailed > 0) " · $reportedFailed still failing" else "")
        } else {
            "Indexed $indexed of ${targetFiles.size}" +
                (if (skipped > 0) " · $skipped unchanged/skipped" else "") +
                (if (reportedFailed > 0) " · $reportedFailed failed" else "")
        }
        updateState(
            task = TASK_SPEECH,
            running = true,
            processed = targetFiles.size,
            total = targetFiles.size,
            failed = reportedFailed,
            stage = "Complete",
            currentItemName = "",
            currentItemStatus = summary
        )
        postProgress(
            TASK_SPEECH,
            "Speech",
            "${targetFiles.size} / ${targetFiles.size}",
            targetFiles.size,
            targetFiles.size,
            force = true
        )
        return null
    }

    private suspend fun runVisualGraph(mode: String): String? {
        val appCtx = applicationContext
        val extractor = com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphExtractor

        return try {
            when (mode) {
                VISUAL_GRAPH_MODE_REBUILD -> {
                    val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                    val mediaStore = MediaKnowledgeStore.getInstance(appCtx)
                    val docs = withContext(Dispatchers.IO) {
                        mediaStore.listIndexedDocuments(
                            modelId = profile.knowledgeModelId,
                            onlyFilesAndNotes = true,
                            limit = Int.MAX_VALUE
                        )
                    }
                    if (docs.isEmpty()) {
                        updateState(
                            task = TASK_VISUAL_GRAPH,
                            running = true,
                            paused = false,
                            processed = 0,
                            total = 0,
                            failed = 0,
                            bytes = 0L,
                            bytesTotal = 0L,
                            stage = "Rebuild complete",
                            currentItemName = "",
                            currentItemStatus = "No indexed documents",
                            error = null
                        )
                        postProgress(TASK_VISUAL_GRAPH, "Graph", "No indexed documents", 0, 0, force = true)
                        return null
                    }
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        paused = false,
                        processed = 0,
                        total = docs.size,
                        failed = 0,
                        bytes = 0L,
                        bytesTotal = 0L,
                        stage = "Rebuilding",
                        currentItemName = "",
                        currentItemStatus = "",
                        error = null
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "Preparing ${docs.size} documents", 0, docs.size, force = true)
                    var addedTotal = 0
                    for ((index, doc) in docs.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        awaitResume(TASK_VISUAL_GRAPH)
                        val text = withContext(Dispatchers.IO) {
                            mediaStore.getDocumentFullText(doc.mediaUri, modelId = profile.knowledgeModelId)
                        }
                        if (!text.isNullOrBlank()) {
                            addedTotal += withContext(Dispatchers.Default) {
                                extractor.ingestHeuristicTriples(
                                    context = appCtx,
                                    sourceUri = doc.mediaUri,
                                    docTitle = doc.title,
                                    sourceText = text
                                )
                            }
                        }
                        val processed = index + 1
                        updateState(
                            task = TASK_VISUAL_GRAPH,
                            running = true,
                            paused = pauseSignalFor(TASK_VISUAL_GRAPH).value,
                            processed = processed,
                            total = docs.size,
                            stage = "Rebuilding",
                            currentItemName = doc.title,
                            currentItemStatus = "${addedTotal} links"
                        )
                        postProgress(
                            TASK_VISUAL_GRAPH,
                            "Graph",
                            "${doc.title} · ${processed}/${docs.size}",
                            processed,
                            docs.size
                        )
                    }

                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        paused = pauseSignalFor(TASK_VISUAL_GRAPH).value,
                        processed = 0,
                        total = 0,
                        stage = "Linking similar documents",
                        currentItemName = ""
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "Linking similar documents…", -1, 0, force = true)
                    awaitResume(TASK_VISUAL_GRAPH)
                    val similarLinks = extractor.linkSemanticallySimilarDocuments(appCtx)
                    com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphEvents.notifyChanged()
                    val summary = "${addedTotal} extracted · ${similarLinks} similar"
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        processed = docs.size,
                        total = docs.size,
                        stage = "Rebuild complete",
                        currentItemName = "",
                        currentItemStatus = summary
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", summary, docs.size, docs.size, force = true)
                    null
                }

                VISUAL_GRAPH_MODE_ENRICH -> {
                    val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                    val allDocs = withContext(Dispatchers.IO) {
                        MediaKnowledgeStore.getInstance(appCtx).listIndexedDocuments(
                            modelId = profile.knowledgeModelId,
                            onlyFilesAndNotes = true,
                            limit = Int.MAX_VALUE
                        )
                    }
                    val docs = allDocs.filterNot { doc ->
                        extractor.isSourceEnriched(appCtx, doc.mediaUri, doc.fileFingerprint)
                    }
                    if (docs.isEmpty()) {
                        val summary = if (allDocs.isEmpty()) "No indexed documents" else "All ${allDocs.size} documents already enriched"
                        updateState(
                            task = TASK_VISUAL_GRAPH,
                            running = true,
                            paused = false,
                            processed = allDocs.size,
                            total = allDocs.size,
                            failed = 0,
                            bytes = 0L,
                            bytesTotal = 0L,
                            stage = "Enrichment complete",
                            currentItemName = "",
                            currentItemStatus = summary,
                            error = null
                        )
                        postProgress(TASK_VISUAL_GRAPH, "Graph", summary, allDocs.size, allDocs.size, force = true)
                        return null
                    }
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        paused = false,
                        processed = 0,
                        total = docs.size,
                        failed = 0,
                        bytes = 0L,
                        bytesTotal = 0L,
                        stage = "Enriching",
                        currentItemName = "",
                        currentItemStatus = "",
                        error = null
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "Preparing ${docs.size} documents", 0, docs.size, force = true)
                    var addedTotal = 0
                    var llmHits = 0
                    var failedCount = 0
                    for ((index, doc) in docs.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        awaitResume(TASK_VISUAL_GRAPH)
                        val result = extractor.enrichSource(
                            context = appCtx,
                            sourceUri = doc.mediaUri,
                            docTitle = doc.title,
                            beforeEachChunk = { awaitResume(TASK_VISUAL_GRAPH) }
                        )
                        addedTotal += result.triplesAdded
                        if (result.usedLlm) llmHits++
                        if (result.llmFailed) failedCount++
                        if (result.shouldMarkEnriched) {
                            extractor.markSourceEnriched(appCtx, doc.mediaUri, doc.fileFingerprint)
                        }
                        val processed = index + 1
                        updateState(
                            task = TASK_VISUAL_GRAPH,
                            running = true,
                            paused = pauseSignalFor(TASK_VISUAL_GRAPH).value,
                            processed = processed,
                            total = docs.size,
                            failed = failedCount,
                            stage = "Enriching",
                            currentItemName = doc.title,
                            currentItemStatus = result.message
                        )
                        postProgress(TASK_VISUAL_GRAPH, "Graph", "${doc.title} · ${processed}/${docs.size}", processed, docs.size)
                    }
                    com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphEvents.notifyChanged()
                    val summary = when {
                        llmHits > 0 && failedCount > 0 ->
                            "Enriched ${llmHits}/${docs.size} · ${addedTotal} links · ${failedCount} AI failed"
                        llmHits > 0 ->
                            "Enriched ${llmHits}/${docs.size} · ${addedTotal} links"
                        failedCount > 0 ->
                            "AI failed on ${failedCount}/${docs.size} · ${addedTotal} local links"
                        else ->
                            "Local pass on ${docs.size} · ${addedTotal} links"
                    }
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        processed = docs.size,
                        total = docs.size,
                        failed = failedCount,
                        stage = "Enrichment complete",
                        currentItemName = "",
                        currentItemStatus = summary
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", summary, docs.size, docs.size, force = true)
                    null
                }

                VISUAL_GRAPH_MODE_DEDUPE -> {
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        paused = false,
                        processed = 0,
                        total = 1,
                        failed = 0,
                        bytes = 0L,
                        bytesTotal = 0L,
                        stage = "Deduplicating",
                        currentItemName = "",
                        currentItemStatus = "",
                        error = null
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "Deduplicating entities…", 0, 1, force = true)
                    val merged = extractor.deduplicateEntitiesWithEmbeddings(
                        context = appCtx,
                        beforeEachBatch = { awaitResume(TASK_VISUAL_GRAPH, waitForUiIdle = false) },
                        onProgress = { processed, total ->
                            updateState(
                                task = TASK_VISUAL_GRAPH,
                                running = true,
                                paused = pauseSignalFor(TASK_VISUAL_GRAPH).value,
                                processed = processed,
                                total = total,
                                stage = "Deduplicating"
                            )
                            postProgress(TASK_VISUAL_GRAPH, "Graph", "Comparing entities · ${processed}/${total}", processed, total)
                        }
                    )
                    com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphEvents.notifyChanged()
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        processed = 1,
                        total = 1,
                        stage = "Deduplication complete",
                        currentItemName = "",
                        currentItemStatus = "Merged ${merged} duplicates"
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "Merged ${merged} duplicates", 1, 1, force = true)
                    null
                }

                VISUAL_GRAPH_MODE_GLINER_REMOVE -> {
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        paused = false,
                        processed = 0,
                        total = 1,
                        failed = 0,
                        bytes = 0L,
                        bytesTotal = 0L,
                        stage = "Removing GLiNER",
                        currentItemName = "",
                        currentItemStatus = "",
                        error = null
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "Removing GLiNER model…", 0, 1, force = true)
                    awaitResume(TASK_VISUAL_GRAPH)
                    val removed = withContext(Dispatchers.IO) {
                        com.amresalehin.emregallery.intelligence.graph.GlinerOnnxNerEngine.deleteModel(appCtx)
                    }
                    if (!removed) "Could not remove GLiNER model" else {
                        com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphEvents.notifyChanged()
                        updateState(
                            task = TASK_VISUAL_GRAPH,
                            running = true,
                            processed = 1,
                            total = 1,
                            bytes = 0L,
                            bytesTotal = 0L,
                            stage = "GLiNER removed",
                            currentItemName = "",
                            currentItemStatus = "GLiNER model removed"
                        )
                        postProgress(TASK_VISUAL_GRAPH, "Graph", "GLiNER model removed", 1, 1, force = true)
                        null
                    }
                }

                VISUAL_GRAPH_MODE_GLINER_DOWNLOAD -> {
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        paused = false,
                        processed = 0,
                        total = 100,
                        failed = 0,
                        bytes = 0L,
                        bytesTotal = 0L,
                        stage = "Downloading GLiNER",
                        currentItemName = "",
                        currentItemStatus = "",
                        error = null
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "Downloading GLiNER…", 0, 100, force = true)
                    val result = com.amresalehin.emregallery.intelligence.graph.GlinerOnnxNerEngine.downloadModel(
                        context = appCtx,
                        awaitIfResumed = { awaitResume(TASK_VISUAL_GRAPH, waitForUiIdle = false) },
                        onProgress = { downloaded, totalBytes ->
                            val pct = if (totalBytes > 0L) {
                                ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else 0
                            updateState(
                                task = TASK_VISUAL_GRAPH,
                                running = true,
                                paused = pauseSignalFor(TASK_VISUAL_GRAPH).value,
                                processed = pct,
                                total = 100,
                                stage = "Downloading GLiNER",
                                bytes = downloaded,
                                bytesTotal = totalBytes
                            )
                            val sizeText = if (totalBytes > 0L) {
                                "${AppNotifications.formatCompactBytes(downloaded)} / ${AppNotifications.formatCompactBytes(totalBytes)}"
                            } else {
                                AppNotifications.formatCompactBytes(downloaded)
                            }
                            postProgress(TASK_VISUAL_GRAPH, "Graph", sizeText, pct, 100)
                        }
                    )
                    val error = result.exceptionOrNull()
                    if (error != null) throw error
                    com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphEvents.notifyChanged()
                    updateState(
                        task = TASK_VISUAL_GRAPH,
                        running = true,
                        processed = 100,
                        total = 100,
                        stage = "GLiNER ready",
                        currentItemName = "",
                        currentItemStatus = "GLiNER NER ready for offline indexing"
                    )
                    postProgress(TASK_VISUAL_GRAPH, "Graph", "GLiNER ready", 100, 100, force = true)
                    null
                }

                else -> "Unknown Visual Graph operation: $mode"
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            android.util.Log.w("IndexingService", "Visual Graph operation failed: ${error.message}", error)
            error.localizedMessage?.takeIf { it.isNotBlank() } ?: "Visual Graph operation failed"
        }
    }

    private suspend fun runKnowledge(rescanAll: Boolean): String? {
        val appCtx = applicationContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        if (!SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)) {
            return "Embedding model (${profile.displayName}) is not installed."
        }
        val totalFiles = withContext(Dispatchers.IO) {
            com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.countAllKnowledgeFiles(appCtx, forceRefresh = true)
        }
        updateState(
            task = TASK_KNOWLEDGE,
            running = true,
            paused = false,
            processed = 0,
            total = totalFiles,
            failed = 0,
            currentItemName = "",
            error = null
        )
        refreshAggregateNotification(force = true)

        return try {
            com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer.indexAllKnowledgeRoots(
                context = appCtx,
                rescanAll = rescanAll,
                beforeEachFile = {
                    currentCoroutineContext().ensureActive()
                    awaitResume(TASK_KNOWLEDGE)
                },
                onProgressWithFailures = { processed, total, failed, currentName ->
                    updateState(
                        task = TASK_KNOWLEDGE,
                        running = true,
                        paused = pauseSignalFor(TASK_KNOWLEDGE).value,
                        processed = processed,
                        total = total,
                        failed = failed,
                        currentItemName = currentName,
                        error = null
                    )
                    refreshWakeLockLease()
                    refreshAggregateNotification(force = false)
                }
            )
            com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents.notifyChanged()
            null
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            android.util.Log.w("IndexingService", "Knowledge indexing failed: ${e.message}", e)
            e.message?.takeIf { it.isNotBlank() } ?: "Knowledge indexing failed"
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // On-device ML indexing is compute, not data transfer: use specialUse on Android 14+
            // (no 6h dataSync cap); fall back to dataSync where specialUse does not exist.
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            startForeground(NOTIFICATION_ID, notification, type)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun createServiceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val actionIntent = Intent(this, IndexingForegroundService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(
        title: String,
        message: String,
        progress: Int,
        max: Int,
        paused: Boolean = false,
        bigText: String? = null
    ): Notification {
        val openIntent = AppNotifications.createOpenIndexingStatusPendingIntent(this)
        val toggleAction = if (paused) {
            NotificationCompat.Action.Builder(
                R.drawable.ic_pip_play,
                "Resume",
                createServiceActionPendingIntent(ACTION_RESUME, REQ_CODE_RESUME)
            ).build()
        } else {
            NotificationCompat.Action.Builder(
                R.drawable.ic_pip_pause,
                "Pause",
                createServiceActionPendingIntent(ACTION_PAUSE, REQ_CODE_PAUSE)
            ).build()
        }
        val cancelAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notif_cancel,
            "Cancel",
            createServiceActionPendingIntent(ACTION_CANCEL, REQ_CODE_CANCEL)
        ).build()

        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_app_logo)
            .setColor(AppNotifications.BRAND_ACCENT_COLOR)
            .setContentTitle(title)
            .setContentText(message)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(toggleAction)
            .addAction(cancelAction)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (!bigText.isNullOrBlank()) {
            b.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
        }

        if (progress >= 0 && max > 0) {
            val clamped = progress.coerceIn(0, max)
            val pct = ((clamped.toLong() * 100L) / max.toLong()).toInt().coerceIn(0, 100)
            b.setProgress(max, clamped, false)
            b.setSubText(if (paused) "Paused · $pct%" else "$pct%")
        } else if (paused) {
            b.setProgress(0, 0, false)
            b.setSubText("Paused")
        } else {
            b.setProgress(0, 0, true)
        }
        return b.build()
    }

    private suspend fun downloadSemanticModel(force: Boolean) {
        val profile = SemanticIndexingSettings.getSelectedProfile(applicationContext)
        updateState(
            task = TASK_SEMANTIC_MODEL,
            running = true,
            paused = pauseSignalFor(TASK_SEMANTIC_MODEL).value,
            processed = 0,
            total = 100,
            stage = "connecting",
            error = null
        )
        postProgress(
            TASK_SEMANTIC_MODEL,
            profile.displayName,
            "Connecting…",
            0,
            100,
            force = true
        )
        SemanticModelManager.downloadModel(
            context = applicationContext,
            profile = profile,
            force = force,
            onProgress = { done, total ->
                val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                updateState(
                    task = TASK_SEMANTIC_MODEL,
                    running = true,
                    paused = pauseSignalFor(TASK_SEMANTIC_MODEL).value,
                    processed = pct,
                    total = 100,
                    bytes = done,
                    bytesTotal = total
                )
                val sizeText = if (total > 0L) "${AppNotifications.formatCompactBytes(done)} / ${AppNotifications.formatCompactBytes(total)}" else AppNotifications.formatCompactBytes(done)
                postProgress(
                    TASK_SEMANTIC_MODEL,
                    profile.displayName,
                    sizeText,
                    pct,
                    100
                )
            },
            onStage = { stg ->
                updateState(task = TASK_SEMANTIC_MODEL, running = true, stage = stg)
                postProgress(
                    TASK_SEMANTIC_MODEL,
                    profile.displayName,
                    when (stg) {
                        "connecting" -> "Connecting…"
                        "verifying" -> "Verifying…"
                        "extracting" -> "Extracting…"
                        "installing" -> "Installing…"
                        "ready" -> "Ready"
                        else -> "Downloading…"
                    },
                    -1,
                    0,
                    force = true
                )
            },
            awaitIfResumed = {
                awaitResume(TASK_SEMANTIC_MODEL)
            },
            onDetailedProgress = { prog ->
                val pct = if (prog.totalBytes > 0L) ((prog.bytesReceived * 100L) / prog.totalBytes).toInt().coerceIn(0, 100) else 0
                updateState(
                    task = TASK_SEMANTIC_MODEL,
                    running = true,
                    paused = pauseSignalFor(TASK_SEMANTIC_MODEL).value,
                    processed = pct,
                    total = 100,
                    stage = prog.stage,
                    bytes = prog.bytesReceived,
                    bytesTotal = prog.totalBytes,
                    speed = prog.speedBytesPerSec,
                    eta = prog.etaSeconds
                )
                if (prog.totalBytes > 0L) {
                    postProgress(
                        TASK_SEMANTIC_MODEL,
                        profile.displayName,
                        "${AppNotifications.formatCompactBytes(prog.bytesReceived)} / ${AppNotifications.formatCompactBytes(prog.totalBytes)}",
                        pct,
                        100
                    )
                }
            }
        )
    }

    private suspend fun runSemantic(rescanAll: Boolean): String? {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        updateState(task = TASK_SEMANTIC, running = true, paused = pauseSignalFor(TASK_SEMANTIC).value, error = null)
        val profile = SemanticIndexingSettings.getSelectedProfile(applicationContext)
        val hasClip = SemanticModelManager.isInstalled(applicationContext, profile)
        val hasKnowledge = SemanticModelManager.isKnowledgeModelInstalled(applicationContext, profile)
        check(hasClip) {
            "${profile.displayName} models are not downloaded yet."
        }
        val clipStore = SemanticEmbeddingStore.getInstance(applicationContext)
        val knowledgeStore = MediaKnowledgeStore.getInstance(applicationContext)
        val mediaLoadOk = runCatching { MediaRepository(contentResolver).loadMediaOrThrow() }.isSuccess
        val visibleMedia = loadAllVisibleMedia()
        val visibleUriSet = visibleMedia.mapTo(HashSet(visibleMedia.size)) { it.uri }

        // Prune stale embeddings for media that have been deleted, trashed, or hidden.
        // Never prune when the media query failed or returned nothing: that would wipe the whole index.
        if (mediaLoadOk && visibleUriSet.isNotEmpty()) {
            val staleClipUris = clipStore.getIndexedUris(profile.visionModelId).filter { it !in visibleUriSet }
            if (staleClipUris.isNotEmpty()) {
                clipStore.deleteBatch(staleClipUris, profile.visionModelId)
            }
            val staleKnowledgeUris = knowledgeStore.getIndexedHashes(profile.knowledgeModelId).keys.filter { uri ->
                com.amresalehin.emregallery.pkm.vault.KnowledgeUri.kindOf(uri) == com.amresalehin.emregallery.pkm.vault.KnowledgeKind.MEDIA &&
                    uri !in visibleUriSet
            }
            if (staleKnowledgeUris.isNotEmpty()) {
                knowledgeStore.deleteBatch(staleKnowledgeUris, profile.knowledgeModelId)
                runCatching {
                    com.amresalehin.emregallery.pkm.vault.KnowledgeLinkStore
                        .getInstance(applicationContext)
                        .deleteSources(staleKnowledgeUris)
                }
            }
        }

        val allMedia = SemanticIndexingSettings.filterMediaForSemanticIndexing(
            context = applicationContext,
            media = visibleMedia
        ) { it.relativePath }
        val total = allMedia.size
        if (total == 0) {
            updateState(task = TASK_SEMANTIC, running = false, processed = 0, total = 0, error = null)
            return null
        }

        if (rescanAll) {
            if (SemanticIndexingSettings.isIndexAllFolders(applicationContext)) {
                clipStore.clearForModel(profile.visionModelId)
                val mediaOnlyUris = knowledgeStore.getIndexedHashes(profile.knowledgeModelId).keys.filter { uri ->
                    com.amresalehin.emregallery.pkm.vault.KnowledgeUri.kindOf(uri) == com.amresalehin.emregallery.pkm.vault.KnowledgeKind.MEDIA
                }
                if (mediaOnlyUris.isNotEmpty()) {
                    knowledgeStore.deleteBatch(mediaOnlyUris, profile.knowledgeModelId)
                }
            } else {
                val scopedUris = allMedia.map { it.uri }
                clipStore.deleteBatch(scopedUris, profile.visionModelId)
                knowledgeStore.deleteBatch(scopedUris, profile.knowledgeModelId)
            }
        }

        // Snapshot auxiliary metadata across the full MediaStore once per indexing run.
        val prefsRepo = PreferencesRepository.getInstance(applicationContext)
        val favourites = runCatching { prefsRepo.favourites.first() }.getOrDefault(emptySet())
        val customTagsMap = runCatching { prefsRepo.customTagsMap.first() }.getOrDefault(emptyMap())
        val customPeopleMap = runCatching { prefsRepo.customPeopleMap.first() }.getOrDefault(emptyMap())
        val customAlbums = runCatching { prefsRepo.customAlbums.first() }.getOrDefault(emptyList())
        val albumsByUri = HashMap<String, MutableList<String>>()
        for (album in customAlbums) {
            for (u in album.mediaUris) {
                albumsByUri.getOrPut(u) { mutableListOf() }.add(album.name)
            }
        }
        val aiAnalyses = runCatching { AiMetadataStore.getInstance(applicationContext).getAllCompleted() }.getOrDefault(emptyMap())
        val exifMap = runCatching { com.amresalehin.emregallery.core.media.ExifMetadataCache.getInstance(applicationContext).loadAll() }.getOrDefault(emptyMap())
        val faceStore = FaceClusterStore.getInstance(applicationContext)
        val activeFaceEngine = FaceRecognitionSettings.getActiveEngine(applicationContext)
        val faceCounts = runCatching { faceStore.getFaceCountsByMediaUri(activeFaceEngine) }.getOrDefault(emptyMap())
        val namedPeopleByUri = HashMap<String, MutableList<String>>()
        runCatching {
            val summaries = faceStore.loadVisiblePeopleCached(activeFaceEngine)
                .filter { it.isNamed && it.displayName.isNotBlank() }
            val index = faceStore.personMediaIndex(activeFaceEngine, allMedia.filterNot { it.isVideo }.map { it.uri })
            for (summary in summaries) {
                index[summary.id]?.mediaUris?.forEach { uri ->
                    namedPeopleByUri.getOrPut(uri) { mutableListOf() }.add(summary.displayName)
                }
            }
        }

        val alreadyClip = if (rescanAll) emptySet() else clipStore.getIndexedUris(profile.visionModelId)
        val alreadyFailedClip = if (rescanAll) emptySet() else clipStore.getFailedUris(profile.visionModelId)
        val existingHashes = if (rescanAll) emptyMap() else knowledgeStore.getIndexedHashes(profile.knowledgeModelId)
        val existingFailedKnowledgeHashes = if (rescanAll) emptyMap() else knowledgeStore.getFailedHashes(profile.knowledgeModelId)
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val initialCompleted = if (rescanAll) 0 else allMedia.count { item ->
            val hasKb = !hasKnowledge || item.uri in existingHashes || item.uri in existingFailedKnowledgeHashes
            val hasVis = item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip
            hasKb && hasVis
        }
        var processed = initialCompleted
        var visited = 0
        var firstError: String? = null
        var fatalFailure: Throwable? = null
        val initialPaused = pauseSignalFor(TASK_SEMANTIC).value
        updateState(task = TASK_SEMANTIC, running = true, paused = initialPaused, processed = processed, total = total, error = null)
        postProgress(
            TASK_SEMANTIC,
            "Semantic",
            "$processed / $total",
            processed,
            total,
            force = true
        )

        var errorEvents = 0
        var consecutiveStateErrors = 0
        // A lone IllegalStateException (e.g. one undecodable image) is not fatal; three in a row is.
        fun isFatalEngineError(err: Throwable): Boolean {
            errorEvents++
            if (err is UnsatisfiedLinkError || err is OutOfMemoryError || err.javaClass.name.contains("OrtException")) return true
            if (err is IllegalStateException) { consecutiveStateErrors++; return consecutiveStateErrors >= 3 }
            return false
        }

        com.amresalehin.emregallery.search.PlaceLocationResolver.hydrateFromDisk(applicationContext)
        val cachedLocationsForKnowledge = runCatching { com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache.getInstance(applicationContext).loadAll() }.getOrDefault(emptyMap())

        try {
            for (item in allMedia) {
                currentCoroutineContext().ensureActive()
                val errorEventsBefore = errorEvents
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                val pauseSignal = pauseSignalFor(TASK_SEMANTIC)
                if (pauseSignal.value) {
                    updateState(task = TASK_SEMANTIC, running = true, paused = true, processed = processed, total = total, error = firstError)
                    refreshAggregateNotification(force = true)
                    pauseSignal.first { !it }
                    updateState(task = TASK_SEMANTIC, running = true, paused = false, processed = processed, total = total, error = firstError)
                    refreshAggregateNotification(force = true)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
                    var thermalChecks = 0
                    while (powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE && thermalChecks < 12) {
                        currentCoroutineContext().ensureActive()
                        updateState(
                            task = TASK_SEMANTIC,
                            running = true,
                            paused = false,
                            processed = processed,
                            total = total,
                            currentItemName = item.name,
                            currentItemStatus = "Cooling down…",
                            error = firstError
                        )
                        delay(5_000L)
                        thermalChecks++
                    }
                }

                val wasAlreadyCounted = !rescanAll &&
                    (!hasKnowledge || item.uri in existingHashes || item.uri in existingFailedKnowledgeHashes) &&
                    (item.isVideo || item.uri in alreadyClip || item.uri in alreadyFailedClip)

                // 1. Build & embed unified MediaKnowledgeDocument if new or metadata changed.
                var knowledgeOk = !hasKnowledge
                if (hasKnowledge) {
                    val ocrText = runCatching {
                        TesseractOcr.readCachedResult(applicationContext, Uri.parse(item.uri))
                    }.getOrNull()
                    val people = buildList {
                        addAll(namedPeopleByUri[item.uri].orEmpty())
                        addAll(customPeopleMap[item.uri].orEmpty())
                    }
                    val effectivePlace = com.amresalehin.emregallery.search.PlaceLocationResolver.getCachedEffectivePlace(applicationContext, item.uri, cachedLocationsForKnowledge)
                    val doc = MediaKnowledgeDocumentBuilder.build(
                        item = item,
                        placeName = effectivePlace,
                        peopleNames = people,
                        faceCount = faceCounts[item.uri] ?: 0,
                        albumNames = albumsByUri[item.uri].orEmpty(),
                        customTags = customTagsMap[item.uri].orEmpty(),
                        isFavorite = item.uri in favourites,
                        ocrText = ocrText,
                        aiAnalysis = aiAnalyses[item.uri],
                        exif = exifMap[item.uri],
                        userNote = com.amresalehin.emregallery.core.catalog.MediaNoteStore.getInstance(applicationContext).getNote(item.uri),
                        chunkWordLimit = profile.chunkWordLimit,
                        chunkWordOverlap = profile.chunkWordOverlap
                    )
                    if (rescanAll || (existingHashes[item.uri] != doc.contentHash && existingFailedKnowledgeHashes[item.uri] != doc.contentHash)) {
                        val chunkVecs = ArrayList<FloatArray>(doc.chunks.size)
                        var knowledgeErrReason: String? = null
                        for (chunk in doc.chunks) {
                            val result = runCatching { MediaKnowledgeEmbedder.embedText(applicationContext, chunk, profile) }
                            val err = result.exceptionOrNull()
                            if (err != null) {
                                if (err is CancellationException) throw err
                                knowledgeErrReason = err.localizedMessage ?: err.javaClass.simpleName
                                if (firstError == null) firstError = "Knowledge embedder: $knowledgeErrReason"
                                android.util.Log.e("IndexingService", "Knowledge embed failed for ${item.name}", err)
                                if (isFatalEngineError(err)) {
                                    fatalFailure = err
                                    break
                                }
                                break
                            }
                            val vec = result.getOrNull()
                            if (vec == null) {
                                knowledgeErrReason = "Empty knowledge embedding"
                                break
                            }
                            chunkVecs.add(vec)
                        }
                        if (fatalFailure != null) break
                        if (chunkVecs.size != doc.chunks.size) {
                            knowledgeStore.recordFailure(
                                mediaUri = item.uri,
                                modelId = profile.knowledgeModelId,
                                contentHash = doc.contentHash,
                                reason = knowledgeErrReason ?: "Incomplete chunk embeddings"
                            )
                        } else {
                            knowledgeStore.saveDocumentWithEmbeddings(
                                doc = doc,
                                chunkEmbeddings = chunkVecs,
                                modelId = profile.knowledgeModelId
                            )
                            runCatching {
                                val kg = com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphStore.getInstance(applicationContext)
                                val effectiveTs = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
                                val exifInfo = exifMap[item.uri]
                                val aiInfo = aiAnalyses[item.uri]
                                kg.upsertPhotoExifGraph(
                                    mediaUri = item.uri,
                                    displayName = item.name,
                                    dateTakenMillis = effectiveTs,
                                    placeName = effectivePlace,
                                    cameraModel = exifInfo?.cameraDisplayName?.takeIf { it.isNotBlank() },
                                    peopleNames = people
                                )
                                val visualConcepts = buildList {
                                    addAll(customTagsMap[item.uri].orEmpty())
                                    if (aiInfo != null && aiInfo.isCompleted) {
                                        addAll(aiInfo.tags)
                                        addAll(aiInfo.suggestedCollections)
                                    }
                                }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                                if (visualConcepts.isNotEmpty() || !aiInfo?.description.isNullOrBlank()) {
                                    kg.linkVisualEntitiesToPhoto(
                                        mediaUri = item.uri,
                                        concepts = visualConcepts,
                                        summaryDescription = aiInfo?.description
                                    )
                                }
                            }
                            knowledgeOk = true
                        }
                    } else {
                        knowledgeOk = true
                    }
                }

                // 2. Encode raw photo pixels with active visual encoder (CLIP / SigLIP 2).
                var clipOk = item.isVideo || (!rescanAll && (item.uri in alreadyClip || item.uri in alreadyFailedClip))
                if (!item.isVideo && (rescanAll || (item.uri !in alreadyClip && item.uri !in alreadyFailedClip))) {
                    val result = com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.heavyMlSemaphore.withPermit {
                        runCatching {
                            ClipOnnxEngine.encodeImageUri(applicationContext, Uri.parse(item.uri), profile)
                        }
                    }
                    val err = result.exceptionOrNull()
                    if (err != null) {
                        if (err is CancellationException) throw err
                        val reason = err.localizedMessage ?: err.javaClass.simpleName
                        if (firstError == null) firstError = "Visual encoder: $reason"
                        android.util.Log.e("IndexingService", "Visual embed failed for ${item.name}", err)
                        if (isFatalEngineError(err)) {
                            fatalFailure = err
                            break
                        }
                        clipStore.recordFailure(item.uri, profile.visionModelId, reason)
                        clipOk = true
                    } else {
                        val vec = result.getOrNull()
                        if (vec != null) {
                            clipStore.saveEmbedding(item.uri, vec, profile.visionModelId)
                            clipOk = true
                        } else {
                            val reason = "Visual encoder: failed to decode ${item.name}"
                            if (firstError == null) firstError = reason
                            clipStore.recordFailure(item.uri, profile.visionModelId, reason)
                            clipOk = true
                        }
                    }
                }

                if (errorEvents == errorEventsBefore) consecutiveStateErrors = 0
                // A knowledge embedding that failed non-fatally is retried next run, but must not
                // leave this run's progress stuck below 100%.
                if (!knowledgeOk && hasKnowledge && firstError != null && fatalFailure == null) knowledgeOk = true
                if (knowledgeOk && clipOk && !wasAlreadyCounted) {
                    processed = (processed + 1).coerceAtMost(total)
                }
                visited++
                kotlinx.coroutines.yield()
                if (visited <= 5 || visited % 4 == 0 || visited == total) {
                    updateState(
                        task = TASK_SEMANTIC,
                        running = true,
                        paused = pauseSignalFor(TASK_SEMANTIC).value,
                        processed = processed,
                        total = total,
                        currentItemName = item.name,
                        error = firstError
                    )
                    postProgress(
                        TASK_SEMANTIC,
                        "Semantic",
                        "$processed / $total",
                        processed,
                        total
                    )
                }
            }
        } finally {
            ClipOnnxEngine.closeVisionSession()
            MediaKnowledgeEmbedder.close()
        }

        return firstError
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        android.util.Log.w("IndexingService", "Foreground service timeout reached (type=$fgsType); stopping gracefully")
        val resumableTasks = mutableListOf<String>()
        for ((taskKey, job) in taskJobs.entries.toList()) {
            val wasPaused = pauseSignalFor(taskKey).value
            timedOutTasks.add(taskKey)
            taskJobs.remove(taskKey, job)
            job.cancel(CancellationException(TIMEOUT_CANCEL_REASON))
            pauseSignalFor(taskKey).value = false
            updateState(task = taskKey, running = false, paused = false, error = if (wasPaused) null else "Paused by Android background time limit")
            if (wasPaused) {
                markTaskUnfinished(applicationContext, taskKey, false)
            } else if (taskKey in RESUMABLE_TASKS) {
                resumableTasks.add(taskKey)
            }
        }
        if (resumableTasks.isNotEmpty()) {
            IndexingResumeWorker.enqueue(applicationContext, resumableTasks)
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        AppNotifications.safeCancel(this, NOTIFICATION_ID)
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val activeResumable = synchronized(notificationLock) {
            taskJobs.entries
                .filter { it.value.isActive && it.key in RESUMABLE_TASKS && !pauseSignalFor(it.key).value }
                .map { it.key }
        }
        if (activeResumable.isNotEmpty()) {
            savePendingResumeTasks(applicationContext, activeResumable)
            IndexingResumeWorker.enqueue(applicationContext, activeResumable)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isServiceDestroyed = true
        val (activeResumable, pausedTasks) = synchronized(notificationLock) {
            val resumable = taskJobs.entries
                .filter { it.value.isActive && it.key in RESUMABLE_TASKS && !pauseSignalFor(it.key).value }
                .map { it.key }
            val paused = taskJobs.entries
                .filter { it.value.isActive && pauseSignalFor(it.key).value }
                .map { it.key }
            taskJobs.values.forEach { it.cancel() }
            taskJobs.clear()
            releaseWakeLockLocked()
            resumable to paused
        }
        for (pausedTask in pausedTasks) {
            markTaskUnfinished(applicationContext, pausedTask, false)
        }
        if (activeResumable.isNotEmpty()) {
            savePendingResumeTasks(applicationContext, activeResumable)
            IndexingResumeWorker.enqueue(applicationContext, activeResumable)
        }
        val activeKeys = _taskStates.value.values.filter { it.running }.map { it.task }
        for (taskKey in activeKeys) {
            pauseSignalFor(taskKey).value = false
            updateState(task = taskKey, running = false, paused = false)
        }
        AppNotifications.safeCancel(this, NOTIFICATION_ID)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private val _stateVersion = MutableStateFlow(0L)
        val stateVersion: StateFlow<Long> = _stateVersion.asStateFlow()
        private val _taskStates = MutableStateFlow<Map<String, IndexingTaskSnapshot>>(emptyMap())
        val taskStates: StateFlow<Map<String, IndexingTaskSnapshot>> = _taskStates.asStateFlow()

        const val STATE_PREFS = "indexing_service_state"
        const val KEY_TASK = "task"
        const val KEY_RUNNING = "running"
        const val KEY_PAUSED = "paused"
        const val KEY_PROCESSED = "processed"
        const val KEY_TOTAL = "total"
        const val KEY_FACES = "faces"
        const val KEY_FAILED = "failed"
        const val KEY_STAGE = "stage"
        const val KEY_BYTES = "bytes"
        const val KEY_BYTES_TOTAL = "bytes_total"
        const val KEY_SPEED = "speed"
        const val KEY_ETA = "eta"
        const val KEY_CURRENT_ITEM_NAME = "current_item_name"
        const val KEY_CURRENT_ITEM_STATUS = "current_item_status"
        const val KEY_GROUPING_STATUS = "grouping_status"
        const val KEY_DETECTION_STATE = "detection_state"
        const val KEY_DETECTION_PROCESSED = "detection_processed"
        const val KEY_DETECTION_TOTAL = "detection_total"
        const val KEY_EMBEDDING_STATE = "embedding_state"
        const val KEY_EMBEDDING_PROCESSED = "embedding_processed"
        const val KEY_EMBEDDING_TOTAL = "embedding_total"
        const val KEY_CLUSTERING_STATE = "clustering_state"
        const val KEY_CLUSTERING_PROCESSED = "clustering_processed"
        const val KEY_CLUSTERING_TOTAL = "clustering_total"
        const val KEY_ERROR = "error"
        const val KEY_ENGINE_ID = "engine_id"
        const val KEY_PHOTOS_WITH_FACES = "photos_with_faces"

        /** Identity-compared sentinel: "leave the stored error untouched". Pass null to clear it. */
        private val KEEP_ERROR: String = String(charArrayOf('\u0000', 'k'))
        const val TASK_LOCATION = "location"
        const val TASK_AI = "ai"
        const val TASK_OCR = "ocr"
        const val TASK_FACE = "face"
        const val TASK_MODEL = "model"
        const val TASK_SEMANTIC = "semantic"
        const val TASK_SEMANTIC_MODEL = "semantic_model"
        const val TASK_KNOWLEDGE = "knowledge"
        const val TASK_SPEECH = "speech"
        const val TASK_VISUAL_GRAPH = "visual_graph"
        const val TASK_BOOKMARKS = "bookmarks"
        const val VISUAL_GRAPH_MODE_REBUILD = "rebuild"
        const val VISUAL_GRAPH_MODE_ENRICH = "enrich"
        const val VISUAL_GRAPH_MODE_DEDUPE = "dedupe"
        const val VISUAL_GRAPH_MODE_GLINER_DOWNLOAD = "gliner_download"
        const val VISUAL_GRAPH_MODE_GLINER_REMOVE = "gliner_remove"
        private const val CHANNEL_ID = AppNotifications.CHANNEL_INDEXING
        private const val NOTIFICATION_ID = AppNotifications.INDEXING_NOTIFICATION_ID
        private const val NOTIFICATION_THROTTLE_MS = 450L
        private const val REQ_CODE_PAUSE = 4111
        private const val REQ_CODE_RESUME = 4112
        private const val REQ_CODE_CANCEL = 4113
        private const val ACTION_START_OCR = "com.amresalehin.emregallery.indexing.START_OCR"
        private const val ACTION_START_FACE = "com.amresalehin.emregallery.indexing.START_FACE"
        private const val ACTION_START_LOCATION = "com.amresalehin.emregallery.indexing.START_LOCATION"
        private const val ACTION_DOWNLOAD_MODEL = "com.amresalehin.emregallery.indexing.DOWNLOAD_MODEL"
        private const val ACTION_START_AI = "com.amresalehin.emregallery.indexing.START_AI"
        private const val ACTION_START_SEMANTIC = "com.amresalehin.emregallery.indexing.START_SEMANTIC"
        private const val ACTION_DOWNLOAD_SEMANTIC_MODEL = "com.amresalehin.emregallery.indexing.DOWNLOAD_SEMANTIC_MODEL"
        private const val ACTION_START_KNOWLEDGE = "com.amresalehin.emregallery.indexing.START_KNOWLEDGE"
        private const val ACTION_START_SPEECH = "com.amresalehin.emregallery.indexing.START_SPEECH"
        private const val ACTION_START_VISUAL_GRAPH = "com.amresalehin.emregallery.indexing.START_VISUAL_GRAPH"
        private const val ACTION_START_BOOKMARKS = "com.amresalehin.emregallery.indexing.START_BOOKMARKS"
        private const val ACTION_PAUSE = "com.amresalehin.emregallery.indexing.PAUSE"
        private const val ACTION_RESUME = "com.amresalehin.emregallery.indexing.RESUME"
        private const val ACTION_CANCEL = "com.amresalehin.emregallery.indexing.CANCEL"
        private const val ACTION_STATUS = "com.amresalehin.emregallery.indexing.STATUS"
        private const val EXTRA_LANGUAGES = "languages"
        private const val EXTRA_MLKIT_LANGUAGES = "mlkit_languages"
        private const val EXTRA_PPOCR_PACKS = "ppocr_packs"
        private const val EXTRA_RESCAN_ALL = "rescan_all"
        private const val EXTRA_MODEL = "ocr_model"
        private const val EXTRA_FORCE = "force"
        private const val EXTRA_VISUAL_GRAPH_MODE = "visual_graph_mode"
        private const val KEY_VISUAL_GRAPH_MODE = "visual_graph_mode"
        const val EXTRA_ENGINE_ID = "engine_id"
        const val EXTRA_RETRY_FAILED_ONLY = "retry_failed_only"
        const val EXTRA_FOLDERS = "face_indexing_folders"
        const val EXTRA_TASK = "task"

        private fun command(context: Context, action: String, configure: Intent.() -> Unit = {}): Boolean {
            val intent = Intent(context, IndexingForegroundService::class.java).setAction(action).apply(configure)
            return if (action == ACTION_PAUSE || action == ACTION_RESUME || action == ACTION_CANCEL || action == ACTION_STATUS) {
                runCatching {
                    context.startService(intent)
                    true
                }.onFailure { err ->
                    android.util.Log.w("IndexingService", "Ignored background startService for $action: ${err.message}")
                }.getOrDefault(false)
            } else {
                runCatching {
                    ContextCompat.startForegroundService(context, intent)
                    true
                }.onFailure { err ->
                    android.util.Log.w("IndexingService", "startForegroundService failed for $action: ${err.message}", err)
                }.getOrElse {
                    runCatching {
                        context.startService(intent)
                        true
                    }.getOrDefault(false)
                }
            }
        }

        fun startOcr(
            context: Context,
            languages: List<String>,
            rescanAll: Boolean = false,
            modelId: String = "fast",
            engineId: String = "tesseract",
            mlKitLanguages: List<String> = listOf(com.amresalehin.emregallery.intelligence.ocr.MlKitLanguage.LATIN.code),
            ppOcrPacks: List<String> = listOf("en")
        ) =
            command(context, ACTION_START_OCR) {
                putStringArrayListExtra(EXTRA_LANGUAGES, ArrayList(languages))
                putStringArrayListExtra(EXTRA_MLKIT_LANGUAGES, ArrayList(mlKitLanguages))
                putStringArrayListExtra(EXTRA_PPOCR_PACKS, ArrayList(ppOcrPacks))
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
                putExtra(EXTRA_MODEL, modelId)
                putExtra(EXTRA_ENGINE_ID, engineId)
            }

        fun startFace(
            context: Context,
            rescanAll: Boolean = false,
            engineId: String = YoloFaceConstants.ENGINE_ID,
            folders: List<String>? = null
        ) =
            command(context, ACTION_START_FACE) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
                putExtra(EXTRA_ENGINE_ID, engineId)
                if (folders != null) {
                    putStringArrayListExtra(EXTRA_FOLDERS, ArrayList(folders))
                }
            }

        fun retryFailedFaces(
            context: Context,
            engineId: String = YoloFaceConstants.ENGINE_ID
        ) =
            command(context, ACTION_START_FACE) {
                putExtra(EXTRA_RETRY_FAILED_ONLY, true)
                putExtra(EXTRA_ENGINE_ID, engineId)
            }

        fun startLocation(context: Context, rescanAll: Boolean = false) =
            command(context, ACTION_START_LOCATION) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
            }

        fun downloadModel(
            context: Context,
            force: Boolean = false,
            engineId: String = YoloFaceConstants.ENGINE_ID
        ) =
            command(context, ACTION_DOWNLOAD_MODEL) {
                putExtra(EXTRA_FORCE, force)
                putExtra(EXTRA_ENGINE_ID, engineId)
            }

        fun startBookmarks(
            context: Context,
            rescanAll: Boolean = false
        ) =
            command(context, ACTION_START_BOOKMARKS) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
            }

        fun startAi(
            context: Context,
            rescanAll: Boolean = false,
            retryFailedOnly: Boolean = false
        ) =
            command(context, ACTION_START_AI) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
                putExtra(EXTRA_RETRY_FAILED_ONLY, retryFailedOnly)
            }

        fun startSemantic(
            context: Context,
            rescanAll: Boolean = false
        ) =
            command(context, ACTION_START_SEMANTIC) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
            }

        fun startKnowledge(
            context: Context,
            rescanAll: Boolean = false
        ) =
            command(context, ACTION_START_KNOWLEDGE) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
            }

        fun startSpeechTranscription(
            context: Context,
            rescanAll: Boolean = false,
            retryFailedOnly: Boolean = false
        ) =
            command(context, ACTION_START_SPEECH) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
                putExtra(EXTRA_RETRY_FAILED_ONLY, retryFailedOnly)
            }

        fun startVisualGraph(context: Context, mode: String? = null): Boolean {
            val appCtx = context.applicationContext
            if (mode != null) {
                appCtx.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_VISUAL_GRAPH_MODE, mode)
                    .apply()
            }
            val selectedMode = getVisualGraphMode(appCtx)
            return command(appCtx, ACTION_START_VISUAL_GRAPH) {
                putExtra(EXTRA_VISUAL_GRAPH_MODE, selectedMode)
            }
        }

        fun getVisualGraphMode(context: Context): String =
            context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_VISUAL_GRAPH_MODE, VISUAL_GRAPH_MODE_REBUILD)
                ?.takeIf {
                    it in setOf(
                        VISUAL_GRAPH_MODE_REBUILD,
                        VISUAL_GRAPH_MODE_ENRICH,
                        VISUAL_GRAPH_MODE_DEDUPE,
                        VISUAL_GRAPH_MODE_GLINER_DOWNLOAD,
                        VISUAL_GRAPH_MODE_GLINER_REMOVE
                    )
                } ?: VISUAL_GRAPH_MODE_REBUILD

        private fun clearVisualGraphMode(context: Context) {
            context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_VISUAL_GRAPH_MODE)
                .apply()
        }

        fun downloadSemanticModel(
            context: Context,
            force: Boolean = false
        ) =
            command(context, ACTION_DOWNLOAD_SEMANTIC_MODEL) {
                putExtra(EXTRA_FORCE, force)
            }

        fun pause(context: Context, task: String? = null) = command(context, ACTION_PAUSE) {
            if (task != null) putExtra(EXTRA_TASK, task)
        }
        fun resume(context: Context, task: String? = null) = command(context, ACTION_RESUME) {
            if (task != null) putExtra(EXTRA_TASK, task)
        }
        fun cancel(context: Context, task: String? = null) {
            val appCtx = context.applicationContext
            if (task == null) {
                RESUMABLE_TASKS.forEach {
                    markAutoTask(appCtx, it, false)
                    markTaskUnfinished(appCtx, it, false)
                    removePendingResumeTask(appCtx, it)
                }
                clearVisualGraphMode(appCtx)
                IndexingResumeWorker.cancel(appCtx)
            } else {
                markAutoTask(appCtx, task, false)
                markTaskUnfinished(appCtx, task, false)
                removePendingResumeTask(appCtx, task)
                if (task == TASK_VISUAL_GRAPH) clearVisualGraphMode(appCtx)
                if (getUnfinishedAndPendingTasks(appCtx).isEmpty()) {
                    IndexingResumeWorker.cancel(appCtx)
                }
            }
            val dispatched = command(context, ACTION_CANCEL) {
                if (task != null) putExtra(EXTRA_TASK, task)
            }
            if (!dispatched) {
                val keysToStop = if (task != null) listOf(task) else _taskStates.value.keys.toList()
                _taskStates.update { current ->
                    var next = current
                    for (k in keysToStop) {
                        val prev = next[k] ?: continue
                        if (prev.running || prev.paused) {
                            next = next + (k to prev.copy(running = false, paused = false, error = "Cancelled"))
                        }
                    }
                    next
                }
                clearStaleRunningState(appCtx)
                _stateVersion.update { it + 1L }
            }
        }

        suspend fun cancelAndAwaitIdle(context: Context, timeoutMs: Long = 10_000L) {
            val hadActive = _taskStates.value.values.any { it.running }
            cancel(context)
            if (hadActive) {
                withTimeoutOrNull(timeoutMs) {
                    _taskStates.first { states -> states.values.none { it.running } }
                }
                delay(100L)
            }
        }
        private const val TIMEOUT_CANCEL_REASON = "Foreground service time limit reached"
        private const val KEY_PENDING_RESUME_TASKS = "pending_timeout_resume_tasks"
        private const val KEY_UNFINISHED_TASKS = "unfinished_active_tasks"
        private val RESUMABLE_TASKS = setOf(TASK_OCR, TASK_FACE, TASK_LOCATION, TASK_AI, TASK_SEMANTIC, TASK_KNOWLEDGE, TASK_SPEECH, TASK_VISUAL_GRAPH, TASK_BOOKMARKS)
        private val taskPrefsLock = Any()

        fun markTaskUnfinished(context: Context, task: String, unfinished: Boolean) {
            if (task !in RESUMABLE_TASKS) return
            synchronized(taskPrefsLock) {
                val sp = context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                val cur = sp.getStringSet(KEY_UNFINISHED_TASKS, emptySet()).orEmpty()
                val next = if (unfinished) cur + task else cur - task
                if (next != cur) sp.edit().putStringSet(KEY_UNFINISHED_TASKS, next).apply()
            }
        }

        fun removePendingResumeTask(context: Context, task: String) {
            synchronized(taskPrefsLock) {
                val sp = context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                val cur = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet()).orEmpty()
                if (task in cur) {
                    sp.edit().putStringSet(KEY_PENDING_RESUME_TASKS, cur - task).apply()
                }
            }
        }

        fun getUnfinishedAndPendingTasks(context: Context): List<String> = synchronized(taskPrefsLock) {
            val sp = context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            val pending = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet()).orEmpty()
            val unfinished = sp.getStringSet(KEY_UNFINISHED_TASKS, emptySet()).orEmpty()
            (pending + unfinished).filter { it in RESUMABLE_TASKS }.distinct()
        }

        fun savePendingResumeTasks(context: Context, tasks: List<String>) {
            val valid = tasks.filter { it in RESUMABLE_TASKS }.toSet()
            if (valid.isEmpty()) return
            synchronized(taskPrefsLock) {
                val sp = context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                val merged = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet()).orEmpty() + valid
                sp.edit().putStringSet(KEY_PENDING_RESUME_TASKS, merged).apply()
            }
        }

        private const val KEY_AUTO_TASKS = "auto_catchup_tasks"
        private const val KEY_LAST_AUTO_PREFIX = "last_auto_run_"
        private const val AUTO_CATCHUP_MIN_INTERVAL_MS = 20L * 60 * 1000

        /** Remembers which indexers the user turned on so new photos / killed runs are picked up later. */
        fun markAutoTask(context: Context, task: String, enabled: Boolean) {
            if (task !in RESUMABLE_TASKS) return
            synchronized(taskPrefsLock) {
                val sp = context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                val cur = sp.getStringSet(KEY_AUTO_TASKS, emptySet()).orEmpty()
                val next = if (enabled) cur + task else cur - task
                if (next != cur) sp.edit().putStringSet(KEY_AUTO_TASKS, next).apply()
            }
        }

        private suspend fun autoTasksDue(appCtx: Context): List<String> {
            val due = synchronized(taskPrefsLock) {
                val sp = appCtx.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val dueTasks = sp.getStringSet(KEY_AUTO_TASKS, emptySet()).orEmpty()
                    .filter { it in RESUMABLE_TASKS }
                    .filter { now - sp.getLong(KEY_LAST_AUTO_PREFIX + it, 0L) >= AUTO_CATCHUP_MIN_INTERVAL_MS }
                if (dueTasks.isNotEmpty()) {
                    sp.edit().apply { dueTasks.forEach { putLong(KEY_LAST_AUTO_PREFIX + it, now) } }.apply()
                }
                dueTasks
            }
            return due.filter { canAutoRun(appCtx, it) }
        }

        suspend fun canAutoRunTask(context: Context, task: String): Boolean =
            canAutoRun(context.applicationContext, task)

        /** Cheap preconditions so auto catch-up never produces avoidable error states. */
        private suspend fun canAutoRun(appCtx: Context, task: String): Boolean = runCatching {
            when (task) {
                TASK_AI -> AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS).isConfigured
                TASK_SEMANTIC -> SemanticModelManager.isInstalled(appCtx)
                TASK_KNOWLEDGE -> SemanticModelManager.isKnowledgeModelInstalled(appCtx)
                TASK_BOOKMARKS -> {
                    com.amresalehin.emregallery.pkm.webclipper.WebClipperEngine.isAiEnrichmentReady(appCtx)
                }
                TASK_FACE -> FaceEngineRegistry.getFactory(FaceRecognitionSettings.getActiveEngine(appCtx))
                    ?.isInstalled(appCtx) == true
                TASK_SPEECH -> {
                    val speechConfig = com.amresalehin.emregallery.intelligence.speech.SpeechToTextSettings.current(appCtx)
                    val localReady = com.amresalehin.emregallery.intelligence.speech.WhisperOnnxEngine.anyTierInstalled(appCtx) != null
                    val cloudReady = com.amresalehin.emregallery.intelligence.speech.SpeechToTextEngine.isCloudSttConfigured(appCtx)
                    val deviceReady = com.amresalehin.emregallery.intelligence.speech.AndroidLiveSpeechEngine.supportsAudioSourcePipe(appCtx)
                    when (speechConfig.engineMode) {
                        com.amresalehin.emregallery.intelligence.speech.SpeechEngineMode.AUTO -> localReady || cloudReady || deviceReady
                        com.amresalehin.emregallery.intelligence.speech.SpeechEngineMode.DEVICE -> deviceReady
                        com.amresalehin.emregallery.intelligence.speech.SpeechEngineMode.LOCAL -> localReady
                        com.amresalehin.emregallery.intelligence.speech.SpeechEngineMode.CLOUD -> cloudReady
                    }
                }
                else -> true
            }
        }.getOrDefault(false)

        suspend fun startResumableTask(context: Context, task: String): Boolean {
            val appCtx = context.applicationContext
            val prefs = PreferencesRepository.getInstance(appCtx)
            return when (task) {
                TASK_OCR -> {
                    val languages = runCatching { prefs.ocrLanguages.first().toList() }.getOrDefault(listOf("eng"))
                    val mlKit = runCatching { prefs.mlKitLanguages.first().toList() }
                        .getOrDefault(listOf(com.amresalehin.emregallery.intelligence.ocr.MlKitLanguage.LATIN.code))
                    val ppOcr = runCatching { prefs.ppOcrScriptPacks.first().toList() }.getOrDefault(listOf("en"))
                    val model = runCatching { prefs.ocrModel.first() }.getOrDefault("fast")
                    val engine = runCatching { prefs.ocrEngine.first() }.getOrDefault("tesseract")
                    startOcr(
                        context = appCtx,
                        languages = languages,
                        rescanAll = false,
                        modelId = model,
                        engineId = engine,
                        mlKitLanguages = mlKit,
                        ppOcrPacks = ppOcr
                    )
                }
                TASK_FACE -> {
                    val engineId = FaceRecognitionSettings.getActiveEngine(appCtx)
                    startFace(context = appCtx, rescanAll = false, engineId = engineId)
                }
                TASK_LOCATION -> startLocation(appCtx, rescanAll = false)
                TASK_AI -> startAi(appCtx, rescanAll = false)
                TASK_SEMANTIC -> startSemantic(appCtx, rescanAll = false)
                TASK_KNOWLEDGE -> startKnowledge(appCtx, rescanAll = false)
                TASK_SPEECH -> startSpeechTranscription(appCtx, rescanAll = false)
                TASK_VISUAL_GRAPH -> startVisualGraph(appCtx)
                TASK_BOOKMARKS -> startBookmarks(appCtx, rescanAll = false)
                else -> false
            }
        }

        suspend fun resumePendingTimeoutTasksIfAny(context: Context) {
            val appCtx = context.applicationContext
            val (timedOut, unfinished) = synchronized(taskPrefsLock) {
                val sp = appCtx.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                val t = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet())
                    ?.filter { it in RESUMABLE_TASKS }
                    .orEmpty()
                val u = sp.getStringSet(KEY_UNFINISHED_TASKS, emptySet())
                    ?.filter { it in RESUMABLE_TASKS }
                    .orEmpty()
                if (t.isNotEmpty()) sp.edit().remove(KEY_PENDING_RESUME_TASKS).apply()
                t to u
            }
            // Immediately resume timed-out or unexpectedly killed unfinished runs (bypassing cooldown),
            // and also catch up indexers the user enabled earlier for new photos.
            val immediate = (timedOut + unfinished).distinct().filter { canAutoRun(appCtx, it) }
            val pending = (immediate + autoTasksDue(appCtx)).distinct()
            if (pending.isEmpty()) return

            val failed = mutableListOf<String>()
            for (task in pending) {
                if (isTaskActiveInProcess(task)) continue
                try {
                    val started = startResumableTask(appCtx, task)
                    if (!started) {
                        failed.add(task)
                    }
                } catch (cancelled: CancellationException) {
                    failed.add(task)
                    savePendingResumeTasks(appCtx, failed)
                    throw cancelled
                } catch (e: Exception) {
                    android.util.Log.w("IndexingService", "Deferred foreground resume failed for $task", e)
                    failed.add(task)
                }
            }
            if (failed.isNotEmpty()) {
                savePendingResumeTasks(appCtx, failed)
            }
        }

        fun isTaskActiveInProcess(task: String): Boolean =
            _taskStates.value[task]?.running == true

        fun clearStaleRunningState(context: Context) {
            if (_taskStates.value.values.any { it.running }) return
            val sp = context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
            if (sp.getBoolean(KEY_RUNNING, false) || sp.getBoolean(KEY_PAUSED, false)) {
                sp.edit()
                    .putBoolean(KEY_RUNNING, false)
                    .putBoolean(KEY_PAUSED, false)
                    .apply()
            }
        }

        fun clearIdleTaskSnapshot(context: Context, task: String) {
            if (isTaskActiveInProcess(task)) return
            _taskStates.update { current ->
                if (current[task]?.running == true) current else current - task
            }
            runCatching {
                val sp = context.applicationContext.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                val editor = sp.edit()
                    .remove("running_$task")
                    .remove("paused_$task")
                    .remove("processed_$task")
                    .remove("total_$task")
                    .remove("failed_$task")
                    .remove("error_$task")
                if (_taskStates.value.values.none { it.running } && sp.getString(KEY_TASK, "") == task) {
                    editor
                        .putBoolean(KEY_RUNNING, false)
                        .putBoolean(KEY_PAUSED, false)
                        .putInt(KEY_PROCESSED, 0)
                        .putInt(KEY_TOTAL, 0)
                        .putInt(KEY_FAILED, 0)
                        .remove(KEY_ERROR)
                }
                editor.apply()
            }
            _stateVersion.update { it + 1L }
        }

        fun status(context: Context) = command(context, ACTION_STATUS)
    }
}
