package com.amresalehin.emregallery.studio.batchorganizer

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.FileObserver
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Coordinates WorkManager schedules for Workflows and the real-time
 * `BatchFolderWatcherService` for Folder Automations.
 */
object BatchWorkflowScheduler {

    private const val WORK_PREFIX = "emre_batch_workflow_"
    private const val ONE_OFF_PREFIX = "emre_batch_run_"

    fun syncAll(context: Context) {
        val appContext = context.applicationContext ?: context
        BatchOrganizerStore.ensureLoaded(appContext)
        syncScheduledWorkflows(appContext)
        syncFolderWatchers(appContext)
    }

    fun syncScheduledWorkflows(context: Context) {
        val appContext = context.applicationContext ?: context
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
        val workflows = BatchOrganizerStore.workflows.value

        workflows.forEach { wf ->
            val workName = "$WORK_PREFIX${wf.id}"
            if (!wf.enabled || wf.schedule.mode == WorkflowScheduleMode.MANUAL) {
                wm.cancelUniqueWork(workName)
            } else {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(if (wf.schedule.requireWifi) NetworkType.UNMETERED else NetworkType.NOT_REQUIRED)
                    .setRequiresCharging(wf.schedule.requireCharging)
                    .build()
                val input = Data.Builder()
                    .putString(BatchWorkflowWorker.KEY_WORKFLOW_ID, wf.id)
                    .putString(BatchWorkflowWorker.KEY_TRIGGER, "Schedule")
                    .build()

                when (wf.schedule.mode) {
                    WorkflowScheduleMode.INTERVAL -> {
                        val hours = wf.schedule.intervalHours.coerceIn(1, 168).toLong()
                        val req = PeriodicWorkRequestBuilder<BatchWorkflowWorker>(hours, TimeUnit.HOURS)
                            .setConstraints(constraints)
                            .setInputData(input)
                            .build()
                        wm.enqueueUniquePeriodicWork(workName, ExistingPeriodicWorkPolicy.UPDATE, req)
                    }
                    WorkflowScheduleMode.WEEKLY -> {
                        val delayMs = computeNextWeeklyDelayMillis(wf.schedule)
                        val req = OneTimeWorkRequestBuilder<BatchWorkflowWorker>()
                            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                            .setConstraints(constraints)
                            .setInputData(input)
                            .build()
                        wm.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, req)
                    }
                    WorkflowScheduleMode.MANUAL -> Unit
                }
            }
        }
    }

    fun enqueueBackgroundPreset(
        context: Context,
        presetId: String,
        overrideFolder: String? = null,
        trigger: String = "Background"
    ) {
        val appContext = context.applicationContext ?: context
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
        val input = Data.Builder()
            .putString(BatchWorkflowWorker.KEY_PRESET_ID, presetId)
            .putString(BatchWorkflowWorker.KEY_OVERRIDE_FOLDER, overrideFolder.orEmpty())
            .putString(BatchWorkflowWorker.KEY_TRIGGER, trigger)
            .build()
        val req = OneTimeWorkRequestBuilder<BatchWorkflowWorker>()
            .setInputData(input)
            .build()
        wm.enqueueUniqueWork("${ONE_OFF_PREFIX}preset_$presetId", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    fun enqueueBackgroundWorkflow(
        context: Context,
        workflowId: String,
        trigger: String = "Background"
    ) {
        val appContext = context.applicationContext ?: context
        val wm = runCatching { WorkManager.getInstance(appContext) }.getOrNull() ?: return
        val input = Data.Builder()
            .putString(BatchWorkflowWorker.KEY_WORKFLOW_ID, workflowId)
            .putString(BatchWorkflowWorker.KEY_TRIGGER, trigger)
            .build()
        val req = OneTimeWorkRequestBuilder<BatchWorkflowWorker>()
            .setInputData(input)
            .build()
        wm.enqueueUniqueWork("${ONE_OFF_PREFIX}wf_$workflowId", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    fun syncFolderWatchers(context: Context) {
        val appContext = context.applicationContext ?: context
        BatchOrganizerStore.ensureLoaded(appContext)
        val hasEnabled = BatchOrganizerStore.watchers.value.any { it.enabled && it.watchFolderPath.isNotBlank() }
        val intent = Intent(appContext, BatchFolderWatcherService::class.java)
        if (hasEnabled) {
            intent.action = BatchFolderWatcherService.ACTION_RELOAD
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(intent)
                } else {
                    appContext.startService(intent)
                }
            }
        } else {
            runCatching { appContext.stopService(intent) }
        }
    }

    internal fun computeNextWeeklyDelayMillis(schedule: WorkflowSchedule, nowMillis: Long = System.currentTimeMillis()): Long {
        val allowedDays = schedule.daysOfWeek.ifEmpty { setOf(1, 2, 3, 4, 5, 6, 7) }
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, schedule.hourOfDay.coerceIn(0, 23))
            set(Calendar.MINUTE, schedule.minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        for (offsetDays in 0..7) {
            val candidate = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offsetDays) }
            val dow = candidate.get(Calendar.DAY_OF_WEEK)
            if (dow in allowedDays && candidate.timeInMillis > nowMillis + 5_000L) {
                return candidate.timeInMillis - nowMillis
            }
        }
        return TimeUnit.DAYS.toMillis(1)
    }
}

/**
 * WorkManager worker for executing scheduled or background Batch Organizer presets & workflows.
 */
class BatchWorkflowWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        BatchOrganizerStore.ensureLoaded(ctx)
        val trigger = inputData.getString(KEY_TRIGGER) ?: "Schedule"
        val workflowId = inputData.getString(KEY_WORKFLOW_ID).orEmpty()
        val presetId = inputData.getString(KEY_PRESET_ID).orEmpty()
        val overrideFolder = inputData.getString(KEY_OVERRIDE_FOLDER).orEmpty()

        return try {
            when {
                workflowId.isNotBlank() -> {
                    val wf = BatchOrganizerStore.findWorkflowByIdOrName(ctx, workflowId)
                        ?: return Result.success()
                    BatchOrganizerEngine.executeWorkflow(ctx, wf, trigger = trigger)
                    if (wf.enabled && wf.schedule.mode == WorkflowScheduleMode.WEEKLY) {
                        BatchWorkflowScheduler.syncScheduledWorkflows(ctx)
                    }
                    Result.success()
                }
                presetId.isNotBlank() -> {
                    val preset = BatchOrganizerStore.findPresetByIdOrName(ctx, presetId)
                        ?: return Result.success()
                    val folders = if (overrideFolder.isNotBlank()) listOf(overrideFolder) else emptyList()
                    BatchOrganizerEngine.executePreset(ctx, preset, overrideFolders = folders, trigger = trigger)
                    Result.success()
                }
                else -> Result.success()
            }
        } catch (_: Throwable) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_WORKFLOW_ID = "workflow_id"
        const val KEY_PRESET_ID = "preset_id"
        const val KEY_OVERRIDE_FOLDER = "override_folder"
        const val KEY_TRIGGER = "trigger"
    }
}

/**
 * Real-time folder monitoring Foreground Service (`FileObserver` + settle-delay debounce).
 * Automatically renames, organizes, or moves newly saved photos/files in watched folders.
 */
class BatchFolderWatcherService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeObservers = mutableListOf<FileObserver>()
    private val pendingDebounceJobs = ConcurrentHashMap<String, Job>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppNotifications.ensureChannels(this)
        BatchOrganizerStore.ensureLoaded(this)

        if (intent?.action == ACTION_STOP) {
            stopAllObservers()
            _isRunning.value = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val enabledRules = BatchOrganizerStore.watchers.value.filter { it.enabled && it.watchFolderPath.isNotBlank() }
        if (enabledRules.isEmpty()) {
            stopAllObservers()
            _isRunning.value = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildWatcherNotification(enabledRules.size)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
        _isRunning.value = true
        rebuildObservers(enabledRules)
        return START_STICKY
    }

    private fun rebuildObservers(rules: List<FolderAutomationRule>) {
        stopAllObservers()
        for (rule in rules) {
            val rootDir = File(rule.watchFolderPath)
            if (!rootDir.isDirectory) continue
            val dirs = if (rule.includeSubfolders) {
                listOf(rootDir) + (rootDir.walkTopDown().maxDepth(3).filter { it.isDirectory && !it.name.startsWith(".") }.toList())
            } else {
                listOf(rootDir)
            }
            for (dir in dirs.distinctBy { it.absolutePath }) {
                val observer = createObserver(dir, rule)
                observer.startWatching()
                activeObservers += observer
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createObserver(dir: File, rule: FolderAutomationRule): FileObserver {
        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, mask) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(dir, path, rule)
                }
            }
        } else {
            object : FileObserver(dir.absolutePath, mask) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(dir, path, rule)
                }
            }
        }
    }

    private fun handleFileEvent(dir: File, relativeName: String?, rule: FolderAutomationRule) {
        if (relativeName.isNullOrBlank() || relativeName.startsWith(".")) return
        val file = File(dir, relativeName)
        if (!file.isFile) return

        val key = "${rule.id}:${file.absolutePath}"
        pendingDebounceJobs.remove(key)?.cancel()
        pendingDebounceJobs[key] = serviceScope.launch {
            delay(rule.settleDelaySeconds.coerceIn(1, 60) * 1_000L)
            pendingDebounceJobs.remove(key)
            if (!file.isFile) return@launch

            val ctx = applicationContext
            BatchOrganizerStore.ensureLoaded(ctx)
            val presetId = rule.presetId
            val workflowId = rule.workflowId
            when {
                !presetId.isNullOrBlank() -> {
                    val preset = BatchOrganizerStore.findPresetByIdOrName(ctx, presetId) ?: return@launch
                    BatchOrganizerEngine.executePreset(
                        context = ctx,
                        preset = preset,
                        explicitFilePaths = listOf(file.absolutePath),
                        trigger = "Watcher (${rule.name})"
                    )
                    BatchOrganizerStore.markWatcherTriggered(ctx, rule.id)
                }
                !workflowId.isNullOrBlank() -> {
                    val wf = BatchOrganizerStore.findWorkflowByIdOrName(ctx, workflowId) ?: return@launch
                    BatchOrganizerEngine.executeWorkflow(
                        context = ctx,
                        workflow = wf,
                        overrideFolders = listOf(dir.absolutePath),
                        trigger = "Watcher (${rule.name})"
                    )
                    BatchOrganizerStore.markWatcherTriggered(ctx, rule.id)
                }
            }
        }
    }

    private fun stopAllObservers() {
        activeObservers.forEach { runCatching { it.stopWatching() } }
        activeObservers.clear()
        pendingDebounceJobs.values.forEach { it.cancel() }
        pendingDebounceJobs.clear()
    }

    private fun buildWatcherNotification(activeCount: Int): Notification {
        val label = if (activeCount == 1) "1 folder automation active" else "$activeCount folder automations active"
        return NotificationCompat.Builder(this, AppNotifications.CHANNEL_SYSTEM_TASKS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Emre Batch Organizer")
            .setContentText(label)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        stopAllObservers()
        _isRunning.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_RELOAD = "com.amresalehin.emregallery.batch.WATCHER_RELOAD"
        const val ACTION_STOP = "com.amresalehin.emregallery.batch.WATCHER_STOP"
        private const val NOTIFICATION_ID = 4291

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }
}

/**
 * Restores enabled folder automations and scheduled workflows after device reboot.
 */
class BatchOrganizerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED ||
            intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            BatchWorkflowScheduler.syncAll(context)
        }
    }
}

/**
 * Exported BroadcastReceiver enabling Tasker, MacroDroid, and Automate integration.
 *
 * Supported Intent Actions:
 * - `com.amresalehin.emregallery.batch.ACTION_RUN_PRESET`
 *   Extras: `preset_id` or `preset_name` (or `ACTION_PRESET`), optional `folder_path`
 * - `com.amresalehin.emregallery.batch.ACTION_RUN_WORKFLOW`
 *   Extras: `workflow_id` or `workflow_name` (or `ACTION_PRESET`)
 */
class BatchOrganizerTaskerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        BatchOrganizerStore.ensureLoaded(context)
        when (intent.action) {
            ACTION_RUN_PRESET -> {
                val query = intent.getStringExtra(EXTRA_PRESET_ID)
                    ?: intent.getStringExtra(EXTRA_PRESET_NAME)
                    ?: intent.getStringExtra(BatchOrganizerEngine.EXTRA_ACTION_PRESET)
                    ?: return
                val preset = BatchOrganizerStore.findPresetByIdOrName(context, query) ?: return
                val folder = intent.getStringExtra(EXTRA_FOLDER_PATH)
                BatchWorkflowScheduler.enqueueBackgroundPreset(
                    context = context,
                    presetId = preset.id,
                    overrideFolder = folder,
                    trigger = "Tasker"
                )
            }
            ACTION_RUN_WORKFLOW -> {
                val query = intent.getStringExtra(EXTRA_WORKFLOW_ID)
                    ?: intent.getStringExtra(EXTRA_WORKFLOW_NAME)
                    ?: intent.getStringExtra(BatchOrganizerEngine.EXTRA_ACTION_PRESET)
                    ?: return
                val wf = BatchOrganizerStore.findWorkflowByIdOrName(context, query) ?: return
                BatchWorkflowScheduler.enqueueBackgroundWorkflow(
                    context = context,
                    workflowId = wf.id,
                    trigger = "Tasker"
                )
            }
        }
    }

    companion object {
        const val ACTION_RUN_PRESET = "com.amresalehin.emregallery.batch.ACTION_RUN_PRESET"
        const val ACTION_RUN_WORKFLOW = "com.amresalehin.emregallery.batch.ACTION_RUN_WORKFLOW"
        const val EXTRA_PRESET_ID = "preset_id"
        const val EXTRA_PRESET_NAME = "preset_name"
        const val EXTRA_WORKFLOW_ID = "workflow_id"
        const val EXTRA_WORKFLOW_NAME = "workflow_name"
        const val EXTRA_FOLDER_PATH = "folder_path"
    }
}
