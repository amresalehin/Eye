package com.amresalehin.emregallery.people.data

import android.graphics.RectF
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class StageState {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED
}

data class StageProgress(
    val state: StageState = StageState.PENDING,
    val processed: Int = 0,
    val total: Int = 0,
    val percentage: Int = 0,
    val errorMessage: String? = null
)

data class PersonSummary(
    val id: String,
    val displayName: String,
    val faceCount: Int,
    val sampleUri: String?,
    val isHidden: Boolean = false,
    val isNamed: Boolean = false,
    val clusterCount: Int = 1,
    val updatedAt: Long = 0L,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val portraitUri: String? = null,
    val portraitFaceIndex: Int? = null,
    val portraitBounds: RectF? = null,
    val isPinned: Boolean = false,
    val allowSearch: Boolean = true
)

data class StoredFace(
    val mediaUri: String,
    val faceIndex: Int,
    val clusterId: String,
    val embedding: FloatArray,
    val personId: String? = null,
    val boxLeft: Float = 0f,
    val boxTop: Float = 0f,
    val boxRight: Float = 0f,
    val boxBottom: Float = 0f,
    val confidence: Float = 1f,
    val quality: Float = 1f,
    val blurValue: Float = 10_000f,
    val isSideways: Boolean = false,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val modelVersion: String = YoloFaceConstants.MODEL_VERSION
) {
    val faceId: String get() = "$mediaUri#$faceIndex"
    val isBadQuality: Boolean
        get() = blurValue < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
            confidence < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
            isSideways

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StoredFace) return false
        return mediaUri == other.mediaUri &&
            faceIndex == other.faceIndex &&
            clusterId == other.clusterId &&
            personId == other.personId &&
            boxLeft == other.boxLeft &&
            boxTop == other.boxTop &&
            boxRight == other.boxRight &&
            boxBottom == other.boxBottom &&
            confidence == other.confidence &&
            blurValue == other.blurValue &&
            isSideways == other.isSideways &&
            engineId == other.engineId &&
            embedding.contentEquals(other.embedding)
    }

    override fun hashCode(): Int {
        var result = mediaUri.hashCode()
        result = 31 * result + faceIndex
        result = 31 * result + clusterId.hashCode()
        result = 31 * result + (personId?.hashCode() ?: 0)
        return result
    }
}

data class DetectedMediaFace(
    val mediaUri: String,
    val faceIndex: Int,
    val clusterId: String,
    val displayName: String,
    val personId: String? = null,
    val boxLeft: Float = 0f,
    val boxTop: Float = 0f,
    val boxRight: Float = 0f,
    val boxBottom: Float = 0f,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val portraitMediaUri: String? = null,
    val portraitFaceIndex: Int? = null
)

data class PersonMediaIndex(
    val faceCount: Int,
    val mediaUris: Set<String>
)

data class FaceClusterSummary(
    val id: String,
    val displayName: String,
    val faceCount: Int,
    val sampleUri: String?
)

/**
 * Lightweight broadcast bus notifying Albums, Search, Home, Viewer, and People screens
 * whenever face data or person assignments change.
 */
object FaceStoreEvents {
    private val versionCounter = AtomicLong(0L)
    private val _versionFlow = MutableStateFlow(0L)
    val versionFlow: StateFlow<Long> = _versionFlow.asStateFlow()

    private val _peopleUpdates = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val peopleUpdates: SharedFlow<Long> = _peopleUpdates.asSharedFlow()

    private val _mediaUpdates = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val mediaUpdates: SharedFlow<String> = _mediaUpdates.asSharedFlow()

    fun currentVersion(): Long = versionCounter.get()

    fun notifyPeopleUpdated() {
        val v = versionCounter.incrementAndGet()
        _versionFlow.value = v
        _peopleUpdates.tryEmit(v)
    }

    fun notifyMediaUpdated(mediaUri: String = "") {
        val v = versionCounter.incrementAndGet()
        _versionFlow.value = v
        _mediaUpdates.tryEmit(mediaUri)
    }

    fun notifyAllUpdated() {
        val v = versionCounter.incrementAndGet()
        _versionFlow.value = v
        _peopleUpdates.tryEmit(v)
        _mediaUpdates.tryEmit("")
    }
}
