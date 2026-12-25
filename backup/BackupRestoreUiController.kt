package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.text.format.Formatter
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BackupOperation {
    EXPORT,
    INSPECT,
    RESTORE
}

data class PendingExportRequest(
    val categories: Set<BackupCategory>,
    val encrypted: Boolean,
    val passphrase: String?
)

data class BackupRestoreUiState(
    val summary: LocalIntelligenceSummary? = IntelligenceBackupManager.peekCachedLocalSummary(),
    val isRefreshingSummary: Boolean = false,
    val selectedExportCategories: Set<BackupCategory> = BackupCategory.defaultExportSelection,
    val encryptBackup: Boolean = false,
    val activeOperation: BackupOperation? = null,
    val progress: BackupProgress? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val isLaunchingPicker: Boolean = false,
    val pendingExportRequest: PendingExportRequest? = null,
    val pendingRestoreUri: Uri? = null,
    val pendingRestorePassphrase: String? = null,
    val pendingPreview: BackupPreview? = null,
    val pendingRestoreCategories: Set<BackupCategory> = BackupCategory.entries.toSet(),
    val pendingRestoreMode: RestoreMode = RestoreMode.REPLACE,
    val showPassphrasePrompt: Boolean = false,
    val passphrasePromptError: String? = null
) {
    val isBusy: Boolean get() = activeOperation != null
    val isExporting: Boolean get() = activeOperation == BackupOperation.EXPORT
    val isInspecting: Boolean get() = activeOperation == BackupOperation.INSPECT
    val isRestoring: Boolean get() = activeOperation == BackupOperation.INSPECT || activeOperation == BackupOperation.RESTORE
}

/**
 * Application-scoped state holder and coroutine host for [com.amresalehin.emregallery.ui.BackupRestoreScreen].
 *
 * Keeping active export/inspect/restore coroutines and UI state out of the Composable's
 * `rememberCoroutineScope()` prevents configuration changes, SAF picker Activity recreations,
 * or accidental screen dismissal from cancelling an in-progress backup/restore or losing
 * user selections and feedback banners.
 */
object BackupRestoreUiController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(BackupRestoreUiState())
    val uiState: StateFlow<BackupRestoreUiState> = _uiState.asStateFlow()

    private var summaryJob: Job? = null
    private var operationJob: Job? = null
    private const val NOTIFICATION_THROTTLE_MS = 450L
    private var lastNotificationMs = 0L

    fun cancelActiveOperation(context: Context) {
        val appCtx = context.applicationContext
        val activeJob = operationJob
        if (activeJob != null && activeJob.isActive) {
            activeJob.cancel()
            AppNotifications.safeCancel(appCtx, AppNotifications.BACKUP_NOTIFICATION_ID)
            return
        }
        operationJob = null
        _uiState.update {
            it.copy(
                activeOperation = null,
                progress = null,
                statusMessage = null,
                errorMessage = "Cancelled"
            )
        }
        AppNotifications.safeCancel(appCtx, AppNotifications.BACKUP_NOTIFICATION_ID)
    }

    private fun emitMonotonicProgress(progress: BackupProgress): BackupProgress {
        var resolved = progress.copy(fraction = progress.fraction.coerceIn(0f, 1f))
        _uiState.update { state ->
            val prev = state.progress?.fraction ?: 0f
            val clamped = resolved.fraction.coerceAtLeast(prev)
            resolved = resolved.copy(fraction = clamped)
            state.copy(progress = resolved)
        }
        return resolved
    }

    private fun postBackupProgress(context: Context, title: String, stage: String, fraction: Float, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotificationMs < NOTIFICATION_THROTTLE_MS) return
        lastNotificationMs = now
        val pct = (fraction * 100f).toInt().coerceIn(0, 100)
        AppNotifications.showTaskProgressNotification(
            context = context,
            channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
            notificationId = AppNotifications.BACKUP_NOTIFICATION_ID,
            title = title,
            detailText = stage.removeSuffix("…").trim().ifBlank { "Working…" },
            progressPercent = pct,
            contentIntent = AppNotifications.createOpenBackupRestorePendingIntent(context),
            cancelIntent = AppNotifications.createBackupCancelPendingIntent(context)
        )
    }

    private fun postBackupResult(context: Context, title: String, detail: String) {
        AppNotifications.showTaskResultNotification(
            context = context,
            channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
            notificationId = AppNotifications.BACKUP_NOTIFICATION_ID,
            title = title,
            detailText = detail,
            contentIntent = AppNotifications.createOpenBackupRestorePendingIntent(context)
        )
    }

    fun refreshSummary(context: Context) {
        if (summaryJob?.isActive == true) return
        val appCtx = context.applicationContext
        _uiState.update { it.copy(isRefreshingSummary = true) }
        summaryJob = scope.launch {
            try {
                val fresh = runCatching { IntelligenceBackupManager.inspectLocalSummary(appCtx) }.getOrNull()
                _uiState.update { state ->
                    state.copy(
                        summary = fresh ?: state.summary,
                        isRefreshingSummary = false
                    )
                }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(isRefreshingSummary = false) }
                throw ce
            }
        }
    }

    fun toggleExportCategory(category: BackupCategory) {
        _uiState.update { state ->
            if (state.isBusy) return@update state
            val next = if (category in state.selectedExportCategories) {
                state.selectedExportCategories - category
            } else {
                state.selectedExportCategories + category
            }
            val requireEnc = next.any { it.requiresEncryption }
            state.copy(
                selectedExportCategories = next,
                encryptBackup = if (requireEnc) true else state.encryptBackup
            )
        }
    }

    fun toggleSelectAllExportCategories() {
        _uiState.update { state ->
            if (state.isBusy) return@update state
            val allSelected = state.selectedExportCategories.size == BackupCategory.entries.size
            val next = if (allSelected) emptySet() else BackupCategory.entries.toSet()
            val requireEnc = next.any { it.requiresEncryption }
            state.copy(
                selectedExportCategories = next,
                encryptBackup = if (requireEnc) true else state.encryptBackup
            )
        }
    }

    fun setEncryptBackup(enabled: Boolean) {
        _uiState.update { state ->
            if (state.isBusy) return@update state
            if (!enabled && state.selectedExportCategories.any { it.requiresEncryption }) {
                return@update state.copy(encryptBackup = true)
            }
            state.copy(encryptBackup = enabled)
        }
    }

    /**
     * Captures the user's export configuration BEFORE launching the SAF document picker so
     * Activity recreation while the picker is open cannot silently reset categories or
     * drop encryption.
     */
    fun prepareExportPicker(passphrase: String, passphraseConfirm: String): Boolean {
        val state = _uiState.value
        if (state.isBusy || state.isLaunchingPicker) return false
        if (state.selectedExportCategories.isEmpty()) return false
        val requiresEncryption = state.selectedExportCategories.any { it.requiresEncryption }
        val effectiveEncrypted = state.encryptBackup || requiresEncryption
        if (effectiveEncrypted && (passphrase.length < 4 || passphrase != passphraseConfirm)) {
            return false
        }
        val request = PendingExportRequest(
            categories = state.selectedExportCategories,
            encrypted = state.encryptBackup,
            passphrase = if (state.encryptBackup) passphrase else null
        )
        _uiState.update {
            it.copy(
                isLaunchingPicker = true,
                pendingExportRequest = request,
                errorMessage = null
            )
        }
        return true
    }

    fun prepareImportPicker(): Boolean {
        val state = _uiState.value
        if (state.isBusy || state.isLaunchingPicker) return false
        _uiState.update {
            it.copy(
                isLaunchingPicker = true,
                errorMessage = null
            )
        }
        return true
    }

    fun onPickerLaunchFailed(message: String) {
        _uiState.update {
            it.copy(
                isLaunchingPicker = false,
                pendingExportRequest = null,
                errorMessage = message
            )
        }
    }

    fun onExportPickerResult(
        context: Context,
        uri: Uri?,
        media: List<MediaItem>,
        onEncryptedExportSucceeded: () -> Unit = {}
    ) {
        val pending = _uiState.value.pendingExportRequest
        _uiState.update { it.copy(isLaunchingPicker = false, pendingExportRequest = null) }
        if (uri == null) return

        val currentState = _uiState.value
        if (currentState.isBusy) return

        val categories = pending?.categories ?: currentState.selectedExportCategories
        val encrypted = pending?.encrypted ?: currentState.encryptBackup
        val passphrase = pending?.passphrase

        if (categories.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Select at least one category to back up.") }
            return
        }
        if (encrypted && (passphrase.isNullOrEmpty() || passphrase.length < 4)) {
            _uiState.update {
                it.copy(errorMessage = "Passphrase was cleared before export started. Please re-enter it and try again.")
            }
            return
        }

        val appCtx = context.applicationContext
        _uiState.update {
            it.copy(
                activeOperation = BackupOperation.EXPORT,
                progress = BackupProgress("Preparing backup…", 0f),
                statusMessage = null,
                errorMessage = null
            )
        }

        postBackupProgress(appCtx, "Backup", "Preparing…", 0f, force = true)
        operationJob = scope.launch {
            try {
                val result = IntelligenceBackupManager.exportBackup(
                    context = appCtx,
                    outputUri = uri,
                    currentMedia = media,
                    options = BackupOptions(
                        categories = categories,
                        passphrase = passphrase
                    ),
                    onProgress = { p ->
                        val monotonic = emitMonotonicProgress(p)
                        postBackupProgress(appCtx, "Backup", monotonic.stage, monotonic.fraction)
                    }
                )
                val sizeText = Formatter.formatShortFileSize(appCtx, result.bytesWritten)
                val lockNote = if (result.encrypted) " · Encrypted" else ""
                val msg = "Exported $sizeText$lockNote · ${pluralize(result.databaseCount, "database")} · ${pluralize(result.fingerprintedMediaCount, "media link")}"
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        statusMessage = msg,
                        errorMessage = null
                    )
                }
                postBackupResult(appCtx, "Backup complete", "$sizeText$lockNote")
                if (result.encrypted) {
                    runCatching { onEncryptedExportSucceeded() }
                }
            } catch (ce: CancellationException) {
                AppNotifications.safeCancel(appCtx, AppNotifications.BACKUP_NOTIFICATION_ID)
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        statusMessage = null,
                        errorMessage = "Cancelled"
                    )
                }
                throw ce
            } catch (t: Throwable) {
                val err = t.message ?: "Failed to export backup."
                postBackupResult(appCtx, "Backup failed", AppNotifications.trimTitle(err, 60))
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        errorMessage = err
                    )
                }
            } finally {
                if (operationJob?.isActive != true) {
                    operationJob = null
                }
            }
        }
    }

    fun onImportPickerResult(context: Context, uri: Uri?) {
        _uiState.update { it.copy(isLaunchingPicker = false) }
        if (uri == null) return
        inspectPickedBackup(context, uri, passphrase = null)
    }

    fun inspectPickedBackup(
        context: Context,
        uri: Uri,
        passphrase: String?,
        onUnlocked: () -> Unit = {}
    ) {
        if (_uiState.value.isBusy) return
        val appCtx = context.applicationContext
        _uiState.update {
            it.copy(
                activeOperation = BackupOperation.INSPECT,
                progress = BackupProgress("Inspecting backup…", 0f),
                statusMessage = null,
                errorMessage = null,
                passphrasePromptError = null,
                pendingPreview = null,
                pendingRestorePassphrase = null
            )
        }

        operationJob = scope.launch {
            try {
                val preview = IntelligenceBackupManager.inspectBackupFile(
                    context = appCtx,
                    inputUri = uri,
                    passphrase = passphrase,
                    onProgress = { p ->
                        emitMonotonicProgress(p)
                    }
                )
                val availableCats = preview.manifest.categories
                    .mapNotNull { BackupCategory.fromId(it) }
                    .toSet()
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        pendingRestoreUri = uri,
                        pendingRestorePassphrase = passphrase,
                        pendingPreview = preview,
                        pendingRestoreCategories = availableCats,
                        pendingRestoreMode = RestoreMode.REPLACE,
                        showPassphrasePrompt = false,
                        passphrasePromptError = null
                    )
                }
                runCatching { onUnlocked() }
            } catch (_: BackupPassphraseRequiredException) {
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        pendingRestoreUri = uri,
                        showPassphrasePrompt = true,
                        passphrasePromptError = null
                    )
                }
            } catch (e: InvalidBackupPassphraseException) {
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        pendingRestoreUri = uri,
                        showPassphrasePrompt = true,
                        passphrasePromptError = e.message ?: "Incorrect passphrase."
                    )
                }
            } catch (ce: CancellationException) {
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        statusMessage = null,
                        errorMessage = "Cancelled"
                    )
                }
                throw ce
            } catch (t: Throwable) {
                // Close any open passphrase prompt so the user immediately sees the error banner.
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        showPassphrasePrompt = false,
                        passphrasePromptError = null,
                        pendingRestoreUri = null,
                        pendingRestorePassphrase = null,
                        pendingPreview = null,
                        errorMessage = t.message ?: "Could not read backup file."
                    )
                }
            } finally {
                if (operationJob?.isActive != true) {
                    operationJob = null
                }
            }
        }
    }

    fun clearPassphrasePromptError() {
        _uiState.update { it.copy(passphrasePromptError = null) }
    }

    fun dismissPassphrasePrompt() {
        _uiState.update { state ->
            if (state.isBusy) return@update state
            state.copy(
                showPassphrasePrompt = false,
                passphrasePromptError = null,
                pendingRestoreUri = null,
                pendingRestorePassphrase = null
            )
        }
    }

    fun togglePendingRestoreCategory(category: BackupCategory) {
        _uiState.update { state ->
            if (state.isBusy) return@update state
            val next = if (category in state.pendingRestoreCategories) {
                state.pendingRestoreCategories - category
            } else {
                state.pendingRestoreCategories + category
            }
            state.copy(pendingRestoreCategories = next)
        }
    }

    fun setPendingRestoreMode(mode: RestoreMode) {
        _uiState.update { state ->
            if (state.isBusy) return@update state
            state.copy(pendingRestoreMode = mode)
        }
    }

    fun dismissRestorePreview() {
        _uiState.update { state ->
            if (state.isBusy) return@update state
            state.copy(
                pendingPreview = null,
                pendingRestoreUri = null,
                pendingRestorePassphrase = null,
                pendingRestoreMode = RestoreMode.REPLACE
            )
        }
    }

    fun startRestore(
        context: Context,
        media: List<MediaItem>,
        onRestoreComplete: () -> Unit
    ) {
        val state = _uiState.value
        if (state.isBusy) return
        val restoreUri = state.pendingRestoreUri ?: return
        val catsToRestore = state.pendingRestoreCategories
        if (catsToRestore.isEmpty()) return
        val modeToUse = state.pendingRestoreMode
        val passToUse = state.pendingRestorePassphrase
        val appCtx = context.applicationContext

        _uiState.update {
            it.copy(
                pendingPreview = null,
                pendingRestoreUri = null,
                pendingRestorePassphrase = null,
                pendingRestoreMode = RestoreMode.REPLACE,
                activeOperation = BackupOperation.RESTORE,
                progress = BackupProgress("Preparing restore…", 0f),
                statusMessage = null,
                errorMessage = null
            )
        }

        postBackupProgress(appCtx, "Restore", "Preparing…", 0f, force = true)
        operationJob = scope.launch {
            try {
                val res = IntelligenceBackupManager.restoreBackup(
                    context = appCtx,
                    inputUri = restoreUri,
                    currentMedia = media,
                    passphrase = passToUse,
                    restoreMode = modeToUse,
                    selectedCategories = catsToRestore,
                    onProgress = { p ->
                        val monotonic = emitMonotonicProgress(p)
                        postBackupProgress(appCtx, "Restore", monotonic.stage, monotonic.fraction)
                    }
                )
                val msg = formatRestoreSuccessMessage(res)
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        statusMessage = msg,
                        errorMessage = null
                    )
                }
                val matchedTotal = res.exactMatches + res.remappedMatches
                postBackupResult(appCtx, "Restore complete", "$matchedTotal matched")
                refreshSummary(appCtx)
                runCatching { onRestoreComplete() }
            } catch (ce: CancellationException) {
                AppNotifications.safeCancel(appCtx, AppNotifications.BACKUP_NOTIFICATION_ID)
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        statusMessage = null,
                        errorMessage = "Cancelled"
                    )
                }
                throw ce
            } catch (t: Throwable) {
                val err = t.message ?: "Restore failed."
                postBackupResult(appCtx, "Restore failed", AppNotifications.trimTitle(err, 60))
                _uiState.update {
                    it.copy(
                        activeOperation = null,
                        progress = null,
                        errorMessage = err
                    )
                }
            } finally {
                if (operationJob?.isActive != true) {
                    operationJob = null
                }
            }
        }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    internal fun formatRestoreSuccessMessage(res: BackupRestoreResult): String = buildString {
        when {
            res.restoredDatabaseCount == 0 && res.collectionsRestored -> {
                append("Restored albums & curation")
            }
            res.collectionsRestored -> {
                append("Restored ${pluralize(res.restoredDatabaseCount, "database")} & curation")
            }
            else -> {
                append("Restored ${pluralize(res.restoredDatabaseCount, "database")}")
            }
        }
        append(" · ${res.exactMatches} matched")
        if (res.remappedMatches > 0) append(" · ${res.remappedMatches} remapped")
        if (res.unmatchedCount > 0) append(" · ${res.unmatchedCount} unmatched")
    }

    internal fun resetForTests() {
        summaryJob?.cancel()
        operationJob?.cancel()
        summaryJob = null
        operationJob = null
        _uiState.value = BackupRestoreUiState(summary = null)
    }

    private fun pluralize(count: Int, singular: String, plural: String = "${singular}s"): String {
        return if (count == 1) "1 $singular" else "$count $plural"
    }
}
