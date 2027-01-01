package com.amresalehin.emre.people.data

import android.graphics.RectF
import com.amresalehin.emre.people.engine.YoloFaceConstants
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
    val allowSearch: Boolean = true,
    val isMe: Boolean = false,
    val isPet: Boolean = false,
    val entityType: String = "human",
    val petSpecies: String = "",
    val autoDetectedPet: Boolean = false,
    val petConfidence: Float = 0f
)

enum class PersonRelationType(
    val key: String,
    val defaultLabel: String,
    val inverseKey: String
) {
    SPOUSE("spouse", "Spouse", "spouse"),
    PARTNER("partner", "Partner", "partner"),
    PARENT("parent", "Parent", "child"),
    CHILD("child", "Child", "parent"),
    SIBLING("sibling", "Sibling", "sibling"),
    RELATIVE("relative", "Relative", "relative"),
    FRIEND("friend", "Friend", "friend"),
    COLLEAGUE("colleague", "Colleague", "colleague"),
    PET("pet", "Pet", "custom"),
    CUSTOM("custom", "Custom", "custom");

    companion object {
        fun fromKey(raw: String?): PersonRelationType =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: CUSTOM

        fun inverseOf(raw: String?): PersonRelationType = fromKey(fromKey(raw).inverseKey)
    }
}

data class PersonRelation(
    val id: Long,
    val fromPersonId: String,
    val toPersonId: String,
    val relationType: String,
    val label: String,
    val otherPersonName: String = "",
    val otherPortraitUri: String? = null,
    val otherPortraitFaceIndex: Int? = null,
    val otherPortraitBounds: RectF? = null,
    val engineId: String = YoloFaceConstants.ENGINE_ID
)

data class PersonFact(
    val id: Long,
    val personId: String,
    val key: String,
    val value: String,
    val updatedAt: Long = 0L
)

data class CoAppearanceSummary(
    val person: PersonSummary,
    val sharedPhotoCount: Int
)

data class MergeSuggestion(
    val source: PersonSummary,
    val target: PersonSummary,
    val distance: Float
)

data class PersonReviewSuggestion(
    val personId: String,
    val face: StoredFace,
    val sourcePersonId: String?,
    val sourcePersonName: String,
    val sourcePersonFaceCount: Int,
    val distance: Float
) {
    val similarityPercent: Int
        get() = ((1f - distance.coerceIn(0f, 1f)) * 100f).toInt().coerceIn(0, 100)
}

data class EngineComparisonFace(
    val faceIndex: Int,
    val bounds: RectF,
    val confidence: Float
)

data class EngineComparisonResult(
    val mediaUri: String,
    val engineA: String,
    val facesA: List<EngineComparisonFace>,
    val engineB: String,
    val facesB: List<EngineComparisonFace>,
    val matchingFaceCount: Int
)

data class CorrectionEntry(
    val id: Long,
    val actionType: String,
    val description: String,
    val createdAt: Long,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val previewMediaUri: String? = null,
    val previewFaceIndex: Int? = null,
    val previewBounds: RectF? = null,
    val secondaryPreviewMediaUri: String? = null,
    val secondaryPreviewFaceIndex: Int? = null,
    val secondaryPreviewBounds: RectF? = null,
    val primaryPersonId: String? = null,
    val secondaryPersonId: String? = null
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
    private val peopleVersionCounter = AtomicLong(0L)
    private val faceMembershipVersionCounter = AtomicLong(0L)
    private val mediaVersionCounter = AtomicLong(0L)

    private val _versionFlow = MutableStateFlow(0L)
    val versionFlow: StateFlow<Long> = _versionFlow.asStateFlow()

    /** Advances on any People change (profile metadata OR cluster/face membership), NOT on media-only indexing. */
    private val _peopleVersionFlow = MutableStateFlow(0L)
    val peopleVersionFlow: StateFlow<Long> = _peopleVersionFlow.asStateFlow()

    /** Advances ONLY on structural face/cluster membership or suggestion-affecting changes (NOT media-only or profile metadata edits). */
    private val _faceMembershipVersionFlow = MutableStateFlow(0L)
    val faceMembershipVersionFlow: StateFlow<Long> = _faceMembershipVersionFlow.asStateFlow()

    /** Advances on media-level face detection/indexing changes or full store updates. */
    private val _mediaVersionFlow = MutableStateFlow(0L)
    val mediaVersionFlow: StateFlow<Long> = _mediaVersionFlow.asStateFlow()

    private val _peopleUpdates = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val peopleUpdates: SharedFlow<Long> = _peopleUpdates.asSharedFlow()

    private val _mediaUpdates = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val mediaUpdates: SharedFlow<String> = _mediaUpdates.asSharedFlow()

    private fun advanceFlow(counter: AtomicLong, flow: MutableStateFlow<Long>, version: Long) {
        val next = counter.accumulateAndGet(version) { cur, candidate -> if (candidate > cur) candidate else cur }
        if (next > flow.value) {
            flow.value = next
        }
    }

    fun currentVersion(): Long = versionCounter.get()

    fun currentPeopleVersion(): Long = peopleVersionCounter.get()

    fun currentFaceMembershipVersion(): Long = faceMembershipVersionCounter.get()

    fun currentMediaVersion(): Long = mediaVersionCounter.get()

    fun publishPeopleUpdated(version: Long) {
        if (version > _versionFlow.value) {
            _versionFlow.value = version
        }
        advanceFlow(peopleVersionCounter, _peopleVersionFlow, version)
        _peopleUpdates.tryEmit(version)
    }

    fun notifyPeopleUpdated() {
        publishPeopleUpdated(allocateNextVersion())
    }

    fun publishFaceMembershipUpdated(version: Long) {
        if (version > _versionFlow.value) {
            _versionFlow.value = version
        }
        advanceFlow(peopleVersionCounter, _peopleVersionFlow, version)
        advanceFlow(faceMembershipVersionCounter, _faceMembershipVersionFlow, version)
        _peopleUpdates.tryEmit(version)
    }

    fun notifyFaceMembershipUpdated() {
        publishFaceMembershipUpdated(allocateNextVersion())
    }

    fun notifyMediaUpdated(mediaUri: String = "") {
        val v = versionCounter.incrementAndGet()
        if (v > _versionFlow.value) {
            _versionFlow.value = v
        }
        advanceFlow(mediaVersionCounter, _mediaVersionFlow, v)
        _mediaUpdates.tryEmit(mediaUri)
    }

    fun allocateNextVersion(): Long = versionCounter.incrementAndGet()

    fun publishAllUpdated(version: Long) {
        if (version > _versionFlow.value) {
            _versionFlow.value = version
        }
        advanceFlow(peopleVersionCounter, _peopleVersionFlow, version)
        advanceFlow(faceMembershipVersionCounter, _faceMembershipVersionFlow, version)
        advanceFlow(mediaVersionCounter, _mediaVersionFlow, version)
        _peopleUpdates.tryEmit(version)
        _mediaUpdates.tryEmit("")
    }

    fun notifyAllUpdated() {
        publishAllUpdated(allocateNextVersion())
    }
}
