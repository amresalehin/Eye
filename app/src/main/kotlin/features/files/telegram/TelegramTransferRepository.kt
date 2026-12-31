package com.amresalehin.emre.files.telegram

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Sequential transfer queue & download export manager for Emre Telegram Drive.
 */
class TelegramTransferRepository(
    private val context: Context,
    private val gateway: TelegramGateway,
    private val secureStore: TelegramSecureStore,
    private val database: TelegramDriveDatabase
) {
    private data class PendingTransfer(
        val remoteUniqueId: String,
        val isDownload: Boolean,
        val block: suspend () -> Unit
    )

    private data class SpeedSample(
        val timestampMs: Long,
        val bytes: Long,
        val ewmaBytesPerSec: Double
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val downloadQueue = ArrayDeque<PendingTransfer>()
    private val uploadQueue = ArrayDeque<PendingTransfer>()
    private val activeDownloadIds = linkedSetOf<String>()
    private val activeUploadIds = linkedSetOf<String>()
    private val activeJobs = mutableMapOf<String, Job>()
    private val completionDeferreds = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val transferBlocks = mutableMapOf<String, suspend () -> Unit>()
    private val idMigrationMap = mutableMapOf<String, String>()
    private val lastUpdateMs = mutableMapOf<String, Long>()
    private val lastProgress = mutableMapOf<String, Float>()
    private val speedSamples = java.util.concurrent.ConcurrentHashMap<String, SpeedSample>()

    private val _parallelTransferLimit = MutableStateFlow(
        sanitizeParallelLimit(secureStore.getInt(KEY_PARALLEL_TRANSFER_LIMIT, DEFAULT_PARALLEL_LIMIT))
    )
    val parallelTransferLimit: StateFlow<Int> = _parallelTransferLimit.asStateFlow()

    fun setParallelTransferLimit(limit: Int) {
        val sanitized = sanitizeParallelLimit(limit)
        if (_parallelTransferLimit.value == sanitized) return
        _parallelTransferLimit.value = sanitized
        secureStore.saveInt(KEY_PARALLEL_TRANSFER_LIMIT, sanitized)
        synchronized(lock) {
            processDownloadQueueLocked()
            processUploadQueueLocked()
        }
    }

    private fun sanitizeParallelLimit(value: Int): Int = when {
        value <= 1 -> 1
        value <= 2 -> 2
        else -> 4
    }

    private val _transferSpeeds = MutableStateFlow<Map<String, TelegramTransferSpeed>>(emptyMap())
    val transferSpeeds: StateFlow<Map<String, TelegramTransferSpeed>> = _transferSpeeds.asStateFlow()

    private fun recordSpeedSample(key: String, currentBytes: Long, totalBytes: Long, isTerminal: Boolean) {
        if (isTerminal) {
            speedSamples.remove(key)
            if (_transferSpeeds.value.containsKey(key)) {
                _transferSpeeds.value = _transferSpeeds.value - key
            }
            return
        }
        val now = System.currentTimeMillis()
        val prev = speedSamples[key]
        if (prev == null) {
            speedSamples[key] = SpeedSample(now, currentBytes, 0.0)
            return
        }
        val dtMs = now - prev.timestampMs
        val dBytes = currentBytes - prev.bytes
        if (dtMs < 350L || dBytes <= 0L) return
        val instantBps = (dBytes.toDouble() * 1000.0) / dtMs.toDouble()
        val ewma = if (prev.ewmaBytesPerSec <= 0.0) instantBps else (prev.ewmaBytesPerSec * 0.65 + instantBps * 0.35)
        speedSamples[key] = SpeedSample(now, currentBytes, ewma)
        val bps = ewma.toLong().coerceAtLeast(0L)
        val remaining = (totalBytes - currentBytes).coerceAtLeast(0L)
        val eta = if (bps > 0L && totalBytes > 0L) remaining / bps else -1L
        val nextMap = LinkedHashMap<String, TelegramTransferSpeed>(_transferSpeeds.value.size + 1)
        nextMap.putAll(_transferSpeeds.value)
        nextMap[key] = TelegramTransferSpeed(bytesPerSec = bps, etaSeconds = eta)
        _transferSpeeds.value = nextMap
    }

    val transfers: StateFlow<Map<String, TelegramTransferInfo>> = database.observeTransfers()
        .map { list -> list.associateBy { it.remoteUniqueId } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    init {
        scope.launch {
            gateway.fileUpdates.collect { update ->
                handleFileUpdate(update.file)
            }
        }
    }

    private fun handleFileUpdate(file: TdApi.File) {
        val uniqueId = file.remote.uniqueId
        val fileId = file.id
        val localPath = file.local.path

        // Fast in-memory check against active transfers so thumbnail & stream UpdateFile events do 0 SQLite queries
        val currentMap = transfers.value
        val inMemoryHit = (if (uniqueId.isNotEmpty()) currentMap[uniqueId] else null)
            ?: currentMap.values.firstOrNull {
                (localPath.isNotEmpty() && it.localPath == localPath) ||
                    (fileId > 0 && it.fileId == fileId)
            }
        val entity = inMemoryHit
            ?: if (synchronized(lock) { activeDownloadIds.isEmpty() && activeUploadIds.isEmpty() }) {
                return
            } else {
                (if (localPath.isNotEmpty()) database.getTransferByLocalPath(localPath) else null)
                    ?: (if (uniqueId.isNotEmpty()) database.getTransferByUniqueId(uniqueId) else null)
                    ?: database.getTransferByFileId(fileId)
                    ?: return
            }

        val isDownload = entity.isDownload
        val isCompleted = if (isDownload) file.local.isDownloadingCompleted else file.remote.isUploadingCompleted
        val totalSize = when {
            file.expectedSize > 0L -> file.expectedSize
            file.size > 0L -> file.size
            else -> entity.totalSize
        }
        val currentSize = if (isDownload) file.local.downloadedSize else file.remote.uploadedSize
        val progress = when {
            isCompleted -> 1.0f
            totalSize > 0L -> (currentSize.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f)
            else -> 0.0f
        }
        val effectivelyCompleted = isCompleted || (!isDownload && totalSize > 0L && currentSize >= totalSize)

        val status = when {
            effectivelyCompleted -> TelegramTransferStatus.COMPLETED
            entity.status == TelegramTransferStatus.PAUSED &&
                !file.local.isDownloadingActive &&
                !file.remote.isUploadingActive -> TelegramTransferStatus.PAUSED
            isDownload && file.local.isDownloadingActive -> TelegramTransferStatus.DOWNLOADING
            !isDownload && (file.remote.isUploadingActive || file.remote.uploadedSize > 0L) -> TelegramTransferStatus.UPLOADING
            isDownload && !file.local.canBeDownloaded && !file.local.isDownloadingCompleted -> TelegramTransferStatus.FAILED
            else -> entity.status
        }

        val effectiveKey = if (uniqueId.isNotEmpty()) uniqueId else entity.remoteUniqueId
        val terminal = TelegramTransferStatus.isTerminal(status)
        recordSpeedSample(effectiveKey, currentSize, totalSize, terminal)

        if (terminal) {
            synchronized(lock) {
                if (uniqueId.isNotEmpty()) completionDeferreds[uniqueId]?.complete(Unit)
                completionDeferreds[entity.remoteUniqueId]?.complete(Unit)
                completionDeferreds[fileId.toString()]?.complete(Unit)

                val keysToClear = listOfNotNull(
                    uniqueId.takeIf { it.isNotEmpty() },
                    entity.remoteUniqueId,
                    fileId.toString()
                )
                if (keysToClear.any { activeDownloadIds.remove(it) }) {
                    keysToClear.forEach { activeJobs.remove(it) }
                    processDownloadQueueLocked()
                }
                if (keysToClear.any { activeUploadIds.remove(it) }) {
                    keysToClear.forEach { activeJobs.remove(it) }
                    processUploadQueueLocked()
                }
            }

            if (status == TelegramTransferStatus.COMPLETED && !isDownload && uniqueId.isNotEmpty()) {
                database.updateLocalPathByUniqueId(uniqueId, null)
            }
        }

        if (uniqueId.isNotEmpty() && entity.remoteUniqueId != uniqueId) {
            updateRemoteUniqueId(
                oldId = entity.remoteUniqueId,
                newUniqueId = uniqueId,
                newFileId = fileId,
                localPath = localPath.takeIf { it.isNotEmpty() }
            )
            database.updateTransferProgress(uniqueId, progress, status, currentSize)
            synchronized(lock) {
                lastUpdateMs[uniqueId] = System.currentTimeMillis()
                lastProgress[uniqueId] = progress
            }
        } else {
            val shouldPersist = if (terminal || status != entity.status) {
                true
            } else {
                val now = System.currentTimeMillis()
                synchronized(lock) {
                    val prevTime = lastUpdateMs[entity.remoteUniqueId] ?: 0L
                    val prevProg = lastProgress[entity.remoteUniqueId] ?: -1f
                    if (now - prevTime >= 300L || abs(progress - prevProg) >= 0.02f) {
                        lastUpdateMs[entity.remoteUniqueId] = now
                        lastProgress[entity.remoteUniqueId] = progress
                        true
                    } else {
                        false
                    }
                }
            }
            if (shouldPersist) {
                database.updateTransferProgress(entity.remoteUniqueId, progress, status, currentSize)
                if (terminal) {
                    synchronized(lock) {
                        lastUpdateMs.remove(entity.remoteUniqueId)
                        lastProgress.remove(entity.remoteUniqueId)
                    }
                }
            }
        }
    }

    fun enqueueTransfer(
        fileId: Int,
        remoteUniqueId: String,
        fileName: String,
        isDownload: Boolean,
        totalSize: Long,
        localPath: String? = null,
        prioritize: Boolean = false,
        block: suspend () -> Unit
    ): String {
        val key = if (remoteUniqueId.isNotEmpty()) remoteUniqueId else "temp_${System.nanoTime()}_$fileId"
        synchronized(lock) {
            val targetQueue = if (isDownload) downloadQueue else uploadQueue
            val activeInLane = if (isDownload) activeDownloadIds else activeUploadIds
            if (key in activeInLane || targetQueue.any { it.remoteUniqueId == key }) {
                return key
            }
            database.insertTransfer(
                TelegramTransferInfo(
                    fileId = fileId,
                    remoteUniqueId = key,
                    fileName = fileName,
                    progress = 0f,
                    isDownload = isDownload,
                    status = TelegramTransferStatus.QUEUED,
                    totalSize = totalSize,
                    downloadedSize = 0L,
                    localPath = localPath
                )
            )
            transferBlocks[key] = block
            val pending = PendingTransfer(key, isDownload, block)
            if (prioritize) targetQueue.addFirst(pending) else targetQueue.addLast(pending)
            if (isDownload) processDownloadQueueLocked() else processUploadQueueLocked()
        }
        return key
    }

    fun addManualTransfer(
        remoteUniqueId: String,
        fileName: String,
        isDownload: Boolean,
        totalSize: Long,
        status: String
    ) {
        database.insertTransfer(
            TelegramTransferInfo(
                fileId = 0,
                remoteUniqueId = remoteUniqueId,
                fileName = fileName,
                progress = if (status == TelegramTransferStatus.COMPLETED) 1f else 0f,
                isDownload = isDownload,
                status = status,
                totalSize = totalSize,
                downloadedSize = if (status == TelegramTransferStatus.COMPLETED) totalSize else 0L
            )
        )
    }

    private fun processDownloadQueueLocked() {
        val limit = _parallelTransferLimit.value
        while (activeDownloadIds.size < limit && downloadQueue.isNotEmpty()) {
            val next = downloadQueue.removeFirst()
            activeDownloadIds.add(next.remoteUniqueId)
            launchLaneTransfer(next)
        }
    }

    private fun processUploadQueueLocked() {
        val limit = _parallelTransferLimit.value
        while (activeUploadIds.size < limit && uploadQueue.isNotEmpty()) {
            val next = uploadQueue.removeFirst()
            activeUploadIds.add(next.remoteUniqueId)
            launchLaneTransfer(next)
        }
    }

    private fun launchLaneTransfer(next: PendingTransfer) {
        val job = scope.launch {
            try {
                val entity = database.getTransferByUniqueId(next.remoteUniqueId)
                if (entity != null) {
                    val startStatus = if (entity.isDownload) {
                        TelegramTransferStatus.DOWNLOADING
                    } else {
                        TelegramTransferStatus.UPLOADING
                    }
                    database.updateTransferProgress(next.remoteUniqueId, entity.progress, startStatus, entity.downloadedSize)
                }
                next.block()
            } catch (_: CancellationException) {
                // Handled by pauseTransfer / cancelTransfer
            } catch (e: Exception) {
                Log.e(TAG, "Transfer failed for ${next.remoteUniqueId}", e)
                recordSpeedSample(next.remoteUniqueId, 0L, 0L, isTerminal = true)
                database.updateTransferProgress(
                    next.remoteUniqueId,
                    0f,
                    "${TelegramTransferStatus.FAILED}: ${e.message ?: "Error"}",
                    0L
                )
                synchronized(lock) {
                    val currentKey = idMigrationMap[next.remoteUniqueId] ?: next.remoteUniqueId
                    completionDeferreds[next.remoteUniqueId]?.complete(Unit)
                    completionDeferreds[currentKey]?.complete(Unit)
                    activeJobs.remove(next.remoteUniqueId)
                    activeJobs.remove(currentKey)
                    if (next.isDownload) {
                        if (activeDownloadIds.remove(next.remoteUniqueId) || activeDownloadIds.remove(currentKey)) {
                            processDownloadQueueLocked()
                        }
                    } else {
                        if (activeUploadIds.remove(next.remoteUniqueId) || activeUploadIds.remove(currentKey)) {
                            processUploadQueueLocked()
                        }
                    }
                }
            } finally {
                synchronized(lock) {
                    val currentKey = idMigrationMap[next.remoteUniqueId] ?: next.remoteUniqueId
                    activeJobs.remove(next.remoteUniqueId)
                    activeJobs.remove(currentKey)
                    if (next.isDownload) {
                        if (activeDownloadIds.remove(next.remoteUniqueId) || activeDownloadIds.remove(currentKey)) {
                            processDownloadQueueLocked()
                        }
                    } else {
                        if (activeUploadIds.remove(next.remoteUniqueId) || activeUploadIds.remove(currentKey)) {
                            processUploadQueueLocked()
                        }
                    }
                }
            }
        }
        synchronized(lock) {
            activeJobs[next.remoteUniqueId] = job
        }
    }

    fun updateRemoteUniqueId(oldId: String, newUniqueId: String, newFileId: Int, localPath: String? = null) {
        if (oldId == newUniqueId && localPath == null && newFileId == 0) return
        synchronized(lock) {
            if (oldId != newUniqueId) {
                idMigrationMap[oldId] = newUniqueId
            }
            if (activeDownloadIds.remove(oldId)) {
                activeDownloadIds.add(newUniqueId)
            }
            if (activeUploadIds.remove(oldId)) {
                activeUploadIds.add(newUniqueId)
            }
            activeJobs.remove(oldId)?.let { activeJobs[newUniqueId] = it }
            completionDeferreds.remove(oldId)?.let { completionDeferreds[newUniqueId] = it }
            transferBlocks.remove(oldId)?.let { transferBlocks[newUniqueId] = it }
        }
        database.migrateTransferUniqueId(oldId, newUniqueId, newFileId, localPath)
    }

    fun updateTransferManual(
        remoteUniqueId: String,
        progress: Float,
        status: String,
        throttled: Boolean = false
    ) {
        val targetId = synchronized(lock) { idMigrationMap[remoteUniqueId] ?: remoteUniqueId }
        val terminal = TelegramTransferStatus.isTerminal(status)
        if (throttled && !terminal) {
            val now = System.currentTimeMillis()
            val prevTime = lastUpdateMs[targetId] ?: 0L
            val prevProg = lastProgress[targetId] ?: -1f
            if (now - prevTime < 450L && abs(progress - prevProg) < 0.02f) return
            lastUpdateMs[targetId] = now
            lastProgress[targetId] = progress
        }

        val entity = database.getTransferByUniqueId(targetId)
        val bytes = if (terminal && status == TelegramTransferStatus.COMPLETED && entity != null) {
            entity.totalSize
        } else if (entity != null && entity.totalSize > 0L) {
            (entity.totalSize * progress.coerceIn(0f, 1f)).toLong()
        } else {
            null
        }
        database.updateTransferProgress(targetId, progress, status, bytes)

        if (bytes != null && entity != null) {
            recordSpeedSample(targetId, bytes, entity.totalSize, terminal)
        } else if (terminal) {
            recordSpeedSample(targetId, 0L, 0L, isTerminal = true)
        }
        if (terminal) {
            synchronized(lock) {
                completionDeferreds[targetId]?.complete(Unit)
                completionDeferreds[remoteUniqueId]?.complete(Unit)
                if (activeDownloadIds.remove(targetId) || activeDownloadIds.remove(remoteUniqueId)) {
                    activeJobs.remove(targetId)
                    activeJobs.remove(remoteUniqueId)
                    processDownloadQueueLocked()
                }
                if (activeUploadIds.remove(targetId) || activeUploadIds.remove(remoteUniqueId)) {
                    activeJobs.remove(targetId)
                    activeJobs.remove(remoteUniqueId)
                    processUploadQueueLocked()
                }
            }
        }
    }

    fun removeTransfer(remoteUniqueId: String) {
        synchronized(lock) { transferBlocks.remove(remoteUniqueId) }
        database.deleteTransfer(remoteUniqueId)
    }

    fun pauseTransfer(uniqueId: String): Boolean {
        val entity = database.getTransferByUniqueId(uniqueId) ?: return false
        if (TelegramTransferStatus.isTerminal(entity.status) || TelegramTransferStatus.isPaused(entity.status)) {
            return false
        }
        recordSpeedSample(uniqueId, 0L, 0L, isTerminal = true)
        val jobToCancel: Job? = synchronized(lock) {
            val targetQueue = if (entity.isDownload) downloadQueue else uploadQueue
            val idx = targetQueue.indexOfFirst { it.remoteUniqueId == uniqueId }
            if (idx >= 0) {
                targetQueue.removeAt(idx)
            }
            completionDeferreds[uniqueId]?.complete(Unit)
            activeJobs.remove(uniqueId)
        }
        if (entity.fileId != 0 && entity.isDownload) {
            gateway.send(TdApi.CancelDownloadFile(entity.fileId, false))
        }
        jobToCancel?.cancel()
        database.updateTransferProgress(
            uniqueId,
            entity.progress,
            TelegramTransferStatus.PAUSED,
            entity.downloadedSize
        )
        synchronized(lock) {
            if (activeDownloadIds.remove(uniqueId)) {
                processDownloadQueueLocked()
            }
            if (activeUploadIds.remove(uniqueId)) {
                processUploadQueueLocked()
            }
        }
        return true
    }

    fun resumeTransfer(uniqueId: String): Boolean {
        val entity = database.getTransferByUniqueId(uniqueId) ?: return false
        if (!TelegramTransferStatus.isPaused(entity.status)) return false
        return requeueTransfer(entity, resetProgress = false)
    }

    fun retryTransfer(uniqueId: String): Boolean {
        val entity = database.getTransferByUniqueId(uniqueId) ?: return false
        if (!TelegramTransferStatus.isFailed(entity.status)) return false
        return requeueTransfer(entity, resetProgress = true)
    }

    fun retryAllFailed(): Int {
        val failed = database.getAllTransfersSync().filter { TelegramTransferStatus.isFailed(it.status) }
        var count = 0
        failed.forEach { info ->
            if (retryTransfer(info.remoteUniqueId)) count++
        }
        return count
    }

    private fun requeueTransfer(entity: TelegramTransferInfo, resetProgress: Boolean): Boolean {
        val key = entity.remoteUniqueId
        val block: (suspend () -> Unit) = synchronized(lock) {
            transferBlocks[key]
        } ?: if (entity.isDownload && entity.fileId != 0) {
            {
                gateway.send(TdApi.DownloadFile(entity.fileId, 1, 0, 0, false))
                waitForCompletion(key)
            }
        } else {
            return false
        }

        val nextProgress = if (resetProgress) 0f else entity.progress
        val nextBytes = if (resetProgress) 0L else entity.downloadedSize
        database.updateTransferProgress(key, nextProgress, TelegramTransferStatus.QUEUED, nextBytes)
        synchronized(lock) {
            val targetQueue = if (entity.isDownload) downloadQueue else uploadQueue
            val activeInLane = if (entity.isDownload) activeDownloadIds else activeUploadIds
            if (key !in activeInLane && targetQueue.none { it.remoteUniqueId == key }) {
                transferBlocks[key] = block
                targetQueue.addLast(PendingTransfer(key, entity.isDownload, block))
                if (entity.isDownload) processDownloadQueueLocked() else processUploadQueueLocked()
            }
        }
        return true
    }

    fun cancelTransfer(uniqueId: String) {
        recordSpeedSample(uniqueId, 0L, 0L, isTerminal = true)
        var removedFromQueue = false
        synchronized(lock) {
            val dIdx = downloadQueue.indexOfFirst { it.remoteUniqueId == uniqueId }
            if (dIdx >= 0) {
                downloadQueue.removeAt(dIdx)
                removedFromQueue = true
            }
            val uIdx = uploadQueue.indexOfFirst { it.remoteUniqueId == uniqueId }
            if (uIdx >= 0) {
                uploadQueue.removeAt(uIdx)
                removedFromQueue = true
            }
            completionDeferreds[uniqueId]?.complete(Unit)
        }
        if (removedFromQueue) {
            database.updateTransferProgress(uniqueId, 0f, TelegramTransferStatus.CANCELLED, 0L)
            return
        }
        val entity = database.getTransferByUniqueId(uniqueId) ?: return
        if (entity.fileId != 0) {
            gateway.send(TdApi.CancelDownloadFile(entity.fileId, true))
        }
        database.updateTransferProgress(uniqueId, entity.progress, TelegramTransferStatus.CANCELLED, entity.downloadedSize)
        synchronized(lock) {
            activeJobs.remove(uniqueId)?.cancel()
            if (activeDownloadIds.remove(uniqueId)) {
                processDownloadQueueLocked()
            }
            if (activeUploadIds.remove(uniqueId)) {
                processUploadQueueLocked()
            }
        }
    }

    fun cancelAllActive() {
        transfers.value.values
            .filter { !TelegramTransferStatus.isTerminal(it.status) }
            .forEach { cancelTransfer(it.remoteUniqueId) }
    }

    fun clearCompleted() {
        database.clearCompletedTransfers()
    }

    suspend fun waitForCompletion(remoteUniqueId: String) {
        val currentTarget = synchronized(lock) { idMigrationMap[remoteUniqueId] ?: remoteUniqueId }
        val existing = transfers.value[currentTarget]
        if (existing != null && (TelegramTransferStatus.isTerminal(existing.status) || TelegramTransferStatus.isPaused(existing.status))) return

        val deferred = synchronized(lock) {
            val target = idMigrationMap[remoteUniqueId] ?: remoteUniqueId
            completionDeferreds.getOrPut(target) { CompletableDeferred() }
        }
        deferred.await()
        synchronized(lock) {
            val finalId = idMigrationMap[remoteUniqueId] ?: remoteUniqueId
            completionDeferreds.remove(finalId)
            completionDeferreds.remove(remoteUniqueId)
            idMigrationMap.remove(remoteUniqueId)
        }
    }

    fun saveToPublicDownloads(sourceFile: File, fileName: String): Result<String> = runCatching {
        require(sourceFile.exists()) { "Source file not found" }

        val customUri = secureStore.getDownloadUri()
        if (!customUri.isNullOrEmpty()) {
            val saved = saveToUserSelectedFolder(sourceFile, fileName, customUri)
            if (saved != null) return@runCatching saved
        }

        val mimeType = TelegramDriveFileUtils.getMimeType(fileName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Emre")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore download entry")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input -> input.copyTo(out) }
            } ?: error("Failed to open output stream")
            "Downloads/Emre/$fileName"
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Emre"
            ).apply { mkdirs() }
            val dest = File(downloadsDir, fileName)
            FileOutputStream(dest).use { out ->
                FileInputStream(sourceFile).use { input -> input.copyTo(out) }
            }
            dest.absolutePath
        }
    }

    private fun saveToUserSelectedFolder(sourceFile: File, fileName: String, uriString: String): String? {
        return runCatching {
            val treeUri = Uri.parse(uriString)
            val docDir = DocumentFile.fromTreeUri(context, treeUri)
            if (docDir == null || !docDir.canWrite()) {
                secureStore.saveDownloadUri("")
                return null
            }
            val mimeType = TelegramDriveFileUtils.getMimeType(fileName)
            val target = docDir.createFile(mimeType, fileName) ?: return null
            context.contentResolver.openOutputStream(target.uri)?.use { out ->
                FileInputStream(sourceFile).use { input -> input.copyTo(out) }
            }
            target.name ?: fileName
        }.getOrNull()
    }

    companion object {
        private const val TAG = "TelegramTransferRepo"
        const val KEY_PARALLEL_TRANSFER_LIMIT = "parallel_transfer_limit"
        const val DEFAULT_PARALLEL_LIMIT = 2
        val PARALLEL_LIMIT_OPTIONS = listOf(1, 2, 4)
    }
}
