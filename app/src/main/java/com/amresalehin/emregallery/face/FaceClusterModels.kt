package com.amresalehin.emregallery.face

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.RectF
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject


/**
 * Event bus for notifying UI observers when media face records or clusters change.
 */
object FaceStoreEvents {
    private val mutationVersion = java.util.concurrent.atomic.AtomicLong(1L)
    private val _versionFlow = MutableStateFlow(1L)
    val versionFlow: StateFlow<Long> = _versionFlow.asStateFlow()

    fun currentVersion(): Long = mutationVersion.get()

    private fun bumpVersion(): Long {
        val next = mutationVersion.incrementAndGet()
        _versionFlow.value = next
        return next
    }

    private val _mediaUpdates = MutableSharedFlow<String>(
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val mediaUpdates = _mediaUpdates.asSharedFlow()

    fun notifyMediaUpdated(uri: String) {
        bumpVersion()
        _mediaUpdates.tryEmit(uri)
    }

    private val _peopleUpdates = MutableSharedFlow<Unit>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val peopleUpdates = _peopleUpdates.asSharedFlow()

    fun notifyPeopleUpdated() {
        bumpVersion()
        _peopleUpdates.tryEmit(Unit)
    }

    fun notifyAllUpdated() {
        bumpVersion()
        _mediaUpdates.tryEmit("")
        _peopleUpdates.tryEmit(Unit)
    }

    /**
     * Coalesce rapid manual-edit notifications so SQLite commits return before UI collectors
     * rebuild people lists. Multiple schedule calls within [COALESCE_MS] collapse to one bump.
     */
    private const val COALESCE_MS = 64L
    private val notifyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pendingAll = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingPeople = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingMedia = ConcurrentHashMap.newKeySet<String>()

    fun scheduleNotifyAllUpdated() {
        if (!pendingAll.compareAndSet(false, true)) return
        notifyScope.launch {
            delay(COALESCE_MS)
            pendingAll.set(false)
            // Absorb any people/media schedules issued in the same window.
            pendingPeople.set(false)
            pendingMedia.clear()
            notifyAllUpdated()
        }
    }

    fun scheduleNotifyPeopleUpdated() {
        if (pendingAll.get()) return
        if (!pendingPeople.compareAndSet(false, true)) return
        notifyScope.launch {
            delay(COALESCE_MS)
            if (pendingAll.get()) {
                pendingPeople.set(false)
                return@launch
            }
            pendingPeople.set(false)
            notifyPeopleUpdated()
        }
    }

    private val mediaFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    fun scheduleNotifyMediaUpdated(uri: String) {
        if (uri.isBlank() || pendingAll.get()) return
        pendingMedia.add(uri)
        if (!mediaFlushScheduled.compareAndSet(false, true)) return
        notifyScope.launch {
            delay(COALESCE_MS)
            mediaFlushScheduled.set(false)
            if (pendingAll.get()) {
                pendingMedia.clear()
                return@launch
            }
            val batch = pendingMedia.toList()
            pendingMedia.clear()
            batch.forEach { notifyMediaUpdated(it) }
        }
    }
}

data class CachedPeopleScreenSnapshot(
    val people: List<PersonSummary>,
    val hiddenPeople: List<PersonSummary>,
    val suggestions: List<ReviewSuggestion>,
    val mediaIndex: Map<String, PersonMediaIndex>,
    val mediaSignature: Int,
    val version: Long
)

data class EmbeddingProvenance(
    val engineId: String = BuffaloLFaceEngine.ENGINE_ID,
    val modelVersion: String = BuffaloLFaceEngine.MODEL_VERSION,
    val dimension: Int = BuffaloLFaceEngine.EMBEDDING_DIMENSION,
    val formatVersion: Int = BuffaloLFaceEngine.FORMAT_VERSION
) {
    fun isCompatibleWith(other: EmbeddingProvenance): Boolean {
        return engineId == other.engineId &&
               modelVersion == other.modelVersion &&
               dimension == other.dimension &&
               formatVersion == other.formatVersion
    }

    companion object {
        val BUFFALO_L = EmbeddingProvenance(
            engineId = BuffaloLFaceEngine.ENGINE_ID,
            modelVersion = BuffaloLFaceEngine.MODEL_VERSION,
            dimension = BuffaloLFaceEngine.EMBEDDING_DIMENSION,
            formatVersion = BuffaloLFaceEngine.FORMAT_VERSION
        )
        val BUFFALO_L_512 = BUFFALO_L
    }
}

data class PersonSummary(
    val id: String,
    val displayName: String,
    val faceCount: Int,
    val sampleUri: String?,
    val isHidden: Boolean = false,
    val isNamed: Boolean = false,
    val clusterCount: Int = 1,
    val updatedAt: Long = 0L,
    val engineId: String = BuffaloLFaceEngine.ENGINE_ID,
    val portraitUri: String? = null,
    val portraitFaceIndex: Int? = null,
    val portraitBounds: RectF? = null,
    val isPinned: Boolean = false,
    val isMe: Boolean = false,
    val isPet: Boolean = false,
    val entityType: String = "human",
    val petSpecies: String = "",
    val isAutoDetectedPet: Boolean = false,
    val petConfidence: Float = 0f,
    val showLess: Boolean = false,
    val allowRecognition: Boolean = true,
    val allowMemories: Boolean = true,
    val allowSearch: Boolean = true,
    val relationship: String = "",
    val aliases: String = "",
    val birthday: String = ""
)

data class PersonPrivacySettings(
    val allowRecognition: Boolean = true,
    val allowMemories: Boolean = true,
    val allowSearch: Boolean = true
)

data class DuplicatePersonSuggestion(
    val personAId: String,
    val personBId: String,
    val distance: Float,
    val similarityPercent: Int
)

data class RestorablePersonRecord(
    val id: String,
    val name: String,
    val coverFaceId: String?,
    val coverMediaUri: String?,
    val isHidden: Boolean,
    val isPinned: Boolean,
    val isMe: Boolean,
    val isPet: Boolean,
    val entityType: String = "human",
    val petSpecies: String = "",
    val isAutoDetectedPet: Boolean = false,
    val petConfidence: Float = 0f,
    val showLess: Boolean,
    val allowRecognition: Boolean = true,
    val allowMemories: Boolean = true,
    val allowSearch: Boolean = true,
    val relationship: String,
    val aliases: String,
    val birthday: String,
    val engineId: String,
    val createdAt: Long,
    val coverFaceIndex: Int? = null
)

data class MigratedVideoTrackRef(
    val trackId: String,
    val previousPersonId: String,
    val previousClusterId: String? = null
)

data class MigratedPetDetectionRef(
    val detectionId: String,
    val previousPersonId: String
)

data class MergeUndoSnapshot(
    val targetPersonId: String,
    val engineId: String,
    val removedPeople: List<RestorablePersonRecord>,
    val movedFaces: List<StoredFace>,
    val migratedVideoTracks: List<MigratedVideoTrackRef> = emptyList(),
    val migratedPetDetections: List<MigratedPetDetectionRef> = emptyList(),
    val previousTargetName: String = "",
    val correctionHistoryId: String? = null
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


data class NamedPersonPrototype(
    val personId: String,
    val displayName: String,
    val centroids: List<FloatArray>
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
    val engineId: String = BuffaloLFaceEngine.ENGINE_ID,
    val modelVersion: String = BuffaloLFaceEngine.MODEL_VERSION
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StoredFace) return false
        if (mediaUri != other.mediaUri) return false
        if (faceIndex != other.faceIndex) return false
        if (clusterId != other.clusterId) return false
        if (personId != other.personId) return false
        if (boxLeft != other.boxLeft) return false
        if (boxTop != other.boxTop) return false
        if (boxRight != other.boxRight) return false
        if (boxBottom != other.boxBottom) return false
        if (confidence != other.confidence) return false
        if (quality != other.quality) return false
        if (engineId != other.engineId) return false
        if (modelVersion != other.modelVersion) return false
        if (!embedding.contentEquals(other.embedding)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = mediaUri.hashCode()
        result = 31 * result + faceIndex
        result = 31 * result + clusterId.hashCode()
        result = 31 * result + (personId?.hashCode() ?: 0)
        result = 31 * result + boxLeft.hashCode()
        result = 31 * result + boxTop.hashCode()
        result = 31 * result + boxRight.hashCode()
        result = 31 * result + boxBottom.hashCode()
        result = 31 * result + confidence.hashCode()
        result = 31 * result + quality.hashCode()
        result = 31 * result + engineId.hashCode()
        result = 31 * result + modelVersion.hashCode()
        result = 31 * result + embedding.contentHashCode()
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
    val engineId: String = BuffaloLFaceEngine.ENGINE_ID,
    val portraitMediaUri: String? = null,
    val portraitFaceIndex: Int? = null
)

data class ReviewSuggestion(
    val id: String,
    val faceId: String,
    val mediaUri: String,
    val faceIndex: Int,
    val suggestedPersonId: String,
    val suggestedPersonName: String,
    val distance: Float,
    val status: String = "pending",
    val engineId: String = BuffaloLFaceEngine.ENGINE_ID,
    val clusterId: String = "",
    val embedding: FloatArray = FloatArray(0),
    val confidence: Float = 1f,
    val quality: Float = 1f,
    val boxLeft: Float = 0f,
    val boxTop: Float = 0f,
    val boxRight: Float = 0f,
    val boxBottom: Float = 0f
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReviewSuggestion) return false
        return id == other.id && faceId == other.faceId && mediaUri == other.mediaUri &&
            faceIndex == other.faceIndex && suggestedPersonId == other.suggestedPersonId &&
            suggestedPersonName == other.suggestedPersonName && distance == other.distance &&
            status == other.status && engineId == other.engineId && clusterId == other.clusterId &&
            confidence == other.confidence && quality == other.quality &&
            boxLeft == other.boxLeft && boxTop == other.boxTop &&
            boxRight == other.boxRight && boxBottom == other.boxBottom &&
            embedding.contentEquals(other.embedding)
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + faceId.hashCode()
        result = 31 * result + mediaUri.hashCode()
        result = 31 * result + faceIndex
        result = 31 * result + suggestedPersonId.hashCode()
        result = 31 * result + suggestedPersonName.hashCode()
        result = 31 * result + distance.hashCode()
        result = 31 * result + status.hashCode()
        result = 31 * result + engineId.hashCode()
        result = 31 * result + clusterId.hashCode()
        result = 31 * result + embedding.contentHashCode()
        result = 31 * result + confidence.hashCode()
        result = 31 * result + quality.hashCode()
        result = 31 * result + boxLeft.hashCode()
        result = 31 * result + boxTop.hashCode()
        result = 31 * result + boxRight.hashCode()
        result = 31 * result + boxBottom.hashCode()
        return result
    }
}

data class EngineComparisonFace(
    val faceIndex: Int,
    val bounds: RectF,
    val confidence: Float,
    val quality: Float
)

data class EngineComparisonResult(
    val mediaUri: String,
    val engineA: String,
    val facesA: List<EngineComparisonFace>,
    val engineB: String,
    val facesB: List<EngineComparisonFace>,
    val matchingFaceCount: Int
)