package com.amresalehin.emregallery.core.storage

import android.content.Context
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.YoloFaceModelManager
import com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator
import com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents
import com.amresalehin.emregallery.intelligence.ocr.PpOcrV5ModelManager
import com.amresalehin.emregallery.intelligence.ocr.TesseractModel
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * Measures and deletes downloadable on-device AI/OCR model storage groups when idle.
 */
internal object ModelStorageCleaner {

    fun isModelGroupActive(group: ModelStorageGroup): Boolean = when (group) {
        ModelStorageGroup.SEMANTIC_SEARCH ->
            IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_SEMANTIC) ||
                IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_SEMANTIC_MODEL)
        ModelStorageGroup.DEEP_READ_VLM ->
            IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_OCR) ||
                IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_AI)
        ModelStorageGroup.PP_OCR_V5,
        ModelStorageGroup.TESSERACT_OCR ->
            IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_OCR)
        ModelStorageGroup.FACE_RECOGNITION ->
            FaceProcessingCoordinator.isBusy()
    }

    fun clearDownloadedModels(context: Context): StorageCleanupResult {
        var totalFreed = 0L
        var totalRemoved = 0
        val skippedGroups = mutableListOf<String>()

        for (group in ModelStorageGroup.entries) {
            val result = clearModelGroupLocked(context, group)
            totalFreed += result.bytesFreed
            totalRemoved += result.filesRemoved
            if (result.skippedReason != null) {
                skippedGroups += group.displayName
            }
        }

        val skippedReason = if (skippedGroups.isNotEmpty()) {
            "Skipped active model(s): ${skippedGroups.joinToString(", ")}. Stop active indexing or downloads first."
        } else {
            null
        }
        return StorageCleanupResult(
            bytesFreed = totalFreed,
            filesRemoved = totalRemoved,
            skippedReason = skippedReason
        )
    }

    fun clearModelGroupLocked(
        context: Context,
        group: ModelStorageGroup
    ): StorageCleanupResult {
        if (isModelGroupActive(group)) {
            return StorageCleanupResult(
                bytesFreed = 0L,
                filesRemoved = 0,
                skippedReason = "${group.displayName} is currently active. Stop the running task before deleting."
            )
        }

        val targets = modelGroupPaths(context, group)
        val before = StoragePathMetrics.measurePaths(targets)

        when (group) {
            ModelStorageGroup.SEMANTIC_SEARCH -> {
                SemanticModelProfile.entries.forEach { profile ->
                    runCatching { SemanticModelManager.deleteModel(context, profile) }
                }
            }
            ModelStorageGroup.DEEP_READ_VLM -> {
                runCatching { LlamaCppBridge.release() }
                DeepReadModel.entries.forEach { model ->
                    runCatching { DeepReadModelManager.deleteModel(context, model) }
                }
            }
            ModelStorageGroup.PP_OCR_V5 -> {
                runCatching { PpOcrV5ModelManager.deleteAllModels(context) }
            }
            ModelStorageGroup.TESSERACT_OCR -> {
                TesseractModel.entries.forEach { model ->
                    runCatching { TesseractOcr.deleteModelStorage(context, model) }
                }
            }
            ModelStorageGroup.FACE_RECOGNITION -> {
                runCatching { File(context.filesDir, StoragePathMetrics.BUFFALO_FACE_MODEL_DIR).deleteRecursively() }
                runCatching { YoloFaceModelManager.getModelDir(context).deleteRecursively() }
                runCatching { BuffaloLFaceEngine.getModelDir(context).deleteRecursively() }
            }
        }

        if (group == ModelStorageGroup.DEEP_READ_VLM ||
            group == ModelStorageGroup.PP_OCR_V5 ||
            group == ModelStorageGroup.TESSERACT_OCR
        ) {
            OcrSyncEvents.notifyModelInventoryChanged()
        }

        val after = StoragePathMetrics.measurePaths(targets)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    suspend fun measureModelGroups(context: Context): List<ModelGroupSummary> = coroutineScope {
        ModelStorageGroup.entries.map { group ->
            async(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val stats = StoragePathMetrics.measurePaths(modelGroupPaths(context, group))
                ModelGroupSummary(
                    group = group,
                    bytes = stats.first,
                    fileCount = stats.second,
                    isBusyInService = isModelGroupActive(group)
                )
            }
        }.awaitAll()
    }

    fun modelGroupPaths(context: Context, group: ModelStorageGroup): List<File> = when (group) {
        ModelStorageGroup.SEMANTIC_SEARCH -> SemanticModelProfile.entries.map { profile ->
            SemanticModelManager.getModelDir(context, profile)
        }
        ModelStorageGroup.DEEP_READ_VLM -> DeepReadModel.entries.map { model ->
            DeepReadModelManager.getModelDir(context, model)
        }
        ModelStorageGroup.PP_OCR_V5 -> listOf(PpOcrV5ModelManager.getStorageDir(context))
        ModelStorageGroup.TESSERACT_OCR -> TesseractModel.entries.map { model ->
            TesseractOcr.getTessdataDir(context, model)
        }
        ModelStorageGroup.FACE_RECOGNITION -> listOf(
            File(context.filesDir, StoragePathMetrics.BUFFALO_FACE_MODEL_DIR),
            YoloFaceModelManager.getModelDir(context),
            BuffaloLFaceEngine.getModelDir(context)
        )
    }
}
