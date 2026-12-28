package com.amresalehin.emregallery.core.storage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class StorageCleanupCategory {
    TEMP_AND_JUNK,
    IMAGE_AND_THUMBNAIL_CACHE,
    MAP_TILE_CACHE,
    METADATA_CACHES,
    BROWSER_AND_SEARCH_HISTORY,
    DOWNLOADED_MODELS
}

enum class ModelStorageGroup(
    val displayName: String,
    val subtitle: String
) {
    SEMANTIC_SEARCH(
        displayName = "Semantic Search (CLIP & Knowledge)",
        subtitle = "On-device visual & text semantic search weights"
    ),
    DEEP_READ_VLM(
        displayName = "Deep Read Local VLM",
        subtitle = "Local vision-language OCR & scene analysis weights"
    ),
    PP_OCR_V5(
        displayName = "PP-OCRv5",
        subtitle = "PaddleOCR v5 text detection & script recognition packs"
    ),
    TESSERACT_OCR(
        displayName = "Tesseract OCR",
        subtitle = "Tesseract Fast & Best traineddata language packs"
    ),
    FACE_RECOGNITION(
        displayName = "Face Recognition",
        subtitle = "YOLO v5 & Buffalo L face detection and embedding weights"
    )
}

data class StorageCategorySummary(
    val category: StorageCleanupCategory,
    val bytes: Long,
    val fileCount: Int
)

data class ModelGroupSummary(
    val group: ModelStorageGroup,
    val bytes: Long,
    val fileCount: Int,
    val isBusyInService: Boolean = false
)

data class AppStorageBreakdown(
    val tempAndJunk: StorageCategorySummary,
    val imageAndThumbnailCache: StorageCategorySummary,
    val mapTileCache: StorageCategorySummary,
    val metadataCaches: StorageCategorySummary,
    val downloadedModels: StorageCategorySummary,
    val browserAndSearchData: StorageCategorySummary = StorageCategorySummary(
        category = StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY,
        bytes = 0L,
        fileCount = 0
    ),
    val browserHistoryCount: Int = 0,
    val gallerySearchCount: Int = 0,
    val inboxSearchCount: Int = 0,
    val modelGroups: List<ModelGroupSummary> = emptyList(),
    val deviceAvailableBytes: Long = 0L,
    val deviceTotalBytes: Long = 0L
) {
    val totalSafeCacheAndJunkBytes: Long
        get() = tempAndJunk.bytes +
            imageAndThumbnailCache.bytes +
            mapTileCache.bytes +
            metadataCaches.bytes

    val totalSafeCacheAndJunkFiles: Int
        get() = tempAndJunk.fileCount +
            imageAndThumbnailCache.fileCount +
            mapTileCache.fileCount +
            metadataCaches.fileCount

    val totalManagedBytes: Long
        get() = totalSafeCacheAndJunkBytes + browserAndSearchData.bytes + downloadedModels.bytes

    val totalBrowserHistoryAndSearchItems: Int
        get() = browserHistoryCount + gallerySearchCount + inboxSearchCount
}

data class StorageCleanupResult(
    val bytesFreed: Long,
    val filesRemoved: Int,
    val skippedReason: String? = null
)

/**
 * Process-wide reactive sync bus so screens (Storage & Clear Data, Indexing Status,
 * Photo Map, Browser Settings) stay immediately consistent after any cache or model mutation.
 */
object StorageSyncEvents {
    private val _storageVersion = MutableStateFlow(0L)
    val storageVersion: StateFlow<Long> = _storageVersion.asStateFlow()

    private val _modelInventoryVersion = MutableStateFlow(0L)
    val modelInventoryVersion: StateFlow<Long> = _modelInventoryVersion.asStateFlow()

    private val _metadataCacheClearedVersion = MutableStateFlow(0L)
    val metadataCacheClearedVersion: StateFlow<Long> = _metadataCacheClearedVersion.asStateFlow()

    fun notifyStorageChanged() {
        _storageVersion.update { it + 1L }
    }

    fun notifyModelInventoryChanged() {
        _modelInventoryVersion.update { it + 1L }
        _storageVersion.update { it + 1L }
    }

    fun notifyMetadataCacheCleared() {
        _metadataCacheClearedVersion.update { it + 1L }
        _storageVersion.update { it + 1L }
    }
}
