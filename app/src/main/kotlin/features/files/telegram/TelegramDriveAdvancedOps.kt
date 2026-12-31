package com.amresalehin.emre.files.telegram

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.amresalehin.emre.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import com.amresalehin.emre.ai.documents.PdfOcrExtractor
import com.amresalehin.emre.files.converter.ConversionOptions
import com.amresalehin.emre.files.converter.ConvertFormat
import com.amresalehin.emre.files.converter.ConvertOutputMode
import com.amresalehin.emre.files.converter.FileConverterEngine
import com.amresalehin.emre.files.rclone.RcloneEngine
import com.amresalehin.emre.files.rclone.RcloneEntry
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

fun TelegramDriveRepository.inspectCloudFileDetails(
    file: TelegramDriveItem.File,
    downloadIfMissing: Boolean = false,
    onComplete: (TelegramFileDetailedInfo) -> Unit
) {
    scope.launch {
        val local = if (downloadIfMissing) {
            ensureDecryptedLocalFile(file)
        } else {
            _liveThumbnailPaths.value[file.telegramFileId]
                ?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                ?: file.localPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
        }
        val info = TelegramDrivePowerTools.inspectFileDetails(file, local)
        withContext(Dispatchers.Main) { onComplete(info) }
    }
}

fun TelegramDriveRepository.convertCloudFile(
    file: TelegramDriveItem.File,
    targetFormat: ConvertFormat,
    uploadBackToFolder: Boolean = true,
    onProgress: (String) -> Unit = {},
    onComplete: (Result<List<File>>) -> Unit = {}
) {
    scope.launch {
        val res = runCatching {
            onProgress("Downloading ${file.name}…")
            val local = ensureDecryptedLocalFile(file) ?: throw IllegalStateException("Could not download file")
            onProgress("Converting to ${targetFormat.label}…")
            val outDir = if (uploadBackToFolder) {
                TelegramDriveFileUtils.scopedStagingDir(context)
            } else {
                File(
                    android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                    "Emre/Converted"
                ).apply { mkdirs() }
            }
            val conv = FileConverterEngine.convertSingleFile(
                source = local,
                options = ConversionOptions(
                    targetFormat = targetFormat,
                    outputMode = ConvertOutputMode.CUSTOM_FOLDER,
                    customOutputDir = outDir.absolutePath
                )
            )
            require(conv.success && conv.outputPaths.isNotEmpty()) { conv.message.ifBlank { "Conversion failed" } }
            val outFiles = conv.outputPaths.map(::File).filter { it.exists() }
            if (uploadBackToFolder) {
                outFiles.forEach { outFile ->
                    onProgress("Uploading ${outFile.name}…")
                    uploadFile(
                        filePath = outFile.absolutePath,
                        originalFileName = outFile.name,
                        chatId = file.parentChatId.takeIf { it != 0L },
                        virtualFolderId = file.virtualParentId,
                        deleteSourceAfter = true
                    )
                }
            }
            outFiles
        }
        withContext(Dispatchers.Main) { onComplete(res) }
    }
}

fun TelegramDriveRepository.extractOcrFromCloudFile(
    file: TelegramDriveItem.File,
    uploadTxtBack: Boolean = true,
    onProgress: (String) -> Unit = {},
    onComplete: (Result<String>) -> Unit = {}
) {
    scope.launch {
        val res = runCatching {
            onProgress("Downloading ${file.name}…")
            val local = ensureDecryptedLocalFile(file) ?: throw IllegalStateException("Could not download file")
            val ext = TelegramDriveFileUtils.extractExtension(file.name)
            val extractedText = if (ext == "pdf" || file.mimeType.equals("application/pdf", true)) {
                onProgress("Extracting PDF text & OCR…")
                val ocrRes = PdfOcrExtractor.extractPdfTextWithOcrFallback(
                    context = context,
                    pdfFile = local,
                    onPageProgress = { cur, tot -> onProgress("OCR page $cur/$tot…") }
                )
                ocrRes.text.trim()
            } else {
                throw IllegalArgumentException("OCR extraction supports PDF documents")
            }
            require(extractedText.isNotBlank()) { "No readable text found in document" }
            if (uploadTxtBack) {
                val txtName = PdfOcrExtractor.suggestedTxtFileName(file.name)
                val staged = File(TelegramDriveFileUtils.scopedStagingDir(context), "ocr_${System.nanoTime()}_$txtName")
                staged.writeText(extractedText, Charsets.UTF_8)
                uploadFile(
                    filePath = staged.absolutePath,
                    originalFileName = txtName,
                    chatId = file.parentChatId.takeIf { it != 0L },
                    virtualFolderId = file.virtualParentId,
                    deleteSourceAfter = true
                )
            }
            extractedText
        }
        withContext(Dispatchers.Main) { onComplete(res) }
    }
}

fun TelegramDriveRepository.saveWatchedFolderRule(rule: TelegramWatchedFolderRule) {
    val next = _watchedFolderRules.value.filterNot { it.id == rule.id } + rule
    _watchedFolderRules.value = next
    TelegramWatchedFoldersStore.save(secureStore, next)
}

fun TelegramDriveRepository.deleteWatchedFolderRule(ruleId: String) {
    val next = _watchedFolderRules.value.filterNot { it.id == ruleId }
    _watchedFolderRules.value = next
    TelegramWatchedFoldersStore.save(secureStore, next)
}

fun TelegramDriveRepository.syncWatchedFolderRule(
    ruleId: String,
    onProgress: (String) -> Unit = {},
    onComplete: (Int, Int) -> Unit = { _, _ -> }
) {
    syncWatchedFolderRuleTwoWay(
        ruleId = ruleId,
        onProgress = onProgress,
        onComplete = { res -> onComplete(res.uploaded + res.downloaded, res.skipped) }
    )
}

fun TelegramDriveRepository.syncWatchedFolderRuleTwoWay(
    ruleId: String,
    onProgress: (String) -> Unit = {},
    onComplete: (TelegramTwoWaySyncResult) -> Unit = {}
) {
    val rule = _watchedFolderRules.value.firstOrNull { it.id == ruleId }
    if (rule == null) {
        onComplete(TelegramTwoWaySyncResult(0, 0, 0))
        return
    }
    scope.launch {
        val dir = File(rule.localPath)
        if (!dir.exists() || !dir.isDirectory) {
            withContext(Dispatchers.Main) { onComplete(TelegramTwoWaySyncResult(0, 0, 0)) }
            return@launch
        }
        val effectiveChatId = rule.targetChatId.takeIf { it != 0L } ?: savedMessagesChatId
        val files = dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && it.length() > 0L }.orEmpty()
        var uploaded = 0
        var downloaded = 0
        var skipped = 0
        val localNamesLower = mutableSetOf<String>()

        files.forEachIndexed { idx, local ->
            localNamesLower.add(local.name.lowercase(Locale.US))
            onProgress("Upload ${idx + 1}/${files.size}: ${local.name}")
            val hash = TelegramDriveFileUtils.computeQuickFileHash(local)
            if (hash != null && database.isFileBackedUpSync(hash)) {
                skipped++
            } else {
                uploadFile(
                    filePath = local.absolutePath,
                    originalFileName = local.name,
                    chatId = rule.targetChatId.takeIf { it != 0L },
                    virtualFolderId = rule.targetVirtualFolderId,
                    encryptOnUpload = rule.encryptOnUpload
                )
                if (hash != null) {
                    database.markFileBackedUp(hash, local.absolutePath, local.name, local.length(), effectiveChatId)
                }
                uploaded++
            }
        }

        // Two-Way pull pass: bring down cloud files from the paired Telegram folder missing locally.
        if (rule.syncDirection == TelegramSyncDirection.TWO_WAY && effectiveChatId != 0L) {
            val targetVf = rule.targetVirtualFolderId.ifBlank { "0" }
            val cloudEntities = database.getFilesInChatSync(effectiveChatId).filter { entity ->
                !entity.isFolder &&
                    (targetVf == "0" || (entity.virtualParentId?.ifBlank { "0" } ?: "0") == targetVf)
            }
            cloudEntities.forEachIndexed { idx, entity ->
                val safeName = entity.name.replace(Regex("[/\\]"), "_").ifBlank { "file_${entity.id}" }
                if (safeName.lowercase(Locale.US) in localNamesLower) {
                    skipped++
                } else {
                    onProgress("Pull ${idx + 1}/${cloudEntities.size}: $safeName")
                    val domainFile = entity.toDomain() as? TelegramDriveItem.File ?: return@forEachIndexed
                    val cachedLocal = domainFile.localPath?.takeIf { it.isNotBlank() }?.let { File(it) }
                    if (cachedLocal != null && cachedLocal.exists() && cachedLocal.length() > 0L) {
                        val destFile = File(dir, safeName)
                        val copied = runCatching {
                            cachedLocal.copyTo(destFile, overwrite = false)
                            true
                        }.getOrDefault(false)
                        if (copied) {
                            TelegramDriveFileUtils.computeQuickFileHash(destFile)?.let { h ->
                                database.markFileBackedUp(h, destFile.absolutePath, destFile.name, destFile.length(), effectiveChatId)
                            }
                            downloaded++
                        }
                    } else {
                        downloadFileToDirectory(
                            file = domainFile,
                            destDir = dir,
                            deleteCloudAfter = false,
                            onResult = { _ -> }
                        )
                        downloaded++
                    }
                }
            }
        }

        saveWatchedFolderRule(
            rule.copy(
                lastSyncedAt = System.currentTimeMillis(),
                lastPulledCount = downloaded
            )
        )
        withContext(Dispatchers.Main) {
            onComplete(TelegramTwoWaySyncResult(uploaded = uploaded, downloaded = downloaded, skipped = skipped))
        }
    }
}

// -------------------------------------------------------------------------
// File Version History
// -------------------------------------------------------------------------

fun TelegramDriveRepository.recordPreviousVersion(existing: TelegramDriveEntity, sha256: String? = null) {
    if (existing.isFolder || existing.id == 0L) return
    val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
        chatId = existing.parentChatId,
        virtualFolderId = existing.virtualParentId,
        fileName = existing.name
    )
    synchronized(manifestLock) {
        val nextMap = currentManifest.fileVersions.toMutableMap()
        val list = nextMap[key].orEmpty().toMutableList()
        if (list.any { it.messageId == existing.id }) return
        val nextVersionNum = (list.maxOfOrNull { it.versionNumber } ?: 0) + 1
        list.add(
            0,
            TelegramFileVersionEntry(
                messageId = existing.id,
                chatId = existing.parentChatId,
                fileName = existing.name,
                sizeBytes = existing.size,
                uploadedAt = existing.createdAt,
                sha256 = sha256,
                versionNumber = nextVersionNum
            )
        )
        nextMap[key] = list.take(25)
        currentManifest = currentManifest.copy(
            fileVersions = nextMap,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    saveCloudManifest()
}

fun TelegramDriveRepository.getFileVersions(file: TelegramDriveItem.File): List<TelegramFileVersionEntry> {
    val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
        chatId = file.parentChatId,
        virtualFolderId = file.virtualParentId,
        fileName = file.name
    )
    return synchronized(manifestLock) {
        currentManifest.fileVersions[key].orEmpty().sortedByDescending { it.versionNumber }
    }
}

fun TelegramDriveRepository.restoreFileVersion(
    file: TelegramDriveItem.File,
    entry: TelegramFileVersionEntry,
    onResult: (Boolean) -> Unit = {}
) {
    val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
        chatId = file.parentChatId,
        virtualFolderId = file.virtualParentId,
        fileName = file.name
    )
    val targetVf = file.virtualParentId?.takeIf { it.isNotBlank() } ?: "0"
    synchronized(manifestLock) {
        val nextMap = currentManifest.fileVersions.toMutableMap()
        val list = nextMap[key].orEmpty().filterNot { it.messageId == entry.messageId }.toMutableList()
        val nextVer = (list.maxOfOrNull { it.versionNumber } ?: entry.versionNumber) + 1
        list.add(
            0,
            TelegramFileVersionEntry(
                messageId = file.id,
                chatId = file.parentChatId,
                fileName = file.name,
                sizeBytes = file.size,
                uploadedAt = file.createdAt,
                versionNumber = nextVer
            )
        )
        nextMap[key] = list.take(25)

        val nextMappings = currentManifest.fileMappings.toMutableMap()
        if (targetVf != "0") {
            nextMappings[entry.messageId.toString()] = targetVf
        }
        currentManifest = currentManifest.copy(
            fileVersions = nextMap,
            fileMappings = nextMappings,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    saveCloudManifest()
    database.notifyItemsChanged()
    onResult(true)
}

fun TelegramDriveRepository.deleteFileVersion(file: TelegramDriveItem.File, versionMessageId: Long) {
    val key = TelegramDriveAdvancedHelpers.versionHistoryKey(
        chatId = file.parentChatId,
        virtualFolderId = file.virtualParentId,
        fileName = file.name
    )
    synchronized(manifestLock) {
        val nextMap = currentManifest.fileVersions.toMutableMap()
        val updated = nextMap[key].orEmpty().filterNot { it.messageId == versionMessageId }
        if (updated.isEmpty()) nextMap.remove(key) else nextMap[key] = updated
        currentManifest = currentManifest.copy(
            fileVersions = nextMap,
            updatedAt = System.currentTimeMillis() / 1000L
        )
    }
    saveCloudManifest()
}

// -------------------------------------------------------------------------
// Smart Virtual Folders Evaluation
// -------------------------------------------------------------------------

fun TelegramDriveRepository.evaluateSmartFilter(filter: TelegramSmartFilter): List<TelegramDriveItem.File> {
    val nowSec = System.currentTimeMillis() / 1000L
    return database.getAllFilesSync()
        .asSequence()
        .filter { !it.isFolder }
        .mapNotNull { it.toDomain() as? TelegramDriveItem.File }
        .filter { TelegramDriveAdvancedHelpers.matchesSmartFilter(it, filter, nowSec) }
        .sortedByDescending { it.createdAt }
        .toList()
}

fun TelegramDriveRepository.getSmartFilterCounts(): Map<String, Int> {
    val filters = _smartFilters.value
    if (filters.isEmpty()) return emptyMap()
    val nowSec = System.currentTimeMillis() / 1000L
    val allFiles = database.getAllFilesSync()
        .asSequence()
        .filter { !it.isFolder }
        .mapNotNull { it.toDomain() as? TelegramDriveItem.File }
        .toList()
    return filters.associate { sf ->
        sf.id to allFiles.count { TelegramDriveAdvancedHelpers.matchesSmartFilter(it, sf, nowSec) }
    }
}

// -------------------------------------------------------------------------
// Multi-Account Unified View
// -------------------------------------------------------------------------

fun TelegramDriveRepository.loadUnifiedAccountFiles(
    query: String = "",
    accountFilterId: String? = null,
    limit: Int = 250
): List<TelegramUnifiedAccountFile> {
    val accounts = TelegramDriveGraph.accountsFlow(context).value
        .filter { accountFilterId.isNullOrBlank() || it.id == accountFilterId }
    val q = query.trim().lowercase(Locale.US)
    val merged = mutableListOf<TelegramUnifiedAccountFile>()
    accounts.forEach { acc ->
        val accDb = runCatching { TelegramDriveGraph.getForAccount(context, acc.id).database }.getOrNull()
            ?: return@forEach
        val entities = runCatching { accDb.getAllFilesSync() }.getOrDefault(emptyList())
        entities.forEach { entity ->
            if (entity.isFolder) return@forEach
            if (q.isNotEmpty()) {
                val hit = entity.name.lowercase(Locale.US).contains(q) ||
                    entity.caption.lowercase(Locale.US).contains(q) ||
                    entity.tags.lowercase(Locale.US).contains(q)
                if (!hit) return@forEach
            }
            val domain = entity.toDomain() as? TelegramDriveItem.File ?: return@forEach
            merged.add(
                TelegramUnifiedAccountFile(
                    accountId = acc.id,
                    accountLabel = acc.label,
                    file = domain
                )
            )
        }
    }
    return merged.sortedByDescending { it.file.createdAt }.take(limit)
}

fun TelegramDriveRepository.exportManifestSnapshotJson(): String {
    val snap = synchronized(manifestLock) { currentManifest }
    return TelegramDrivePowerTools.exportManifestSnapshotJson(snap)
}

fun TelegramDriveRepository.importManifestSnapshotJson(json: String): Result<Int> {
    val parsed = TelegramDrivePowerTools.parseManifestSnapshotJson(json)
    return parsed.map { imported ->
        val count = synchronized(manifestLock) {
            currentManifest = TelegramManifestCodec.mergeManifests(currentManifest, imported)
            _smartFilters.value = currentManifest.smartFilters.values.sortedByDescending { it.createdAt }
            currentManifest.virtualFolders.size + currentManifest.smartFilters.size
        }
        syncVirtualFoldersToDb()
        scope.launch { saveCloudManifest() }
        count
    }
}

fun TelegramDriveRepository.getChatStorageStats(): List<TelegramChatStorageStat> = database.getChatStorageStatsSync()

