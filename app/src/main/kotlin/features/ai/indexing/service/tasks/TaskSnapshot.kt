package com.amresalehin.emregallery.ai.indexing.service

import com.amresalehin.emregallery.people.engine.YoloFaceConstants

/**
 * Snapshot of an indexing task's progress, status, and error state.
 */
data class IndexingTaskSnapshot(
    val task: String,
    val running: Boolean = false,
    val paused: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val faces: Int = -1,
    val failed: Int = -1,
    val photosWithFaces: Int = -1,
    val located: Int = -1,
    val stage: String = "",
    val bytes: Long = 0L,
    val bytesTotal: Long = 0L,
    val speed: Long = 0L,
    val eta: Long = 0L,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val currentItemName: String = "",
    val currentItemStatus: String = "",
    val groupingStatus: String = "",
    val detectionState: String = "PENDING",
    val detectionProcessed: Int = 0,
    val detectionTotal: Int = 0,
    val embeddingState: String = "PENDING",
    val embeddingProcessed: Int = 0,
    val embeddingTotal: Int = 0,
    val clusteringState: String = "PENDING",
    val clusteringProcessed: Int = 0,
    val clusteringTotal: Int = 0,
    val error: String? = null
)
