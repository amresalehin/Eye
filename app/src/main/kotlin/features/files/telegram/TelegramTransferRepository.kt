package com.amresalehin.emre.files.telegram

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
        val block: suspend () -> Unit
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val queue = ArrayDeque<PendingTransfer>()
    private var activeTransferId: String? = null
    private val completionDeferreds = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val transferBlocks = mutableMapOf<String, suspend () -> Unit>()
    private val idMigrationMap = mutableMapOf<String, String>()
    private val lastUpdateMs = mutableMapOf<String, Long>()
    private val lastProgress = mutableMapOf<String, Float>()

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

        val entity = (if (localPath.isNotEmpty()) database.getTransferByLocalPath(localPath) else null)
            ?: (if (uniqueId.isNotEmpty()) database.getTransferByUniqueId(uniqueId) else null)
            ?: database.getTransferByFileId(fileId)
            ?: return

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

        if (TelegramTransferStatus.isTerminal(status)) {
            synchronized(lock) {
                if (uniqueId.isNotEmpty()) completionDeferreds[uniqueId]?.complete(Unit)
                completionDeferreds[entity.remoteUniqueId]?.complete(Unit)
                completionDeferreds[fileId.toString()]?.complete(Unit)

                if (activeTransferId == uniqueId ||
                    activeTransferId == entity.remoteUniqueId ||
                    activeTransferId == fileId.toString()
                ) {
                    activeTransferId = null
                    processQueueLocked()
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
        } else {
            database.updateTransferProgress(entity.remoteUniqueId, progress, status, currentSize)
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
            if (activeTransferId == key || queue.any { it.remoteUniqueId == key }) {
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
            if (prioritize) queue.addFirst(PendingTransfer(key, block)) else queue.addLast(PendingTransfer(key, block))
            processQueueLocked()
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

    private fun processQueueLocked() {
        if (activeTransferId != null || queue.isEmpty()) return
        val next = queue.removeFirst()
        activeTransferId = next.remoteUniqueId

        scope.launch {
            try {
                val entity = database.getTransferByUniqueId(next.remoteUniqueId)
                if (entity != null) {
                    val startStatus = if (entity.isDownload) {
                        TelegramTransferStatus.DOWNLOADING
                    } else {
                        TelegramTransferStatus.UPLOADING
                    }
                    database.updateTransferProgress(next.remoteUniqueId, 0f, startStatus, 0L)
                }
                next.block()
            } catch (e: Exception) {
                Log.e(TAG, "Transfer failed for ${next.remoteUniqueId}", e)
                database.updateTransferProgress(
                    next.remoteUniqueId,
                    0f,
                    "${TelegramTransferStatus.FAILED}: ${e.message ?: "Error"}",
                    0L
                )
                synchronized(lock) {
                    completionDeferreds[next.remoteUniqueId]?.complete(Unit)
                    if (activeTransferId == next.remoteUniqueId) {
                        activeTransferId = null
                        processQueueLocked()
                    }
                }
            }
        }
    }

    fun updateRemoteUniqueId(oldId: String, newUniqueId: String, newFileId: Int, localPath: String? = null) {
        if (oldId == newUniqueId && localPath == null && newFileId == 0) return
        synchronized(lock) {
            if (oldId != newUniqueId) {
                idMigrationMap[oldId] = newUniqueId
            }
            if (activeTransferId == oldId) {
                activeTransferId = newUniqueId
            }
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

        if (terminal) {
            synchronized(lock) {
                completionDeferreds[targetId]?.complete(Unit)
                completionDeferreds[remoteUniqueId]?.complete(Unit)
                if (activeTransferId == targetId || activeTransferId == remoteUniqueId) {
                    activeTransferId = null
                    processQueueLocked()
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
        synchronized(lock) {
            val idx = queue.indexOfFirst { it.remoteUniqueId == uniqueId }
            if (idx >= 0) {
                queue.removeAt(idx)
            }
            completionDeferreds[uniqueId]?.complete(Unit)
        }
        if (entity.fileId != 0 && entity.isDownload) {
            // onlyIfPending = false stops active TDLib download while keeping partial bytes on disk
            gateway.send(TdApi.CancelDownloadFile(entity.fileId, false))
        }
        database.updateTransferProgress(
            uniqueId,
            entity.progress,
            TelegramTransferStatus.PAUSED,
            entity.downloadedSize
        )
        synchronized(lock) {
            if (activeTransferId == uniqueId) {
                activeTransferId = null
                processQueueLocked()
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
            if (activeTransferId != key && queue.none { it.remoteUniqueId == key }) {
                transferBlocks[key] = block
                queue.addLast(PendingTransfer(key, block))
                processQueueLocked()
            }
        }
        return true
    }

    fun cancelTransfer(uniqueId: String) {
        var removedFromQueue = false
        synchronized(lock) {
            val idx = queue.indexOfFirst { it.remoteUniqueId == uniqueId }
            if (idx >= 0) {
                queue.removeAt(idx)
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
            if (activeTransferId == uniqueId) {
                activeTransferId = null
                processQueueLocked()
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
    }
}
