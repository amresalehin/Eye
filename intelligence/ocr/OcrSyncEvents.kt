package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import com.amresalehin.emregallery.intelligence.ocr.vlm.AiOcrEnricher
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared snapshot of installed OCR models/packs across Indexing Status, OCR Settings,
 * and the Viewer Details sheet so all screens stay in sync.
 */
data class OcrModelInventory(
    val readyTesseractFast: Set<String> = emptySet(),
    val readyTesseractBest: Set<String> = emptySet(),
    val readyPpOcrFamilies: Set<String> = emptySet(),
    val readyDeepReadModels: Set<String> = emptySet(),
    val installedAiOcrModelId: String? = null,
    val loaded: Boolean = false
) {
    fun readyTesseract(model: TesseractModel): Set<String> =
        if (model == TesseractModel.BEST) readyTesseractBest else readyTesseractFast
}

/**
 * Lightweight, lock-free reactive sync bus for OCR results, model inventory,
 * Deep Read model selection, and OCR folder scope changes across all screens.
 */
object OcrSyncEvents {
    private val _dataVersion = MutableStateFlow(0L)
    val dataVersion: StateFlow<Long> = _dataVersion.asStateFlow()

    /**
     * Emits the mutated media URI for single-item updates, or `null` for bulk
     * mutations (clear all, folder re-index clear, batch delete, backup restore).
     */
    private val _mutatedUris = MutableSharedFlow<String?>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val mutatedUris: SharedFlow<String?> = _mutatedUris.asSharedFlow()

    private val _modelInventoryVersion = MutableStateFlow(0L)
    val modelInventoryVersion: StateFlow<Long> = _modelInventoryVersion.asStateFlow()

    private val _modelInventory = MutableStateFlow(OcrModelInventory())
    val modelInventory: StateFlow<OcrModelInventory> = _modelInventory.asStateFlow()

    private val _preparingKey = MutableStateFlow<String?>(null)
    val preparingKey: StateFlow<String?> = _preparingKey.asStateFlow()

    private val _selectedDeepReadModelId = MutableStateFlow<String?>(null)
    val selectedDeepReadModelId: StateFlow<String?> = _selectedDeepReadModelId.asStateFlow()

    private val _folderScopeVersion = MutableStateFlow(0L)
    val folderScopeVersion: StateFlow<Long> = _folderScopeVersion.asStateFlow()

    fun tesseractPreparingKey(model: TesseractModel, code: String): String = "tess:${model.id}:$code"
    fun ppOcrPreparingKey(familyCode: String): String = "ppocr:$familyCode"
    fun deepReadPreparingKey(modelId: String): String = "deep_read:$modelId"

    fun setPreparingKey(key: String?) {
        _preparingKey.value = key
    }

    fun refreshModelInventory(context: Context): OcrModelInventory {
        val appCtx = context.applicationContext ?: context
        val fastReady = runCatching {
            TesseractOcr.supportedLanguages.values.filterTo(LinkedHashSet()) { code ->
                TesseractOcr.isLanguageInstalled(appCtx, code, TesseractModel.FAST) ||
                    TesseractOcr.isLanguageBundledInAssets(appCtx, code, TesseractModel.FAST)
            }
        }.getOrDefault(emptySet())
        val bestReady = runCatching {
            TesseractOcr.supportedLanguages.values.filterTo(LinkedHashSet()) { code ->
                TesseractOcr.isLanguageInstalled(appCtx, code, TesseractModel.BEST) ||
                    TesseractOcr.isLanguageBundledInAssets(appCtx, code, TesseractModel.BEST)
            }
        }.getOrDefault(emptySet())
        val ppReady = runCatching {
            PpOcrV5ModelFamily.entries
                .filter { PpOcrV5ModelManager.isFamilyReady(appCtx, it) }
                .mapTo(LinkedHashSet()) { it.code }
        }.getOrDefault(emptySet())
        val deepReadReady = runCatching {
            DeepReadModel.OCR_ONLY_MODELS
                .filter { DeepReadModelManager.isModelInstalled(appCtx, it) }
                .mapTo(LinkedHashSet()) { it.id }
        }.getOrDefault(emptySet())
        val aiOcrId = runCatching {
            AiOcrEnricher.installedModels(appCtx).firstOrNull()?.id
        }.getOrNull()

        val next = OcrModelInventory(
            readyTesseractFast = fastReady,
            readyTesseractBest = bestReady,
            readyPpOcrFamilies = ppReady,
            readyDeepReadModels = deepReadReady,
            installedAiOcrModelId = aiOcrId,
            loaded = true
        )
        _modelInventory.value = next
        return next
    }

    fun modelInventoryFlow(context: Context): StateFlow<OcrModelInventory> {
        if (!_modelInventory.value.loaded) {
            refreshModelInventory(context)
        }
        return _modelInventory.asStateFlow()
    }

    fun notifyDataChanged(mediaUri: String) {
        _dataVersion.update { it + 1L }
        _mutatedUris.tryEmit(mediaUri)
    }

    fun notifyBulkDataChanged() {
        _dataVersion.update { it + 1L }
        _mutatedUris.tryEmit(null)
    }

    fun notifyModelInventoryChanged() {
        _modelInventoryVersion.update { it + 1L }
    }

    fun notifySelectedDeepReadModelChanged(modelId: String) {
        _selectedDeepReadModelId.value = modelId
    }

    fun notifyFolderScopeChanged() {
        _folderScopeVersion.update { it + 1L }
    }
}
