package com.amresalehin.emregallery.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.amresalehin.emregallery.metadata.MetadataWriteMode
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
import java.io.File

data class TimelineApplyCompletedEvent(
    val summary: TrajectoryBatchApplySummary,
    val targetLabel: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class TimelineImportSessionState(
    val fileName: String = "",
    val cachePath: String? = null,
    val isLoading: Boolean = false,
    val isApplying: Boolean = false,
    val isReconstructingPolylines: Boolean = false,
    val statusMessage: String? = null,
    val error: String? = null,
    val sizeWarning: String? = null,
    val summary: TimelineBackupSummary? = null,
    val report: TrajectoryEstimationReport? = null,
    val trajectorySegments: List<ReconstructedTrajectorySegment> = emptyList(),
    val completedPolylineCount: Int? = null,
    val useFileTime: Boolean = false,
    val allowBoundary: Boolean = false,
    val clockOffsetMinutes: Int? = null,
    val selectedDeviceTag: String? = null,
    val completedApplyEvent: TimelineApplyCompletedEvent? = null
) {
    val hasActiveSession: Boolean
        get() = isLoading || isApplying || isReconstructingPolylines ||
            cachePath != null || report != null || summary != null ||
            trajectorySegments.isNotEmpty() || error != null
}

/**
 * Process-scoped background manager for Google Maps Timeline JSON/ZIP imports, estimation,
 * and batch GPS metadata writes.
 *
 * Survives dismissing [com.amresalehin.emregallery.ui.TimelineImportDialog] and navigating away
 * from [com.amresalehin.emregallery.ui.PhotoMapScreen] so large backups never block app usage.
 */
object TimelineImportManager {

    private const val MAX_IMPORT_BYTES = 250L * 1024L * 1024L
    private const val WARN_IMPORT_BYTES = 50L * 1024L * 1024L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(TimelineImportSessionState())
    val state: StateFlow<TimelineImportSessionState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var applyJob: Job? = null
    private var polylineJob: Job? = null

    fun setError(message: String?) {
        _state.update { it.copy(error = message) }
    }

    fun consumeCompletedApplyEvent() {
        _state.update { it.copy(completedApplyEvent = null) }
    }

    fun consumeCompletedPolylineEvent() {
        _state.update { it.copy(completedPolylineCount = null) }
    }

    fun clearTrajectorySegments() {
        polylineJob?.cancel()
        polylineJob = null
        _state.update {
            it.copy(
                isReconstructingPolylines = false,
                trajectorySegments = emptyList(),
                completedPolylineCount = null
            )
        }
    }

    fun reconstructPolylines(
        context: Context,
        media: List<MediaItem>
    ) {
        val snapshot = _state.value
        val path = snapshot.cachePath ?: return
        val deviceTag = snapshot.selectedDeviceTag
        val appCtx = context.applicationContext
        polylineJob?.cancel()
        _state.update {
            it.copy(
                isReconstructingPolylines = true,
                error = null,
                statusMessage = "Building trajectory path…"
            )
        }
        polylineJob = scope.launch {
            try {
                val cached = PhotoMapLocationCache.getInstance(appCtx).loadAll()
                val anchors = TrajectoryLocationEstimator.buildAnchorsFromMediaAndCache(media, cached)
                val polyReport = TrajectoryLocationEstimator.reconstructPolylines(
                    context = appCtx,
                    timelineFilePath = path,
                    anchors = anchors,
                    deviceTag = deviceTag
                )
                if (polyReport.success && polyReport.segments.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            isReconstructingPolylines = false,
                            statusMessage = null,
                            trajectorySegments = polyReport.segments,
                            completedPolylineCount = polyReport.segmentCount
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            isReconstructingPolylines = false,
                            statusMessage = null,
                            error = polyReport.error ?: "No trajectory path segments found in this backup."
                        )
                    }
                }
            } catch (ce: CancellationException) {
                _state.update { it.copy(isReconstructingPolylines = false, statusMessage = null) }
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isReconstructingPolylines = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to build trajectory path."
                    )
                }
            }
        }
    }

    fun startImportFromUri(
        context: Context,
        uri: Uri,
        media: List<MediaItem>
    ) {
        val appCtx = context.applicationContext
        val defaults = TimelineGeotagSettings.ensureLoaded(appCtx)
        val previousCachePath = _state.value.cachePath
        activeJob?.cancel()
        polylineJob?.cancel()
        polylineJob = null

        _state.value = TimelineImportSessionState(
            fileName = "Timeline.json",
            isLoading = true,
            statusMessage = "Reading backup file…",
            useFileTime = defaults.useFileTimeFallback,
            allowBoundary = defaults.allowBoundaryExtrapolation
        )

        activeJob = scope.launch {
            try {
                if (!previousCachePath.isNullOrBlank()) {
                    runCatching { File(previousCachePath).delete() }
                }
                runCatching { TrajectoryLocationEstimator.clearPythonParseCache(appCtx) }

                var displayName = "Timeline.json"
                var fileSizeBytes = -1L
                runCatching {
                    appCtx.contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                        null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                                displayName = cursor.getString(nameIdx).ifBlank { displayName }
                            }
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                fileSizeBytes = cursor.getLong(sizeIdx)
                            }
                        }
                    }
                }

                val sizeWarning = if (fileSizeBytes > WARN_IMPORT_BYTES) {
                    "Large backup (${fileSizeBytes / (1024 * 1024)} MB): running in background — you can keep using the app."
                } else null

                if (fileSizeBytes > MAX_IMPORT_BYTES) {
                    _state.update {
                        it.copy(
                            fileName = displayName,
                            isLoading = false,
                            statusMessage = null,
                            sizeWarning = sizeWarning,
                            error = "File is too large (${fileSizeBytes / (1024 * 1024)} MB). Maximum supported size is 250 MB."
                        )
                    }
                    return@launch
                }

                _state.update {
                    it.copy(
                        fileName = displayName,
                        sizeWarning = sizeWarning,
                        statusMessage = "Copying backup…"
                    )
                }

                val ext = if (displayName.endsWith(".zip", ignoreCase = true)) "zip" else "json"
                val outFile = File(appCtx.cacheDir, "timeline_import_${System.currentTimeMillis()}.$ext")
                var copied = 0L
                appCtx.contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { output ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            copied += read
                            if (copied > MAX_IMPORT_BYTES) {
                                outFile.delete()
                                error("File exceeds 250 MB limit.")
                            }
                            output.write(buf, 0, read)
                        }
                    }
                } ?: error("Unable to open the selected file.")

                val path = outFile.absolutePath
                _state.update { it.copy(cachePath = path) }

                runEstimationInternal(
                    appCtx = appCtx,
                    path = path,
                    media = media,
                    useFileTime = defaults.useFileTimeFallback,
                    allowBoundary = defaults.allowBoundaryExtrapolation,
                    manualOffsetMinutes = null,
                    deviceTag = null
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to read selected file."
                    )
                }
            }
        }
    }

    fun rerunEstimation(
        context: Context,
        media: List<MediaItem>,
        useFileTime: Boolean = _state.value.useFileTime,
        allowBoundary: Boolean = _state.value.allowBoundary,
        manualOffsetMinutes: Int? = _state.value.clockOffsetMinutes,
        deviceTag: String? = _state.value.selectedDeviceTag
    ) {
        val path = _state.value.cachePath ?: return
        val appCtx = context.applicationContext
        activeJob?.cancel()
        _state.update {
            it.copy(
                isLoading = true,
                error = null,
                useFileTime = useFileTime,
                allowBoundary = allowBoundary,
                clockOffsetMinutes = manualOffsetMinutes,
                selectedDeviceTag = deviceTag,
                statusMessage = "Inspecting Timeline backup…"
            )
        }
        activeJob = scope.launch {
            try {
                runEstimationInternal(
                    appCtx = appCtx,
                    path = path,
                    media = media,
                    useFileTime = useFileTime,
                    allowBoundary = allowBoundary,
                    manualOffsetMinutes = manualOffsetMinutes,
                    deviceTag = deviceTag
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to read Timeline backup file."
                    )
                }
            }
        }
    }

    private suspend fun runEstimationInternal(
        appCtx: Context,
        path: String,
        media: List<MediaItem>,
        useFileTime: Boolean,
        allowBoundary: Boolean,
        manualOffsetMinutes: Int?,
        deviceTag: String?
    ) {
        _state.update { it.copy(statusMessage = "Inspecting Timeline backup…") }
        val summary = TrajectoryLocationEstimator.inspectBackup(
            context = appCtx,
            timelineFilePath = path,
            deviceTag = deviceTag
        )
        _state.update { it.copy(summary = summary) }
        if (!summary.success) {
            _state.update {
                it.copy(
                    isLoading = false,
                    statusMessage = null,
                    error = summary.error ?: "Could not parse Google Maps Timeline backup."
                )
            }
            return
        }

        _state.update { it.copy(statusMessage = "Matching unlocated photos…") }
        val options = TrajectoryEstimationOptions(
            allowBoundaryExtrapolation = allowBoundary,
            clockOffsetSeconds = manualOffsetMinutes?.let { it * 60L },
            autoSolveClockOffset = manualOffsetMinutes == null,
            deviceTag = deviceTag,
            allowFileTimeFallback = useFileTime
        )
        val report = TrajectoryLocationEstimator.estimateMissingMediaLocations(
            context = appCtx,
            timelineFilePath = path,
            mediaItems = media,
            options = options
        )
        _state.update {
            it.copy(
                isLoading = false,
                statusMessage = null,
                report = report,
                error = if (report.success) null else (report.error ?: "Failed to match photos against Timeline history.")
            )
        }
    }

    fun applyEstimates(
        context: Context,
        mediaByUri: Map<String, MediaItem>,
        estimates: List<EstimatedPhotoLocation>,
        maxAccuracyMeters: Double,
        writeMode: MetadataWriteMode,
        targetLabel: String
    ) {
        if (_state.value.isApplying || estimates.isEmpty()) return
        val appCtx = context.applicationContext
        _state.update {
            it.copy(
                isApplying = true,
                error = null,
                statusMessage = "Applying GPS to ${estimates.size} item(s)…"
            )
        }
        applyJob = scope.launch {
            try {
                val applySummary = TrajectoryLocationEstimator.applyEstimatesToMedia(
                    context = appCtx,
                    mediaByUri = mediaByUri,
                    estimates = estimates,
                    maxAccuracyMeters = maxAccuracyMeters,
                    writeMode = writeMode
                )
                val unresolvedCount = applySummary.needsC2paUris.size +
                    applySummary.needsPermissionUris.size +
                    applySummary.failedReasons.size
                val errMsg = if (unresolvedCount > 0) {
                    "$unresolvedCount item(s) could not be written (${applySummary.needsPermissionUris.size} permission, ${applySummary.needsC2paUris.size} C2PA, ${applySummary.failedReasons.size} failed). Adjust target or retry."
                } else null
                _state.update {
                    it.copy(
                        isApplying = false,
                        statusMessage = null,
                        error = errMsg,
                        completedApplyEvent = TimelineApplyCompletedEvent(
                            summary = applySummary,
                            targetLabel = targetLabel
                        )
                    )
                }
            } catch (ce: CancellationException) {
                _state.update { it.copy(isApplying = false, statusMessage = null) }
                throw ce
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isApplying = false,
                        statusMessage = null,
                        error = t.message ?: "Failed to apply estimated locations."
                    )
                }
            }
        }
    }

    fun cancelAndClear(context: Context) {
        val appCtx = context.applicationContext
        val pathToDelete = _state.value.cachePath
        activeJob?.cancel()
        activeJob = null
        polylineJob?.cancel()
        polylineJob = null
        if (!_state.value.isApplying) {
            _state.value = TimelineImportSessionState()
            scope.launch {
                if (!pathToDelete.isNullOrBlank()) {
                    runCatching { File(pathToDelete).delete() }
                }
                runCatching { TrajectoryLocationEstimator.clearPythonParseCache(appCtx) }
            }
        }
    }
}
