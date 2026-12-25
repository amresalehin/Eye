package com.amresalehin.emregallery.intelligence.ocr

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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

    private val _selectedDeepReadModelId = MutableStateFlow<String?>(null)
    val selectedDeepReadModelId: StateFlow<String?> = _selectedDeepReadModelId.asStateFlow()

    private val _folderScopeVersion = MutableStateFlow(0L)
    val folderScopeVersion: StateFlow<Long> = _folderScopeVersion.asStateFlow()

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
